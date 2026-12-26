package com.pjh.confucius.trial.domain.statement;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.pjh.confucius.trial.domain.trial.Trial;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Distinct from chat (data-model.md Statement) — exactly one per
 * (trialId, memberId); neither statement is readable until both exist.
 * Keyed by (trialId, memberId) directly, same pattern as TrialMember —
 * there is no reason for a Statement to need an identity beyond the
 * (trial, member) pair it already enforces uniqueness on.
 */
@Entity
@Table(name = "statement")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Statement {

    @EmbeddedId
    private StatementId id;

    /**
     * @MapsId("trialId"): trial_id is one physical column shared by both
     * this association's FK and the id.trialId component above (same
     * derived-identifier reasoning as TrialMember.trial). LAZY +
     * JsonIgnore so a stray direct serialization never tries to pull a
     * lazy proxy across the wire — StatementService already maps to
     * StatementView for any real response, but this keeps the entity
     * itself safe either way.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("trialId")
    @JoinColumn(name = "trial_id", nullable = false)
    @JsonIgnore
    private Trial trial;

    @Column(nullable = false)
    private String content;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    private Statement(Trial trial, UUID memberId, String content) {
        this.trial = trial;
        this.id = new StatementId(trial.getId(), memberId);
        this.content = content;
        this.submittedAt = Instant.now();
    }

    public static Statement create(Trial trial, UUID memberId, String content) {
        return new Statement(trial, memberId, content);
    }

    public UUID getTrialId() {
        return id.trialId();
    }

    public UUID getMemberId() {
        return id.memberId();
    }
}
