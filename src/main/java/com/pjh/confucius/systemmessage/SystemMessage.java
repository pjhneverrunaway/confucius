package com.pjh.confucius.systemmessage;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * seq is per-trialId monotonic, assigned by SystemMessageService at insert
 * (data-model.md) — ordering must not rely on id (UUID) or createdAt
 * (clock-skew/tie risk).
 */
@Entity
@Table(name = "system_message")
@Getter
public class SystemMessage {

    public enum Type {
        MEMBER_JOINED,
        MEMBER_READY,
        TRIAL_STARTED,
        VERDICT_REQUESTED,
        VERDICT_CONSENT_PENDING,
        VERDICT_PRODUCED
    }

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "trial_id", nullable = false)
    private UUID trialId;

    @Column(nullable = false)
    private long seq;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected SystemMessage() {
    }

    private SystemMessage(UUID trialId, long seq, Type type, String payload) {
        this.trialId = trialId;
        this.seq = seq;
        this.type = type;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    public static SystemMessage create(UUID trialId, long seq, Type type, String payload) {
        return new SystemMessage(trialId, seq, type, payload);
    }
}
