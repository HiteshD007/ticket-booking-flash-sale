package com.cricket.gateway;

import com.nimbusds.jose.jwk.JWKSet;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "rate-limit.login.burst=3", "rate-limit.checkout.burst=4", "rate-limit.user.per-second=1", "rate-limit.user.burst=5"})
@Import(RateLimitTest.Containers.class)
class RateLimitTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean @ServiceConnection(name = "redis") GenericContainer<?> redis() { return new GenericContainer<>("redis:8").withExposedPorts(6379); }
    }

    @LocalServerPort int port;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) throws Exception {
        HttpServer backend = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        backend.createContext("/", ex -> {
            byte[] body = (ex.getRequestURI().getPath().endsWith("jwks.json") ? new JWKSet(GatewayTest.KEY.toPublicJWK()).toString() : "ok").getBytes();
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        backend.start();
        for (String s : List.of("auth", "main", "payment")) registry.add("services." + s, () -> "http://localhost:" + backend.getAddress().getPort());
    }

    @Test
    void oneUsersFloodDoesntAffectOthersOrTheirOwnBrowsing() {
        assertThat(repeat(6, () -> post("/api/v1/bookings", "flooder", null))).startsWith(200, 200).endsWith(429, 429);
        assertThat(post("/api/v1/bookings", "somebody", null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/me/bookings", "flooder", null).statusCode()).isEqualTo(200);
    }

    @Test
    void refusalSaysWhyAndWhenToComeBack() {
        repeat(6, () -> post("/api/v1/bookings", "u1", null));
        HttpResponse<String> r = post("/api/v1/bookings", "u1", null);
        assertThat(r.body()).contains("\"code\":\"RATE_LIMITED\"");
        assertThat(r.headers().firstValue("Retry-After")).contains("2");
    }

    @Test
    void theBucketFillsUpAgain() throws Exception {
        repeat(6, () -> post("/api/v1/bookings", "u2", null));
        Thread.sleep(3_100);
        assertThat(post("/api/v1/bookings", "u2", null).statusCode()).isEqualTo(200);
    }

    @Test
    void anInventedForwardedAddressDoesntHelp() {
        int[] n = {0};
        // nginx appends the real address; everything before it came from the client.
        assertThat(repeat(6, () -> post("/api/v1/auth/login", null, "10.0.0." + n[0]++ + ", 203.0.113.7"))).endsWith(429, 429);
        assertThat(post("/api/v1/auth/login", null, "203.0.113.8").statusCode()).as("another address").isEqualTo(200);
    }

    @Test
    void webhooksAreNeverLimited() {
        assertThat(repeat(30, () -> post("/api/v1/webhooks/payment", null, "203.0.113.9"))).containsOnly(200);
    }

    private static List<Integer> repeat(int times, java.util.function.Supplier<HttpResponse<String>> call) {
        return IntStream.range(0, times).mapToObj(i -> call.get().statusCode()).toList();
    }

    private HttpResponse<String> post(String path, String user, String forwardedFor) { return send("POST", path, user, forwardedFor); }

    private HttpResponse<String> send(String method, String path, String user, String forwardedFor) {
        try {
            var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).method(method, HttpRequest.BodyPublishers.noBody());
            if (user != null) req.header("Authorization", GatewayTest.token(GatewayTest.KEY, "cricket-auth", user, "USER", Instant.now().plusSeconds(60)));
            if (forwardedFor != null) req.header("X-Forwarded-For", forwardedFor);
            return HttpClient.newHttpClient().send(req.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
