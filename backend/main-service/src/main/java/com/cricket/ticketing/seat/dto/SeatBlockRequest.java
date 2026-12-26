package com.cricket.ticketing.seat.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Seats are addressed by seat_index: the same number the frontend uses for the seat map. */
public record SeatBlockRequest(
        @NotEmpty @Size(max = 5000) List<@NotNull @Min(0) Integer> seatIndexes,
        @NotNull Action action) {

    public enum Action { BLOCK, UNBLOCK }
}
