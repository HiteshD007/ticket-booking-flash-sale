package com.cricket.ticketing.common.lock;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Distributed lock: SET key token NX PX ttl. For efficiency only ("don't do the same work twice"):
 * the TTL can run out while the holder is still working, and then two holders overlap. Anything that
 * must be correct needs a guard in the DB as well (row locks, conditional updates, fencing tokens).
 * Hand-written rather than Redisson to keep the mechanism visible; Redisson adds auto-renewal.
 */
@Component
public class RedisLock {

    // Compare-and-delete: only the owner's token may unlock. A plain DEL after our TTL ran out would
    // delete the next holder's lock. Lua makes the GET and the DEL one atomic step.
    private static final RedisScript<Long> UNLOCK = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;

    public RedisLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public final class Handle implements AutoCloseable {

        private final String key;
        private final String token;

        private Handle(String key, String token) {
            this.key = key;
            this.token = token;
        }

        /** True if we still owned the lock; false if it had already expired. */
        public boolean release() {
            Long deleted = redis.execute(UNLOCK, List.of(key), token);
            return deleted != null && deleted == 1;
        }

        @Override
        public void close() { release(); }
    }

    /** Doesn't wait: empty = someone else has it. */
    public Optional<Handle> tryLock(String name, Duration ttl) {
        String key = "lock:" + name;
        String token = UUID.randomUUID().toString();
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl))
                ? Optional.of(new Handle(key, token))
                : Optional.empty();
    }
}
