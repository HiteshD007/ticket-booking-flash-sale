package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.StadiumEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StadiumRepository extends JpaRepository<StadiumEntity, UUID> {

    List<StadiumEntity> findAllByOrderByName();

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from StadiumEntity s where s.id = :id")
    void deleteInBulk(@Param("id") UUID id);

    /** Two matches created at once for one stadium: the second waits here, and then sees the first. */
    @Query(value = "SELECT id FROM stadiums WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<UUID> lock(@Param("id") UUID id);
}
