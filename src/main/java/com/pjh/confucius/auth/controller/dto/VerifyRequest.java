package com.pjh.confucius.auth.controller.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerifyRequest(
        @NotBlank @Email String email,
        // 6-digit numeric: 004-auth research.md §7's verification-code format.
        @NotBlank @Pattern(regexp = "\\d{6}") String code) {
}
