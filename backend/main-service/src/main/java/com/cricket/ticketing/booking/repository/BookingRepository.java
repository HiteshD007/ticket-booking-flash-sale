package com.cricket.ticketing.booking.repository;

import com.cricket.ticketing.booking.entity.BookingEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<BookingEntity, UUID> {

    Optional<BookingEntity> findByUserIdAndIdempotencyKey(UUID userId, String idempotencyKey);

    /** Seats come in one extra query per page thanks to @BatchSize on BookingEntity.seats. */
    Page<BookingEntity> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    /** Row lock on the booking: confirm, release and the sweeper can't act on it at the same time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from BookingEntity b where b.id = :id")
    Optional<BookingEntity> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Transaction-scoped advisory lock on (user, match): released automatically at commit/rollback.
     * Serializes one user's concurrent checkouts for one match, so two parallel requests can't both pass
     * the "6 seats per user" check (a check-then-act race on a COUNT, which row locks can't prevent).
     * Other users and other matches never wait on it.
     */
    @Query(value = "SELECT count(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    long lockUserMatch(@Param("key") String key);

    /** R1: seats this user already holds (unexpired) or owns for the match. */
    @Query("""
            select count(bs) from BookingSeatEntity bs join bs.booking b
            where b.userId = :userId and b.matchId = :matchId
              and (b.status = com.cricket.ticketing.booking.entity.BookingEntity.Status.CONFIRMED
                   or (b.status = com.cricket.ticketing.booking.entity.BookingEntity.Status.PENDING_PAYMENT
                       and b.expiresAt > :now))
            """)
    long countActiveSeats(@Param("userId") UUID userId, @Param("matchId") UUID matchId, @Param("now") Instant now);

    /**
     * Sweeper: lock a batch of expired pending bookings. SKIP LOCKED = rows another transaction holds
     * (another app instance's sweeper, or a confirm in progress) are skipped, not waited on.
     * Uses the partial index bookings_pending_expiry_idx.
     */
    @Query(value = """
            SELECT id FROM bookings
            WHERE status = 'PENDING_PAYMENT' AND expires_at <= :now
            ORDER BY expires_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> lockExpiredIds(@Param("now") Instant now, @Param("limit") int limit);

    boolean existsByMatchId(UUID matchId);
    boolean existsByMatchIdAndStatusIn(UUID matchId, Collection<BookingEntity.Status> statuses);

    /**
     * Live bookings of cancelled matches. Found by asking, not by remembering a list: after a crash, or when a checkout
     * finished just after the cancellation, they simply turn up in the next run. Uses bookings_match_live_idx.
     */
    @Query(value = """
            SELECT b.id FROM matches m JOIN bookings b ON b.match_id = m.id
            WHERE m.status = 'CANCELLED' AND b.status IN ('PENDING_PAYMENT', 'CONFIRMED')
            LIMIT :limit
            FOR UPDATE OF b SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> lockLiveOfCancelledMatches(@Param("limit") int limit);

    @Query("""
            select new com.cricket.ticketing.booking.repository.BookedSeatRow(bs.booking.id, bs.matchSeatId)
            from BookingSeatEntity bs where bs.booking.id in :ids
            """)
    List<BookedSeatRow> findSeatIds(@Param("ids") Collection<UUID> ids);

    @Modifying
    @Query(value = """
            UPDATE bookings SET status = 'EXPIRED', updated_at = :now
            WHERE id IN (:ids) AND status = 'PENDING_PAYMENT'
            """, nativeQuery = true)
    int markExpired(@Param("ids") Collection<UUID> ids, @Param("now") Instant now);
}
