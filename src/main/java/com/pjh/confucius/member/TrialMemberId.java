package com.pjh.confucius.member;

import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record TrialMemberId(UUID trialId, UUID memberId) implements Serializable {
}
