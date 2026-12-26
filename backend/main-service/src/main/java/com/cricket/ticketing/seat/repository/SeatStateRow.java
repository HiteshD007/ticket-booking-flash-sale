package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.MatchSeatEntity;

import java.util.UUID;

/** One match seat's place and current Postgres status (no Redis holds). */
public record SeatStateRow(UUID matchSeatId, UUID matchId, int seatIndex, MatchSeatEntity.Status status) {
}
