--liquibase formatted sql

--changeset pjh:004-auth-member-table
-- data-model.md Member — id reuses the memberId UUID space (freshly
-- server-generated at registration, not adopted from any pre-existing
-- client-held value; see spec.md Assumptions).
CREATE TABLE member (
    id UUID NOT NULL PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    verified_at TIMESTAMP,
    verification_code VARCHAR(6),
    verification_code_expires_at TIMESTAMP,
    credit INT NOT NULL DEFAULT 0,
    last_awarded_at TIMESTAMP,
    CONSTRAINT uk_member_email UNIQUE (email)
);
--rollback DROP TABLE member;
