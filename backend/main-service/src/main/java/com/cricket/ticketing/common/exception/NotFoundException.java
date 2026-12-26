package com.cricket.ticketing.common.exception;

import org.springframework.http.HttpStatus;

/** 404: the resource doesn't exist. */
public class NotFoundException extends ApiException {

    public NotFoundException(String code, String message) {
        super(HttpStatus.NOT_FOUND, code, message);
    }

    /** e.g. NotFoundException.of("Match", id) → code MATCH_NOT_FOUND, "Match 1234 not found" */
    public static NotFoundException of(String resource, Object id) {
        return new NotFoundException(resource.toUpperCase() + "_NOT_FOUND", resource + " " + id + " not found");
    }
}
