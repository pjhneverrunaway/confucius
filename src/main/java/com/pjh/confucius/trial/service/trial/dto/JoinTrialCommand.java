package com.pjh.confucius.trial.service.trial.dto;

import java.util.UUID;

public record JoinTrialCommand(UUID trialId, UUID memberId, String inviteeNickname) {
}
