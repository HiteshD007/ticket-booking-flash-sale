package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.StadiumEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface StadiumRepository extends JpaRepository<StadiumEntity, UUID> {
}
