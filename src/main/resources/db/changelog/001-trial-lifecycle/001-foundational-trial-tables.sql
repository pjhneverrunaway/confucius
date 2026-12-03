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
CREATE TABLE trial_member (
    id UUID NOT NULL PRIMARY KEY,
    trial_id UUID NOT NULL,
    nickname VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL,
    ready_at TIMESTAMP,
    joined_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_trial_member_trial FOREIGN KEY (trial_id) REFERENCES trial (id) ON DELETE CASCADE
);
--rollback DROP TABLE trial_member;
