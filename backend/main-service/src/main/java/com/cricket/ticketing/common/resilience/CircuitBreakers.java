package com.cricket.ticketing.common.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Predicate;

/**
 * Closed: calls pass. Half of the last 10 s failed (at least 5 calls) → open: calls fail at once. After `openFor`,
 * 3 trial calls decide: back to closed, or open again.
 */
@Component
public class CircuitBreakers {

    private static final Logger log = LoggerFactory.getLogger(CircuitBreakers.class);

    private final boolean enabled;
    private final MeterRegistry meters;

    /** Off is only for the comparison in scripts/resilience-demo.mjs. */
    public CircuitBreakers(@Value("${resilience.circuit-breakers:true}") boolean enabled, MeterRegistry meters) {
        this.enabled = enabled;
        this.meters = meters;
    }

    public CircuitBreaker create(String name, Duration openFor, Predicate<Throwable> isFailure) {
        CircuitBreaker breaker = CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.TIME_BASED).slidingWindowSize(10)   // seconds; a count would remember failures from hours ago
                .minimumNumberOfCalls(5).failureRateThreshold(50)
                .waitDurationInOpenState(openFor).permittedNumberOfCallsInHalfOpenState(3)
                .recordException(isFailure).build());
        breaker.getEventPublisher().onStateTransition(e -> log.warn("Circuit breaker {}: {}", name, e.getStateTransition()));
        // Half open counts as open: with few calls it stays there long after the outage began.
        Gauge.builder("circuit.breaker.open", breaker, b -> switch (b.getState()) { case OPEN, FORCED_OPEN, HALF_OPEN -> 1; default -> 0; })
                .tag("name", breaker.getName()).register(meters);
        if (!enabled) breaker.transitionToDisabledState();
        return breaker;
    }
}
