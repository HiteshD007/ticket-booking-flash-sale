package com.cricket.ticketing.common.exception;

import org.springframework.http.HttpStatus;

/** 410: it existed but is permanently over (e.g. the hold expired, D-010). Unlike 409, retrying can't help. */
public class GoneException extends ApiException {

    public GoneException(String code, String message) {
        super(HttpStatus.GONE, code, message);
    }
}
