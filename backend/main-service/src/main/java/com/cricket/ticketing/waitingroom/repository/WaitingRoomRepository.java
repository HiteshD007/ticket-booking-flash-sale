package com.cricket.ticketing.waitingroom.repository;

import com.cricket.ticketing.waitingroom.entity.WaitingRoomEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface WaitingRoomRepository extends JpaRepository<WaitingRoomEntity, UUID> {

    List<WaitingRoomEntity> findByOpensAtLessThanEqual(Instant now);
}
