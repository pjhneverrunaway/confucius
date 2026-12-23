package com.pjh.confucius.auth.service.exception;

import com.pjh.confucius.platform.web.ApiException;
import org.springframework.http.HttpStatus;

/** 004-auth FR-006 — a wrong guess is rejected without revealing why (bad code, expired, or no such email). */
public class VerificationCodeInvalidException extends ApiException {

    public VerificationCodeInvalidException() {
        super(HttpStatus.BAD_REQUEST, "VERIFICATION_CODE_INVALID", "Verification code is invalid or expired");
    }
}
