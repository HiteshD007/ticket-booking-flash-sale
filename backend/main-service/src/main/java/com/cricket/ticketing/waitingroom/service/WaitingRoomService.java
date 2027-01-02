package com.cricket.ticketing.waitingroom.service;

import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.ServiceUnavailableException;
import com.cricket.ticketing.match.service.MatchService;
import com.cricket.ticketing.waitingroom.dto.AdminWaitingRoomResponse;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomInfo;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomPlace;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomPlace.State;
import com.cricket.ticketing.waitingroom.dto.WaitingRoomRequest;
import com.cricket.ticketing.waitingroom.entity.WaitingRoomEntity;
import com.cricket.ticketing.waitingroom.repository.WaitingRoomRepository;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Lets a limited number of people shop at once (D-045 to D-047). A match without a room isn't affected at all. */
@Service
public class WaitingRoomService {

    private static final Logger log = LoggerFactory.getLogger(WaitingRoomService.class);

    private final WaitingRoomRepository rooms;
    private final WaitingRoomQueue queue;
    private final MatchService matches;
    private final Clock clock;
    // Asked on every poll and every checkout, and it almost never changes. An admin's change shows after 2 s at most.
    private final Cache<UUID, Optional<WaitingRoomEntity>> cache =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(2)).maximumSize(500).build();

    WaitingRoomService(WaitingRoomRepository rooms, WaitingRoomQueue queue, MatchService matches, Clock clock) {
        this.rooms = rooms;
        this.queue = queue;
        this.matches = matches;
        this.clock = clock;
    }

    public WaitingRoomInfo info(UUID matchId) {
        return room(matchId).map(r -> new WaitingRoomInfo(true, r.getOpensAt())).orElse(new WaitingRoomInfo(false, null));
    }

    /** Also counts as a sign of life: an admitted user who stops asking loses the place. */
    public WaitingRoomPlace place(UUID matchId, UUID userId, boolean join) {
        Optional<WaitingRoomEntity> found = room(matchId);
        if (found.isEmpty()) return new WaitingRoomPlace(State.NO_ROOM, null, 0, null, null, 10_000);
        Instant opensAt = found.get().getOpensAt();
        WaitingRoomQueue.Place p = redis(() -> queue.place(matchId, userId, join, opensAt));
        return switch (p.state()) {
            case 2 -> new WaitingRoomPlace(State.ADMITTED, 0L, p.waiting(), opensAt, Instant.ofEpochMilli(p.number()), 15_000);
            case 1 -> {
                long untilOpen = Duration.between(clock.instant(), opensAt).toMillis();
                boolean open = untilOpen <= 0;
                yield new WaitingRoomPlace(State.WAITING, open ? p.number() : null, p.waiting(), opensAt, null,
                        open ? pollAfter(p.number(), found.get().getMaxActive()) : Math.clamp(untilOpen, 1_000, 10_000));
            }
            default -> new WaitingRoomPlace(State.NOT_JOINED, null, p.waiting(), opensAt, null, 10_000);
        };
    }

    /** Those next in line ask often; the back of a long queue doesn't need to. */
    private static long pollAfter(long ahead, int maxActive) {
        if (ahead < maxActive) return 2_000;
        return ahead < 10L * maxActive ? 5_000 : 10_000;
    }

    /** True if this user may check out now. */
    public boolean mayShop(UUID matchId, UUID userId) {
        return room(matchId).isEmpty() || redis(() -> queue.isAdmitted(matchId, userId));
    }

    public ConflictException notAdmitted() {
        return new ConflictException("NOT_ADMITTED", "It isn't your turn, or your time ran out. Join the waiting room to get a place.");
    }

    /** They have their seats, so the next person can come in. If this fails, the place frees itself after a while. */
    public void finishedShopping(UUID matchId, UUID userId) {
        if (room(matchId).isEmpty()) return;
        try {
            queue.leave(matchId, userId);
        } catch (DataAccessException e) {
            log.warn("Couldn't free a waiting room place: {}", e.toString());
        }
    }

    public AdminWaitingRoomResponse settings(UUID matchId) {
        return rooms.findById(matchId).map(r -> new AdminWaitingRoomResponse(true, r.getOpensAt(), r.getMaxActive()))
                .orElse(new AdminWaitingRoomResponse(false, null, null));
    }

    /** Changing opensAt or maxActive keeps the queue. */
    public WaitingRoomInfo open(UUID matchId, WaitingRoomRequest req) {
        matches.requireBookable(matchId);   // 404 / 409
        rooms.save(new WaitingRoomEntity(matchId, req.opensAt(), req.maxActive()));
        cache.invalidate(matchId);
        return new WaitingRoomInfo(true, req.opensAt());
    }

    public void remove(UUID matchId) {
        rooms.deleteById(matchId);
        cache.invalidate(matchId);
        redis(() -> { queue.clear(matchId); return null; });
    }

    /** Called every second by every instance; the script makes that safe. */
    void admitAll() {
        for (WaitingRoomEntity r : rooms.findByOpensAtLessThanEqual(clock.instant())) {
            int admitted = queue.admit(r.getMatchId(), r.getMaxActive());
            if (admitted > 0) log.info("Waiting room of match {}: {} let in", r.getMatchId(), admitted);
        }
    }

    public void clearCache() { cache.invalidateAll(); }

    private Optional<WaitingRoomEntity> room(UUID matchId) { return cache.get(matchId, rooms::findById); }

    /** Redis down: no queue, no holds either, so checkout is closed anyway (D-022). */
    private static <T> T redis(Supplier<T> call) {
        try {
            return call.get();
        } catch (DataAccessException e) {
            log.warn("Waiting room: Redis failed: {}", e.toString());
            throw new ServiceUnavailableException("WAITING_ROOM_UNAVAILABLE", "The waiting room is briefly unavailable. Try again in a moment.");
        }
    }
}
