package com.cricket.ticketing.seat.service.hold;

import com.cricket.ticketing.seat.entity.MatchSeatEntity;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.service.SeatsUnavailableException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Read WITHOUT locks, check in Java, write with @Version: Hibernate's UPDATE has "AND version = ?".
 * If another transaction changed the row since our read, 0 rows match → OptimisticLockException → 409.
 * No waiting while reading; conflicts are detected at write time instead. Best when conflicts are rare,
 * which a flash sale is not (many users, few hot seats).
 */
@Component
public class OptimisticHoldStrategy implements SeatHoldStrategy {

    private final MatchSeatRepository matchSeats;

    public OptimisticHoldStrategy(MatchSeatRepository matchSeats) {
        this.matchSeats = matchSeats;
    }

    @Override
    public String name() { return "optimistic"; }

    @Override
    public void hold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        List<MatchSeatEntity> rows = matchSeats.findForHold(matchId, seatIndexes);
        if (!rows.stream().allMatch(MatchSeatEntity::isAvailable)) {
            throw new SeatsUnavailableException();
        }
        rows.forEach(r -> r.hold(bookingId));
        try {
            // Flush now (not at commit) so a version conflict surfaces here, as a 409,
            // instead of as a generic error when the transaction commits.
            matchSeats.flush();
        } catch (OptimisticLockingFailureException e) {
            throw new SeatsUnavailableException();
        }
    }
}
