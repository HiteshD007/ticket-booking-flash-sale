package com.cricket.ticketing.match.repository;

import com.cricket.ticketing.match.entity.MatchEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface MatchRepository extends JpaRepository<MatchEntity, UUID> {

    // Derived query: Spring Data builds "WHERE status = ? AND starts_at >= ?" from the method name.
    // Uses matches_starts_at_idx. Sort comes from the Pageable.
    Page<MatchEntity> findByStatusAndStartsAtGreaterThanEqual(MatchEntity.Status status, Instant from, Pageable pageable);

    // For the admin: every status, so cancelled matches are listed too.
    Page<MatchEntity> findByStartsAtGreaterThanEqual(Instant from, Pageable pageable);
    Page<MatchEntity> findByStartsAtLessThan(Instant before, Pageable pageable);

    /**
     * Native, because Hibernate's PESSIMISTIC_WRITE becomes FOR NO KEY UPDATE on Postgres. That doesn't stop the
     * foreign key check of a new booking; FOR UPDATE does. So while an admin edits or deletes a match, a checkout waits.
     */
    @Query(value = "SELECT id FROM matches WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("id") UUID id);

    /** One statement, and the database removes the children (V8). Clear: Hibernate must not serve the deleted match from memory. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MatchEntity m where m.id = :id")
    void deleteInBulk(@Param("id") UUID id);

    /** Another match in the same stadium, starting between the two times (both excluded)? */
    @Query("""
            select count(m) > 0 from MatchEntity m
            where m.stadiumId = :stadiumId and m.status = com.cricket.ticketing.match.entity.MatchEntity.Status.SCHEDULED
              and m.startsAt > :after and m.startsAt < :before and (:except is null or m.id <> :except)
            """)
    boolean existsBetween(@Param("stadiumId") UUID stadiumId, @Param("after") Instant after, @Param("before") Instant before,
                          @Param("except") UUID except);
}
