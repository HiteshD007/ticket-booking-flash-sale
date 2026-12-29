package com.cricket.ticketing.common.config;

import com.cricket.ticketing.common.resilience.CircuitBreakers;
import com.cricket.ticketing.common.resilience.RedisCircuitOpenException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * One circuit breaker for all Redis commands. A Redis that hangs would otherwise cost every checkout a thread and a DB
 * connection for the 1 s timeout (D-022).
 *
 * It sits inside the two classes that send commands, so no caller can forget it. An open breaker looks like any other
 * Redis failure (DataAccessException), so the fallbacks are the same ones as for a Redis that is down.
 */
@Configuration(proxyBeanMethods = false)
class RedisBreakerConfig {

    /** Short open time: checkout is closed meanwhile, and a trial costs only 3 calls. */
    @Bean
    CircuitBreaker redisBreaker(CircuitBreakers breakers) {
        return breakers.create("redis", Duration.ofSeconds(2), DataAccessException.class::isInstance);
    }

    /** Replaces Spring Boot's own StringRedisTemplate. */
    @Bean
    StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connections, CircuitBreaker redisBreaker) {
        return new GuardedRedisTemplate(connections, redisBreaker);
    }

    /** Only for undoing a command that may have run (see RedisHoldStrategy). Not injected unless asked for by name. */
    @Bean(defaultCandidate = false)
    StringRedisTemplate redisWithoutBreaker(RedisConnectionFactory connections) {
        return new StringRedisTemplate(connections);
    }

    /**
     * @Cacheable doesn't use the template.
     * immediateWrites: by default, writes and evictions are only sent, not waited for. An admin's price change could then
     * answer while the old price was still cached, and the breaker would never see a failed write.
     */
    @Bean
    RedisCacheManagerBuilderCustomizer guardedCache(RedisConnectionFactory connections, CircuitBreaker redisBreaker) {
        RedisCacheWriter writer = RedisCacheWriter.create(connections, c -> c.immediateWrites());
        var guarded = (RedisCacheWriter) Proxy.newProxyInstance(RedisCacheWriter.class.getClassLoader(), new Class<?>[]{RedisCacheWriter.class},
                (proxy, method, args) -> guard(redisBreaker, () -> {
                    try {
                        return method.invoke(writer, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }));
        return builder -> builder.cacheWriter(guarded);
    }

    static class GuardedRedisTemplate extends StringRedisTemplate {

        private final CircuitBreaker breaker;

        GuardedRedisTemplate(RedisConnectionFactory connections, CircuitBreaker breaker) {
            super(connections);
            this.breaker = breaker;
        }

        /** Every single command, script and publish ends up here. */
        @Override
        public <T> T execute(RedisCallback<T> action, boolean exposeConnection, boolean pipeline) {
            return guard(breaker, () -> super.execute(action, exposeConnection, pipeline));
        }
    }

    private static <T> T guard(CircuitBreaker breaker, Supplier<T> command) {
        try {
            return breaker.executeSupplier(command);
        } catch (CallNotPermittedException e) {
            throw new RedisCircuitOpenException();
        }
    }
}
