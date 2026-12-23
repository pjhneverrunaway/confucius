package com.pjh.confucius.platform.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * One place for every controller's exception-to-response mapping, instead
 * of an @ExceptionHandler method per exception type repeated in each
 * controller. ApiException subclasses (AuthController's domain
 * exceptions, and anything else that adopts the same base going forward)
 * are handled generically via their own status/errorCode; the two Spring
 * Security exceptions below can't extend ApiException (they're
 * framework-owned), so they're mapped explicitly instead.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApiException(ApiException ex) {
        return ResponseEntity.status(ex.getStatus()).body(new ErrorResponse(ex.getErrorCode()));
    }

    /** 004-auth FR-009 — distinguishable from BadCredentialsException below, not a generic auth failure. */
    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<ErrorResponse> handleDisabled() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ErrorResponse("EMAIL_NOT_VERIFIED"));
    }

    /** 004-auth FR-010 — same code for both causes; never reveals which one it was. */
    @ExceptionHandler({BadCredentialsException.class, UsernameNotFoundException.class})
    public ResponseEntity<ErrorResponse> handleBadCredentials() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ErrorResponse("INVALID_CREDENTIALS"));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation() {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new ErrorResponse("VALIDATION_FAILED"));
    }
}
