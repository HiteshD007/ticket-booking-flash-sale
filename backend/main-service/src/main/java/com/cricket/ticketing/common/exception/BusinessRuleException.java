package com.cricket.ticketing.common.exception;

import org.springframework.http.HttpStatus;

/**
 * 422: well-formed input that breaks a business rule (e.g. more than 6 seats, R1).
 * Not 400: 400 means the request itself is malformed (bad JSON, failed @Valid), which the handler
 * already covers.
 */
public class BusinessRuleException extends ApiException {

    public BusinessRuleException(String code, String message) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }
}
