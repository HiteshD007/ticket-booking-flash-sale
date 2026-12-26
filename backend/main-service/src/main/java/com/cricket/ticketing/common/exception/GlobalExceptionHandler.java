package com.cricket.ticketing.common.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.List;
import java.util.Map;

/**
 * One error format for the whole API: RFC 9457 ProblemDetail (Content-Type application/problem+json).
 *
 *   { "type": "about:blank", "title": "Conflict", "status": 409, "detail": "Seat 42 is taken",
 *     "instance": "/api/v1/bookings", "code": "SEAT_TAKEN" }
 *
 * Why ProblemDetail over a custom {error, message} shape: it's a standard, Spring builds it natively,
 * and clients and tools already understand it. `code` is our one extension.
 *
 * Extends ResponseEntityExceptionHandler so Spring's own errors (bad JSON, 405, missing param, …)
 * use the same format instead of the default whitelabel error.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ProblemDetail handleApi(ApiException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(ex.getStatus(), ex.getMessage());
        pd.setProperty("code", ex.getCode());
        return pd;
    }

    /** A DB constraint fired (unique, check, FK). The DB is the last guard; don't leak SQL to the client. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail handleIntegrity(DataIntegrityViolationException ex) {
        log.warn("Constraint violation: {}", ex.getMostSpecificCause().getMessage());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The request conflicts with existing data");
        pd.setProperty("code", "CONSTRAINT_VIOLATION");
        return pd;
    }

    /**
     * Lost a concurrency race the code didn't turn into a domain error itself (optimistic version clash,
     * lock timeout, or Postgres killing one side of a deadlock). Retrying is safe, so 409, not 500.
     */
    @ExceptionHandler({OptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
    ProblemDetail handleConcurrency(RuntimeException ex) {
        log.info("Concurrent update: {}", ex.getMessage());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Someone else changed this at the same time; try again");
        pd.setProperty("code", "CONCURRENT_UPDATE");
        return pd;
    }

    /** No DB connection within 2 s: all are busy, or Postgres is down. Better a quick "try again" than a long queue. */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    ProblemDetail handleDatabaseBusy(RuntimeException ex) {
        log.warn("No database connection: {}", ex.toString());
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Too busy right now. Try again in a moment.");
        pd.setProperty("code", "DATABASE_BUSY");
        return pd;
    }

    /** Anything unexpected: log the full stack trace, return a generic 500 (never the exception message). */
    @ExceptionHandler(Exception.class)
    ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
        pd.setProperty("code", "INTERNAL_ERROR");
        return pd;
    }

    /** @Valid failed on a request body: 400 with one entry per bad field, so the UI can mark each input. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> Map.of(
                        "field", fe.getField(),
                        "message", fe.getDefaultMessage() == null ? "invalid" : fe.getDefaultMessage()))
                .toList();

        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        pd.setProperty("code", "VALIDATION_FAILED");
        pd.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(pd);
    }
}
