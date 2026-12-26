package com.cricket.ticketing.seat.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Micro-cache for the seat-status snapshot (D-008): 1 s, in this instance's memory.
 *   - Thousands of viewers polling one match cost one load per second per instance.
 *   - Request coalescing: Caffeine's get(key, loader) runs the loader once per key; concurrent callers wait for it.
 * In-process rather than Redis: ~25 KB per read at 5K reads/s would only move the load to Redis's network.
 *
 * A separate bean from SeatInventoryService, so a cache hit doesn't enter its @Transactional method and
 * takes no DB connection.
 */
@Component
public class SeatStatusCache {

    private static final Duration TTL = Duration.ofSeconds(1);

    private final SeatInventoryService inventory;
    private final Cache<UUID, Snapshot> cache = Caffeine.newBuilder().expireAfterWrite(TTL).maximumSize(500).build();

    public SeatStatusCache(SeatInventoryService inventory) {
        this.inventory = inventory;
    }

    public byte[] get(UUID matchId) {
        return cache.get(matchId, id -> new Snapshot(inventory.seatStatus(id))).bytes;
    }

    /**
     * Patches the cached snapshot instead of evicting it. In a flash sale, changes arrive hundreds of times a
     * second; evicting on each one would reload every seat from Postgres each time, exactly when it's busiest.
     * Patching inside the entry (not cache.put) keeps the original 1 s expiry, so any lost or
     * out-of-order message is corrected by the next load.
     */
    void apply(SeatChange change) {
        Snapshot snapshot = cache.getIfPresent(change.matchId());
        if (snapshot != null) snapshot.apply(change);
    }

    public void clear() { cache.invalidateAll(); }

    private static final class Snapshot {

        private volatile byte[] bytes;

        Snapshot(byte[] bytes) { this.bytes = bytes; }

        /** Copy, change, swap: a response being written from the old array never sees a half-applied change. */
        synchronized void apply(SeatChange change) {
            byte[] copy = bytes.clone();
            int code = SeatStatusCodec.code(change.status());
            change.seatIndexes().forEach(i -> SeatStatusCodec.set(copy, i, code));
            bytes = copy;
        }
    }
}
