package com.pjh.confucius.member;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

/**
 * Trial-scoped participant (data-model.md TrialMember). Keyed by
 * (trialId, memberId) — memberId is a client-supplied anonymous
 * identifier correlating the same real person across trials (FR-019's
 * one-ongoing-trial rule), still not a platform Account: no login, no
 * credentials, no server-side session.
 */
@Entity
@Table(name = "trial_member")
@Getter
public class TrialMember {

    public enum Role {
        CREATOR,
        INVITEE
    }

    @EmbeddedId
    private TrialMemberId id;

    @Column(nullable = false)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "joined_at", nullable = false)
    private Instant joinedAt;

    protected TrialMember() {
    }

    private TrialMember(UUID trialId, UUID memberId, String nickname, Role role) {
        this.id = new TrialMemberId(trialId, memberId);
        this.nickname = nickname;
        this.role = role;
        this.joinedAt = Instant.now();
    }

    public static TrialMember creator(UUID trialId, UUID memberId, String nickname) {
        return new TrialMember(trialId, memberId, nickname, Role.CREATOR);
    }

    public static TrialMember invitee(UUID trialId, UUID memberId, String nickname) {
        return new TrialMember(trialId, memberId, nickname, Role.INVITEE);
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
