package com.cricket.ticketing;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Checks the V1 schema's guards and the dev seed. */
class SchemaAndSeedTests extends IntegrationTest {

    static final String STADIUM = SEED_STADIUM;
    static final String MATCH = SEED_MATCH;

    @Autowired JdbcTemplate jdbc;

    @Test
    void seedHasFullStadiumAndMatch() {
        assertThat(count("SELECT count(*) FROM seats WHERE stadium_id = '" + STADIUM + "'")).isEqualTo(1920);
        assertThat(count("SELECT total_capacity FROM stadiums WHERE id = '" + STADIUM + "'")).isEqualTo(1920);
        assertThat(count("SELECT count(*) FROM match_seats WHERE match_id = '" + MATCH + "'")).isEqualTo(1920);
        assertThat(count("SELECT count(*) FROM match_block_prices WHERE match_id = '" + MATCH + "'")).isEqualTo(12);
    }

    /** D-008: bit N of the status payload = seat_index N, so indexes must be exactly 0..capacity-1. */
    @Test
    void seatIndexIsContiguousFromZero() {
        var r = jdbc.queryForMap("SELECT min(seat_index) AS lo, max(seat_index) AS hi, count(DISTINCT seat_index) AS n "
                + "FROM seats WHERE stadium_id = '" + STADIUM + "'");
        assertThat(((Number) r.get("lo")).intValue()).isZero();
        assertThat(((Number) r.get("hi")).intValue()).isEqualTo(1919);
        assertThat(((Number) r.get("n")).intValue()).isEqualTo(1920);
    }

    @Test
    void heldSeatWithoutBookingIsRejected() {
        assertThatThrownBy(() -> jdbc.update("UPDATE match_seats SET status = 'HELD' "
                + "WHERE id = (SELECT id FROM match_seats LIMIT 1)"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void bookedSeatWithoutBookingIsRejected() {
        assertThatThrownBy(() -> jdbc.update("UPDATE match_seats SET status = 'BOOKED' "
                + "WHERE id = (SELECT id FROM match_seats LIMIT 1)"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }
}
