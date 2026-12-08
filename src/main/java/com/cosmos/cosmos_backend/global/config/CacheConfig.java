package com.cosmos.cosmos_backend.global.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.support.CompositeCacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableCaching
@Import(ValkeyProblemCacheConfiguration.class)
public class CacheConfig implements CachingConfigurer {

    private final ObjectProvider<MeterRegistry> meterRegistry;

    public CacheConfig(ObjectProvider<MeterRegistry> meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Bean("problemCacheErrorHandler")
    @Override
    public CacheErrorHandler errorHandler() {
        return new ProblemCacheErrorHandler(meterRegistry.getIfAvailable(() -> Metrics.globalRegistry));
    }

    @Bean("problemReadCacheManager")
    @ConditionalOnProperty(prefix = "app.problem-cache", name = "enabled", havingValue = "false", matchIfMissing = true)
    CacheManager localProblemReadCacheManager(@Qualifier("caffeineCacheManager") CacheManager local) {
        var manager = new CompositeCacheManager(local);
        manager.setFallbackToNoOpCache(true);
        return manager;
    }

    // 카페인 캐시 매니저
    @Bean
    @Primary
    public CacheManager caffeineCacheManager() {

        CaffeineCacheManager manager = new CaffeineCacheManager();

        // 캐시 지표용
        manager.setCacheNames(List.of("dailyProblems"));

        // 최대 2개 항목 저장, 만료 4시간
        manager.setCaffeine(Caffeine.newBuilder()
                .maximumSize(2)
                .expireAfterWrite(4, TimeUnit.HOURS)
                .recordStats());
        return manager;
    }

    // 배틀 제출 API 전용 로컬 캐시
    @Bean
    public CacheManager battleSubmissionCacheManager() {

        CaffeineCacheManager battleSubmissionInfoCacheManager = new CaffeineCacheManager("battleSubmissionInfo");

        battleSubmissionInfoCacheManager.setCaffeine(
                Caffeine.newBuilder()
                        .maximumSize(1)
                        .expireAfterWrite(30, TimeUnit.MINUTES)
                        .recordStats()
        );

        return battleSubmissionInfoCacheManager;
    }

}
