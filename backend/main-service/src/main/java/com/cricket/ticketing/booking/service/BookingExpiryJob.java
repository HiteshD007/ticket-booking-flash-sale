package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.common.lock.RedisLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.function.IntSupplier;

/**
 * Ends bookings that can't go on: unpaid too long (R2), or the match was cancelled (D-067).
 *
 * R2: expires checkouts nobody paid for. Runs every 5 s. Redis holds free their seats on time by TTL, so
 * this mostly updates booking rows and announces the freed seats; Postgres holds are also released here,
 * up to ~5 s late. Either way confirm() itself refuses an expired booking (D-010).
 *
 * The Redis lock stops instances from sweeping at the same moment. It only saves work: correctness comes
 * from SKIP LOCKED in lockExpiredIds, which is why sweeping without the lock (Redis down) is fine.
 */
@Component
@ConditionalOnProperty(name = "booking.expiry-job.enabled", havingValue = "true", matchIfMissing = true)
class BookingExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(BookingExpiryJob.class);
    private static final Duration LOCK_TTL = Duration.ofMinutes(1);   // only matters if the holder crashes

    private final BookingWriter writer;
    private final RedisLock lock;

    BookingExpiryJob(BookingWriter writer, RedisLock lock) {
        this.writer = writer;
        this.lock = lock;
    }

    // fixedDelay (not fixedRate): the next run starts 5 s after the previous one ENDS, so runs never overlap.
    @Scheduled(fixedDelayString = "${booking.expiry-job.interval-ms:5000}")
    void run() {
        Optional<RedisLock.Handle> handle;
        try {
            handle = lock.tryLock("booking-expiry", LOCK_TTL);
        } catch (DataAccessException e) {
            log.warn("No Redis lock, sweeping anyway: {}", e.toString());
            sweep();
            return;
        }
        if (handle.isEmpty()) return;   // another instance is on it
        try (var held = handle.get()) {
            sweep();
        }
    }

    private void sweep() {
        int expired = inBatches(writer::expireBatch);
        if (expired > 0) log.info("Expired {} unpaid bookings and released their seats", expired);
        int cancelled = inBatches(writer::cancelBatch);
        if (cancelled > 0) log.info("Cancelled {} bookings of cancelled matches", cancelled);
    }

    private static int inBatches(IntSupplier batch) {
        int total = 0;
        int n;
        do {
            n = batch.getAsInt();   // one short transaction per batch
            total += n;
        } while (n > 0 && total < 10_000);   // cap per run so one run can't loop forever
        return total;
    }
}
