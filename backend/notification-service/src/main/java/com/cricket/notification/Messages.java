package com.cricket.notification;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** The events, as far as we need them, and the texts made from them. */
final class Messages {

    /** Carries everything the ticket shows, so we don't have to call main-service back (which might be down). */
    record BookingConfirmed(UUID bookingId, UUID userId, String match, String venue, Instant startsAt, List<String> seats, BigDecimal totalAmount) { }

    record PaymentRefunded(UUID paymentId, UUID bookingId, UUID userId, BigDecimal amount) { }

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a 'IST'", Locale.ENGLISH).withZone(ZoneId.of("Asia/Kolkata"));

    private Messages() { }

    static String ticket(BookingConfirmed b) {
        return """
                Your tickets are booked!
                %s
                %s, %s
                %s
                Paid: Rs %s. Booking: %s""".formatted(b.match(), b.venue(), WHEN.format(b.startsAt()), String.join("\n", b.seats()),
                b.totalAmount().toPlainString(), b.bookingId());
    }

    static String refund(PaymentRefunded r) {
        return "We refunded Rs %s for booking %s: the match was cancelled, or the booking couldn't be confirmed or was paid twice.".formatted(r.amount().toPlainString(), r.bookingId());
    }
}
