package com.pjh.confucius.statement.domain;

import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record StatementId(UUID trialId, UUID memberId) implements Serializable {
}
