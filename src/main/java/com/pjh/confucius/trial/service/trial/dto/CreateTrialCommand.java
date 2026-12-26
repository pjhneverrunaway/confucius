package com.pjh.confucius.trial.service.trial.dto;

import java.util.UUID;

public record CreateTrialCommand(String issueTitle, UUID memberId, String creatorNickname) {
}
