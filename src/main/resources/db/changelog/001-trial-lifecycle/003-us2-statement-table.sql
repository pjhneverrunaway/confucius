--liquibase formatted sql

--changeset pjh:001-trial-lifecycle-statement-table
CREATE TABLE statement (
    id UUID NOT NULL PRIMARY KEY,
    trial_id UUID NOT NULL,
    member_id UUID NOT NULL,
    content TEXT NOT NULL,
    submitted_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_statement_trial_member UNIQUE (trial_id, member_id),
    CONSTRAINT fk_statement_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE,
    CONSTRAINT fk_statement_member FOREIGN KEY (trial_id, member_id) REFERENCES trial_member (trial_id, member_id) ON DELETE CASCADE
);
--rollback DROP TABLE statement;
