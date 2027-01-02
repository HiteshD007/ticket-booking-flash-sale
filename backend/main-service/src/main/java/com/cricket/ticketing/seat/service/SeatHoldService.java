package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.common.tx.TxCallbacks;
import com.cricket.ticketing.seat.dto.HeldSeat;
import com.cricket.ticketing.seat.dto.SeatInfo;
import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.repository.SeatStateRow;
import com.cricket.ticketing.seat.service.hold.RedisSeatHolds;
import com.cricket.ticketing.seat.service.hold.SeatHoldStrategy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Public API of the seat module for bookings: hold, release, confirm, describe.
 *
 * Propagation.MANDATORY on writes: they must run inside the booking module's transaction (the booking
 * row and its seat holds commit or roll back together). Calling them without one is a bug, and Spring
 * throws immediately instead of silently opening a separate transaction.
 *
 * release and confirm handle both kinds of hold (Postgres HELD rows and Redis keys), so bookings made
 * before a booking.lock-strategy change still finish correctly after it.
 */
@Service
public class SeatHoldService {

    private final MatchSeatRepository matchSeats;
    private final RedisSeatHolds redisHolds;
    private final SeatChangePublisher changes;
    private final Map<String, SeatHoldStrategy> strategies;
    private final String defaultStrategy;

    /** Spring injects every SeatHoldStrategy bean into the List (incl. the test-only naive one in tests). */
    public SeatHoldService(MatchSeatRepository matchSeats, RedisSeatHolds redisHolds, SeatChangePublisher changes,
                           List<SeatHoldStrategy> strategies,
                           @Value("${booking.lock-strategy:redis}") String defaultStrategy) {
        this.matchSeats = matchSeats;
        this.redisHolds = redisHolds;
        this.changes = changes;
        this.strategies = strategies.stream().collect(Collectors.toMap(SeatHoldStrategy::name, Function.identity()));
        if (!this.strategies.containsKey(defaultStrategy)) {
            // Fail at startup, not on the first checkout.
            throw new IllegalStateException("Unknown booking.lock-strategy '" + defaultStrategy + "'; have " + this.strategies.keySet());
        }
        this.defaultStrategy = defaultStrategy;
    }

    public String defaultStrategy() { return defaultStrategy; }

    /** All-or-nothing: 422 if a seat index doesn't exist for this match, 409 if any seat is taken, 503 if holds can't be taken. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<HeldSeat> hold(String strategyName, UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        SeatHoldStrategy strategy = Optional.ofNullable(strategies.get(strategyName))
                .orElseThrow(() -> new IllegalArgumentException("Unknown strategy " + strategyName));
        List<HeldSeat> found = matchSeats.findByIndexes(matchId, seatIndexes);
        if (found.size() != seatIndexes.size()) {
            throw new BusinessRuleException("UNKNOWN_SEAT", "Some seat indexes don't exist for this match");
        }
        strategy.hold(matchId, seatIndexes, bookingId, expiresAt);
        changes.publishAfterCommit(matchId, Status.HELD, seatIndexes);
        return found;
    }

    /** Ends these bookings' holds (user release, expiry, failed payment). BOOKED seats are never touched. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Map<UUID, List<UUID>> matchSeatIdsByBooking) {
        if (matchSeatIdsByBooking.isEmpty()) return;
        matchSeats.releaseByBookings(matchSeatIdsByBooking.keySet());
        endHolds(matchSeatIdsByBooking);
    }

    /** Like release, but BOOKED seats become free too. Only for bookings that are being cancelled. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancel(Map<UUID, List<UUID>> matchSeatIdsByBooking) {
        if (matchSeatIdsByBooking.isEmpty()) return;
        matchSeats.freeByBookings(matchSeatIdsByBooking.keySet());
        endHolds(matchSeatIdsByBooking);
    }

    private void endHolds(Map<UUID, List<UUID>> matchSeatIdsByBooking) {
        List<UUID> allIds = matchSeatIdsByBooking.values().stream().flatMap(List::stream).distinct().toList();
        if (allIds.isEmpty()) return;
        Map<UUID, SeatStateRow> states = matchSeats.findStates(allIds).stream()   // status as of after the release above
                .collect(Collectors.toMap(SeatStateRow::matchSeatId, Function.identity()));

        // After the commit: until then the booking is still live, so its seats must stay held.
        // One callback for the whole batch: if Redis is down, it fails once instead of once per booking.
        TxCallbacks.afterCommit("Releasing seat holds", () -> matchSeatIdsByBooking.forEach((bookingId, seatIds) -> {
            List<SeatStateRow> rows = seatIds.stream().map(states::get).toList();
            if (rows.isEmpty()) return;
            UUID matchId = rows.getFirst().matchId();   // a booking is for one match
            Set<Integer> unheld = redisHolds.release(matchId, rows.stream().map(SeatStateRow::seatIndex).toList(), bookingId);
            // Announce only seats that are really free: after an expiry, someone else may already have one.
            changes.publish(matchId, Status.AVAILABLE, rows.stream()
                    .filter(r -> r.status() == Status.AVAILABLE && unheld.contains(r.seatIndex()))
                    .map(SeatStateRow::seatIndex).toList());
        }));
    }

    /**
     * Seats → BOOKED (D-006): Postgres has the final say, whatever Redis thinks. True = every seat is now
     * booked. False = at least one belongs to someone else (e.g. Redis lost our hold), and none are booked.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean confirm(UUID bookingId, Collection<UUID> matchSeatIds) {
        int booked = matchSeats.confirmForBooking(bookingId, matchSeatIds);
        if (booked != matchSeatIds.size()) {
            // The caller commits the booking as FAILED, so there's no rollback to undo a partial confirm.
            matchSeats.undoPartialConfirm(bookingId);
            return false;
        }
        List<SeatStateRow> rows = matchSeats.findStates(matchSeatIds);
        UUID matchId = rows.getFirst().matchId();
        List<Integer> indexes = rows.stream().map(SeatStateRow::seatIndex).toList();
        // Commit BOOKED first, drop the hold second: the seat never looks free in between (see RedisHoldStrategy).
        TxCallbacks.afterCommit("Finishing seat confirmation", () -> {
            redisHolds.release(matchId, indexes, bookingId);
            changes.publish(matchId, Status.BOOKED, indexes);
        });
        return true;
    }

    @Transactional(readOnly = true)
    public Map<UUID, SeatInfo> describe(Collection<UUID> matchSeatIds) {
        if (matchSeatIds.isEmpty()) return Map.of();
        return matchSeats.describe(matchSeatIds).stream()
                .collect(Collectors.toMap(SeatInfo::matchSeatId, Function.identity()));
    }
}
