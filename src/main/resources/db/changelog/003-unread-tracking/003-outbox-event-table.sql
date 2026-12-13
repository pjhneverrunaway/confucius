--liquibase formatted sql

--changeset pjh:003-unread-tracking-outbox-event-table
CREATE TABLE outbox_event (
    id UUID NOT NULL PRIMARY KEY,
    trial_id UUID NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_outbox_event_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE
);
--rollback DROP TABLE outbox_event;
