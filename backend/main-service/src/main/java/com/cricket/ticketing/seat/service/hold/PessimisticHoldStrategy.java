package com.cricket.ticketing.seat.service.hold;

import com.cricket.ticketing.seat.entity.MatchSeatEntity;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.service.SeatsUnavailableException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * SELECT … FOR UPDATE, then check and write in Java. The row locks make other transactions WAIT
 * until we commit, so nobody can change the seats between our read and our write.
 * Rows are locked in id order, so two multi-seat checkouts always lock in the same order (no deadlock).
 * Cost: requests for the same seat queue up behind each other while holding DB connections.
 */
@Component
public class PessimisticHoldStrategy implements SeatHoldStrategy {

    private final MatchSeatRepository matchSeats;

    public PessimisticHoldStrategy(MatchSeatRepository matchSeats) {
        this.matchSeats = matchSeats;
    }

    @Override
    public String name() { return "pessimistic"; }

    @Override
    public void hold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        List<MatchSeatEntity> rows = matchSeats.lockForHold(matchId, seatIndexes);
        if (!rows.stream().allMatch(MatchSeatEntity::isAvailable)) {
            throw new SeatsUnavailableException();
        }
        rows.forEach(r -> r.hold(bookingId));   // dirty checking writes the UPDATEs at flush/commit
    }
}
