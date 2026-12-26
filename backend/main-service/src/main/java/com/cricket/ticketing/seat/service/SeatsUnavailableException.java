package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.ConflictException;

/** 409: at least one requested seat is no longer AVAILABLE. Nothing was held (all-or-nothing, F6). */
public class SeatsUnavailableException extends ConflictException {

    public SeatsUnavailableException() {
        super("SEATS_UNAVAILABLE", "One or more selected seats were just taken. Pick other seats.");
    }
}
