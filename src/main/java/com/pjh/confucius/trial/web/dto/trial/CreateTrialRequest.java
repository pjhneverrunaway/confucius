package com.pjh.confucius.trial.web.dto.trial;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTrialRequest(
        @NotBlank @Size(max = 50) String issueTitle, @NotBlank @Size(max = 16) String nickname) {
}
