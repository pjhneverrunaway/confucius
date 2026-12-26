-- NOT A LIQUIBASE CHANGELOG. Do not add this file to db.changelog-master.yaml
-- and do not give it a --changeset header — it will never run.
--
-- This is a hand-maintained reference showing each table's CURRENT shape,
-- i.e. the net effect of every changeset below applied in order. Liquibase
-- changesets are additive history (CREATE, then a later ALTER/DROP) and are
-- the only source of truth for what actually ran against any real database;
-- this file exists only so a reader can see "what does `trial_member` look
-- like today" without tracing every file that ever touched it.
--
-- Update this file in the same commit as any changeset that adds, alters, or
-- drops a table/column/constraint. If this file and the changesets ever
-- disagree, the changesets are right and this file is stale — fix it.
--
-- Changeset origin of every line is noted inline as [changelog-folder/file].


-- ============================================================
-- trial
-- ============================================================
-- [001-trial-lifecycle/001-foundational-trial-tables.sql] created the table.
-- [003-unread-tracking/002-add-last-seq-and-read-seq.sql] added last_seq.
-- [005-code-structure-refactor/001-narrow-issue-title-and-nickname.sql]
--   narrowed issue_title from VARCHAR(255) (an unreasoned default) to 50.
CREATE TABLE trial (
    id           UUID        NOT NULL PRIMARY KEY,
    issue_title  VARCHAR(50) NOT NULL,
    status       VARCHAR(32) NOT NULL,
    invite_token VARCHAR(255) NOT NULL,
    created_at   TIMESTAMP   NOT NULL,
    last_seq     BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uk_trial_invite_token UNIQUE (invite_token)
);


-- ============================================================
-- trial_member
-- ============================================================
-- [001-trial-lifecycle/001-foundational-trial-tables.sql] created the table.
--   member_id is a client-supplied anonymous identifier correlating the same
--   person across trials (001-trial-lifecycle FR-019), NOT a surrogate row id
--   — (trial_id, member_id) is the real primary key.
-- [003-unread-tracking/002-add-last-seq-and-read-seq.sql] added read_seq.
-- [004-auth/002-add-member-fk.sql] added fk_trial_member_member_id, once a
--   real `member` row existed for member_id to reference. No ON DELETE
--   clause — deleting a `member` row that still has a `trial_member` row
--   fails the FK (NO ACTION), it does not cascade.
-- [005-code-structure-refactor/001-narrow-issue-title-and-nickname.sql]
--   narrowed nickname from VARCHAR(255) (an unreasoned default) to 16.
CREATE TABLE trial_member (
    trial_id  UUID        NOT NULL,
    member_id UUID        NOT NULL,
    nickname  VARCHAR(16) NOT NULL,
    role      VARCHAR(32) NOT NULL,
    ready_at  TIMESTAMP,
    joined_at TIMESTAMP   NOT NULL,
    read_seq  BIGINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (trial_id, member_id),
    CONSTRAINT fk_trial_member_trial     FOREIGN KEY (trial_id)  REFERENCES trial (id)  ON DELETE CASCADE,
    CONSTRAINT fk_trial_member_member_id FOREIGN KEY (member_id) REFERENCES member (id)
);


-- ============================================================
-- statement
-- ============================================================
-- [001-trial-lifecycle/003-us2-statement-table.sql] created the table,
--   originally with a surrogate `id UUID PRIMARY KEY` and a separate
--   UNIQUE (trial_id, member_id) constraint.
-- [004-auth/002-add-member-fk.sql] added fk_statement_member_id, same
--   no-ON-DELETE-clause note as trial_member.member_id above.
-- [005-code-structure-refactor/002-statement-composite-key.sql] dropped
--   the unused surrogate `id` (nothing ever read it — no FK targeted it,
--   no code called getId()/findById on it) and uk_statement_trial_member,
--   making (trial_id, member_id) the primary key directly instead —
--   same shape trial_member already uses for the same reason.
CREATE TABLE statement (
    trial_id     UUID      NOT NULL,
    member_id    UUID      NOT NULL,
    content      TEXT      NOT NULL,
    submitted_at TIMESTAMP NOT NULL,
    PRIMARY KEY (trial_id, member_id),
    CONSTRAINT fk_statement_trial     FOREIGN KEY (trial_id)             REFERENCES trial (id)                        ON DELETE CASCADE,
    CONSTRAINT fk_statement_member    FOREIGN KEY (trial_id, member_id)  REFERENCES trial_member (trial_id, member_id) ON DELETE CASCADE,
    CONSTRAINT fk_statement_member_id FOREIGN KEY (member_id)            REFERENCES member (id)
);


-- ============================================================
-- outbox_event
-- ============================================================
-- [003-unread-tracking/003-outbox-event-table.sql] created the table.
-- Never altered since. Rows are written by SystemMessageService.append(...)
-- and relayed out by a Debezium CDC connector — nothing in this app ever
-- reads this table back.
CREATE TABLE outbox_event (
    id         UUID      NOT NULL PRIMARY KEY,
    trial_id   UUID      NOT NULL,
    payload    JSONB     NOT NULL,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_outbox_event_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE
);


-- ============================================================
-- member
-- ============================================================
-- [004-auth/001-member-table.sql] created the table. Never altered since.
--   verification_code is VARCHAR(6): 004-auth's 6-digit numeric code format
--   (matches VerifyRequest's @Pattern(regexp = "\\d{6}")).
CREATE TABLE member (
    id                            UUID         NOT NULL PRIMARY KEY,
    email                         VARCHAR(255) NOT NULL,
    password_hash                 VARCHAR(255) NOT NULL,
    verified_at                   TIMESTAMP,
    verification_code             VARCHAR(6),
    verification_code_expires_at  TIMESTAMP,
    credit                        INT          NOT NULL DEFAULT 0,
    last_awarded_at               TIMESTAMP,
    CONSTRAINT uk_member_email UNIQUE (email)
);


-- ============================================================
-- Removed tables (kept here so a grep for the name finds an explanation,
-- not silence)
-- ============================================================
-- system_message: created by [001-trial-lifecycle/002-us1-system-message-table.sql],
--   dropped by [003-unread-tracking/001-drop-system-message-table.sql].
--   Replaced by the outbox_event -> Debezium CDC -> Kafka Streams transcript
--   store pipeline (003-unread-tracking research.md) — system messages are no
--   longer Postgres rows at all.
