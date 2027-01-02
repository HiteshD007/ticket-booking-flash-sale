package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.TestData;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.match.service.MatchAdminService;
import com.cricket.ticketing.match.service.TopMatchesService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** D-067: a cancelled match ends every booking, and everyone who paid is refunded exactly once. Real commits. */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MatchCancellationTest extends IntegrationTest {

    static final UUID MATCH = UUID.fromString(SEED_MATCH);
    static final BigDecimal PRICE = new BigDecimal("1500.00");

    @Autowired MatchAdminService admin;
    @Autowired BookingService bookingService;
    @Autowired BookingWriter writer;
    @Autowired TopMatchesService topMatches;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    @AfterEach
    void cleanUp() {
        TestData.resetBookings(jdbc, redis);
        jdbc.update("DELETE FROM outbox");
        jdbc.update("UPDATE matches SET status = 'SCHEDULED' WHERE id = ?", MATCH);
    }

    @Test
    void paidBookingsAreRefundedAndSeatsGoBack() {
        UUID paid = book(300), payment = UUID.randomUUID(), unpaid = book(301);
        writer.paymentCaptured(new PaymentCaptured(payment, paid, PRICE, "INR"));
        assertThat(writer.cancelBatch()).as("the match is still on").isZero();
        assertThat(topMatches.top(5)).hasSize(1);

        admin.cancel(MATCH);
        assertThat(writer.cancelBatch()).isEqualTo(2);
        assertThat(writer.cancelBatch()).as("nothing left").isZero();

        assertThat(List.of(status(paid), status(unpaid))).containsOnly("CANCELLED");
        assertThat(refunds()).containsExactly(payment + " MATCH_CANCELLED");   // only the paid one
        assertThat(jdbc.queryForObject("SELECT count(*) FROM match_seats WHERE match_id = ? AND status <> 'AVAILABLE'", Integer.class, MATCH)).isZero();
        assertThat(redis.keys("hold:*")).isEmpty();
        assertThat(topMatches.top(5)).isEmpty();
    }

    @Test
    void moneyThatArrivesAfterTheCancellationIsRefunded() {
        UUID booking = book(302), payment = UUID.randomUUID();
        admin.cancel(MATCH);
        writer.cancelBatch();
        writer.paymentCaptured(new PaymentCaptured(payment, booking, PRICE, "INR"));
        assertThat(status(booking)).isEqualTo("CANCELLED");
        assertThat(refunds()).containsExactly(payment + " MATCH_CANCELLED");
    }

    @Test
    void moneyThatArrivesBeforeTheBatchIsRefundedOnce() {
        UUID booking = book(303), payment = UUID.randomUUID();
        admin.cancel(MATCH);
        writer.paymentCaptured(new PaymentCaptured(payment, booking, PRICE, "INR"));   // may still confirm …
        writer.cancelBatch();                                                          // … and is then undone
        assertThat(status(booking)).isEqualTo("CANCELLED");
        assertThat(refunds()).containsExactly(payment + " MATCH_CANCELLED");
    }

    @Test
    void cancelledMatchTakesNoCheckouts() {
        admin.cancel(MATCH);
        assertThatThrownBy(() -> book(304)).extracting("code").isEqualTo("MATCH_NOT_BOOKABLE");
    }

    /** A checkout that isn't committed yet must still stop a delete, or the admin would see "never booked". */
    @Test
    void deleteWaitsForARunningCheckout() {
        CompletableFuture<Void> delete = tx.execute(s -> {
            book(305);   // joins this transaction: the booking exists, but nobody else sees it
            var running = CompletableFuture.runAsync(() -> admin.delete(MATCH));
            assertThatThrownBy(() -> running.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);
            return running;
        });
        assertThatThrownBy(delete::join).cause().extracting("code").isEqualTo("MATCH_HAS_BOOKINGS");
    }

    private UUID book(int seat) {
        return bookingService.create(UUID.randomUUID(), new CreateBookingRequest(MATCH, List.of(seat)), UUID.randomUUID().toString()).booking().id();
    }

    private String status(UUID booking) { return jdbc.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, booking); }
    private List<String> refunds() { return jdbc.queryForList("SELECT concat(payload->>'paymentId', ' ', payload->>'reason') FROM outbox WHERE type = 'booking.rejected'", String.class); }
}
