package com.cricket.gateway;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real HTTP: a fake backend behind the gateway that also serves the public key and echoes the Authorization header.
 * Nothing listens on the Redis port here, so every test also shows that the gateway works without its rate limiter.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayTest {

    static final RSAKey KEY = newKey();
    static HttpServer backend;
    /** Requests for /flaky so far; the first one dies without an answer. */
    static final AtomicInteger flaky = new AtomicInteger();
    @LocalServerPort int port;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) throws IOException {
        backend = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        backend.createContext("/", ex -> {
            if (ex.getRequestURI().getPath().endsWith("/flaky") && flaky.incrementAndGet() == 1) {
                ex.close();   // like an instance that is killed while it works
                return;
            }
            if (ex.getRequestURI().getPath().endsWith("/broken")) {
                flaky.incrementAndGet();
                ex.sendResponseHeaders(500, -1);
                ex.close();
                return;
            }
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            byte[] body = (ex.getRequestURI().getPath().endsWith("jwks.json") ? new JWKSet(KEY.toPublicJWK()).toString() : "auth=" + auth).getBytes();
            ex.getResponseHeaders().add("Cache-Control", "max-age=60, public");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        backend.start();
        registry.add("spring.data.redis.port", () -> "1");
        registry.add("services.auth", () -> "http://localhost:" + backend.getAddress().getPort());
        registry.add("services.main", () -> "http://localhost:" + backend.getAddress().getPort());
        registry.add("spring.cloud.gateway.server.webflux.routes[2].id", () -> "down");
        registry.add("spring.cloud.gateway.server.webflux.routes[2].uri", () -> "http://localhost:1");
        registry.add("spring.cloud.gateway.server.webflux.routes[2].order", () -> "-1");
        registry.add("spring.cloud.gateway.server.webflux.routes[2].predicates[0]", () -> "Path=/api/v1/matches/down");
        for (int i = 0; i < 2; i++) {   // adding one list item by index replaces the whole list from application.yaml
            int n = i;
            String service = i == 0 ? "auth" : "main", path = i == 0 ? "/api/v1/auth/**" : "/api/v1/**";
            registry.add("spring.cloud.gateway.server.webflux.routes[" + n + "].id", () -> service);
            registry.add("spring.cloud.gateway.server.webflux.routes[" + n + "].uri", () -> "http://localhost:" + backend.getAddress().getPort());
            registry.add("spring.cloud.gateway.server.webflux.routes[" + n + "].predicates[0]", () -> "Path=" + path);
        }
    }

    @Test
    void publicReadsNeedNoTokenAndKeepTheirCacheHeaders() throws Exception {
        HttpResponse<String> r = get("/api/v1/matches", null);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Cache-Control")).contains("max-age=60, public");
    }

    @Test
    void aValidTokenIsForwarded() throws Exception {
        String token = token(KEY, "cricket-auth", "u1", "USER", Instant.now().plusSeconds(60));
        assertThat(get("/api/v1/me/bookings", token).body()).isEqualTo("auth=" + token);
    }

    @Test
    void badTokensStopHere() throws Exception {
        Instant later = Instant.now().plusSeconds(60);
        assertThat(get("/api/v1/me/bookings", null).body()).contains("\"code\":\"UNAUTHORIZED\"");
        assertThat(get("/api/v1/me/bookings", null).statusCode()).isEqualTo(401);
        assertThat(get("/api/v1/admin/x", token(newKey(), "cricket-auth", "u1", "ADMIN", later)).statusCode()).as("signed by someone else").isEqualTo(401);
        assertThat(get("/api/v1/me/bookings", token(KEY, "cricket-auth", "u1", "USER", later.minusSeconds(600))).statusCode()).as("expired").isEqualTo(401);
        assertThat(get("/api/v1/me/bookings", token(KEY, "someone-else", "u1", "USER", later)).statusCode()).as("other issuer").isEqualTo(401);
    }

    @Test
    void anUnreachableServiceIs503() throws Exception {
        HttpResponse<String> r = get("/api/v1/matches/down", null);
        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(r.body()).contains("SERVICE_UNAVAILABLE");
    }

    @Test
    void aReadIsRepeatedWhenTheInstanceDies() throws Exception {
        flaky.set(0);
        assertThat(get("/api/v1/matches/flaky", null).statusCode()).isEqualTo(200);
        assertThat(flaky).hasValue(2);
    }

    @Test
    void anErrorAnswerIsNotRepeated() throws Exception {
        flaky.set(0);
        assertThat(get("/api/v1/matches/broken", null).statusCode()).isEqualTo(500);
        assertThat(flaky).hasValue(1);
    }

    @Test
    void aWriteIsNeverRepeated() throws Exception {
        flaky.set(0);
        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/bookings/flaky"))
                .header("Authorization", token(KEY, "cricket-auth", "u1", "USER", Instant.now().plusSeconds(60)))
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(flaky).hasValue(1);
    }

    private HttpResponse<String> get(String path, String authorization) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (authorization != null) req.header("Authorization", authorization);
        return HttpClient.newHttpClient().send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    static String token(RSAKey key, String issuer, String subject, String role, Instant expiresAt) {
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), new JWTClaimsSet.Builder()
                    .issuer(issuer).subject(subject).claim("role", role).expirationTime(Date.from(expiresAt)).build());
            jwt.sign(new RSASSASigner(key));
            return "Bearer " + jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
