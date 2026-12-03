package com.pjh.confucius.member;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

/**
 * Trial-scoped participant (data-model.md TrialMember). Deliberately named
 * TrialMember, not Member, to stay distinct from a future platform-wide
 * Account/identity entity.
 */
@Entity
@Table(name = "trial_member")
@Getter
public class TrialMember {

    public enum Role {
        CREATOR,
        INVITEE
    }

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "trial_id", nullable = false)
    private UUID trialId;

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

    private TrialMember(UUID trialId, String nickname, Role role) {
        this.trialId = trialId;
        this.nickname = nickname;
        this.role = role;
        this.joinedAt = Instant.now();
    }

    public static TrialMember creator(UUID trialId, String nickname) {
        return new TrialMember(trialId, nickname, Role.CREATOR);
    }

    public static TrialMember invitee(UUID trialId, String nickname) {
        return new TrialMember(trialId, nickname, Role.INVITEE);
    }

    public void setReadyAt(Instant readyAt) {
        this.readyAt = readyAt;
    }
}
