package com.cricket.ticketing.seat.dto;

import java.util.UUID;

/** A seat just held for a booking: what the booking module needs to price and record it. */
public record HeldSeat(UUID matchSeatId, int seatIndex, UUID blockId) {
}
