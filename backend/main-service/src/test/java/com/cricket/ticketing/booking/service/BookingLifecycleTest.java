package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.IntegrationTest;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.booking.entity.BookingEntity.Status;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Confirm and expiry, called directly. With payments: BookingPaymentTest. */
class BookingLifecycleTest extends IntegrationTest {

    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    static final UUID MATCH = UUID.fromString(SEED_MATCH);

    @Autowired BookingService bookingService;
    @Autowired BookingWriter writer;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    @Test
    void confirmTurnsHeldSeatsIntoBooked() {
        UUID id = book(List.of(100, 101));
        assertThat(writer.confirm(id)).isEqualTo(Status.CONFIRMED);
        assertThat(seatStatuses(id)).containsOnly("BOOKED");
        assertThat(writer.confirm(id)).isEqualTo(Status.CONFIRMED);   // idempotent (duplicate webhook)
    }

    @Test
    void expiredHoldCannotBeConfirmed() {
        UUID id = book(List.of(110));
        expireNow(id);
        assertThat(writer.confirm(id)).isEqualTo(Status.EXPIRED);   // D-010: late payer never takes the seat
        assertThat(seatStatuses(id)).isEmpty();                            // seat released (booking_id cleared)
    }

    @Test
    void sweeperExpiresAndReleases() {
        UUID id = book(List.of(120, 121));
        expireNow(id);
        assertThat(writer.expireBatch()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, id)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM match_seats ms JOIN seats s ON s.id = ms.seat_id "
                        + "WHERE ms.match_id = ? AND s.seat_index IN (120, 121) AND ms.status = 'AVAILABLE'",
                Integer.class, MATCH)).isEqualTo(2);
        assertThat(writer.expireBatch()).isZero();
    }

    private UUID book(List<Integer> seats) {
        return bookingService.create(USER, new CreateBookingRequest(MATCH, seats), UUID.randomUUID().toString())
                .booking().id();
    }

    /** Moves expires_at into the past. flush + clear so Hibernate re-reads the row instead of its cached copy. */
    private void expireNow(UUID bookingId) {
        em.flush();
        em.clear();
        jdbc.update("UPDATE bookings SET expires_at = now() - interval '1 second' WHERE id = ?", bookingId);
    }

    private List<String> seatStatuses(UUID bookingId) {
        return jdbc.queryForList("SELECT status FROM match_seats WHERE booking_id = ?", String.class, bookingId);
    }
}
