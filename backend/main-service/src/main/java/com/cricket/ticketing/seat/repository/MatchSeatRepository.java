package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.dto.HeldSeat;
import com.cricket.ticketing.seat.dto.SeatInfo;
import com.cricket.ticketing.seat.entity.MatchSeatEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface MatchSeatRepository extends JpaRepository<MatchSeatEntity, UUID> {

    /**
     * Creates the inventory for a new match: one row per active seat, in ONE statement.
     * Why native INSERT … SELECT: 60K seats via saveAll() = 60K entities in memory + batched inserts
     * (seconds). This way the rows never leave Postgres (milliseconds).
     */
    @Modifying
    @Query(value = """
            INSERT INTO match_seats (match_id, seat_id)
            SELECT :matchId, s.id FROM seats s WHERE s.stadium_id = :stadiumId AND s.is_active
            """, nativeQuery = true)
    int createForMatch(@Param("matchId") UUID matchId, @Param("stadiumId") UUID stadiumId);

    @Query("""
            select new com.cricket.ticketing.seat.repository.SeatStatusRow(s.seatIndex, ms.status)
            from MatchSeatEntity ms join ms.seat s
            where ms.matchId = :matchId
            """)
    List<SeatStatusRow> findStatusRows(@Param("matchId") UUID matchId);

    /** Which stadium a match's inventory belongs to; empty = no such match (or no inventory). */
    @Query(value = """
            SELECT s.stadium_id FROM match_seats ms JOIN seats s ON s.id = ms.seat_id
            WHERE ms.match_id = :matchId LIMIT 1
            """, nativeQuery = true)
    Optional<UUID> findStadiumIdByMatchId(@Param("matchId") UUID matchId);

    /** Has any match been created on this stadium? Then its seat_index values are published and frozen. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM match_seats ms JOIN seats s ON s.id = ms.seat_id WHERE s.stadium_id = :stadiumId)
            """, nativeQuery = true)
    boolean existsForStadium(@Param("stadiumId") UUID stadiumId);

    /** The same for every stadium at once. */
    @Query(value = "SELECT DISTINCT s.stadium_id FROM match_seats ms JOIN seats s ON s.id = ms.seat_id", nativeQuery = true)
    Set<UUID> findStadiumIdsWithMatches();

    /**
     * Conditional update: only seats in the expected `from` state change. A BOOKED seat is never
     * blocked by accident, and the returned count tells the caller how many actually changed.
     */
    @Modifying
    @Query(value = """
            UPDATE match_seats ms SET status = :to, version = ms.version + 1
            FROM seats s
            WHERE s.id = ms.seat_id AND ms.match_id = :matchId
              AND s.seat_index IN (:seatIndexes) AND ms.status = :from
            """, nativeQuery = true)
    int changeStatus(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes,
                     @Param("from") String from, @Param("to") String to);

    // ─── Holds (D-006, D-018, D-019) ───────────────────────────────────────

    /** The match's seats with these indexes, whatever their status. Fewer rows than indexes = some don't exist. */
    @Query("""
            select new com.cricket.ticketing.seat.dto.HeldSeat(ms.id, s.seatIndex, b.id)
            from MatchSeatEntity ms join ms.seat s join s.block b
            where ms.matchId = :matchId and s.seatIndex in :seatIndexes
            order by s.seatIndex
            """)
    List<HeldSeat> findByIndexes(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes);

    /** Redis strategy: a plain read, no lock. Doesn't know about Redis holds. */
    @Query("""
            select count(ms) from MatchSeatEntity ms join ms.seat s
            where ms.matchId = :matchId and s.seatIndex in :seatIndexes
              and ms.status = com.cricket.ticketing.seat.entity.MatchSeatEntity.Status.AVAILABLE
            """)
    long countAvailable(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes);

    @Query("""
            select s.seatIndex from MatchSeatEntity ms join ms.seat s
            where ms.matchId = :matchId and s.seatIndex in :seatIndexes and ms.status = :status
            """)
    List<Integer> findIndexesInStatus(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes,
                                      @Param("status") MatchSeatEntity.Status status);

    @Query("""
            select new com.cricket.ticketing.seat.repository.SeatStateRow(ms.id, ms.matchId, s.seatIndex, ms.status)
            from MatchSeatEntity ms join ms.seat s
            where ms.id in :ids
            """)
    List<SeatStateRow> findStates(@Param("ids") Collection<UUID> ids);

    /**
     * Conditional hold (default strategy). The inner SELECT locks the AVAILABLE rows in id order
     * (FOR UPDATE + ORDER BY), so two multi-seat checkouts never deadlock; a row another transaction
     * just took is re-checked after its lock is released and drops out (status is no longer AVAILABLE).
     * Returns the number of seats held.
     */
    @Modifying
    @Query(value = """
            UPDATE match_seats SET status = 'HELD', booking_id = :bookingId, version = version + 1
            WHERE id IN (
                SELECT ms.id FROM match_seats ms JOIN seats s ON s.id = ms.seat_id
                WHERE ms.match_id = :matchId AND s.seat_index IN (:seatIndexes) AND ms.status = 'AVAILABLE'
                ORDER BY ms.id
                FOR UPDATE OF ms)
            """, nativeQuery = true)
    int holdIfAvailable(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes,
                        @Param("bookingId") UUID bookingId);

    /** Pessimistic strategy: SELECT … FOR UPDATE (Hibernate adds the lock clause), in id order. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select ms from MatchSeatEntity ms join ms.seat s
            where ms.matchId = :matchId and s.seatIndex in :seatIndexes
            order by ms.id
            """)
    List<MatchSeatEntity> lockForHold(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes);

    /** Optimistic strategy: same rows, no lock; @Version catches conflicts at write time. */
    @Query("""
            select ms from MatchSeatEntity ms join ms.seat s
            where ms.matchId = :matchId and s.seatIndex in :seatIndexes
            order by ms.id
            """)
    List<MatchSeatEntity> findForHold(@Param("matchId") UUID matchId, @Param("seatIndexes") Collection<Integer> seatIndexes);

    @Modifying
    @Query(value = """
            UPDATE match_seats SET status = 'AVAILABLE', booking_id = NULL, version = version + 1
            WHERE booking_id IN (:bookingIds) AND status = 'HELD'
            """, nativeQuery = true)
    int releaseByBookings(@Param("bookingIds") Collection<UUID> bookingIds);

    /** The match is cancelled: sold seats go back too. */
    @Modifying
    @Query(value = """
            UPDATE match_seats SET status = 'AVAILABLE', booking_id = NULL, version = version + 1
            WHERE booking_id IN (:bookingIds)
            """, nativeQuery = true)
    int freeByBookings(@Param("bookingIds") Collection<UUID> bookingIds);

    /**
     * D-006: the final guard against double booking. Takes seats that are AVAILABLE (the hold is in Redis)
     * or HELD by this booking (Postgres strategies). Rows are locked in id order, like holdIfAvailable.
     */
    @Modifying
    @Query(value = """
            UPDATE match_seats SET status = 'BOOKED', booking_id = :bookingId, version = version + 1
            WHERE id IN (
                SELECT id FROM match_seats
                WHERE id IN (:ids) AND (status = 'AVAILABLE' OR (status = 'HELD' AND booking_id = :bookingId))
                ORDER BY id
                FOR UPDATE)
            """, nativeQuery = true)
    int confirmForBooking(@Param("bookingId") UUID bookingId, @Param("ids") Collection<UUID> ids);

    /** Only for a confirm that got some of its seats but not all, in the same transaction. */
    @Modifying
    @Query(value = """
            UPDATE match_seats SET status = 'AVAILABLE', booking_id = NULL, version = version + 1
            WHERE booking_id = :bookingId AND status = 'BOOKED'
            """, nativeQuery = true)
    int undoPartialConfirm(@Param("bookingId") UUID bookingId);

    @Query("""
            select new com.cricket.ticketing.seat.dto.SeatInfo(ms.id, s.seatIndex, st.name, b.blockCode, s.rowLabel, s.seatNumber)
            from MatchSeatEntity ms join ms.seat s join s.block b join b.stand st
            where ms.id in :ids
            """)
    List<SeatInfo> describe(@Param("ids") Collection<UUID> ids);
}
