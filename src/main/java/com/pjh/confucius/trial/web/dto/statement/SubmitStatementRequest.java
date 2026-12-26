package com.pjh.confucius.trial.web.dto.statement;

import jakarta.validation.constraints.NotBlank;

public record SubmitStatementRequest(@NotBlank String content) {
}
