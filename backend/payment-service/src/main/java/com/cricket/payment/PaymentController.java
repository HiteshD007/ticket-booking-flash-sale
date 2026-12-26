package com.cricket.payment;

import com.cricket.payment.gateway.PaymentGateway;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
class PaymentController {

    record PaymentLink(UUID paymentId, String checkoutUrl, Instant payBy) { }

    record PaymentView(UUID id, PaymentEntity.Status status, BigDecimal amount, Instant createdAt) { }

    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

    private final PaymentService service;
    private final PaymentStore store;
    private final PaymentGateway gateway;

    PaymentController(PaymentService service, PaymentStore store, PaymentGateway gateway) {
        this.service = service;
        this.store = store;
        this.gateway = gateway;
    }

    /** The booking page uses this for "confirming", "declined" and "refunded". main-service keeps no copy of these states. */
    @GetMapping("/api/v1/payments")
    List<PaymentView> ofBooking(@AuthenticationPrincipal Jwt user, @RequestParam UUID bookingId) {
        return store.ofBooking(UUID.fromString(user.getSubject()), bookingId).stream()
                .map(p -> new PaymentView(p.getId(), p.getStatus(), p.getAmount(), p.getCreatedAt())).toList();
    }

    /** For main-service only; the API gateway has no route to /internal. */
    @PostMapping("/internal/payments")
    PaymentLink start(@AuthenticationPrincipal Jwt user, @Valid @RequestBody StartPaymentRequest req) {
        try {
            PaymentEntity p = service.start(UUID.fromString(user.getSubject()), req);
            return new PaymentLink(p.getId(), p.getCheckoutUrl(), p.getPayBy());
        } catch (RestClientException e) {
            log.warn("Payment gateway failed: {}", e.toString());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The payment gateway doesn't answer");
        }
    }

    /**
     * The only proof that somebody paid. Saves and answers at once; the slow part runs through RabbitMQ.
     * An error (500) makes the gateway send the webhook again.
     */
    @PostMapping("/api/v1/webhooks/payment")
    ResponseEntity<Void> webhook(@RequestHeader HttpHeaders headers, @RequestBody byte[] body) {
        try {
            service.webhook(gateway.readWebhook(headers, body));
            return ResponseEntity.ok().build();
        } catch (PaymentGateway.InvalidSignatureException e) {
            log.warn("Webhook with a wrong signature refused");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
    }
}
