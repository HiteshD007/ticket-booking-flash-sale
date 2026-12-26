package com.cricket.payment;

import com.cricket.messaging.Outbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The transactions. Separate from PaymentService, which calls the gateway in between: a network call inside a
 * transaction would hold a DB connection (and row locks) for as long as the gateway takes.
 */
@Service
class PaymentStore {

    /** What main-service gets. Each side has its own copy of this record; only the JSON is shared. */
    record PaymentCaptured(UUID paymentId, UUID bookingId, BigDecimal amount, String currency) { }

    /** For notification-service. */
    record PaymentRefunded(UUID paymentId, UUID bookingId, UUID userId, BigDecimal amount) { }

    private static final Logger log = LoggerFactory.getLogger(PaymentStore.class);

    private final PaymentRepository payments;
    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final PaymentProperties props;
    private final Clock clock;

    PaymentStore(PaymentRepository payments, JdbcClient jdbc, Outbox outbox, PaymentProperties props, Clock clock) {
        this.payments = payments;
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
    }

    /** A double click or a second tab gets the payment that is already open (unique index payments_one_open). */
    @Transactional
    PaymentEntity open(UUID userId, StartPaymentRequest req) {
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO payments (id, booking_id, user_id, amount, currency, status, pay_by, next_check_at, created_at, updated_at)
                VALUES (:id, :booking, :user, :amount, :currency, 'CREATED', :payBy, :check, :now, :now)
                ON CONFLICT (booking_id, user_id, amount) WHERE status = 'CREATED' DO NOTHING
                """)
                .param("id", UUID.randomUUID()).param("booking", req.bookingId()).param("user", userId)
                .param("amount", req.amount()).param("currency", req.currency())
                .param("payBy", req.payBy().atOffset(ZoneOffset.UTC))
                .param("check", now.plus(props.firstCheck()).atOffset(ZoneOffset.UTC)).param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        return payments.findByBookingIdAndUserIdAndAmountAndStatus(req.bookingId(), userId, req.amount(), PaymentEntity.Status.CREATED)
                .orElseThrow(() -> new IllegalStateException("The open payment has just finished; try again"));
    }

    @Transactional
    void orderCreated(UUID id, String orderId, String checkoutUrl) {
        change(id, p -> p.orderCreated(orderId, checkoutUrl, clock.instant()));
    }

    /** @param paid what the gateway says it took. main-service compares it with the price of the booking. */
    @Transactional
    void captured(UUID id, String gatewayPaymentId, BigDecimal paid) {
        change(id, p -> {
            if (p.capture(gatewayPaymentId, clock.instant())) {
                outbox.publish("payment.captured", new PaymentCaptured(id, p.getBookingId(), paid, p.getCurrency()));
                log.info("Payment {} captured for booking {}", id, p.getBookingId());
            } else {
                log.info("Payment {} is already {}, repeated webhook ignored", id, p.getStatus());
            }
        });
    }

    @Transactional
    void failed(UUID id) { change(id, p -> p.fail(clock.instant())); }

    @Transactional
    void requestRefund(UUID id, String reason) { change(id, p -> p.requestRefund(reason, clock.instant())); }

    @Transactional
    void refundAccepted(UUID id, String refundId) { change(id, p -> p.refundAccepted(refundId, clock.instant())); }

    @Transactional
    void refunded(UUID id) {
        change(id, p -> {
            if (p.refunded(clock.instant())) {
                outbox.publish("payment.refunded", new PaymentRefunded(id, p.getBookingId(), p.getUserId(), p.getAmount()));
            }
        });
    }

    /**
     * Takes unfinished payments and moves their next check into the future in the same statement. So no lock is
     * held while the gateway is called, and after a crash they simply come up again.
     */
    @Transactional
    List<UUID> claimDue(int limit) {
        Instant now = clock.instant();
        return jdbc.sql("""
                UPDATE payments SET next_check_at = :next WHERE id IN (
                    SELECT id FROM payments WHERE status IN ('CREATED', 'REFUND_PENDING') AND next_check_at <= :now
                    ORDER BY next_check_at LIMIT :limit FOR UPDATE SKIP LOCKED)
                RETURNING id
                """)
                .param("next", now.plus(props.checkEvery()).atOffset(ZoneOffset.UTC)).param("now", now.atOffset(ZoneOffset.UTC))
                .param("limit", limit).query(UUID.class).list();
    }

    /** Newest first. Filtered by user, so somebody else's booking id just gives an empty list. */
    List<PaymentEntity> ofBooking(UUID userId, UUID bookingId) {
        return payments.findByBookingIdAndUserIdOrderByCreatedAtDesc(bookingId, userId);
    }

    PaymentEntity get(UUID id) { return payments.findById(id).orElseThrow(); }

    private void change(UUID id, Consumer<PaymentEntity> action) {
        // An unknown id is logged, not an error: the gateway would send the webhook again and again for nothing.
        payments.findForUpdate(id).ifPresentOrElse(action, () -> log.warn("Payment {} doesn't exist, ignored", id));
    }
}
