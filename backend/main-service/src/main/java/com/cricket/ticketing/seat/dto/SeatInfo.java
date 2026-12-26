package com.cricket.ticketing.seat.dto;

import java.util.UUID;

/** Human-readable seat description for booking responses ("North · NA · Row A · Seat 12"). */
public record SeatInfo(UUID matchSeatId, int seatIndex, String standName, String blockCode, String rowLabel, int seatNumber) {
}
