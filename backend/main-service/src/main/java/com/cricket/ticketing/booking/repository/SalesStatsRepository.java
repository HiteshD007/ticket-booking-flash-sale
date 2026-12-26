package com.cricket.ticketing.booking.repository;

import com.cricket.ticketing.booking.dto.SalesStatsResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/**
 * The one place where booking reads the seat module's tables directly. A report needs the join: going through the seat
 * service would load every seat of the match just to add up numbers.
 */
@Repository
public class SalesStatsRepository {

    private final JdbcClient jdbc;

    SalesStatsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** From match_seats, not bookings: blocks that sold nothing must appear too. Empty = no such match. */
    public List<SalesStatsResponse.Block> byBlock(UUID matchId) {
        return jdbc.sql("""
                SELECT st.name AS stand_name, b.block_code, count(*) AS seats,
                       count(*) FILTER (WHERE ms.status = 'BOOKED')  AS sold,
                       count(*) FILTER (WHERE ms.status = 'BLOCKED') AS blocked,
                       coalesce(sum(bs.price), 0) AS revenue
                FROM match_seats ms
                JOIN seats  s  ON s.id = ms.seat_id
                JOIN blocks b  ON b.id = s.block_id
                JOIN stands st ON st.id = b.stand_id
                LEFT JOIN booking_seats bs ON bs.booking_id = ms.booking_id AND bs.match_seat_id = ms.id AND ms.status = 'BOOKED'
                WHERE ms.match_id = :matchId
                GROUP BY b.id, st.name, b.block_code
                ORDER BY st.name, b.block_code
                """).param("matchId", matchId).query(SalesStatsResponse.Block.class).list();
    }
}
