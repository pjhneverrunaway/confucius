package com.pjh.confucius.trial.service.statement.dto;

import java.util.UUID;

public record SubmitStatementCommand(UUID trialId, UUID memberId, String content) {
}
