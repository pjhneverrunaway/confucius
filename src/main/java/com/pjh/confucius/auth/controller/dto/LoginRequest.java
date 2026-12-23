package com.pjh.confucius.auth.controller.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @NotBlank @Email String email,
        // No @Size here on purpose: that's a creation-time rule (RegisterRequest),
        // not something to re-enforce against whatever an existing account's
        // password already is.
        @NotBlank String password) {
}
