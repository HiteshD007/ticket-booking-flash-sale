package com.cricket.ticketing.common.config;

import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Configuration;

/**
 * Turns on @Cacheable / @CacheEvict. Each feature configures its own caches (common never imports features, D-011).
 *
 * order = 0 puts the cache advice OUTSIDE @Transactional (which has the lowest precedence):
 *   - a cache hit never opens a transaction, so it takes no DB connection
 *   - @CacheEvict runs after the commit, so a reader can't re-cache the old value just before it
 */
@Configuration(proxyBeanMethods = false)
@EnableCaching(order = 0)
public class CacheConfig implements CachingConfigurer {

    /** Redis down → log it and read from Postgres. Browsing stays up without the cache (D-014). */
    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler();
    }
}
