package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.StandEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface StandRepository extends JpaRepository<StandEntity, UUID> {

    @Modifying
    @Query("delete from StandEntity s where s.stadium.id = :stadiumId")
    int deleteByStadiumId(@Param("stadiumId") UUID stadiumId);
}
