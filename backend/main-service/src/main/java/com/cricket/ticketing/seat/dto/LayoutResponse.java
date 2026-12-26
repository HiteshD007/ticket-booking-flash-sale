package com.cricket.ticketing.seat.dto;

import com.cricket.ticketing.seat.entity.BlockEntity;
import com.cricket.ticketing.seat.entity.SeatEntity;

import java.util.List;
import java.util.UUID;

/**
 * Static stadium layout (D-008): fetched once, cacheable per layoutVersion.
 * seatCount = number of seat_index slots (active or not) = length of the seat-status payload in seats.
 * NOTE (Phase 5): seats get x/y (or blocks get a shape) here; adding fields doesn't break clients.
 */
public record LayoutResponse(UUID stadiumId, String name, int layoutVersion, int totalCapacity, int seatCount,
                             List<Stand> stands) {

    public record Stand(UUID id, String name, String gateNumber, List<Block> blocks) { }

    public record Block(UUID id, String code, BlockEntity.Tier tier, boolean covered, List<Row> rows) { }

    public record Row(String label, List<Seat> seats) { }

    /** index = seat_index: the seat's position in the seat-status bit array. */
    public record Seat(int index, int number, SeatEntity.SeatType type, boolean active) { }
}
