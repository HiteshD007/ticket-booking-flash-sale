package com.cricket.ticketing.common.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * ETag = hash of the response body. A client or CDN whose copy went stale sends If-None-Match and gets an
 * empty 304 if nothing changed. "Shallow": it saves bandwidth, not work, since the body is still built to hash it.
 * Public GETs only; bookings are private and never cached.
 */
@Configuration(proxyBeanMethods = false)
class EtagConfig {

    @Bean
    FilterRegistrationBean<ShallowEtagHeaderFilter> etagFilter() {
        var registration = new FilterRegistrationBean<ShallowEtagHeaderFilter>(new ShallowEtagHeaderFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                return request.getHeader("Upgrade") != null;   // a WebSocket handshake has no body to hash
            }
        });
        registration.addUrlPatterns("/api/v1/matches", "/api/v1/matches/*", "/api/v1/stadiums/*");
        return registration;
    }
}
