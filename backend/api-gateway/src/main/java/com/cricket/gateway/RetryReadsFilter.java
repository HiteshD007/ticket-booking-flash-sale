package com.cricket.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.io.IOException;
import java.time.Duration;

/**
 * An instance died while working on a GET → ask again once; the next try goes to another instance. Never for a POST:
 * the dead instance may have done the work already. Nor for timeouts and 5xx answers: a service in trouble doesn't
 * need more requests (D-049).
 *
 * Not Spring's own Retry filter: that one would also retry when half of the answer has already been sent.
 */
@Component
@Order(-50)   // after the rate limit (-100), so a retry doesn't count as a second request
class RetryReadsFilter implements GlobalFilter {

    private static final Logger log = LoggerFactory.getLogger(RetryReadsFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var request = exchange.getRequest();
        boolean webSocket = "websocket".equalsIgnoreCase(request.getHeaders().getUpgrade());   // the browser reconnects by itself
        if (request.getMethod() != HttpMethod.GET || webSocket) return chain.filter(exchange);
        return chain.filter(exchange).retryWhen(Retry.backoff(1, Duration.ofMillis(100))   // with jitter
                .filter(e -> e instanceof IOException && !exchange.getResponse().isCommitted())
                .doBeforeRetry(r -> {
                    log.warn("Retrying {}: {}", request.getPath(), r.failure().toString());
                    ServerWebExchangeUtils.reset(exchange);
                })
                .onRetryExhaustedThrow((spec, r) -> r.failure()));   // UpstreamDownHandler turns it into a 503
    }
}
