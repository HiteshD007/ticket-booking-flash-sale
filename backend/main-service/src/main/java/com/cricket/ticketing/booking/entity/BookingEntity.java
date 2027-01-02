package com.cricket.ticketing.booking.entity;

import com.cricket.ticketing.common.exception.ConflictException;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Created at checkout as PENDING_PAYMENT, at the same time as the Redis hold (D-004, D-010).
 *
 * Status transitions:
 *   PENDING_PAYMENT → CONFIRMED   webhook "paid" before expires_at AND the conditional update hits every seat
 *   PENDING_PAYMENT → EXPIRED     expires_at passed (a sweeper job, or a late webhook → auto refund, D-010)
 *   PENDING_PAYMENT → FAILED      payment failed, OR paid but the conditional update hit fewer seats → refund (D-006)
 *   PENDING_PAYMENT or CONFIRMED → CANCELLED   the match was cancelled; everything paid is refunded (D-067)
 *   CONFIRMED       → CANCELLED   user cancels (F11, later). Refund amount comes from refund_policy_tiers
 * Every other transition is illegal. The methods below enforce that.
 */
@Entity
@Table(name = "bookings")
public class BookingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)    // cross-module → ids only (D-011)
    private UUID userId;

    @Column(name = "match_id", nullable = false)
    private UUID matchId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING_PAYMENT;

    // D-010: the hold's expiry, stored durably. A payment webhook after this time never takes a seat.
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "total_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal totalAmount;

    // Client-generated, unique per user (bookings_idempotency_uq): a retried checkout returns this
    // booking instead of creating a second one.
    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 64)
    private String idempotencyKey;

    // SHA-256 of (match + sorted seats). Same key + different hash → the client reused a key by mistake (422).
    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    private String requestHash;

    // The payment that confirmed it (payment-service's id). A second payment for the same booking is refunded.
    @Column(name = "payment_id")
    private UUID paymentId;

    // @BatchSize: loading seats for a page of 20 bookings runs 1 query (WHERE booking_id IN (…20 ids))
    // instead of 20 (the N+1 problem). Join-fetching a collection with pagination would page in memory.
    // A List<UUID> field can't be mapped as a plain column. It needs a child table.
    // cascade ALL + orphanRemoval: the seats are saved and deleted together with the booking (it owns them).
    @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL, orphanRemoval = true)
    @org.hibernate.annotations.BatchSize(size = 50)
    private List<BookingSeatEntity> seats = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // NOTE: no seatsBooked count column. It's seats.size(). A stored copy can drift.
    // R1 (max 6 per booking) is checked in the service. "6 per user per match" is a query:
    //   count booking_seats of this user's PENDING_PAYMENT + CONFIRMED bookings for the match.

    public enum Status { PENDING_PAYMENT, CONFIRMED, EXPIRED, FAILED, CANCELLED }

    protected BookingEntity() { }

    public BookingEntity(UUID userId, UUID matchId, Instant expiresAt, String idempotencyKey, String requestHash) {
        this.userId = userId;
        this.matchId = matchId;
        this.expiresAt = expiresAt;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.totalAmount = BigDecimal.ZERO;
    }

    /** Keeps both sides of the relation in sync. Always add seats through this method, not getSeats().add(). */
    public void addSeat(UUID matchSeatId, BigDecimal price) {
        seats.add(new BookingSeatEntity(this, matchSeatId, price));
        totalAmount = totalAmount.add(price);
    }

    public boolean isExpiredAt(Instant now) { return !now.isBefore(expiresAt); }

    public void confirm(UUID paymentId) {
        transition(Status.PENDING_PAYMENT, Status.CONFIRMED);
        this.paymentId = paymentId;
    }
    public void expire()   { transition(Status.PENDING_PAYMENT, Status.EXPIRED); }
    public void fail()     { transition(Status.PENDING_PAYMENT, Status.FAILED); }
    public void cancel()   { transition(Status.CONFIRMED, Status.CANCELLED); }

    public void matchCancelled() {
        transition(status == Status.PENDING_PAYMENT ? Status.PENDING_PAYMENT : Status.CONFIRMED, Status.CANCELLED);
    }

    private void transition(Status from, Status to) {
        if (status != from) {   // 409: e.g. cancelling a booking that was never confirmed
            throw new ConflictException("BOOKING_INVALID_STATE",
                    "Booking " + id + ": cannot go " + status + " → " + to);
        }
        status = to;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getMatchId() { return matchId; }
    public Status getStatus() { return status; }
    public Instant getExpiresAt() { return expiresAt; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public UUID getPaymentId() { return paymentId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public List<BookingSeatEntity> getSeats() { return List.copyOf(seats); }   // read-only copy: use addSeat()
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
