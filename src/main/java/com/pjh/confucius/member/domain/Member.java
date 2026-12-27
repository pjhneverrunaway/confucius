package com.pjh.confucius.member.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * The real, authenticated account behind what used to be a bare,
 * client-supplied memberId (data-model.md Member). id is freshly
 * server-generated at registration — there is no continuity guarantee
 * with pre-registration anonymous activity (spec.md Assumptions); from
 * registration onward it's the one stable identifier TrialMember/
 * Statement key off (004-auth FR-015).
 */
@Entity
@Table(name = "member")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Member {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verification_code")
    private String verificationCode;

    @Column(name = "verification_code_expires_at")
    private Instant verificationCodeExpiresAt;

    @Column(nullable = false)
    private int credit;

    @Column(name = "last_awarded_at")
    private Instant lastAwardedAt;

    private Member(String email, String passwordHash) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.credit = 0;
    }

    public static Member register(String email, String passwordHash) {
        return new Member(email, passwordHash);
    }

    public boolean isVerified() {
        return verifiedAt != null;
    }

    public void issueVerificationCode(String code, Instant expiresAt) {
        this.verificationCode = code;
        this.verificationCodeExpiresAt = expiresAt;
    }

    /** 004-auth FR-006: a wrong guess must not consume/invalidate the real code. */
    public boolean verificationCodeMatches(String code, Instant now) {
        return verificationCode != null
                && verificationCode.equals(code)
                && verificationCodeExpiresAt != null
                && now.isBefore(verificationCodeExpiresAt);
    }

    public void markVerified() {
        this.verifiedAt = Instant.now();
        this.verificationCode = null;
        this.verificationCodeExpiresAt = null;
    }
}
