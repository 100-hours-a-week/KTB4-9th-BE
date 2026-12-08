package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.cosmos.cosmos_backend.dailyBattle.service.BattleProblemReadService.BattleProblem;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

final class BattleProblemCache {

    private static final long REFRESH_RETRY_NANOS = Duration.ofSeconds(1).toNanos();

    private final Cache shared;
    private final CacheErrorHandler cacheErrors;
    private final Executor refreshExecutor;
    private final Ticker ticker;
    private final long softTtlNanos;
    private final long hardTtlNanos;
    private final com.github.benmanes.caffeine.cache.Cache<Long, CachedProblem> local;
    private final ConcurrentHashMap<Long, CompletableFuture<BattleProblem>> inFlight = new ConcurrentHashMap<>();
    private final Semaphore databasePermits;
    private final Counter databaseLoads;
    private final Counter rejectedDatabaseLoads;
    private final Counter freshHits;
    private final Counter staleHits;
    private final Counter refreshFailures;

    BattleProblemCache(Cache shared, CacheErrorHandler cacheErrors, Executor refreshExecutor,
                       MeterRegistry registry, Ticker ticker,
                       Duration softTtl, Duration hardTtl, int databaseConcurrency) {
        if (!softTtl.isPositive() || hardTtl.compareTo(softTtl) <= 0 || databaseConcurrency < 1) {
            throw new IllegalArgumentException("battle problem cache requires 0 < soft TTL < hard TTL and positive DB concurrency");
        }
        this.shared = shared;
        this.cacheErrors = cacheErrors;
        this.refreshExecutor = refreshExecutor;
        this.ticker = ticker;
        this.softTtlNanos = softTtl.toNanos();
        this.hardTtlNanos = hardTtl.toNanos();
        this.databasePermits = new Semaphore(databaseConcurrency);
        // Keep recently expired entries long enough to force an authoritative reload at the hard deadline.
        this.local = Caffeine.newBuilder()
                .maximumSize(128)
                .expireAfterAccess(hardTtl.multipliedBy(2))
                .ticker(ticker)
                .build();
        this.databaseLoads = registry.counter("problem.cache.db.loads", "cache", "battleProblem");
        this.rejectedDatabaseLoads = registry.counter("problem.cache.db.rejected", "cache", "battleProblem");
        this.freshHits = registry.counter("problem.cache.local.hits", "cache", "battleProblem", "freshness", "fresh");
        this.staleHits = registry.counter("problem.cache.local.hits", "cache", "battleProblem", "freshness", "stale");
        this.refreshFailures = registry.counter("problem.cache.refresh.failures", "cache", "battleProblem");
    }

    BattleProblem get(Long battleId, Supplier<BattleProblem> loadFromDatabase) {
        CachedProblem entry = local.getIfPresent(battleId);
        long now = ticker.read();
        if (isUsable(entry, now)) {
            if (now - entry.writtenAt() >= softTtlNanos) {
                staleHits.increment();
                scheduleRefresh(battleId, entry, now, loadFromDatabase);
            } else {
                freshHits.increment();
            }
            return entry.problem();
        }

        var load = new CompletableFuture<BattleProblem>();
        var running = inFlight.putIfAbsent(battleId, load);
        if (running != null) {
            return await(running);
        }

        completeLoad(battleId, load, false, () -> {
            var latest = local.getIfPresent(battleId);
            if (isUsable(latest, ticker.read())) {
                return latest.problem();
            }
            return loadAndCache(battleId, latest == null, loadFromDatabase);
        });
        return await(load);
    }

    private boolean isUsable(CachedProblem entry, long now) {
        return entry != null && now - entry.writtenAt() < hardTtlNanos;
    }

    private void scheduleRefresh(Long battleId, CachedProblem entry, long now, Supplier<BattleProblem> loader) {
        long next = entry.refreshAfter().get();
        if (now - next < 0 || !entry.refreshAfter().compareAndSet(next, now + REFRESH_RETRY_NANOS)) {
            return;
        }

        var load = new CompletableFuture<BattleProblem>();
        if (inFlight.putIfAbsent(battleId, load) != null) {
            return;
        }
        try {
            refreshExecutor.execute(() -> completeLoad(battleId, load, true, () -> {
                var latest = local.getIfPresent(battleId);
                if (latest != entry && isUsable(latest, ticker.read())) {
                    return latest.problem();
                }
                return loadAndCache(battleId, false, loader);
            }));
        } catch (RejectedExecutionException failure) {
            refreshFailures.increment();
            load.completeExceptionally(unavailable());
            inFlight.remove(battleId, load);
        }
    }

    private BattleProblem loadAndCache(Long battleId, boolean readShared, Supplier<BattleProblem> loader) {
        if (readShared) {
            BattleProblem cached;
            try {
                cached = shared.get(battleId, BattleProblem.class);
            } catch (RuntimeException failure) {
                cacheErrors.handleCacheGetError(failure, shared, battleId);
                return cacheLocally(battleId, loadDatabase(loader));
            }
            if (cached != null) {
                return cacheLocally(battleId, cached);
            }
        }

        BattleProblem problem = loadDatabase(loader);
        try {
            shared.put(battleId, problem);
        } catch (RuntimeException failure) {
            cacheErrors.handleCachePutError(failure, shared, battleId, problem);
        }
        return cacheLocally(battleId, problem);
    }

    private BattleProblem cacheLocally(Long battleId, BattleProblem problem) {
        long now = ticker.read();
        local.put(battleId, new CachedProblem(problem, now, new AtomicLong(now + softTtlNanos)));
        return problem;
    }

    private BattleProblem loadDatabase(Supplier<BattleProblem> loader) {
        if (!databasePermits.tryAcquire()) {
            rejectedDatabaseLoads.increment();
            throw unavailable();
        }
        try {
            databaseLoads.increment();
            return loader.get();
        } finally {
            databasePermits.release();
        }
    }

    private void completeLoad(Long battleId, CompletableFuture<BattleProblem> result, boolean refreshing,
                              Supplier<BattleProblem> load) {
        try {
            result.complete(load.get());
        } catch (RuntimeException | Error failure) {
            if (refreshing) {
                refreshFailures.increment();
            }
            result.completeExceptionally(failure);
        } finally {
            inFlight.remove(battleId, result);
        }
    }

    private static BattleProblem await(CompletableFuture<BattleProblem> result) {
        try {
            return result.join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            if (failure.getCause() instanceof Error cause) {
                throw cause;
            }
            throw failure;
        }
    }

    private static BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "battle_problem_temporarily_unavailable");
    }

    private record CachedProblem(BattleProblem problem, long writtenAt, AtomicLong refreshAfter) {
    }
}
