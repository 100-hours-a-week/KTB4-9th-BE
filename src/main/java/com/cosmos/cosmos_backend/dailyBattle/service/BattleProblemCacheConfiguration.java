package com.cosmos.cosmos_backend.dailyBattle.service;

import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executor;

@Configuration(proxyBeanMethods = false)
class BattleProblemCacheConfiguration {

    @Bean(defaultCandidate = false)
    ThreadPoolTaskExecutor battleProblemRefreshExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("battle-problem-refresh-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(0);
        return executor;
    }

    @Bean
    BattleProblemCache battleProblemCache(
            @Qualifier("problemReadCacheManager") CacheManager cacheManager,
            @Qualifier("problemCacheErrorHandler") CacheErrorHandler cacheErrors,
            @Qualifier("battleProblemRefreshExecutor") Executor refreshExecutor,
            ObjectProvider<MeterRegistry> registry,
            @Value("${app.problem-cache.battle.soft-ttl-seconds:300}") long softTtlSeconds,
            @Value("${app.problem-cache.battle.hard-ttl-seconds:1800}") long hardTtlSeconds,
            @Value("${app.problem-cache.battle.db-concurrency:4}") int databaseConcurrency) {
        return new BattleProblemCache(
                Objects.requireNonNull(cacheManager.getCache("battleProblem")), cacheErrors, refreshExecutor,
                registry.getIfAvailable(() -> Metrics.globalRegistry), Ticker.systemTicker(),
                Duration.ofSeconds(softTtlSeconds), Duration.ofSeconds(hardTtlSeconds), databaseConcurrency);
    }
}
