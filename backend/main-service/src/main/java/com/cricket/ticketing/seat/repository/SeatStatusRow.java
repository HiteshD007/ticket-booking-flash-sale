package com.cricket.ticketing.seat.repository;

import com.cricket.ticketing.seat.entity.MatchSeatEntity;

public record SeatStatusRow(int seatIndex, MatchSeatEntity.Status status) {
}
