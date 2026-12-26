package com.cricket.payment;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One attempt to pay for a booking. Every change happens under a row lock (PaymentStore), and each method ignores
 * a step that was already taken. That's why repeated and out-of-order webhooks are harmless without storing their ids.
 *
 *   CREATED → CAPTURED          paid
 *   CREATED → FAILED            declined, or not paid in time
 *   FAILED → CAPTURED           the gateway reports success after all: the money is there, so it counts
 *   CAPTURED → REFUND_PENDING   main-service rejected it: too late, seats lost, or paid twice
 *   REFUND_PENDING → REFUNDED   the gateway confirms the refund
 */
@Entity
@Table(name = "payments")
public class PaymentEntity {

    public enum Status { CREATED, CAPTURED, FAILED, REFUND_PENDING, REFUNDED }

    @Id
    private UUID id;   // also the idempotency key for the gateway

    @Column(name = "booking_id", nullable = false)
    private UUID bookingId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "pay_by", nullable = false)
    private Instant payBy;

    @Column(name = "gateway_order_id", length = 100)   // null until the gateway has answered
    private String gatewayOrderId;

    @Column(name = "checkout_url", length = 500)
    private String checkoutUrl;

    @Column(name = "gateway_payment_id", length = 100)
    private String gatewayPaymentId;

    @Column(name = "gateway_refund_id", length = 100)
    private String gatewayRefundId;

    @Column(name = "refund_reason", length = 40)
    private String refundReason;

    @Column(name = "next_check_at", nullable = false)   // when PaymentCheckJob looks at it, if still unfinished
    private Instant nextCheckAt;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)   // set by the INSERT in PaymentStore
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentEntity() { }

    void orderCreated(String orderId, String url, Instant now) {
        gatewayOrderId = orderId;
        checkoutUrl = url;
        updatedAt = now;
    }

    /** True only the first time. */
    boolean capture(String paymentId, Instant now) {
        if (status != Status.CREATED && status != Status.FAILED) return false;
        gatewayPaymentId = paymentId;
        become(Status.CAPTURED, now);
        return true;
    }

    void fail(Instant now) {
        if (status == Status.CREATED) become(Status.FAILED, now);
    }

    void requestRefund(String reason, Instant now) {
        if (status != Status.CAPTURED) return;
        refundReason = reason;
        nextCheckAt = now;   // PaymentCheckJob asks the gateway for it right away
        become(Status.REFUND_PENDING, now);
    }

    void refundAccepted(String refundId, Instant now) {
        gatewayRefundId = refundId;
        updatedAt = now;
    }

    /** True only the first time. */
    boolean refunded(Instant now) {
        if (status != Status.REFUND_PENDING) return false;
        become(Status.REFUNDED, now);
        return true;
    }

    private void become(Status next, Instant now) {
        status = next;
        updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getBookingId() { return bookingId; }
    public UUID getUserId() { return userId; }
    public Instant getCreatedAt() { return createdAt; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public Status getStatus() { return status; }
    public Instant getPayBy() { return payBy; }
    public String getGatewayOrderId() { return gatewayOrderId; }
    public String getCheckoutUrl() { return checkoutUrl; }
    public String getGatewayRefundId() { return gatewayRefundId; }
    public String getRefundReason() { return refundReason; }
}
