package com.cricket.ticketing.seat.service.hold;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * One way to hold seats for a booking until expiresAt, all-or-nothing (D-019).
 * Postgres strategies ignore expiresAt: their hold expires with the booking row (D-018).
 * Must run inside the caller's transaction; throws SeatsUnavailableException if any seat is taken,
 * and the caller's rollback undoes any partial change.
 * Seat indexes are already validated (they exist for the match).
 *
 * Strategy pattern: same contract, swappable implementations (booking.lock-strategy), so the
 * comparison test can run each one against the same workload.
 */
public interface SeatHoldStrategy {

    String name();

    void hold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt);
}
