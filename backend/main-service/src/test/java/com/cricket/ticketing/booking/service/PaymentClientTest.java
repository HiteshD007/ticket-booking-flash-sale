package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.common.exception.ServiceUnavailableException;
import com.cricket.ticketing.common.resilience.CircuitBreakers;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Bulkhead and circuit breaker, against a real HTTP server that misbehaves. */
class PaymentClientTest {

    HttpServer server;
    final AtomicInteger requests = new AtomicInteger();
    final CountDownLatch finish = new CountDownLatch(1);
    volatile int status = 200;
    volatile boolean hang;
    PaymentClient client;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", ex -> {
            requests.incrementAndGet();
            try { if (hang) finish.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            byte[] body = "{\"paymentId\":\"%s\",\"checkoutUrl\":\"http://pay.test\"}".formatted(UUID.randomUUID()).getBytes();
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        client = new PaymentClient("http://localhost:" + server.getAddress().getPort(), new CircuitBreakers(true, new SimpleMeterRegistry()), ObservationRegistry.NOOP);
    }

    @AfterEach
    void stop() { finish.countDown(); server.stop(0); }

    private void pay() {
        client.start("token", new PaymentClient.StartPayment(UUID.randomUUID(), BigDecimal.TEN, "INR", Instant.now()));
    }

    private void payFails(int times) {
        for (int i = 0; i < times; i++) assertThatThrownBy(this::pay).isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void anOutageOpensTheBreakerAndNothingIsRepeated() {
        status = 500;
        payFails(10);
        assertThat(requests).hasValue(5);
    }

    @Test
    void a503FromTheServiceIsNotItsOwnOutage() {
        status = 503;
        payFails(10);
        assertThat(requests).hasValue(10);
        status = 200;
        pay();
    }

    @Test
    void theTwentyFirstCallAtOnceIsRefused() throws Exception {
        hang = true;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var running = java.util.stream.IntStream.range(0, 20).mapToObj(i -> threads.submit(this::pay)).toList();
            await().untilAtomic(requests, org.hamcrest.Matchers.equalTo(20));
            payFails(1);
            assertThat(requests).hasValue(20);
            finish.countDown();
            for (var r : running) r.get();
            pay();   // there is room again
        }
    }
}
