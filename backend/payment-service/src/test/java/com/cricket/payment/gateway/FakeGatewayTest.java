package com.cricket.payment.gateway;

import com.cricket.payment.PaymentProperties;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntUnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Retry and circuit breaker, against a real HTTP server that misbehaves. */
class FakeGatewayTest {

    HttpServer server;
    final AtomicInteger requests = new AtomicInteger();
    volatile IntUnaryOperator statusOfRequest = n -> 200;
    volatile long delayMs = 0;
    FakeGateway gateway;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", ex -> {
            int status = statusOfRequest.applyAsInt(requests.incrementAndGet());
            try { Thread.sleep(delayMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            byte[] body = "{\"refundId\":\"rfnd_1\"}".getBytes();
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        gateway = gateway(true);
    }

    @AfterEach
    void stop() { server.stop(0); }

    private FakeGateway gateway(boolean breaker) {
        var props = new PaymentProperties("", Duration.ZERO, Duration.ZERO,
                new PaymentProperties.Gateway("http://localhost:" + server.getAddress().getPort(), "key", "secret", ""));
        return new FakeGateway(props, JsonMapper.builder().build(), new GatewayCalls(breaker, new SimpleMeterRegistry()), ObservationRegistry.NOOP);
    }

    @Test
    void oneFailureIsRepaired() {
        statusOfRequest = n -> n == 1 ? 500 : 200;
        assertThat(gateway.refund("o")).isEqualTo("rfnd_1");
        assertThat(requests).hasValue(2);
    }

    @Test
    void aRefusalIsNotRepeated() {
        statusOfRequest = n -> 409;
        for (int i = 0; i < 10; i++) assertThatThrownBy(() -> gateway.refund("o")).isInstanceOf(HttpClientErrorException.class);
        assertThat(requests).as("one request per call, and the breaker stays closed").hasValue(10);
    }

    @Test
    void anOutageOpensTheBreaker() {
        statusOfRequest = n -> 500;
        for (int i = 0; i < 10; i++) assertThatThrownBy(() -> gateway.refund("o")).isInstanceOfAny(HttpServerErrorException.class, ResourceAccessException.class);
        assertThat(requests).as("5 failed tries, then no more").hasValue(5);
    }

    @Test
    void withoutTheBreakerEveryCallTriesTwice() {
        statusOfRequest = n -> 500;
        FakeGateway unprotected = gateway(false);
        for (int i = 0; i < 5; i++) assertThatThrownBy(() -> unprotected.refund("o")).isInstanceOf(HttpServerErrorException.class);
        assertThat(requests).hasValue(10);
    }

    @Test
    void aSlowGatewayCostsLessThanMainServiceWaits() {
        delayMs = 5000;
        long start = System.nanoTime();
        assertThatThrownBy(() -> gateway.refund("o")).isInstanceOf(ResourceAccessException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(3600), Duration.ofMillis(4500));
        assertThat(requests).hasValue(2);
    }
}
