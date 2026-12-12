--liquibase formatted sql

--changeset pjh:003-unread-tracking-add-last-seq-and-read-seq
ALTER TABLE trial ADD COLUMN last_seq BIGINT NOT NULL DEFAULT 0;
ALTER TABLE trial_member ADD COLUMN read_seq BIGINT NOT NULL DEFAULT 0;
--rollback ALTER TABLE trial_member DROP COLUMN read_seq;
--rollback ALTER TABLE trial DROP COLUMN last_seq;
