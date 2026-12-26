package com.cricket.ticketing.booking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Typed settings bound from `booking.*` in application.yaml (type-safe, validated at startup,
 * one place to look) instead of scattered @Value strings.
 *
 * @param holdDuration           R2: how long a checkout holds seats (D-010: longer than the gateway's 8-min payment timeout)
 * @param paymentMargin          no new payments in the last minutes of a hold, so a payment has time to be confirmed (D-010, D-040)
 * @param maxSeatsPerBooking     R1 / D-001
 * @param maxSeatsPerUserPerMatch R1 / D-001: counts PENDING (unexpired) + CONFIRMED bookings
 * @param expiryBatchSize        rows the sweeper expires per transaction (short transactions, short locks)
 */
@ConfigurationProperties("booking")
public record BookingProperties(
        @DefaultValue("10m") Duration holdDuration,
        @DefaultValue("2m") Duration paymentMargin,
        @DefaultValue("6") int maxSeatsPerBooking,
        @DefaultValue("6") int maxSeatsPerUserPerMatch,
        @DefaultValue("100") int expiryBatchSize) {
}
