package com.cricket.ticketing;

import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Cleanup for tests that commit for real (no rollback), so they leave the seed data as they found it. */
public final class TestData {

    private TestData() { }

    /** Removes every booking and Redis key, and puts every match seat back to AVAILABLE (BLOCKED seats stay blocked). */
    public static void resetBookings(JdbcTemplate jdbc, StringRedisTemplate redis) {
        flush(redis);
        jdbc.update("UPDATE match_seats SET status = 'AVAILABLE', booking_id = NULL WHERE booking_id IS NOT NULL");
        jdbc.update("DELETE FROM booking_seats");
        jdbc.update("DELETE FROM bookings");
    }

    /** Safe: tests always talk to their own Testcontainers Redis. */
    static void flush(StringRedisTemplate redis) {
        redis.execute((RedisCallback<Void>) c -> {
            c.serverCommands().flushDb();
            return null;
        });
    }
}
