package com.cricket.auth.error;

import org.springframework.http.HttpStatus;

/** An expected, client-facing error; `code` is stable, the message isn't (D-016). */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
}
