package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.SeatEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SeatRepository extends JpaRepository<SeatEntity, UUID> {

    @Query("""
            select new com.cricket.ticketing.seat.repository.SeatLayoutRow(
                st.id, st.name, st.gateNumber,
                b.id, b.blockCode, b.tier, b.covered,
                s.rowLabel, s.seatNumber, s.seatIndex, s.seatType, s.active)
            from SeatEntity s join s.block b join b.stand st
            where s.stadiumId = :stadiumId
            order by s.seatIndex
            """)
    List<SeatLayoutRow> findLayoutRows(@Param("stadiumId") UUID stadiumId);

    /** All seats, active or not: the status payload has one slot per seat_index (0 … count-1). */
    long countByStadiumId(UUID stadiumId);

    @Modifying
    @Query("delete from SeatEntity s where s.stadiumId = :stadiumId")
    int deleteByStadiumId(@Param("stadiumId") UUID stadiumId);
}
