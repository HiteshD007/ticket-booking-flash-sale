package com.cricket.ticketing.booking.controller;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestTokens;
import com.cricket.ticketing.TestData;
import org.junit.jupiter.api.AfterEach;
import com.cricket.ticketing.seat.service.SeatStatusCodec;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checkout over HTTP against the seed match (prices: LOWER 1500, UPPER 800; no sale open now).
 * NOT run inside a test transaction: a failed checkout must really roll back (all-or-nothing), which
 * can't be observed if everything shares one outer transaction. Cleanup is explicit instead.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BookingFlowTest extends IntegrationTest {

    static final String USER = "00000000-0000-0000-0000-00000000c002";
    static final String OTHER = "00000000-0000-0000-0000-00000000c003";

    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        TestData.resetBookings(jdbc, redis);
    }

    @Test
    void checkoutHoldsSeatsAndSnapshotsPrices() throws Exception {
        MvcTestResult r = book(USER, "key-1", "[0, 1]");
        assertThat(r).hasStatus(HttpStatus.CREATED).headers().hasValue("Idempotent-Replayed", "false");
        assertThat(r).bodyJson()
                .hasPathSatisfying("$.status", v -> v.assertThat().isEqualTo("PENDING_PAYMENT"))
                .hasPathSatisfying("$.totalAmount", v -> v.assertThat().isEqualTo(3000.0))   // 2 × LOWER 1500
                .hasPathSatisfying("$.seats[0].rowLabel", v -> v.assertThat().isEqualTo("A"))
                .hasPathSatisfying("$.payBy", v -> v.assertThat().isNotNull())
                .hasPathSatisfying("$.expiresAt", v -> v.assertThat().isNotNull());

        byte[] status = mvc.get().uri("/api/v1/matches/{id}/seat-status", SEED_MATCH).exchange().getResponse().getContentAsByteArray();
        assertThat(SeatStatusCodec.get(status, 0)).isEqualTo(SeatStatusCodec.HELD);
        assertThat(SeatStatusCodec.get(status, 2)).isEqualTo(SeatStatusCodec.AVAILABLE);
    }

    @Test
    void sameKeyReplaysSameBooking() throws Exception {
        String first = id(book(USER, "key-2", "[5]"));
        MvcTestResult again = book(USER, "key-2", "[5]");
        assertThat(again).hasStatusOk().headers().hasValue("Idempotent-Replayed", "true");
        assertThat(id(again)).isEqualTo(first);
    }

    @Test
    void sameKeyDifferentSeatsIs422() {
        book(USER, "key-3", "[6]");
        assertThat(book(USER, "key-3", "[7]"))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson().extractingPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void seatAlreadyHeldIs409AndNothingIsHeld() throws Exception {
        book(USER, "k", "[10]");
        assertThat(book(OTHER, "k", "[11, 10]"))   // same key, different user: no clash (keys are per user)
                .hasStatus(HttpStatus.CONFLICT)
                .bodyJson().extractingPath("$.code").isEqualTo("SEATS_UNAVAILABLE");
        // All-or-nothing: seat 11 must NOT be left held by the failed checkout.
        byte[] status = mvc.get().uri("/api/v1/matches/{id}/seat-status", SEED_MATCH).exchange().getResponse().getContentAsByteArray();
        assertThat(SeatStatusCodec.get(status, 11)).isEqualTo(SeatStatusCodec.AVAILABLE);
    }

    @Test
    void moreThanSixSeatsIs422() {
        assertThat(book(USER, "k7", "[20, 21, 22, 23, 24, 25, 26]"))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson().extractingPath("$.code").isEqualTo("SEAT_LIMIT");
    }

    @Test
    void sixSeatsPerUserPerMatchAcrossBookings() {
        assertThat(book(USER, "a", "[30, 31, 32, 33]")).hasStatus(HttpStatus.CREATED);
        assertThat(book(USER, "b", "[34, 35, 36]"))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .bodyJson().extractingPath("$.code").isEqualTo("USER_SEAT_LIMIT");
    }

    @Test
    void releaseFreesSeatsAndIsIdempotent() throws Exception {
        String bookingId = id(book(USER, "rel", "[40]"));
        assertThat(mvc.post().uri("/api/v1/bookings/{id}/release", bookingId).header("Authorization", TestTokens.user(USER))).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(mvc.post().uri("/api/v1/bookings/{id}/release", bookingId).header("Authorization", TestTokens.user(USER))).hasStatus(HttpStatus.NO_CONTENT);

        assertThat(mvc.get().uri("/api/v1/bookings/{id}", bookingId).header("Authorization", TestTokens.user(USER)))
                .bodyJson().extractingPath("$.status").isEqualTo("EXPIRED");
        byte[] status = mvc.get().uri("/api/v1/matches/{id}/seat-status", SEED_MATCH).exchange().getResponse().getContentAsByteArray();
        assertThat(SeatStatusCodec.get(status, 40)).isEqualTo(SeatStatusCodec.AVAILABLE);
    }

    @Test
    void someoneElsesBookingIs404() throws Exception {
        String bookingId = id(book(USER, "mine", "[50]"));
        assertThat(mvc.get().uri("/api/v1/bookings/{id}", bookingId).header("Authorization", TestTokens.user(OTHER))).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void historyNewestFirst() {
        book(USER, "h1", "[60]");
        book(USER, "h2", "[61]");
        assertThat(mvc.get().uri("/api/v1/me/bookings").header("Authorization", TestTokens.user(USER)))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$.totalElements", v -> v.assertThat().isEqualTo(2))
                .hasPathSatisfying("$.items[0].seats[0].seatIndex", v -> v.assertThat().isEqualTo(61));
    }

    @Test
    void missingIdempotencyKeyIs400() {
        assertThat(mvc.post().uri("/api/v1/bookings").header("Authorization", TestTokens.user(USER))
                .contentType(MediaType.APPLICATION_JSON).content("{\"matchId\": \"" + SEED_MATCH + "\", \"seatIndexes\": [70]}"))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    private MvcTestResult book(String userId, String key, String seats) {
        return mvc.post().uri("/api/v1/bookings")
                .header("Authorization", TestTokens.user(userId))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"matchId\": \"" + SEED_MATCH + "\", \"seatIndexes\": " + seats + "}")
                .exchange();
    }

    private static String id(MvcTestResult r) throws Exception {
        return JsonPath.read(r.getResponse().getContentAsString(), "$.id");
    }
}
