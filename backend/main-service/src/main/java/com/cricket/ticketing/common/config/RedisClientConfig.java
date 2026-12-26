package com.cricket.ticketing.common.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.resource.Delay;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** How the Redis client (Lettuce) behaves while Redis is down (D-022: fail fast, recover fast). */
@Configuration(proxyBeanMethods = false)
class RedisClientConfig {

    /**
     * By default Lettuce queues commands while disconnected, so each one waits for the full timeout while
     * holding a thread and a DB connection. Rejecting gives the 503 at once. A Redis that is connected but
     * hanging still costs the 1 s timeout; that's the circuit breaker's job (RedisBreakerConfig).
     */
    @Bean
    LettuceClientOptionsBuilderCustomizer rejectWhileDisconnected() {
        return options -> options.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }

    /** The default backoff grows to 30 s, so checkout could stay down that long after Redis is back. */
    @Bean
    ClientResourcesBuilderCustomizer reconnectQuickly() {
        return resources -> resources.reconnectDelay(
                Delay.exponential(Duration.ofMillis(100), Duration.ofSeconds(2), 2, TimeUnit.MILLISECONDS));
    }
}
