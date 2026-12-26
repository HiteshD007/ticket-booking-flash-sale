package com.cricket.payment;

import com.cricket.payment.gateway.PaymentGateway;
import com.cricket.payment.gateway.PaymentGateway.OrderState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

/** The steps that involve the gateway. Not transactional: see PaymentStore. */
@Service
class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentStore store;
    private final PaymentGateway gateway;
    private final Clock clock;

    PaymentService(PaymentStore store, PaymentGateway gateway, Clock clock) {
        this.store = store;
        this.gateway = gateway;
        this.clock = clock;
    }

    /** Our row first, then the gateway: after a crash in between, the next click finds the row and gets the same order. */
    PaymentEntity start(UUID userId, StartPaymentRequest req) {
        PaymentEntity payment = store.open(userId, req);
        if (payment.getGatewayOrderId() != null) return payment;
        var order = gateway.createOrder(payment.getId(), payment.getBookingId(), payment.getAmount(), payment.getCurrency(), payment.getPayBy());
        store.orderCreated(payment.getId(), order.id(), order.checkoutUrl());
        return store.get(payment.getId());
    }

    void webhook(PaymentGateway.WebhookEvent event) {
        switch (event.type()) {
            case PAID -> store.captured(event.paymentId(), event.gatewayPaymentId(), event.amount());
            case FAILED -> store.failed(event.paymentId());
            case REFUNDED -> store.refunded(event.paymentId());
        }
    }

    /** One unfinished payment: a webhook that never came, or a refund that is still to be done. */
    void check(UUID id) {
        PaymentEntity p = store.get(id);
        switch (p.getStatus()) {
            case CREATED -> checkOpen(p);
            case REFUND_PENDING -> checkRefund(p);
            default -> { /* finished since it was picked */ }
        }
    }

    private void checkOpen(PaymentEntity p) {
        Optional<OrderState> found = p.getGatewayOrderId() == null ? Optional.empty() : gateway.find(p.getGatewayOrderId());
        boolean tooLate = clock.instant().isAfter(p.getPayBy());
        if (found.isEmpty()) {
            if (tooLate) store.failed(p.getId());
            return;
        }
        switch (found.get().status()) {
            case PAID -> {
                log.warn("Payment {}: paid, but no webhook came", p.getId());
                store.captured(p.getId(), found.get().gatewayPaymentId(), found.get().paidAmount());
            }
            case FAILED, EXPIRED -> store.failed(p.getId());
            case OPEN -> { if (tooLate) store.failed(p.getId()); }   // a success after this still counts: FAILED → CAPTURED
        }
    }

    private void checkRefund(PaymentEntity p) {
        if (p.getGatewayRefundId() == null) {
            store.refundAccepted(p.getId(), gateway.refund(p.getGatewayOrderId()));
            log.info("Payment {}: refund requested ({})", p.getId(), p.getRefundReason());
        } else if (gateway.find(p.getGatewayOrderId()).filter(OrderState::refunded).isPresent()) {
            store.refunded(p.getId());
        }
    }
}
