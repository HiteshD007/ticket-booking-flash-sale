package com.cricket.ticketing.booking.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Seats by seat_index (the seat map's numbers). The 6-seat limit is a business rule (422), not
 * bean validation (400), so @Size here is only a sanity cap against huge payloads.
 */
public record CreateBookingRequest(
        @NotNull UUID matchId,
        @NotEmpty @Size(max = 50) List<@NotNull @Min(0) Integer> seatIndexes) {
}
