package com.cricket.ticketing.seat.service.hold;

import com.cricket.ticketing.common.exception.ServiceUnavailableException;
import com.cricket.ticketing.common.resilience.RedisCircuitOpenException;
import com.cricket.ticketing.common.tx.TxCallbacks;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.service.SeatsUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Default since Phase 4 (D-006). The hold is a Redis key with a TTL; match_seats isn't touched until the
 * booking is confirmed. Buyers racing for a seat are decided inside one Lua script, so none of them waits
 * on a Postgres row lock.
 *
 * Order matters: Redis first, THEN check Postgres. confirm() commits BOOKED before it drops the Redis hold,
 * so if our hold succeeded because theirs is gone, this check already sees BOOKED.
 */
@Component
public class RedisHoldStrategy implements SeatHoldStrategy {

    private static final Logger log = LoggerFactory.getLogger(RedisHoldStrategy.class);

    private final RedisSeatHolds holds;
    private final MatchSeatRepository matchSeats;

    public RedisHoldStrategy(RedisSeatHolds holds, MatchSeatRepository matchSeats) {
        this.holds = holds;
        this.matchSeats = matchSeats;
    }

    @Override
    public String name() { return "redis"; }

    @Override
    public void hold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        // Compensating action: a DB rollback can't undo Redis, so we do. Registered BEFORE the call, because
        // a timed-out call may still have run on the server. If this fails too, the TTL frees the seats.
        var sent = new AtomicBoolean(true);
        TxCallbacks.afterRollback("Releasing Redis holds of a rolled-back booking", () -> {
            if (sent.get()) holds.undoHold(matchId, seatIndexes, bookingId);
        });

        boolean held;
        try {
            held = holds.tryHold(matchId, seatIndexes, bookingId, expiresAt);
        } catch (DataAccessException e) {
            sent.set(!(e instanceof RedisCircuitOpenException));   // refused by the breaker: nothing to undo
            // Unreachable, timed out, circuit breaker open, or out of memory (noeviction)
            log.error("Can't take seat holds: {}", e.toString());   // no stack trace: an outage means one line per checkout
            throw new ServiceUnavailableException("HOLDS_UNAVAILABLE", "Checkout is briefly unavailable. Try again in a moment.");   // D-022
        }
        if (!held || matchSeats.countAvailable(matchId, seatIndexes) != seatIndexes.size()) {
            throw new SeatsUnavailableException();
        }
    }
}
