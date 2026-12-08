package com.cosmos.cosmos_backend.global.config;

import com.cosmos.cosmos_backend.dailyBattle.service.BattleProblemReadService.BattleIds;
import com.cosmos.cosmos_backend.dailyBattle.service.BattleProblemReadService.BattleProblem;
import com.cosmos.cosmos_backend.problem.dto.response.DailyProblemResponseDto;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.cluster.ClusterClientOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisClusterConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.problem-cache", name = "enabled", havingValue = "true")
class ValkeyProblemCacheConfiguration {

    private static final Duration BATTLE_PROBLEM_TTL = Duration.ofMinutes(30);

    @Bean(defaultCandidate = false)
    LettuceConnectionFactory problemCacheConnectionFactory(
            @Value("${app.problem-cache.cluster-node}") String clusterNode,
            @Value("${app.problem-cache.tls:true}") boolean tls) {
        Duration timeout = Duration.ofMillis(250);
        var options = ClusterClientOptions.builder()
                .socketOptions(SocketOptions.builder().connectTimeout(timeout).build())
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build();
        var client = LettuceClientConfiguration.builder()
                .clientOptions(options)
                .commandTimeout(timeout);
        if (tls) {
            client.useSsl();
        }
        return new LettuceConnectionFactory(new RedisClusterConfiguration(List.of(clusterNode)), client.build());
    }

    @Bean("problemReadCacheManager")
    RedisCacheManager problemReadCacheManager(
            @Qualifier("problemCacheConnectionFactory") LettuceConnectionFactory connectionFactory,
            @Value("${app.problem-cache.battle.ttl-jitter-seconds:180}") long battleTtlJitterSeconds) {
        if (battleTtlJitterSeconds < 0 || battleTtlJitterSeconds >= BATTLE_PROBLEM_TTL.toSeconds()) {
            throw new IllegalArgumentException("battle problem TTL jitter must be in [0, 1800) seconds");
        }
        long jitterMillis = Duration.ofSeconds(battleTtlJitterSeconds).toMillis();
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        var defaults = RedisCacheConfiguration.defaultCacheConfig()
                .prefixCacheNameWith("cosmos:problem-read:v1:")
                .disableCachingNullValues();

        return RedisCacheManager.builder(connectionFactory)
                .withInitialCacheConfigurations(Map.of(
                        "dailyProblems", cache(defaults, mapper, DailyProblemResponseDto.class, Duration.ofHours(4)),
                        "currentBattleIds", cache(defaults, mapper, BattleIds.class, Duration.ofMinutes(1)),
                        "battleProblem", cache(defaults, mapper, BattleProblem.class, BATTLE_PROBLEM_TTL)
                                .entryTtl((key, value) -> BATTLE_PROBLEM_TTL.plusMillis(
                                        ThreadLocalRandom.current().nextLong(-jitterMillis, jitterMillis + 1)))))
                .disableCreateOnMissingCache()
                .enableStatistics()
                .build();
    }

    private static <T> RedisCacheConfiguration cache(
            RedisCacheConfiguration defaults, JsonMapper mapper, Class<T> type, Duration ttl) {
        return defaults.entryTtl(ttl)
                .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(mapper, type)));
    }
}
