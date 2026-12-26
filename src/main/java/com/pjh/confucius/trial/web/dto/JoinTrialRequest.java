package com.pjh.confucius.trial.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record JoinTrialRequest(@NotBlank @Size(max = 255) String nickname) {
}
