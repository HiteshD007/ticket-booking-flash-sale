package com.cricket.ticketing.common.exception;

import org.springframework.http.HttpStatus;

/** 503: a dependency this operation can't do without is down (D-014, D-022). Retrying later can help. */
public class ServiceUnavailableException extends ApiException {

    public ServiceUnavailableException(String code, String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, code, message);
    }
}
