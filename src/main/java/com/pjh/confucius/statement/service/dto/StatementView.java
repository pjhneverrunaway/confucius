package com.pjh.confucius.statement.service.dto;

import java.util.UUID;

public record StatementView(UUID memberId, String content) {
}
