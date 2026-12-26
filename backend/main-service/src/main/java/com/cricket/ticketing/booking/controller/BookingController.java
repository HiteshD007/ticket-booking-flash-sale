package com.cricket.ticketing.booking.controller;

import com.cricket.ticketing.booking.dto.BookingResponse;
import com.cricket.ticketing.booking.dto.CreateBookingRequest;
import com.cricket.ticketing.booking.dto.PaymentLink;
import com.cricket.ticketing.booking.service.BookingService;
import com.cricket.ticketing.common.security.CurrentUserId;
import com.cricket.ticketing.common.api.PageResponse;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class BookingController {

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    /**
     * Checkout: holds the seats for 10 min and creates a PENDING_PAYMENT booking.
     * 201 = created · 200 + Idempotent-Replayed: true = same key seen before, same booking returned
     * · 409 SEATS_UNAVAILABLE · 422 SEAT_LIMIT / USER_SEAT_LIMIT / IDEMPOTENCY_KEY_REUSED.
     */
    @PostMapping("/bookings")
    public ResponseEntity<BookingResponse> create(@CurrentUserId UUID userId,
                                                  @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                  @Valid @RequestBody CreateBookingRequest req) {
        BookingService.Created result = bookingService.create(userId, req, idempotencyKey);
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(result.booking());
    }

    /** Polled by the UI after the payment redirect (status) and used for the countdown (expiresAt). */
    @GetMapping("/bookings/{bookingId}")
    public BookingResponse get(@CurrentUserId UUID userId, @PathVariable UUID bookingId) {
        return bookingService.get(userId, bookingId);
    }

    /**
     * Pay: send the browser to checkoutUrl, then poll the booking. Asking twice returns the same open payment.
     * 409 BOOKING_NOT_PAYABLE / PAYMENT_TOO_LATE · 503 PAYMENT_UNAVAILABLE.
     */
    @PostMapping("/bookings/{bookingId}/payments")
    public PaymentLink pay(@CurrentUserId UUID userId, @PathVariable UUID bookingId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt token) {
        return bookingService.startPayment(userId, bookingId, token.getTokenValue());
    }

    /** User leaves checkout → seats freed now. 204 also when already released (idempotent). */
    @PostMapping("/bookings/{bookingId}/release")
    public ResponseEntity<Void> release(@CurrentUserId UUID userId, @PathVariable UUID bookingId) {
        bookingService.release(userId, bookingId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/bookings")
    public PageResponse<BookingResponse> history(@CurrentUserId UUID userId,
                                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return page == 0 ? bookingService.latestHistory(userId, size) : bookingService.olderHistory(userId, page, size);
    }
}
