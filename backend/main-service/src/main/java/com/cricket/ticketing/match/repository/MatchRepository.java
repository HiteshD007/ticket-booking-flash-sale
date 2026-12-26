package com.cricket.ticketing.match.repository;

import com.cricket.ticketing.match.entity.MatchEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.UUID;

public interface MatchRepository extends JpaRepository<MatchEntity, UUID> {

    // Derived query: Spring Data builds "WHERE status = ? AND starts_at >= ?" from the method name.
    // Uses matches_starts_at_idx. Sort comes from the Pageable.
    Page<MatchEntity> findByStatusAndStartsAtGreaterThanEqual(MatchEntity.Status status, Instant from, Pageable pageable);
}
