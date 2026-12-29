package com.cricket.payment.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Every call to the payment company goes through here: one retry, and a circuit breaker that stops asking when most
 * calls fail. The retry is outside the breaker, so each try counts and an open breaker ends the retrying.
 *
 * Only for calls that are safe to repeat (D-049). All of ours are: the same reference gives the same order, and
 * refunding an order twice gives the same refund.
 */
@Component
class GatewayCalls {

    private static final Logger log = LoggerFactory.getLogger(GatewayCalls.class);

    private final CircuitBreaker breaker;
    private final Retry retry;

    GatewayCalls(@Value("${resilience.circuit-breakers:true}") boolean breakerEnabled, MeterRegistry meters) {
        breaker = CircuitBreaker.of("payment-gateway", CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.TIME_BASED).slidingWindowSize(10)   // seconds; a count would remember failures from hours ago
                .minimumNumberOfCalls(5).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(5)).permittedNumberOfCallsInHalfOpenState(3)
                .recordException(GatewayCalls::isOutage).build());
        breaker.getEventPublisher().onStateTransition(e -> log.warn("Circuit breaker {}: {}", e.getCircuitBreakerName(), e.getStateTransition()));
        // Half open counts as open: with few calls it stays there long after the outage began.
        Gauge.builder("circuit.breaker.open", breaker, b -> switch (b.getState()) { case OPEN, FORCED_OPEN, HALF_OPEN -> 1; default -> 0; })
                .tag("name", breaker.getName()).register(meters);
        if (!breakerEnabled) breaker.transitionToDisabledState();
        retry = Retry.of("payment-gateway", RetryConfig.custom().maxAttempts(2)
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(Duration.ofMillis(200), 2, 0.5))   // jitter: 100–300 ms
                .retryOnException(GatewayCalls::isOutage).build());
    }

    <T> T call(Supplier<T> request) {
        try {
            return Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(breaker, request)).get();
        } catch (CallNotPermittedException e) {
            throw new ResourceAccessException("Not asking the payment gateway: circuit breaker open");
        }
    }

    /** No answer, or a 5xx. A 4xx means the gateway works and doesn't like our request: repeating it changes nothing. */
    private static boolean isOutage(Throwable e) {
        return e instanceof ResourceAccessException || e instanceof HttpServerErrorException;
    }
}
