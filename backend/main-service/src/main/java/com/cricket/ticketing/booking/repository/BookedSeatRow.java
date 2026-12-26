package com.cricket.ticketing.booking.repository;

import java.util.UUID;

public record BookedSeatRow(UUID bookingId, UUID matchSeatId) {
}
