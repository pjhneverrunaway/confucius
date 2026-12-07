package com.pjh.confucius.statement;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.pjh.confucius.trial.Trial;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

    /**
     * LAZY: a Statement never needs Trial's own columns, only its id.
     * JsonIgnore'd so a stray direct serialization never tries to pull a
     * lazy proxy across the wire — StatementService already maps to
     * StatementView for any real response, but this keeps the entity
     * itself safe either way.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "trial_id", nullable = false)
    @JsonIgnore
    private Trial trial;

    @Column(name = "member_id", nullable = false)
    private UUID memberId;

    @Column(nullable = false)
    private String content;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    protected Statement() {
    }

    private Statement(Trial trial, UUID memberId, String content) {
        this.trial = trial;
        this.memberId = memberId;
        this.content = content;
        this.submittedAt = Instant.now();
    }

    public static Statement create(Trial trial, UUID memberId, String content) {
        return new Statement(trial, memberId, content);
    }

    /** Safe on a lazy proxy — never triggers a DB fetch, see Trial field above. */
    public UUID getTrialId() {
        return trial.getId();
    }
}
