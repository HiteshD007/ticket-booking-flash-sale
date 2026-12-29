package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.booking.dto.PaymentLink;
import com.cricket.ticketing.common.exception.ServiceUnavailableException;
import com.cricket.ticketing.common.resilience.CircuitBreakers;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The one direct call to another service. Not an event, because the user is waiting for the link. The user's own
 * token goes along, so payment-service knows who is paying without trusting us blindly (D-030).
 *
 * From the outside in: bulkhead (D-050) → retry → circuit breaker → HTTP.
 */
@Component
class PaymentClient {

    record StartPayment(UUID bookingId, BigDecimal amount, String currency, Instant payBy) { }

    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);

    private final RestClient http;
    private final CircuitBreaker breaker;
    /** Slow payments may occupy this many threads and no more; browsing and checkout need the rest. */
    private final Bulkhead bulkhead = Bulkhead.of("payment-service", BulkheadConfig.custom()
            .maxConcurrentCalls(20).maxWaitDuration(Duration.ZERO).build());
    /** Only if we never got through. payment-service already retries the payment company itself (D-049). */
    private final Retry retry = Retry.of("payment-service", RetryConfig.custom().maxAttempts(2)
            .intervalFunction(IntervalFunction.ofRandomized(Duration.ofMillis(200), 0.5))
            .retryOnException(e -> e.getCause() instanceof ConnectException || e.getCause() instanceof HttpConnectTimeoutException).build());

    PaymentClient(@Value("${services.payment}") String url, CircuitBreakers breakers, ObservationRegistry observations) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(6));   // less than the API gateway's 10 s, so the user gets our error
        this.http = RestClient.builder().baseUrl(url).requestFactory(requests)
                .observationRegistry(observations).build();   // passes the trace on to payment-service
        this.breaker = breakers.create("payment-service", Duration.ofSeconds(5), PaymentClient::isOutage);
    }

    PaymentLink start(String accessToken, StartPayment request) {
        Supplier<PaymentLink> call = () -> http.post().uri("/internal/payments").headers(h -> h.setBearerAuth(accessToken))
                .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(PaymentLink.class);
        try {
            return Bulkhead.decorateSupplier(bulkhead, Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(breaker, call))).get();
        } catch (RestClientException | CallNotPermittedException | BulkheadFullException e) {
            log.warn("payment-service failed: {}", e.toString());
            throw new ServiceUnavailableException("PAYMENT_UNAVAILABLE", "Payment isn't possible right now. Your seats stay held; please try again.");
        }
    }

    /** 503 isn't one: payment-service works, but the payment company doesn't, and payment-service has a breaker for that. */
    private static boolean isOutage(Throwable e) {
        return e instanceof ResourceAccessException || e instanceof HttpServerErrorException s && s.getStatusCode().value() != 503;
    }
}
