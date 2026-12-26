package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.seat.dto.SeatBlockRequest;
import com.cricket.ticketing.seat.dto.SeatBlockResponse;
import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.repository.SeatRepository;
import com.cricket.ticketing.seat.repository.SeatStatusRow;
import com.cricket.ticketing.seat.service.hold.RedisSeatHolds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Per-match seat inventory (match_seats): creation, status snapshot, admin blocking. */
@Service
public class SeatInventoryService {

    private static final Logger log = LoggerFactory.getLogger(SeatInventoryService.class);

    private final MatchSeatRepository matchSeats;
    private final SeatRepository seats;
    private final RedisSeatHolds redisHolds;
    private final SeatChangePublisher changes;

    public SeatInventoryService(MatchSeatRepository matchSeats, SeatRepository seats,
                                RedisSeatHolds redisHolds, SeatChangePublisher changes) {
        this.matchSeats = matchSeats;
        this.seats = seats;
        this.redisHolds = redisHolds;
        this.changes = changes;
    }

    /**
     * Public: called by the match module when a match is created. Joins the caller's transaction
     * (default propagation REQUIRED), so the match and its inventory commit or roll back together.
     */
    @Transactional
    public int createForMatch(UUID matchId, UUID stadiumId) {
        return matchSeats.createForMatch(matchId, stadiumId);
    }

    /**
     * Binary snapshot, 2 bits per seat (SeatStatusCodec): Postgres status, with live Redis holds shown as HELD.
     * Reads every seat of the match, so public traffic goes through SeatStatusCache.
     *
     * Redis is read BEFORE Postgres: a confirm commits BOOKED and then drops the hold, so this order sees at
     * least one of the two. The other way round could miss both and show a sold seat as free.
     */
    @Transactional(readOnly = true)
    public byte[] seatStatus(UUID matchId) {
        UUID stadiumId = stadiumOf(matchId);
        int seatCount = Math.toIntExact(seats.countByStadiumId(stadiumId));
        Set<Integer> held = liveHoldsOrNone(matchId);
        List<SeatStatusRow> rows = matchSeats.findStatusRows(matchId).stream()
                .map(r -> r.status() == Status.AVAILABLE && held.contains(r.seatIndex())
                        ? new SeatStatusRow(r.seatIndex(), Status.HELD) : r)
                .toList();
        return SeatStatusCodec.encode(seatCount, rows);
    }

    /**
     * AVAILABLE ↔ BLOCKED only. Seats in any other state (BOOKED, or in someone's checkout) are skipped, and
     * `updated` shows it. A checkout that starts at this very moment can slip past the hold check; it then
     * fails at confirm and is refunded.
     */
    @Transactional
    public SeatBlockResponse changeBlocked(UUID matchId, SeatBlockRequest req) {
        stadiumOf(matchId);   // 404 for an unknown match
        List<Integer> requested = req.seatIndexes().stream().distinct().toList();
        boolean block = req.action() == SeatBlockRequest.Action.BLOCK;
        Status from = block ? Status.AVAILABLE : Status.BLOCKED;
        Status to = block ? Status.BLOCKED : Status.AVAILABLE;

        Set<Integer> held = block ? liveHoldsOrNone(matchId) : Set.of();
        List<Integer> candidates = matchSeats.findIndexesInStatus(matchId, requested, from).stream()
                .filter(i -> !held.contains(i)).toList();
        if (candidates.isEmpty()) return new SeatBlockResponse(requested.size(), 0);

        int updated = matchSeats.changeStatus(matchId, candidates, from.name(), to.name());
        if (updated == candidates.size()) {   // otherwise some changed under us: let the next 1 s reload show it
            changes.publishAfterCommit(matchId, to, candidates);
        }
        return new SeatBlockResponse(requested.size(), updated);
    }

    /** Display data stays up when Redis is down (D-014): held seats then look free, and checkout answers 503. */
    private Set<Integer> liveHoldsOrNone(UUID matchId) {
        try {
            return redisHolds.liveHolds(matchId);
        } catch (DataAccessException e) {
            log.warn("Can't read seat holds, ignoring them: {}", e.toString());
            return Set.of();
        }
    }

    private UUID stadiumOf(UUID matchId) {
        // The seat module never calls the match module (dependencies go match → seat only).
        // A match with no inventory rows is "not found" from here.
        return matchSeats.findStadiumIdByMatchId(matchId)
                .orElseThrow(() -> NotFoundException.of("Match", matchId));
    }
}
