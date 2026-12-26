package com.cricket.ticketing.common.exception;

import org.springframework.http.HttpStatus;

/** 409: the request is valid but clashes with the current state (seat taken, illegal status change). */
public class ConflictException extends ApiException {

    public ConflictException(String code, String message) {
        super(HttpStatus.CONFLICT, code, message);
    }
}
