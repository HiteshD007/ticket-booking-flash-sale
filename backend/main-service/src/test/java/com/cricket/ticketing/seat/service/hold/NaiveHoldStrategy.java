package com.cricket.ticketing.seat.service.hold;

import com.cricket.ticketing.seat.service.SeatsUnavailableException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * TEST ONLY: the broken "check-then-act" version, to reproduce the double-booking race.
 *   1. SELECT: are the seats AVAILABLE?   2. (gap)   3. UPDATE them, with no status condition.
 * Between 1 and 3 another request can read the same AVAILABLE seats; both then "win".
 * The sleep widens the gap (like a slow network or GC pause) so the race shows up reliably in a test.
 * Lives in src/test, picked up by component scanning only in tests: it can never ship.
 */
@Component
public class NaiveHoldStrategy implements SeatHoldStrategy {

    private final JdbcTemplate jdbc;

    public NaiveHoldStrategy(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() { return "naive"; }

    @Override
    public void hold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        String in = seatIndexes.stream().map(String::valueOf).collect(Collectors.joining(","));
        Integer available = jdbc.queryForObject(
                "SELECT count(*) FROM match_seats ms JOIN seats s ON s.id = ms.seat_id "
                        + "WHERE ms.match_id = ? AND s.seat_index IN (" + in + ") AND ms.status = 'AVAILABLE'",
                Integer.class, matchId);
        if (available == null || available != seatIndexes.size()) {
            throw new SeatsUnavailableException();
        }
        try {
            Thread.sleep(50);   // the race window
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        jdbc.update("UPDATE match_seats ms SET status = 'HELD', booking_id = ? FROM seats s "
                + "WHERE s.id = ms.seat_id AND ms.match_id = ? AND s.seat_index IN (" + in + ")", bookingId, matchId);
    }
}
