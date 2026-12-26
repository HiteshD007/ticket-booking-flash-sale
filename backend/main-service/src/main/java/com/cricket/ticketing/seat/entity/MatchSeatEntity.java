package com.cricket.ticketing.seat.entity;

import jakarta.persistence.*;

import java.util.UUID;

/**
 * A physical seat for one match: its status. The hot table during a flash sale.
 * No price here (D-013): price is per block per match, in MatchBlockPriceEntity. Small rows mean
 * more of this table stays in Postgres's memory cache during the sale.
 * Lives in the seat module (not match): it's the seat *inventory* that holds and bookings change,
 * and it relates to SeatEntity in the same module.
 */
@Entity
@Table(name = "match_seats",
        uniqueConstraints = @UniqueConstraint(columnNames = {"match_id", "seat_id"}))
public class MatchSeatEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "match_id", nullable = false)   // cross-module → id only (D-011)
    private UUID matchId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seat_id", nullable = false)
    private SeatEntity seat;

    // With the default redis strategy a held seat stays AVAILABLE here: the hold is a Redis key (D-006).
    // HELD is used only by the Postgres strategies (D-018), and expires at the booking's expires_at.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.AVAILABLE;

    @Column(name = "booking_id")   // set when HELD or BOOKED; null otherwise (DB CHECK)
    private UUID bookingId;

    // Optimistic locking: Hibernate adds "AND version = ?" to every UPDATE of this entity and bumps it.
    // 0 rows updated → someone else changed the row since we read it → OptimisticLockException.
    // Native UPDATEs on match_seats bump it by hand (version = version + 1) to stay compatible.
    @Version
    private long version;

    public enum Status {
        AVAILABLE,
        HELD,     // in someone's checkout (Postgres strategies only)
        BOOKED,
        BLOCKED   // admin took it off sale for this match (e.g. camera position)
    }

    protected MatchSeatEntity() { }

    public MatchSeatEntity(UUID matchId, SeatEntity seat) {
        this.matchId = matchId;
        this.seat = seat;
    }

    /** Used by the pessimistic/optimistic strategies (the default strategy uses one native UPDATE). */
    public void hold(UUID bookingId) {
        if (status != Status.AVAILABLE) {
            throw new IllegalStateException("Seat " + id + " is " + status);
        }
        this.status = Status.HELD;
        this.bookingId = bookingId;
    }

    public boolean isAvailable() { return status == Status.AVAILABLE; }

    public UUID getId() { return id; }
    public UUID getMatchId() { return matchId; }
    public SeatEntity getSeat() { return seat; }
    public Status getStatus() { return status; }
    public UUID getBookingId() { return bookingId; }
    public long getVersion() { return version; }
}
