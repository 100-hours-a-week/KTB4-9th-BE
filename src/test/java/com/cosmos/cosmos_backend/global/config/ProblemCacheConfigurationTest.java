package com.cosmos.cosmos_backend.global.config;

import com.cosmos.cosmos_backend.common.Category;
import com.cosmos.cosmos_backend.dailyBattle.dto.response.BattleCaseResponseDto;
import com.cosmos.cosmos_backend.dailyBattle.service.BattleProblemReadService.BattleProblem;
import com.cosmos.cosmos_backend.problem.dto.response.DailyProblemResponseDto;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.test.context.support.TestPropertySourceUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProblemCacheConfigurationTest {

    @Test
    void sharedProblemCachesAreOptInAndLocalDailyCacheStillWorks() {
        try (var context = new AnnotationConfigApplicationContext(CacheConfig.class)) {
            var manager = context.getBean("problemReadCacheManager", CacheManager.class);

            var dailyProblems = manager.getCache("dailyProblems");
            dailyProblems.put("day", "cached locally");

            assertThat(dailyProblems.get("day", String.class)).isEqualTo("cached locally");
            assertThat(manager.getCache("currentBattleIds").get("day")).isNull();
        }
    }

    @Test
    void enabledReadCachesShareValkeyAndHaveFiniteTtls() {
        try (var context = new AnnotationConfigApplicationContext()) {
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                    "app.problem-cache.enabled=true",
                    "app.problem-cache.cluster-node=cache.example.test:6379");
            context.register(CacheConfig.class);
            context.refresh();

            var manager = context.getBean("problemReadCacheManager", RedisCacheManager.class);
            var configs = manager.getCacheConfigurations();

            assertThat(configs).containsOnlyKeys("dailyProblems", "currentBattleIds", "battleProblem");
            var day = LocalDate.of(2026, 12, 8);
            assertRoundTrip(configs.get("dailyProblems").getValueSerializationPair(),
                    new DailyProblemResponseDto(day, List.of()));
            var example = new BattleCaseResponseDto("public example", 1);
            assertRoundTrip(configs.get("battleProblem").getValueSerializationPair(),
                    new BattleProblem(day, Category.ARRAY, "Title", "Problem", List.of(example)));
            assertThat(configs.values()).allSatisfy(c -> {
                assertThat(c.getTtlFunction().getTimeToLive(new byte[0], new byte[0])).isPositive();
                assertThat(c.getKeyPrefixFor("example")).isEqualTo("cosmos:problem-read:v1:example::");
            });
        }
    }

    @Test
    void onlyBattleProblemTtlVariesWithinTheConfiguredJitter() {
        try (var context = new AnnotationConfigApplicationContext()) {
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                    "app.problem-cache.enabled=true",
                    "app.problem-cache.cluster-node=cache.example.test:6379",
                    "app.problem-cache.battle.ttl-jitter-seconds=180");
            context.register(CacheConfig.class);
            context.refresh();

            var configs = context.getBean("problemReadCacheManager", RedisCacheManager.class)
                    .getCacheConfigurations();
            var battleTtl = configs.get("battleProblem").getTtlFunction();
            var ttls = IntStream.range(0, 40)
                    .mapToObj(id -> battleTtl.getTimeToLive("battle:" + id, "problem"))
                    .toList();

            assertThat(ttls).allSatisfy(ttl ->
                    assertThat(ttl).isBetween(Duration.ofMinutes(27), Duration.ofMinutes(33)));
            assertThat(ttls.stream().distinct().count()).isGreaterThan(1);
            assertThat(configs.get("currentBattleIds").getTtlFunction().getTimeToLive("day", "ids"))
                    .isEqualTo(Duration.ofMinutes(1));
        }
    }

    @Test
    void cacheConnectionFailureFallsBackButEncodingErrorsRemainVisible() {
        var meterRegistry = new SimpleMeterRegistry();
        try {
            var handler = new ProblemCacheErrorHandler(meterRegistry);
            var cache = mock(RedisCache.class);
            when(cache.getName()).thenReturn("dailyProblems");

            handler.handleCacheGetError(new RedisConnectionFailureException("unavailable"), cache, "day");

            assertThat(meterRegistry.get("problem.cache.backend.errors")
                    .tags("cache", "dailyProblems", "operation", "get").counter().count()).isEqualTo(1);
            assertThatThrownBy(() -> handler.handleCacheGetError(new SerializationException("invalid payload"), cache, "day"))
                    .isInstanceOf(SerializationException.class);
        } finally {
            meterRegistry.close();
        }
    }

    private static void assertRoundTrip(
            org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair<?> pair, Object value) {
        @SuppressWarnings("unchecked")
        var serializer = (org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair<Object>) pair;
        assertThat(serializer.read(serializer.write(value))).isEqualTo(value);
    }
}
