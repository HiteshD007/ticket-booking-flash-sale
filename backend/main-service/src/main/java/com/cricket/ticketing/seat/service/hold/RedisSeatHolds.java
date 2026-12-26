package com.cricket.ticketing.seat.service.hold;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Live seat holds in Redis (D-006). The only class that knows the keys:
 *   hold:{matchId}:{seatIndex}  → bookingId, with a TTL (the hold itself)
 *   holds:{matchId}             → ZSET seatIndex → expiry ms (lists a match's live holds without a SCAN)
 *
 * The braces are part of the real key: a hash tag. Redis Cluster hashes only the text inside them, so all
 * of a match's keys land on one node, which a multi-key Lua script requires.
 */
@Component
public class RedisSeatHolds {

    private static final RedisScript<Long> HOLD = RedisScript.of(new ClassPathResource("redis/hold-seats.lua"), Long.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> RELEASE = RedisScript.of(new ClassPathResource("redis/release-seats.lua"), List.class);

    private final StringRedisTemplate redis;
    private final StringRedisTemplate withoutBreaker;
    private final Clock clock;

    public RedisSeatHolds(StringRedisTemplate redis, @Qualifier("redisWithoutBreaker") StringRedisTemplate withoutBreaker, Clock clock) {
        this.redis = redis;
        this.withoutBreaker = withoutBreaker;
        this.clock = clock;
    }

    /** All-or-nothing. False = at least one seat is held by someone, and nothing was written. */
    public boolean tryHold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId, Instant expiresAt) {
        Instant now = clock.instant();
        long ttlMs = Duration.between(now, expiresAt).toMillis();
        List<String> args = new ArrayList<>(List.of(bookingId.toString(), Long.toString(ttlMs),
                Long.toString(expiresAt.toEpochMilli()), Long.toString(now.toEpochMilli())));
        seatIndexes.forEach(i -> args.add(i.toString()));
        Long held = redis.execute(HOLD, keys(matchId, seatIndexes), args.toArray());
        return held != null && held == 1;
    }

    /** Drops this booking's holds and returns the seats that have no hold now. Safe to repeat. */
    public Set<Integer> release(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId) {
        return release(redis, matchId, seatIndexes, bookingId);
    }

    /**
     * Takes back a tryHold that was sent, whatever its answer. A hanging Redis runs every command it received once it
     * wakes up, including holds we gave up on. This release waits in line behind them, even if we time out again.
     */
    void undoHold(UUID matchId, Collection<Integer> seatIndexes, UUID bookingId) {
        release(withoutBreaker, matchId, seatIndexes, bookingId);
    }

    private static Set<Integer> release(StringRedisTemplate redis, UUID matchId, Collection<Integer> seatIndexes, UUID bookingId) {
        List<String> args = new ArrayList<>(List.of(bookingId.toString()));
        seatIndexes.forEach(i -> args.add(i.toString()));
        List<?> free = redis.execute(RELEASE, keys(matchId, seatIndexes), args.toArray());
        return free.stream().map(i -> Integer.valueOf(i.toString())).collect(Collectors.toSet());
    }

    /** Seats held right now. Filtered by score, so an expired hold is never returned even if its member is still there. */
    public Set<Integer> liveHolds(UUID matchId) {
        Set<String> members = redis.opsForZSet()
                .rangeByScore(zsetKey(matchId), clock.instant().toEpochMilli() + 1, Double.POSITIVE_INFINITY);
        return members == null ? Set.of() : members.stream().map(Integer::valueOf).collect(Collectors.toSet());
    }

    private static List<String> keys(UUID matchId, Collection<Integer> seatIndexes) {
        List<String> keys = new ArrayList<>(seatIndexes.size() + 1);
        keys.add(zsetKey(matchId));
        seatIndexes.forEach(i -> keys.add("hold:{" + matchId + "}:" + i));
        return keys;
    }

    private static String zsetKey(UUID matchId) { return "holds:{" + matchId + "}"; }
}
