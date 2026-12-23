package com.pjh.confucius.auth;

/** 004-auth FR-006 — a wrong guess is rejected without revealing why (bad code, expired, or no such email). */
public class VerificationCodeInvalidException extends RuntimeException {

    public VerificationCodeInvalidException() {
        super("Verification code is invalid or expired");
    }
}
