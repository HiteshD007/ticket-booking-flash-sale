package com.cricket.ticketing.match.repository;

import com.cricket.ticketing.match.entity.RefundPolicyTierEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface RefundPolicyTierRepository extends JpaRepository<RefundPolicyTierEntity, UUID> {

    List<RefundPolicyTierEntity> findByMatch_IdOrderByMinHoursBeforeStartDesc(UUID matchId);

    @Modifying
    @Query("delete from RefundPolicyTierEntity t where t.match.id = :matchId")
    int deleteByMatchId(@Param("matchId") UUID matchId);
}
