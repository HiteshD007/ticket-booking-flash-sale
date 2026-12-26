package com.cricket.ticketing.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Base for every expected, client-facing error. GlobalExceptionHandler turns it into a ProblemDetail
 * with this status and code.
 *
 * Domain exceptions stay in their own feature and extend one of the subclasses here (D-011),
 * e.g. booking/SeatTakenException extends ConflictException.
 *
 * Unchecked (RuntimeException), as in TS: callers aren't forced to catch it, it just bubbles to the handler.
 */
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;   // stable, machine-readable (e.g. "SEAT_TAKEN"); the UI switches on this, not on the message

    protected ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
}
