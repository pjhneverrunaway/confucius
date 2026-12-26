package com.pjh.confucius.trial.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTrialRequest(
        @NotBlank @Size(max = 255) String issueTitle, @NotBlank @Size(max = 255) String nickname) {
}
