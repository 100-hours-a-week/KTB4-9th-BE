package com.cosmos.cosmos_backend.global.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.RedisSystemException;

final class ProblemCacheErrorHandler implements CacheErrorHandler {

    private final MeterRegistry registry;

    ProblemCacheErrorHandler(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
        handleError(exception, cache, "get");
    }

    @Override
    public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
        handleError(exception, cache, "put");
    }

    @Override
    public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
        handleError(exception, cache, "evict");
    }

    @Override
    public void handleCacheClearError(RuntimeException exception, Cache cache) {
        handleError(exception, cache, "clear");
    }

    private void handleError(RuntimeException exception, Cache cache, String operation) {
        if (!(cache instanceof RedisCache)
                || !(exception instanceof DataAccessResourceFailureException
                     || exception instanceof QueryTimeoutException
                     || exception instanceof RedisSystemException)) {
            throw exception;
        }
        registry.counter("problem.cache.backend.errors", "cache", cache.getName(), "operation", operation).increment();
    }
}
