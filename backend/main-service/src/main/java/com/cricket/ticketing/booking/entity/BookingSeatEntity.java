package com.cricket.ticketing.booking.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

/** One seat inside a booking (child of BookingEntity). */
@Entity
@Table(name = "booking_seats",
        uniqueConstraints = @UniqueConstraint(columnNames = {"booking_id", "match_seat_id"}))
public class BookingSeatEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false)
    private BookingEntity booking;

    @Column(name = "match_seat_id", nullable = false)   // cross-module (seat) → id only (D-011)
    private UUID matchSeatId;

    // Snapshot of the price paid, after the sale discount. Prices or sales can change later,
    // but the receipt and the refund must use what the user actually paid.
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal price;

    // NOTE: match_seat_id is NOT unique on its own. An EXPIRED/FAILED booking may have held the same seat.
    // Double-booking is prevented by match_seats.status (the conditional update), not here.

    protected BookingSeatEntity() { }

    BookingSeatEntity(BookingEntity booking, UUID matchSeatId, BigDecimal price) {   // package-private: only BookingEntity.addSeat creates these
        this.booking = booking;
        this.matchSeatId = matchSeatId;
        this.price = price;
    }

    public UUID getId() { return id; }
    public BookingEntity getBooking() { return booking; }
    public UUID getMatchSeatId() { return matchSeatId; }
    public BigDecimal getPrice() { return price; }
}
