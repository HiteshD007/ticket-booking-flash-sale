package com.cricket.auth;

import com.cricket.auth.otp.OtpSender;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
class AuthFlowTest {

    static final String PHONE = "+919876543210";
    static final Map<String, String> SENT = new ConcurrentHashMap<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:18"); }
        @Bean @ServiceConnection(name = "redis") GenericContainer<?> redis() { return new GenericContainer<>("redis:8").withExposedPorts(6379); }
        @Bean @Primary OtpSender captured() { return SENT::put; }
    }

    @Autowired MockMvcTester mvc;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.nimbusds.jose.jwk.RSAKey key;

    @BeforeEach
    void reset() {
        redis.execute((RedisCallback<Void>) c -> { c.serverCommands().flushDb(); return null; });
        jdbc.update("DELETE FROM users WHERE phone = ?", PHONE);
    }

    @Test
    void firstLoginSignsUpAndTheTokenVerifiesWithThePublicKey() throws Exception {
        MvcTestResult r = login("98765 43210");   // normalized to +91…
        assertThat(r).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.user.phone", v -> v.assertThat().isEqualTo(PHONE))
                .hasPathSatisfying("$.expiresInSeconds", v -> v.assertThat().isEqualTo(900));
        assertThat(r.getResponse().getHeader("Set-Cookie")).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth");
        assertThat(r.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");

        Jwt jwt = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build().decode(json(r, "$.accessToken"));
        assertThat(jwt.getSubject()).isEqualTo(json(r, "$.user.id"));
        assertThat(jwt.getClaimAsString("role")).isEqualTo("USER");
        assertThat(json(login("+91 98765-43210"), "$.user.id")).as("same account").isEqualTo(jwt.getSubject());
    }

    @Test
    void jwksNeverContainsThePrivateKey() throws Exception {
        String jwks = mvc.get().uri("/.well-known/jwks.json").exchange().getResponse().getContentAsString();
        assertThat(jwks).contains("\"kid\"", "\"n\"").doesNotContain("\"d\"", "\"p\"", "\"q\"");
    }

    @Test
    void aCodeWorksOnceAndDiesAfterFiveWrongTries() {
        post("otp", "{\"phone\": \"" + PHONE + "\"}");
        String code = SENT.get(PHONE), wrong = code.equals("000000") ? "000001" : "000000";
        assertThat(verify(code)).hasStatusOk();
        assertThat(verify(code)).hasStatus(401);

        redis.delete("otp-delay:" + PHONE);
        post("otp", "{\"phone\": \"" + PHONE + "\"}");
        for (int i = 0; i < 5; i++) verify(SENT.get(PHONE).equals(wrong) ? "000002" : wrong);
        assertThat(verify(SENT.get(PHONE))).as("right code, too late").hasStatus(401).bodyJson().extractingPath("$.code").isEqualTo("INVALID_OTP");
    }

    @Test
    void resendDelayAndHourlyLimit() {
        assertThat(post("otp", "{\"phone\": \"" + PHONE + "\"}")).hasStatus(202);
        assertThat(post("otp", "{\"phone\": \"" + PHONE + "\"}")).hasStatus(429).bodyJson().extractingPath("$.code").isEqualTo("OTP_TOO_SOON");
        redis.opsForValue().set("otp-count:" + PHONE, "5", Duration.ofMinutes(1));
        redis.delete("otp-delay:" + PHONE);
        assertThat(post("otp", "{\"phone\": \"" + PHONE + "\"}")).hasStatus(429).bodyJson().extractingPath("$.code").isEqualTo("OTP_LIMIT");
        assertThat(post("otp", "{\"phone\": \"12\"}")).hasStatus(400).bodyJson().extractingPath("$.code").isEqualTo("INVALID_PHONE");
    }

    @Test
    void refreshRotatesAndAStolenOldTokenEndsTheSession() {
        Cookie first = cookie(login(PHONE));
        MvcTestResult r = refresh(first);
        Cookie second = cookie(r);
        assertThat(r).hasStatusOk();
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        MvcTestResult otherTab = refresh(first);   // seconds later, same old cookie: accepted, but no new cookie
        assertThat(otherTab).hasStatusOk().doesNotContainHeader("Set-Cookie");

        jdbc.update("UPDATE sessions SET rotated_at = rotated_at - interval '11 seconds'");
        assertThat(refresh(first)).as("reused after the grace period").hasStatus(401);
        assertThat(refresh(second)).as("the whole session is gone").hasStatus(401);
    }

    @Test
    void logoutEndsOnlyThisSession() {
        Cookie phone = cookie(login(PHONE)), laptop = cookie(login(PHONE));
        MvcTestResult out = mvc.post().uri("/api/v1/auth/logout").cookie(phone).exchange();
        assertThat(out).hasStatus(204);
        assertThat(out.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        assertThat(refresh(phone)).hasStatus(401);
        assertThat(refresh(laptop)).hasStatusOk();
    }

    @Test
    void refreshWithoutOrWithABrokenCookieIs401() {
        assertThat(mvc.post().uri("/api/v1/auth/refresh")).hasStatus(401);
        assertThat(refresh(new Cookie(AuthController.COOKIE, "nonsense"))).hasStatus(401);
    }

    private MvcTestResult login(String phone) {
        redis.delete("otp-delay:" + PHONE);
        post("otp", "{\"phone\": \"" + phone + "\"}");
        return verify(SENT.get(PHONE));
    }
    private MvcTestResult verify(String code) { return post("login", "{\"phone\": \"" + PHONE + "\", \"code\": \"" + code + "\"}"); }
    private MvcTestResult refresh(Cookie c) { return mvc.post().uri("/api/v1/auth/refresh").cookie(c).exchange(); }
    private MvcTestResult post(String path, String json) {
        return mvc.post().uri("/api/v1/auth/" + path).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }
    private static Cookie cookie(MvcTestResult r) { return r.getResponse().getCookie(AuthController.COOKIE); }
    private static String json(MvcTestResult r, String path) throws Exception { return JsonPath.read(r.getResponse().getContentAsString(), path); }
}
