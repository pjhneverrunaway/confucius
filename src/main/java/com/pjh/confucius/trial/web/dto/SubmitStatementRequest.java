package com.pjh.confucius.trial.web.dto;

import jakarta.validation.constraints.NotBlank;

public record SubmitStatementRequest(@NotBlank String content) {
}
