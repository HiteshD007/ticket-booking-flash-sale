package com.cricket.payment.gateway;

import org.springframework.http.HttpHeaders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** The external company that takes the money. An interface, so Razorpay can replace the fake without touching our flow (D-039). */
public interface PaymentGateway {

    record Order(String id, String checkoutUrl) { }

    enum OrderStatus { OPEN, PAID, FAILED, EXPIRED }

    record OrderState(OrderStatus status, String gatewayPaymentId, BigDecimal paidAmount, boolean refunded) { }

    enum EventType { PAID, FAILED, REFUNDED }

    /** @param paymentId our own id, which the gateway sends back */
    record WebhookEvent(EventType type, UUID paymentId, String gatewayPaymentId, BigDecimal amount) { }

    class InvalidSignatureException extends RuntimeException { }

    /** Same paymentId again → the same order, so a repeated call is harmless. */
    Order createOrder(UUID paymentId, UUID bookingId, BigDecimal amount, String currency, Instant payBy);

    /** Empty = the gateway doesn't know this order. */
    Optional<OrderState> find(String orderId);

    /** Everything that was paid. Same order again → the same refund. Returns the refund's id; done when the webhook says so. */
    String refund(String orderId);

    /** @param body the raw bytes: the signature covers exactly these, and re-written JSON would no longer match */
    WebhookEvent readWebhook(HttpHeaders headers, byte[] body) throws InvalidSignatureException;
}
