package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.MatchBlockPriceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface MatchBlockPriceRepository extends JpaRepository<MatchBlockPriceEntity, UUID> {

    @Query("""
            select p from MatchBlockPriceEntity p join fetch p.block b join fetch b.stand
            where p.matchId = :matchId
            order by b.blockCode
            """)
    List<MatchBlockPriceEntity> findAllByMatchId(@Param("matchId") UUID matchId);
}
