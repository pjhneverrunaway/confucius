--liquibase formatted sql

--changeset pjh:001-trial-lifecycle-trial-table
CREATE TABLE trial (
    id UUID NOT NULL PRIMARY KEY,
    issue_title VARCHAR(255) NOT NULL,
    status VARCHAR(32) NOT NULL,
    invite_token VARCHAR(255) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_trial_invite_token UNIQUE (invite_token)
);
--rollback DROP TABLE trial;

--changeset pjh:001-trial-lifecycle-trial-member-table
-- memberId is a client-supplied anonymous identifier, not a surrogate row
-- id (data-model.md TrialMember) — (trial_id, member_id) is the real key,
-- enforcing FR-019's one-row-per-member-per-trial shape directly.
CREATE TABLE trial_member (
    trial_id UUID NOT NULL,
    member_id UUID NOT NULL,
    nickname VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL,
    ready_at TIMESTAMP,
    joined_at TIMESTAMP NOT NULL,
    PRIMARY KEY (trial_id, member_id),
    CONSTRAINT fk_trial_member_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE
);
--rollback DROP TABLE trial_member;
