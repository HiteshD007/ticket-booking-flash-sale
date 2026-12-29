package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.common.exception.ApiException;
import com.cricket.ticketing.common.tx.TxCallbacks;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.function.Supplier;

/**
 * How the sale is going, for the dashboard. Tags hold only values from a short, fixed list: a match or user id would
 * create a new time series per id and fill Prometheus's memory.
 */
@Component
class BookingMetrics {

    private final MeterRegistry meters;

    BookingMetrics(MeterRegistry meters) { this.meters = meters; }

    /** Counts a checkout under its result: CREATED, REPLAYED, or the error code the user gets (SEATS_UNAVAILABLE, …). */
    BookingService.Created checkout(Supplier<BookingService.Created> work) {
        String result = "ERROR";
        try {
            BookingService.Created created = work.get();
            result = created.replayed() ? "REPLAYED" : "CREATED";
            return created;
        } catch (ApiException e) {
            result = e.getCode();
            throw e;
        } finally {
            meters.counter("booking.checkouts", "result", result).increment();
        }
    }

    /** After the commit: a rolled-back sale is no sale. For the exact numbers, ask the database (/stats). */
    void sold(int seats, BigDecimal amount) {
        TxCallbacks.afterCommit("Counting a sale", () -> {
            meters.counter("booking.seats.sold").increment(seats);
            meters.counter("booking.revenue", "currency", BookingService.CURRENCY).increment(amount.doubleValue());
        });
    }
}
