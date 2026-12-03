package com.pjh.confucius.statement;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

/**
 * Distinct from chat (data-model.md Statement) — exactly one per
 * (trialId, memberId); neither statement is readable until both exist.
 */
@Entity
@Table(name = "statement")
@Getter
public class Statement {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "trial_id", nullable = false)
    private UUID trialId;

    @Column(name = "member_id", nullable = false)
    private UUID memberId;

    @Column(nullable = false)
    private String content;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    protected Statement() {
    }

    private Statement(UUID trialId, UUID memberId, String content) {
        this.trialId = trialId;
        this.memberId = memberId;
        this.content = content;
        this.submittedAt = Instant.now();
    }

    public static Statement create(UUID trialId, UUID memberId, String content) {
        return new Statement(trialId, memberId, content);
    }
}
