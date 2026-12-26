package com.cricket.ticketing.booking.controller;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SalesStatsTest extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    void countsOnlyConfirmedSeatsAtThePricePaid() {
        seat(0, booking("CONFIRMED"), 1500, "BOOKED");
        seat(1, booking("CONFIRMED"), 1200, "BOOKED");      // bought in a sale
        UUID expired = booking("EXPIRED");
        seat(1, expired, 1500, null);                       // someone else held seat 1 before
        seat(2, booking("PENDING_PAYMENT"), 1500, null);    // still in checkout

        assertThat(stats(SEED_MATCH, TestTokens.admin())).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.seats", v -> v.assertThat().isEqualTo(1920))
                .hasPathSatisfying("$.sold", v -> v.assertThat().isEqualTo(2))
                .hasPathSatisfying("$.revenue", v -> v.assertThat().isEqualTo(2700.0))
                .hasPathSatisfying("$.blocks.length()", v -> v.assertThat().isEqualTo(12));   // unsold blocks too
    }

    @Test
    void unknownMatchIs404() {
        assertThat(stats(UUID.randomUUID().toString(), TestTokens.admin())).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void onlyForAdmins() {
        assertThat(stats(SEED_MATCH, TestTokens.user(UUID.randomUUID()))).hasStatus(HttpStatus.FORBIDDEN);
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult stats(String match, String token) {
        return mvc.get().uri("/api/v1/admin/matches/{id}/stats", match).header("Authorization", token).exchange();
    }

    private UUID booking(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO bookings (id, user_id, match_id, status, expires_at, total_amount, idempotency_key, request_hash)
                VALUES (?, gen_random_uuid(), ?::uuid, ?, now() + interval '10 min', 0, 'k', 'h')""", id, SEED_MATCH, status);
        return id;
    }

    /** matchSeatStatus null = the seat itself isn't touched. */
    private void seat(int index, UUID booking, int price, String matchSeatStatus) {
        UUID seat = jdbc.queryForObject("SELECT ms.id FROM match_seats ms JOIN seats s ON s.id = ms.seat_id WHERE ms.match_id = ?::uuid AND s.seat_index = ?",
                UUID.class, SEED_MATCH, index);
        jdbc.update("INSERT INTO booking_seats (booking_id, match_seat_id, price) VALUES (?, ?, ?)", booking, seat, price);
        if (matchSeatStatus != null) jdbc.update("UPDATE match_seats SET status = ?, booking_id = ? WHERE id = ?", matchSeatStatus, booking, seat);
    }
}
