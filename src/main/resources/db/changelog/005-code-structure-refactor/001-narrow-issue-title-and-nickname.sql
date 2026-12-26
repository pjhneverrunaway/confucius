--liquibase formatted sql

--changeset pjh:005-code-structure-refactor-narrow-issue-title-and-nickname
-- VARCHAR(255) on both columns was the generic default from
-- 001-trial-lifecycle's foundational migration, never a reasoned limit.
-- No backfill needed, no production data exists yet (same reasoning as
-- 004-auth/002-add-member-fk.sql).
ALTER TABLE trial ALTER COLUMN issue_title TYPE VARCHAR(50);
ALTER TABLE trial_member ALTER COLUMN nickname TYPE VARCHAR(16);
--rollback ALTER TABLE trial_member ALTER COLUMN nickname TYPE VARCHAR(255);
--rollback ALTER TABLE trial ALTER COLUMN issue_title TYPE VARCHAR(255);
