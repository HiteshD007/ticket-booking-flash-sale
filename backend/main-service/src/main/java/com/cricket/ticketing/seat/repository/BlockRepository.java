package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.BlockEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface BlockRepository extends JpaRepository<BlockEntity, UUID> {

    // join fetch: the caller reads block.getStand(); without it, each block triggers one more query (N+1).
    @Query("select b from BlockEntity b join fetch b.stand s where s.stadium.id = :stadiumId")
    List<BlockEntity> findAllByStadiumId(@Param("stadiumId") UUID stadiumId);

    // Bulk delete (one SQL statement) instead of loading every entity and deleting it one by one.
    @Modifying
    @Query("delete from BlockEntity b where b.stand.id in (select s.id from StandEntity s where s.stadium.id = :stadiumId)")
    int deleteByStadiumId(@Param("stadiumId") UUID stadiumId);
}
