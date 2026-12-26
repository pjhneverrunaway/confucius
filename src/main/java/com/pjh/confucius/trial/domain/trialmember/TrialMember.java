package com.pjh.confucius.trial.domain.trialmember;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.pjh.confucius.trial.domain.trial.Trial;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * Trial-scoped participant (data-model.md TrialMember). Keyed by
 * (trialId, memberId) — memberId is a client-supplied anonymous
 * identifier correlating the same real person across trials
 * (001-trial-lifecycle FR-019's one-ongoing-trial rule), still not a
 * platform Account: no login, no credentials, no server-side session.
 */
@Entity
@Table(name = "trial_member")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TrialMember {

    public enum Role {
        CREATOR,
        INVITEE
    }

    @EmbeddedId
    private TrialMemberId id;

    /**
     * @MapsId("trialId"): trial_id is one physical column shared by both
     * this association's FK and the id.trialId component above — without
     * @MapsId, JPA would try to map that same column twice (once per
     * attribute) and fail at startup with a duplicate-column mapping
     * error. This is what "derived identifier" means: the composite
     * key's trialId part isn't an independent value, it's always
     * whatever this association's target id is. LAZY + JsonIgnore for
     * the same reason as Statement.trial.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("trialId")
    @JoinColumn(name = "trial_id", nullable = false)
    @JsonIgnore
    private Trial trial;

    @Column(nullable = false)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "joined_at", nullable = false)
    private Instant joinedAt;

    /**
     * The highest seq this member has acknowledged seeing (data-model.md
     * TrialMember.readSeq) — written only via ReadSeqFlushScheduler's or
     * TrialDisconnectListener's idempotent advanceReadSeqIfGreater.
     */
    @Column(name = "read_seq", nullable = false)
    private long readSeq;

    private TrialMember(Trial trial, UUID memberId, String nickname, Role role) {
        this.trial = trial;
        this.id = new TrialMemberId(trial.getId(), memberId);
        this.nickname = nickname;
        this.role = role;
        this.joinedAt = Instant.now();
    }

    public static TrialMember creator(Trial trial, UUID memberId, String nickname) {
        return new TrialMember(trial, memberId, nickname, Role.CREATOR);
    }

    public static TrialMember invitee(Trial trial, UUID memberId, String nickname) {
        return new TrialMember(trial, memberId, nickname, Role.INVITEE);
    }

    public UUID getTrialId() {
        return id.trialId();
    }

    public UUID getMemberId() {
        return id.memberId();
    }

    public void setReadyAt(Instant readyAt) {
        this.readyAt = readyAt;
    }
}
