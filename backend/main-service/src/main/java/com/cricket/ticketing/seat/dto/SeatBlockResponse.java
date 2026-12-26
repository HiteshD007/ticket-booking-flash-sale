package com.cricket.ticketing.seat.dto;

/** updated < requested: some seats were not in the expected state (e.g. already BOOKED) and were skipped. */
public record SeatBlockResponse(int requested, int updated) {
}
