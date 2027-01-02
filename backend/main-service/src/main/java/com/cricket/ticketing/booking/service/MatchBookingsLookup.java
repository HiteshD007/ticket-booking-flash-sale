package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.booking.entity.BookingEntity.Status;
import com.cricket.ticketing.booking.repository.BookingRepository;
import com.cricket.ticketing.match.service.MatchBookings;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
class MatchBookingsLookup implements MatchBookings {

    private final BookingRepository bookings;

    MatchBookingsLookup(BookingRepository bookings) { this.bookings = bookings; }

    @Override
    public boolean hasLive(UUID matchId) {
        return bookings.existsByMatchIdAndStatusIn(matchId, List.of(Status.PENDING_PAYMENT, Status.CONFIRMED));
    }

    @Override
    public boolean hasAny(UUID matchId) { return bookings.existsByMatchId(matchId); }
}
