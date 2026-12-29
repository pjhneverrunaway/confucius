package com.pjh.confucius.chat.transcript.model;

/**
 * Extracted from the now-deleted SystemMessage JPA entity so this
 * domain vocabulary survives the Postgres-to-Kafka cutover
 * (003-unread-tracking T008) — still used by SystemMessageEntry,
 * SystemMessageRequested, and every append() call site, just no longer
 * tied to a persisted row.
 */
public enum SystemMessageType {
    MEMBER_JOINED,
    MEMBER_READY,
    TRIAL_STARTED,
    VERDICT_REQUESTED,
    VERDICT_CONSENT_PENDING,
    VERDICT_PRODUCED,
    STATEMENT_SUBMITTED,
    STATEMENTS_REVEALED
}
