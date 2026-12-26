package com.cricket.payment;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Sent by main-service, never by the browser: the browser must not choose the amount. */
record StartPaymentRequest(@NotNull UUID bookingId, @NotNull @Positive BigDecimal amount,
                           @NotNull @Pattern(regexp = "[A-Z]{3}") String currency, @NotNull Instant payBy) {
}
