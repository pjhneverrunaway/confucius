package com.pjh.confucius.platform.web;

import org.springframework.http.HttpStatus;

/**
 * Base for exceptions that carry their own HTTP response shape, so
 * GlobalExceptionHandler can map any subclass to a response generically
 * instead of needing one @ExceptionHandler per exception type.
 *
 * <p>errorCode is deliberately separate from getMessage(): the message is
 * for logs/stack traces and may contain details not meant for the wire
 * (e.g. EmailAlreadyRegisteredException's message includes the actual
 * email address) — errorCode is the stable, machine-readable value
 * actually sent to the client in ErrorResponse.
 */
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;

    protected ApiException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
