package com.cricket.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

import java.io.IOException;

/**
 * A service can't be reached → 503 instead of the default 500. nginx relies on it: on 503 it serves its old copy of a
 * public page (D-014), on 500 it doesn't.
 */
@Component
@Order(-2)   // before Spring Boot's own error handler (-1)
class UpstreamDownHandler implements WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(UpstreamDownHandler.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        if (!(error instanceof IOException) || exchange.getResponse().isCommitted()) return Mono.error(error);
        log.warn("{} failed: {}", exchange.getRequest().getPath(), error.toString());
        return Problems.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "This is briefly unavailable. Try again in a moment.");
    }
}
