package com.cricket.ticketing.match.config;

import com.cricket.ticketing.match.dto.MatchPricesResponse;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class MatchCacheConfig {

    public static final String PRICES = "match-prices";

    /**
     * JSON instead of the default Java serialization: readable in redis-cli, and no Serializable needed.
     * Typed to one class, so no class name is stored in the value (a rename or a tampered value can't
     * pick which class gets created).
     */
    @Bean
    RedisCacheManagerBuilderCustomizer pricesCache(JsonMapper json) {
        var config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofSeconds(10))
                .disableCachingNullValues()
                .serializeValuesWith(SerializationPair.fromSerializer(
                        new JacksonJsonRedisSerializer<>(json, MatchPricesResponse.class)));
        return builder -> builder.withCacheConfiguration(PRICES, config);
    }
}
