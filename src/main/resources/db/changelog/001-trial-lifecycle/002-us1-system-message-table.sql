--liquibase formatted sql

--changeset pjh:001-trial-lifecycle-system-message-table
CREATE TABLE system_message (
    id UUID NOT NULL PRIMARY KEY,
    trial_id UUID NOT NULL,
    seq BIGINT NOT NULL,
    type VARCHAR(32) NOT NULL,
    payload JSONB,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_system_message_trial_seq UNIQUE (trial_id, seq),
    CONSTRAINT fk_system_message_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE
);
--rollback DROP TABLE system_message;
