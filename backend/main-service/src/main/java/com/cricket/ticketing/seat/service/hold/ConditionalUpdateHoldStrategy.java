package com.cricket.ticketing.seat.service.hold;

import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.service.SeatsUnavailableException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * The Phase 3 default (D-019). One UPDATE … WHERE status = 'AVAILABLE': the check and the write are the same
 * statement, so there's no gap for another request to slip into. Fewer rows updated than requested
 * → someone else won at least one seat → throw, and the transaction rollback undoes the rest.
 */
@Component
public class ConditionalUpdateHoldStrategy implements SeatHoldStrategy {

    private final MatchSeatRepository matchSeats;

    public ConditionalUpdateHoldStrategy(MatchSeatRepository matchSeats) {
        this.matchSeats = matchSeats;
    }

    @Override
    public String name() { return "conditional"; }

    @Override
    public void hold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        int updated = matchSeats.holdIfAvailable(matchId, seatIndexes, bookingId);
        if (updated != seatIndexes.size()) {
            throw new SeatsUnavailableException();
        }
    }
}
