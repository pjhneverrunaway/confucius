package com.pjh.confucius.trial.web.dto.trial;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record JoinTrialRequest(@NotBlank @Size(max = 16) String nickname) {
}
