package com.pjh.confucius.trial.web.dto;

import java.util.UUID;

public record CreateTrialResponse(UUID trialId, String inviteLink) {
}
