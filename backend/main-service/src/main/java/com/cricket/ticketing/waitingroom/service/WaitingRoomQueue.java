package com.cricket.ticketing.waitingroom.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The queue in Redis, and the only class that knows its keys. Rules and key layout: see the two Lua scripts. */
@Component
class WaitingRoomQueue {

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> PLACE = RedisScript.of(new ClassPathResource("redis/waiting-room.lua"), List.class);
    private static final RedisScript<Long> ADMIT = RedisScript.of(new ClassPathResource("redis/admit-waiting.lua"), Long.class);
    private static final Duration KEEP = Duration.ofDays(1);

    /** state as in the script: 0 not joined, 1 waiting (number = people ahead), 2 admitted (number = deadline in ms) */
    record Place(int state, long number, long waiting) { }

    private final StringRedisTemplate redis;
    private final WaitingRoomProperties props;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();   // not guessable, or the order could be gamed

    WaitingRoomQueue(StringRedisTemplate redis, WaitingRoomProperties props, Clock clock) {
        this.redis = redis;
        this.props = props;
        this.clock = clock;
    }

    /** Joining again keeps the first place, so refreshing or a second tab changes nothing. */
    Place place(UUID matchId, UUID userId, boolean join, Instant opensAt) {
        Instant now = clock.instant();
        boolean early = now.isBefore(opensAt);
        Duration ttl = (early ? Duration.between(now, opensAt) : Duration.ZERO).plus(KEEP);
        List<?> r = redis.execute(PLACE, List.of(key("queue", matchId), key("active", matchId), key("deadline", matchId), key("seq", matchId)),
                userId.toString(), millis(now), millis(props.grace()), join ? "1" : "0",
                early ? String.valueOf(random.nextDouble()) : "", millis(ttl));
        return new Place(number(r.get(0)).intValue(), number(r.get(1)), number(r.get(2)));
    }

    int admit(UUID matchId, int maxActive) {
        Long admitted = redis.execute(ADMIT, List.of(key("queue", matchId), key("active", matchId), key("deadline", matchId)),
                millis(clock.instant()), String.valueOf(maxActive), millis(props.grace()), millis(props.shoppingTime()));
        return admitted == null ? 0 : admitted.intValue();
    }

    boolean isAdmitted(UUID matchId, UUID userId) {
        Double until = redis.opsForZSet().score(key("active", matchId), userId.toString());
        return until != null && until > clock.instant().toEpochMilli();
    }

    void leave(UUID matchId, UUID userId) {
        redis.opsForZSet().remove(key("active", matchId), userId.toString());
    }

    void clear(UUID matchId) {
        redis.delete(List.of(key("queue", matchId), key("active", matchId), key("deadline", matchId), key("seq", matchId)));
    }

    private static String key(String name, UUID matchId) { return name + ":{" + matchId + "}"; }   // hash tag: see RedisSeatHolds
    private static String millis(Instant t) { return Long.toString(t.toEpochMilli()); }
    private static String millis(Duration d) { return Long.toString(d.toMillis()); }
    private static Long number(Object o) { return Long.valueOf(o.toString()); }
}
