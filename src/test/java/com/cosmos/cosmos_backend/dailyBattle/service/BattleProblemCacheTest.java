package com.cosmos.cosmos_backend.dailyBattle.service;

import com.cosmos.cosmos_backend.common.Category;
import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.cosmos.cosmos_backend.dailyBattle.service.BattleProblemReadService.BattleProblem;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BattleProblemCacheTest {

    private static final BattleProblem ORIGINAL = problem("Original");
    private static final BattleProblem UPDATED = problem("Updated");
    private final AtomicLong elapsedNanos = new AtomicLong();
    private final ArrayDeque<Runnable> refreshes = new ArrayDeque<>();

    @Test
    void softExpiryServesTheCachedValueWhileOneRefreshReadsTheDatabase() {
        var shared = new ConcurrentMapCache("battleProblem");
        shared.put(16L, ORIGINAL);
        var cache = newCache(shared);
        var loads = new AtomicInteger();
        Supplier<BattleProblem> load = () -> {
            loads.incrementAndGet();
            return UPDATED;
        };

        assertThat(cache.get(16L, load)).isEqualTo(ORIGINAL);
        advance(Duration.ofMinutes(5));
        assertThat(cache.get(16L, load)).isEqualTo(ORIGINAL);
        assertThat(cache.get(16L, load)).isEqualTo(ORIGINAL);
        assertThat(loads.get()).isZero();
        assertThat(refreshes).hasSize(1);

        refreshes.removeFirst().run();

        assertThat(cache.get(16L, load)).isEqualTo(UPDATED);
        assertThat(shared.get(16L, BattleProblem.class)).isEqualTo(UPDATED);
        assertThat(loads.get()).isEqualTo(1);
    }

    @Test
    void failedRefreshDoesNotExtendTheHardDeadlineOrReuseTheExpiredValue() {
        var shared = new ConcurrentMapCache("battleProblem");
        var cache = newCache(shared);
        var failure = new IllegalStateException("database unavailable");
        Supplier<BattleProblem> unavailable = () -> { throw failure; };

        assertThat(cache.get(16L, () -> ORIGINAL)).isEqualTo(ORIGINAL);
        advance(Duration.ofMinutes(5));
        assertThat(cache.get(16L, unavailable)).isEqualTo(ORIGINAL);
        refreshes.removeFirst().run();
        assertThat(cache.get(16L, unavailable)).isEqualTo(ORIGINAL);
        assertThat(refreshes).isEmpty();

        advance(Duration.ofMinutes(25));

        assertThatThrownBy(() -> cache.get(16L, unavailable)).isSameAs(failure);
        assertThat(cache.get(16L, () -> UPDATED)).isEqualTo(UPDATED);
    }

    @Test
    void rejectsADifferentColdKeyWhileTheDatabaseLoadBudgetIsFull() throws Exception {
        var cache = newCache(new ConcurrentMapCache("battleProblem"));
        var permitHeld = new CountDownLatch(1);
        var releaseDatabase = new CountDownLatch(1);

        try (var requests = Executors.newSingleThreadExecutor()) {
            var first = requests.submit(() -> cache.get(16L, () -> {
                permitHeld.countDown();
                try {
                    assertThat(releaseDatabase.await(3, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return ORIGINAL;
            }));
            try {
                assertThat(permitHeld.await(3, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> cache.get(17L, () -> {
                    throw new AssertionError("second key should not reach the database");
                }))
                        .isInstanceOfSatisfying(BusinessException.class, error ->
                                assertThat(error.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            } finally {
                releaseDatabase.countDown();
            }

            assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo(ORIGINAL);
            assertThat(cache.get(17L, () -> UPDATED)).isEqualTo(UPDATED);
        }
    }

    @Test
    void aValkeyReadFailureLoadsLocallyWithoutWaitingForAnotherValkeyCall() {
        var shared = mock(Cache.class);
        var errors = mock(CacheErrorHandler.class);
        var failure = new RedisConnectionFailureException("Valkey unavailable");
        when(shared.get(16L, BattleProblem.class)).thenThrow(failure);
        var cache = newCache(shared, errors);

        assertThat(cache.get(16L, () -> ORIGINAL)).isEqualTo(ORIGINAL);
        assertThat(cache.get(16L, () -> UPDATED)).isEqualTo(ORIGINAL);

        verify(errors).handleCacheGetError(failure, shared, 16L);
        verify(shared, never()).put(eq(16L), any());
    }

    private BattleProblemCache newCache(Cache shared) {
        return newCache(shared, new SimpleCacheErrorHandler());
    }

    private BattleProblemCache newCache(Cache shared, CacheErrorHandler errors) {
        return new BattleProblemCache(shared, errors, refreshes::addLast, new SimpleMeterRegistry(), elapsedNanos::get,
                Duration.ofMinutes(5), Duration.ofMinutes(30), 1);
    }

    private void advance(Duration duration) {
        elapsedNanos.addAndGet(duration.toNanos());
    }

    private static BattleProblem problem(String title) {
        return new BattleProblem(LocalDate.of(2026, 12, 8), Category.ARRAY, title, "Body", List.of());
    }
}
