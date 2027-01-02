package com.cricket.ticketing.match.repository;

import com.cricket.ticketing.match.entity.SaleEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SaleRepository extends JpaRepository<SaleEntity, UUID> {

    List<SaleEntity> findByMatch_IdOrderByStartsAt(UUID matchId);

    /** Both ids, so a sale can't be changed through another match's URL. */
    Optional<SaleEntity> findByIdAndMatch_Id(UUID id, UUID matchId);

    boolean existsByMatch_IdAndEndsAtAfter(UUID matchId, Instant time);

    /** Open and future sales of a whole page of matches, in one query. */
    List<SaleEntity> findByMatch_IdInAndEndsAtAfter(Collection<UUID> matchIds, Instant now);
}
