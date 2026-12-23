package com.pjh.confucius.auth.controller.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email String email,
        // 8 chars: spec.md Assumptions' stated baseline for this phase — not strength rules, just a floor.
        @NotBlank @Size(min = 8) String password) {
}
