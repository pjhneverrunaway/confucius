--liquibase formatted sql

--changeset pjh:003-unread-tracking-drop-system-message-table
DROP TABLE system_message;
--rollback CREATE TABLE system_message (
--rollback     id UUID NOT NULL PRIMARY KEY,
--rollback     trial_id UUID NOT NULL,
--rollback     seq BIGINT NOT NULL,
--rollback     type VARCHAR(32) NOT NULL,
--rollback     payload JSONB,
--rollback     created_at TIMESTAMP NOT NULL,
--rollback     CONSTRAINT uk_system_message_trial_seq UNIQUE (trial_id, seq),
--rollback     CONSTRAINT fk_system_message_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE
--rollback );
