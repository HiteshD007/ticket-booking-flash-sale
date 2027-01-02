package com.cricket.ticketing.booking.service;

import com.cricket.messaging.Outbox;
import com.cricket.ticketing.booking.config.BookingProperties;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.booking.entity.BookingEntity;
import com.cricket.ticketing.booking.entity.BookingSeatEntity;
import com.cricket.ticketing.booking.repository.BookedSeatRow;
import com.cricket.ticketing.booking.repository.BookingRepository;
import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.match.dto.MatchDetailResponse;
import com.cricket.ticketing.match.service.MatchService;
import com.cricket.ticketing.match.service.SalePricingService;
import com.cricket.ticketing.match.service.SalePricingService.SeatRef;
import com.cricket.ticketing.match.service.TopMatchesService;
import com.cricket.ticketing.seat.dto.HeldSeat;
import com.cricket.ticketing.seat.dto.SeatInfo;
import com.cricket.ticketing.seat.service.SeatHoldService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The transactional half of booking. Separate bean from BookingService on purpose: @Transactional works
 * through a Spring proxy, so BookingService must call these methods through the proxy (another bean).
 * A this.method() call inside one class would skip the proxy and run with NO transaction (self-invocation trap).
 */
@Service
class BookingWriter {

    record CreateResult(BookingEntity booking, boolean replayed) { }

    private final BookingRepository bookings;
    private final MatchService matchService;
    private final SalePricingService pricing;
    private final SeatHoldService seatHolds;
    private final TopMatchesService topMatches;
    private final Outbox outbox;
    private final BookingProperties props;
    private final Clock clock;
    private final BookingMetrics metrics;

    BookingWriter(BookingRepository bookings, MatchService matchService, SalePricingService pricing,
                  SeatHoldService seatHolds, TopMatchesService topMatches, Outbox outbox, BookingProperties props, Clock clock, BookingMetrics metrics) {
        this.bookings = bookings;
        this.matchService = matchService;
        this.pricing = pricing;
        this.seatHolds = seatHolds;
        this.topMatches = topMatches;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    /**
     * Checkout (F6): one transaction = booking row + all seat holds + price snapshot. Any failure rolls
     * back everything (Redis holds through a compensating release), so there's never a hold without a booking or a booking without its seats (D-010).
     */
    @Transactional
    CreateResult create(UUID userId, CreateBookingRequest req, String idempotencyKey, String requestHash, String strategy) {
        List<Integer> seatIndexes = req.seatIndexes().stream().distinct().sorted().toList();
        if (seatIndexes.size() > props.maxSeatsPerBooking()) {
            throw new BusinessRuleException("SEAT_LIMIT", "At most " + props.maxSeatsPerBooking() + " seats per booking");
        }

        // From here until commit, this user's other checkouts for this match wait (see lockUserMatch).
        bookings.lockUserMatch(userId + ":" + req.matchId());

        // Idempotency: checked after the lock, so a parallel duplicate sees the first one's committed booking.
        Optional<BookingEntity> existing = bookings.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        matchService.requireBookable(req.matchId());   // D-021
        Instant now = clock.instant();
        long alreadyHeld = bookings.countActiveSeats(userId, req.matchId(), now);
        if (alreadyHeld + seatIndexes.size() > props.maxSeatsPerUserPerMatch()) {
            throw new BusinessRuleException("USER_SEAT_LIMIT",
                    "At most " + props.maxSeatsPerUserPerMatch() + " seats per user per match; you already have " + alreadyHeld);
        }

        // saveAndFlush: the INSERT runs now, so (1) the seats' booking_id FK has a row to point at and
        // (2) an idempotency-key clash fails here, before any seat is touched.
        BookingEntity booking = bookings.saveAndFlush(new BookingEntity(userId, req.matchId(),
                now.plus(props.holdDuration()), idempotencyKey, requestHash));

        List<HeldSeat> held = seatHolds.hold(strategy, req.matchId(), seatIndexes, booking.getId(), booking.getExpiresAt());   // 409 if any taken

        // Price at checkout time, snapshotted on booking_seats: later price/sale changes don't affect it.
        Map<Integer, BigDecimal> prices = pricing.priceSeats(req.matchId(),
                held.stream().map(h -> new SeatRef(h.seatIndex(), h.blockId())).toList());
        held.forEach(h -> booking.addSeat(h.matchSeatId(), prices.get(h.seatIndex())));
        return new CreateResult(booking, false);
    }

    @Transactional(readOnly = true)
    Optional<CreateResult> findReplay(UUID userId, String idempotencyKey, String requestHash) {
        return bookings.findByUserIdAndIdempotencyKey(userId, idempotencyKey).map(b -> replay(b, requestHash));
    }

    private static CreateResult replay(BookingEntity existing, String requestHash) {
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new BusinessRuleException("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different request");
        }
        existing.getSeats().size();   // load seats inside the transaction (open-in-view is off)
        return new CreateResult(existing, true);
    }

    /** User leaves checkout: free the seats now instead of waiting for expiry. Idempotent. */
    @Transactional
    void release(UUID userId, UUID bookingId) {
        BookingEntity b = bookings.findByIdForUpdate(bookingId)
                .filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> NotFoundException.of("Booking", bookingId));
        switch (b.getStatus()) {
            case PENDING_PAYMENT -> {
                b.expire();
                seatHolds.release(seatIds(b));
            }
            case EXPIRED, FAILED -> { /* already released: releasing twice is fine */ }
            case CONFIRMED, CANCELLED -> throw new ConflictException("BOOKING_NOT_RELEASABLE",
                    "A " + b.getStatus() + " booking can't be released; cancel it instead");
        }
    }

    enum RejectReason { UNKNOWN_BOOKING, WRONG_AMOUNT, ALREADY_PAID, EXPIRED, SEATS_LOST, MATCH_CANCELLED }

    /** For payment-service, which then refunds. */
    record BookingRejected(UUID bookingId, UUID paymentId, RejectReason reason) { }

    /** For notification-service. Complete, so it never has to ask back. */
    record BookingConfirmed(UUID bookingId, UUID userId, UUID paymentId, String match, String venue, Instant startsAt,
                            List<String> seats, BigDecimal totalAmount) { }

    /**
     * Saga step 2: the money is there. Either the booking takes it (booking.confirmed → ticket), or a
     * booking.rejected event sends it back. The event is saved in this transaction, so a payment can't be left without an outcome.
     */
    @Transactional
    void paymentCaptured(PaymentCaptured payment) {
        Optional<BookingEntity> found = bookings.findByIdForUpdate(payment.bookingId());
        RejectReason problem = found.map(b -> settle(b, payment)).orElse(Optional.of(RejectReason.UNKNOWN_BOOKING)).orElse(null);
        if (problem != null) {
            outbox.publish("booking.rejected", new BookingRejected(payment.bookingId(), payment.paymentId(), problem));
        }
    }

    /** Empty = this payment is the one that counts. */
    private Optional<RejectReason> settle(BookingEntity b, PaymentCaptured payment) {
        if (payment.paymentId().equals(b.getPaymentId())) return Optional.empty();   // the same payment reported again
        // Our own price decides, not the amount that travelled through the browser, the gateway and payment-service.
        if (b.getTotalAmount().compareTo(payment.amount()) != 0 || !BookingService.CURRENCY.equals(payment.currency())) {
            return Optional.of(RejectReason.WRONG_AMOUNT);
        }
        if (b.getStatus() == BookingEntity.Status.CONFIRMED) return Optional.of(RejectReason.ALREADY_PAID);
        return switch (confirm(b, payment.paymentId())) {
            case CONFIRMED -> {
                outbox.publish("booking.confirmed", confirmedEvent(b));
                yield Optional.empty();
            }
            case FAILED -> Optional.of(RejectReason.SEATS_LOST);
            case CANCELLED -> Optional.of(RejectReason.MATCH_CANCELLED);   // paid while the match was being cancelled
            default -> Optional.of(RejectReason.EXPIRED);   // also released by the user while paying
        };
    }

    private BookingConfirmed confirmedEvent(BookingEntity b) {
        MatchDetailResponse match = matchService.detail(b.getMatchId());
        List<String> seats = seatHolds.describe(b.getSeats().stream().map(BookingSeatEntity::getMatchSeatId).toList()).values().stream()
                .sorted(Comparator.comparingInt(SeatInfo::seatIndex))
                .map(s -> "%s, block %s, row %s, seat %d".formatted(s.standName(), s.blockCode(), s.rowLabel(), s.seatNumber()))
                .toList();
        return new BookingConfirmed(b.getId(), b.getUserId(), b.getPaymentId(), match.homeTeam() + " vs " + match.awayTeam(),
                match.stadium().name(), match.startsAt(), seats, b.getTotalAmount());
    }

    /**
     * Seats → BOOKED. D-010: a hold that has
     * expired can't be confirmed, even if the sweeper hasn't run yet. D-006: if Postgres can't
     * give this booking every seat (Redis lost the hold and someone else confirmed first), it FAILS and gets refunded.
     * Returns the final status. Idempotent: confirming a confirmed booking is a no-op.
     */
    @Transactional   // without a payment: only tests call this one
    BookingEntity.Status confirm(UUID bookingId) {
        return confirm(bookings.findByIdForUpdate(bookingId)
                .orElseThrow(() -> NotFoundException.of("Booking", bookingId)), null);
    }

    private BookingEntity.Status confirm(BookingEntity b, UUID paymentId) {
        if (b.getStatus() != BookingEntity.Status.PENDING_PAYMENT) {
            return b.getStatus();
        }
        if (b.isExpiredAt(clock.instant())) {
            b.expire();
            seatHolds.release(seatIds(b));
            return b.getStatus();
        }
        if (seatHolds.confirm(b.getId(), seatIds(b).get(b.getId()))) {
            b.confirm(paymentId);
            topMatches.recordSold(b.getMatchId(), b.getSeats().size());
            metrics.sold(b.getSeats().size(), b.getTotalAmount());
        } else {
            b.fail();
            seatHolds.release(seatIds(b));
        }
        return b.getStatus();
    }

    /** One sweeper batch: expire + release. Short transaction, so row locks are held briefly. */
    @Transactional
    int expireBatch() {
        Instant now = clock.instant();
        List<UUID> ids = bookings.lockExpiredIds(now, props.expiryBatchSize());
        if (ids.isEmpty()) return 0;
        bookings.markExpired(ids, now);
        seatHolds.release(bookings.findSeatIds(ids).stream().collect(Collectors.groupingBy(
                BookedSeatRow::bookingId, Collectors.mapping(BookedSeatRow::matchSeatId, Collectors.toList()))));
        return ids.size();
    }

    /**
     * One batch of bookings whose match was cancelled (D-067). Paid ones send their payment back with the same event
     * as a payment that couldn't be used, so payment-service needs no new code. The refund is always the full amount.
     */
    @Transactional
    int cancelBatch() {
        List<UUID> ids = bookings.lockLiveOfCancelledMatches(props.expiryBatchSize());
        if (ids.isEmpty()) return 0;
        Map<UUID, List<UUID>> seats = new HashMap<>();
        for (BookingEntity b : bookings.findAllById(ids)) {
            if (b.getPaymentId() != null) {
                outbox.publish("booking.rejected", new BookingRejected(b.getId(), b.getPaymentId(), RejectReason.MATCH_CANCELLED));
            }
            b.matchCancelled();
            seats.putAll(seatIds(b));
        }
        seatHolds.cancel(seats);
        return ids.size();
    }

    private static Map<UUID, List<UUID>> seatIds(BookingEntity b) {
        return Map.of(b.getId(), b.getSeats().stream().map(BookingSeatEntity::getMatchSeatId).toList());
    }
}
