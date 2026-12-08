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

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.problem-cache", name = "enabled", havingValue = "true")
class ValkeyProblemCacheConfiguration {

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
            @Qualifier("problemCacheConnectionFactory") LettuceConnectionFactory connectionFactory) {
        JsonMapper mapper = JsonMapper.builder().findAndAddModules().build();
        var defaults = RedisCacheConfiguration.defaultCacheConfig()
                .prefixCacheNameWith("cosmos:problem-read:v1:")
                .disableCachingNullValues();

        return RedisCacheManager.builder(connectionFactory)
                .withInitialCacheConfigurations(Map.of(
                        "dailyProblems", cache(defaults, mapper, DailyProblemResponseDto.class, Duration.ofHours(4)),
                        "currentBattleIds", cache(defaults, mapper, BattleIds.class, Duration.ofMinutes(1)),
                        "battleProblem", cache(defaults, mapper, BattleProblem.class, Duration.ofMinutes(30))))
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
