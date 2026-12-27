package com.pjh.confucius.trial.domain.trialmember;

import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record TrialMemberId(UUID trialId, UUID memberId) implements Serializable {
}
