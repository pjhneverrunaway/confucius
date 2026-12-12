package com.pjh.confucius.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Transactional outbox (003-unread-tracking research.md §12): written in
 * the SAME @Transactional method as the triggering business change, so
 * the DB change and the eventual Kafka event can never diverge — a
 * Debezium CDC connector relays new rows to Kafka asynchronously,
 * entirely outside this transaction.
 */
@Entity
@Table(name = "outbox_event")
@Getter
public class OutboxEvent {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "trial_id", nullable = false)
    private UUID trialId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OutboxEvent() {
    }

    public OutboxEvent(UUID trialId, String payload) {
        this.trialId = trialId;
        this.payload = payload;
        this.createdAt = Instant.now();
    }
}
