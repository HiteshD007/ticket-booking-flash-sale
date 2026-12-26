package com.cricket.ticketing;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What users see while Redis is unusable: checkout is closed, browsing isn't. */
class RedisBreakerTest extends IntegrationTest {

    static final String MATCH = "/api/v1/matches/" + SEED_MATCH;

    @Autowired CircuitBreaker breaker;

    @BeforeEach
    @AfterEach
    void close() { breaker.reset(); }

    @Test
    void failingCommandsOpenIt() {
        redis.opsForValue().set("text", "x");
        breaker.reset();   // forget the successful call
        for (int i = 0; i < 5; i++) assertThatThrownBy(() -> redis.opsForZSet().add("text", "a", 1)).isInstanceOf(RedisSystemException.class);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> redis.opsForValue().get("text")).isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void browsingWorksAndCheckoutIs503() {
        breaker.transitionToOpenState();
        for (String path : new String[]{"/api/v1/matches", "/api/v1/matches/top", MATCH, MATCH + "/prices", MATCH + "/seat-status", MATCH + "/waiting-room"}) {
            assertThat(mvc.get().uri(path)).as(path).hasStatusOk();
        }
        assertThat(mvc.post().uri("/api/v1/bookings").header("Authorization", TestTokens.user(UUID.fromString("00000000-0000-0000-0000-00000000c002")))
                .header("Idempotency-Key", "breaker").contentType(MediaType.APPLICATION_JSON)
                .content("{\"matchId\":\"" + SEED_MATCH + "\",\"seatIndexes\":[300]}"))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyJson().extractingPath("$.code").isEqualTo("HOLDS_UNAVAILABLE");
        assertThat(mvc.get().uri("/actuator/health")).hasStatusOk();
    }

    @Test
    void theCacheIsGuardedToo() {
        mvc.get().uri(MATCH + "/prices").exchange();
        assertThat(redis.hasKey("match-prices::" + SEED_MATCH)).isTrue();
        long refused = breaker.getMetrics().getNumberOfNotPermittedCalls();
        breaker.transitionToOpenState();
        mvc.get().uri(MATCH + "/prices").exchange();
        assertThat(breaker.getMetrics().getNumberOfNotPermittedCalls()).isGreaterThan(refused);
    }
}
