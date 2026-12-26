package com.pjh.confucius.trial.domain.trial;

import com.pjh.confucius.trial.service.trial.exception.TrialConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Trial status is forward-only (data-model.md State Machine): no CANCELLED
 * value — cancel while WAITING_FOR_SECOND_MEMBER hard-deletes the row instead.
 */
@Entity
@Table(name = "trial")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Trial {

    public enum Status {
        WAITING_FOR_SECOND_MEMBER,
        WAITING_FOR_READY,
        STATEMENTS_PENDING,
        REVEALED,
        JUDGED
    }

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "issue_title", nullable = false)
    private String issueTitle;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "invite_token", nullable = false, unique = true)
    private String inviteToken;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * The highest seq ever recorded for this trial (data-model.md
     * Trial.lastSeq) — never decreases, written only via
     * LastSeqUpdateListener's idempotent advanceLastSeqIfGreater.
     */
    @Column(name = "last_seq", nullable = false)
    private long lastSeq;

    private Trial(String issueTitle, String inviteToken) {
        this.issueTitle = issueTitle;
        this.inviteToken = inviteToken;
        this.status = Status.WAITING_FOR_SECOND_MEMBER;
        this.createdAt = Instant.now();
    }

    public static Trial create(String issueTitle, String inviteToken) {
        return new Trial(issueTitle, inviteToken);
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public void assertCanAcceptNewMember(int currentMemberCount) {
        if (currentMemberCount >= 2) {
            throw new TrialConflictException("Trial already has two members");
        }
    }
}
