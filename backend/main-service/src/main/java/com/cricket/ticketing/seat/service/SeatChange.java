package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.seat.entity.MatchSeatEntity.Status;

import java.util.Collection;
import java.util.UUID;

/** Pub/Sub message: these seats of this match now have this status. Sent as JSON. */
public record SeatChange(UUID matchId, Status status, Collection<Integer> seatIndexes) {
}
