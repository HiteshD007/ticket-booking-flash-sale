package com.cricket.ticketing.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Services take the current time from an injected Clock instead of calling Instant.now().
 * Why: tests can pass Clock.fixed(...) and check "is the sale open?" or "has the hold expired?" deterministically.
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
