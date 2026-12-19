--liquibase formatted sql

--changeset pjh:004-auth-add-member-fk
-- research.md §11 — member_id now has something real to reference; no
-- backfill needed, no production data exists yet (spec.md Assumptions).
ALTER TABLE trial_member ADD CONSTRAINT fk_trial_member_member_id FOREIGN KEY (member_id) REFERENCES member (id);
ALTER TABLE statement ADD CONSTRAINT fk_statement_member_id FOREIGN KEY (member_id) REFERENCES member (id);
--rollback ALTER TABLE statement DROP CONSTRAINT fk_statement_member_id;
--rollback ALTER TABLE trial_member DROP CONSTRAINT fk_trial_member_member_id;
