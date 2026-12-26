package com.cricket.ticketing.match.repository;

import com.cricket.ticketing.match.entity.SaleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SaleRepository extends JpaRepository<SaleEntity, UUID> {

    List<SaleEntity> findByMatch_IdOrderByStartsAt(UUID matchId);

    /** Open and future sales of a whole page of matches, in one query. */
    List<SaleEntity> findByMatch_IdInAndEndsAtAfter(Collection<UUID> matchIds, Instant now);
}
