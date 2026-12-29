package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.booking.config.BookingProperties;
import com.cricket.ticketing.booking.dto.BookingResponse;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.booking.entity.BookingEntity;
import com.cricket.ticketing.booking.entity.BookingSeatEntity;
import com.cricket.ticketing.booking.repository.BookingRepository;
import com.cricket.ticketing.common.api.PageResponse;
import com.cricket.ticketing.booking.dto.PaymentLink;
import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.common.replica.FromReplica;
import com.cricket.ticketing.seat.dto.SeatInfo;
import com.cricket.ticketing.seat.service.SeatHoldService;
import com.cricket.ticketing.waitingroom.service.WaitingRoomService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Booking use cases. Not transactional itself for create(): it wraps BookingWriter's transaction so it
 * can recover from a lost idempotency race AFTER that transaction has rolled back.
 */
@Service
public class BookingService {

    public record Created(BookingResponse booking, boolean replayed) { }

    static final String CURRENCY = "INR";

    private final BookingWriter writer;
    private final BookingRepository bookings;
    private final SeatHoldService seatHolds;
    private final PaymentClient payments;
    private final WaitingRoomService waitingRoom;
    private final BookingProperties props;
    private final Clock clock;
    private final BookingMetrics metrics;

    BookingService(BookingWriter writer, BookingRepository bookings, SeatHoldService seatHolds, PaymentClient payments,
                   WaitingRoomService waitingRoom, BookingProperties props, Clock clock, BookingMetrics metrics) {
        this.writer = writer;
        this.bookings = bookings;
        this.seatHolds = seatHolds;
        this.payments = payments;
        this.waitingRoom = waitingRoom;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    public Created create(UUID userId, CreateBookingRequest req, String idempotencyKey) {
        return metrics.checkout(() -> create(userId, req, idempotencyKey, seatHolds.defaultStrategy()));
    }

    /** Package-private seam: the race/comparison tests pick the lock strategy per call. */
    Created create(UUID userId, CreateBookingRequest req, String idempotencyKey, String strategy) {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
            throw new BusinessRuleException("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be 1–64 characters");
        }
        String hash = RequestHasher.hash(req);
        // Before the transaction: a crowd without places mustn't use up the DB connections (D-045). A repeated request
        // still gets its booking, because the first one already gave the place back.
        if (!waitingRoom.mayShop(req.matchId(), userId)) {
            return new Created(toResponse(writer.findReplay(userId, idempotencyKey, hash).orElseThrow(waitingRoom::notAdmitted).booking()), true);
        }
        BookingWriter.CreateResult result;
        try {
            result = writer.create(userId, req, idempotencyKey, hash, strategy);
        } catch (DataIntegrityViolationException e) {
            // Same key sent twice at once for DIFFERENT matches (different advisory locks): the unique
            // constraint let one through. Ours rolled back; answer from the winner.
            if (!isIdempotencyClash(e)) throw e;
            result = writer.findReplay(userId, idempotencyKey, hash).orElseThrow(() -> e);
        }
        if (!result.replayed()) waitingRoom.finishedShopping(req.matchId(), userId);
        return new Created(toResponse(result.booking()), result.replayed());
    }

    @Transactional(readOnly = true)
    public BookingResponse get(UUID userId, UUID bookingId) {
        // Someone else's booking is "not found", not "forbidden": don't reveal that the id exists.
        return bookings.findById(bookingId)
                .filter(b -> b.getUserId().equals(userId))
                .map(this::toResponse)
                .orElseThrow(() -> NotFoundException.of("Booking", bookingId));
    }

    public void release(UUID userId, UUID bookingId) {
        writer.release(userId, bookingId);
    }

    /** F8: where the user can pay. Changes nothing here; the booking is confirmed when payment.captured arrives. */
    public PaymentLink startPayment(UUID userId, UUID bookingId, String accessToken) {
        // findById, not get(): no transaction, so no DB connection is held while payment-service works.
        BookingEntity b = bookings.findById(bookingId)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> NotFoundException.of("Booking", bookingId));
        Instant payBy = payBy(b);
        if (b.getStatus() != BookingEntity.Status.PENDING_PAYMENT) {
            throw new ConflictException("BOOKING_NOT_PAYABLE", "This booking is " + b.getStatus() + " and can't be paid");
        }
        if (!clock.instant().isBefore(payBy)) {
            throw new ConflictException("PAYMENT_TOO_LATE", "Too little time left to pay before the hold on your seats ends");
        }
        return payments.start(accessToken, new PaymentClient.StartPayment(bookingId, b.getTotalAmount(), CURRENCY, payBy));
    }

    /** F10: newest first. The first page comes from the primary: people look there for what they just booked (D-014). */
    @Transactional(readOnly = true)
    public PageResponse<BookingResponse> latestHistory(UUID userId, int size) {
        return history(userId, 0, size);
    }

    @FromReplica
    @Transactional(readOnly = true)
    public PageResponse<BookingResponse> olderHistory(UUID userId, int page, int size) {
        return history(userId, page, size);
    }

    /** Seats of the whole page load in one batch (@BatchSize) and are described in one query. */
    private PageResponse<BookingResponse> history(UUID userId, int page, int size) {
        Page<BookingEntity> result = bookings.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(page, size));
        List<UUID> allSeatIds = result.getContent().stream()
                .flatMap(b -> b.getSeats().stream()).map(BookingSeatEntity::getMatchSeatId).toList();
        Map<UUID, SeatInfo> info = seatHolds.describe(allSeatIds);
        return PageResponse.from(result, b -> toResponse(b, info));
    }

    private Instant payBy(BookingEntity b) { return b.getExpiresAt().minus(props.paymentMargin()); }

    private BookingResponse toResponse(BookingEntity b) {
        return toResponse(b, seatHolds.describe(b.getSeats().stream().map(BookingSeatEntity::getMatchSeatId).toList()));
    }

    private BookingResponse toResponse(BookingEntity b, Map<UUID, SeatInfo> info) {
        List<BookingResponse.Seat> seats = b.getSeats().stream()
                .map(s -> {
                    SeatInfo i = info.get(s.getMatchSeatId());
                    return new BookingResponse.Seat(i.seatIndex(), i.standName(), i.blockCode(), i.rowLabel(), i.seatNumber(), s.getPrice());
                })
                .sorted(Comparator.comparingInt(BookingResponse.Seat::seatIndex))
                .toList();
        return new BookingResponse(b.getId(), b.getMatchId(), b.getStatus(), b.getExpiresAt(), payBy(b), b.getTotalAmount(),
                b.getCreatedAt(), seats);
    }

    private static boolean isIdempotencyClash(DataIntegrityViolationException e) {
        String msg = e.getMostSpecificCause().getMessage();
        return msg != null && msg.contains("bookings_idempotency_uq");
    }
}
