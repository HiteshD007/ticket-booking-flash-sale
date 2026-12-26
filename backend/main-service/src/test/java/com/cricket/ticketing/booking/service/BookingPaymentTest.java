package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestData;
import com.cricket.ticketing.TestTokens;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** main-service's part of the saga: take the payment, or reject it so that it's refunded. Real commits. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BookingPaymentTest extends IntegrationTest {

    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    static final BigDecimal PRICE = new BigDecimal("1500.00");   // one LOWER seat

    @Autowired BookingService bookingService;
    @Autowired BookingWriter writer;
    @Autowired RabbitTemplate rabbit;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        TestData.resetBookings(jdbc, redis);
        jdbc.update("DELETE FROM outbox");
        jdbc.update("DELETE FROM processed_events");
    }

    @Test
    void paymentEventConfirmsTheBooking() {
        UUID booking = book(200), payment = UUID.randomUUID();
        rabbit.send("ticketing.events", "payment.captured", MessageBuilder
                .withBody("{\"paymentId\":\"%s\",\"bookingId\":\"%s\",\"amount\":1500.00,\"currency\":\"INR\"}".formatted(payment, booking).getBytes())
                .setMessageId(UUID.randomUUID().toString()).build());
        await().untilAsserted(() -> assertThat(status(booking)).isEqualTo("CONFIRMED"));
        assertThat(rejections()).isEmpty();
        // Everything the ticket needs is in the event.
        String event = jdbc.queryForObject("SELECT payload::text FROM outbox WHERE type = 'booking.confirmed'", String.class);
        assertThat(event).contains(booking.toString(), USER.toString(), " vs ", "row ", "1500.00", "\"startsAt\": \"20");
    }

    @Test
    void secondPaymentForTheSameBookingIsRejected() {
        UUID booking = book(201), first = UUID.randomUUID();
        writer.paymentCaptured(new PaymentCaptured(first, booking, PRICE, "INR"));
        writer.paymentCaptured(new PaymentCaptured(first, booking, PRICE, "INR"));   // the same one again: nothing to refund
        assertThat(rejections()).isEmpty();
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), booking, PRICE, "INR"));
        assertThat(rejections()).containsExactly("ALREADY_PAID");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox WHERE type = 'booking.confirmed'", Integer.class)).isEqualTo(1);
        assertThat(status(booking)).isEqualTo("CONFIRMED");
    }

    @Test
    void paidTooLateIsRejected() {
        UUID booking = book(202);
        jdbc.update("UPDATE bookings SET expires_at = now() - interval '1 second' WHERE id = ?", booking);
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), booking, PRICE, "INR"));
        assertThat(status(booking)).isEqualTo("EXPIRED");
        assertThat(rejections()).containsExactly("EXPIRED");
    }

    @Test
    void releasedWhilePayingIsRejected() {
        UUID booking = book(203);
        bookingService.release(USER, booking);
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), booking, PRICE, "INR"));
        assertThat(rejections()).containsExactly("EXPIRED");
    }

    @Test
    void seatsSoldToSomeoneElseIsRejected() {
        UUID booking = book(204);
        // Redis lost the hold and another booking got the seat (D-006).
        redis.delete("hold:{" + SEED_MATCH + "}:204");
        redis.delete("holds:{" + SEED_MATCH + "}");
        UUID other = bookingService.create(UUID.randomUUID(), new CreateBookingRequest(UUID.fromString(SEED_MATCH), List.of(204)), "o").booking().id();
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), other, PRICE, "INR"));
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), booking, PRICE, "INR"));
        assertThat(status(other)).isEqualTo("CONFIRMED");
        assertThat(status(booking)).isEqualTo("FAILED");
        assertThat(rejections()).containsExactly("SEATS_LOST");
    }

    @Test
    void wrongAmountDoesntConfirm() {
        UUID booking = book(205);
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), booking, new BigDecimal("1.00"), "INR"));
        assertThat(status(booking)).isEqualTo("PENDING_PAYMENT");
        assertThat(rejections()).containsExactly("WRONG_AMOUNT");
    }

    @Test
    void unknownBookingIsRejected() {
        writer.paymentCaptured(new PaymentCaptured(UUID.randomUUID(), UUID.randomUUID(), PRICE, "INR"));
        assertThat(rejections()).containsExactly("UNKNOWN_BOOKING");
    }

    @Test
    void payingChecksOwnerDeadlineAndPaymentService() {
        UUID booking = book(206);
        assertThat(pay(booking, UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(pay(booking, USER)).hasStatus(HttpStatus.SERVICE_UNAVAILABLE)   // nothing listens on that port in tests
                .bodyJson().extractingPath("$.code").isEqualTo("PAYMENT_UNAVAILABLE");
        jdbc.update("UPDATE bookings SET expires_at = now() + interval '1 minute' WHERE id = ?", booking);
        assertThat(pay(booking, USER)).hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.code").isEqualTo("PAYMENT_TOO_LATE");
        bookingService.release(USER, booking);
        assertThat(pay(booking, USER)).hasStatus(HttpStatus.CONFLICT).bodyJson().extractingPath("$.code").isEqualTo("BOOKING_NOT_PAYABLE");
    }

    private MvcTestResult pay(UUID booking, UUID user) {
        return mvc.post().uri("/api/v1/bookings/{id}/payments", booking).header("Authorization", TestTokens.user(user)).exchange();
    }

    private UUID book(int seat) {
        return bookingService.create(USER, new CreateBookingRequest(UUID.fromString(SEED_MATCH), List.of(seat)), UUID.randomUUID().toString()).booking().id();
    }

    private String status(UUID booking) { return jdbc.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, booking); }
    private List<String> rejections() { return jdbc.queryForList("SELECT payload->>'reason' FROM outbox WHERE type = 'booking.rejected'", String.class); }
}
