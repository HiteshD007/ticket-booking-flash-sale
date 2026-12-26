package com.cricket.ticketing.booking.dto;

import com.cricket.ticketing.booking.entity.BookingEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** payBy: last moment to start paying, a little before the hold ends at expiresAt (D-040). Prices are the snapshot actually charged. */
public record BookingResponse(UUID id, UUID matchId, BookingEntity.Status status, Instant expiresAt, Instant payBy,
                              BigDecimal totalAmount, Instant createdAt, List<Seat> seats) {

    public record Seat(int seatIndex, String standName, String blockCode, String rowLabel, int seatNumber, BigDecimal price) { }
}
