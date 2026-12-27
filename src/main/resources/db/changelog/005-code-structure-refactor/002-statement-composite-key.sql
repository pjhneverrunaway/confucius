--liquibase formatted sql

--changeset pjh:005-code-structure-refactor-statement-composite-key
-- statement.id was a surrogate key nothing ever read (no FK targets it,
-- no code calls getId()/findById on it) sitting alongside
-- uk_statement_trial_member, which already enforces the exact
-- uniqueness a (trial_id, member_id) primary key would. Matches
-- trial_member's existing (trial_id, member_id) composite-key pattern.
-- No backfill needed, no production data exists yet.
ALTER TABLE statement DROP CONSTRAINT uk_statement_trial_member;
ALTER TABLE statement DROP CONSTRAINT statement_pkey;
ALTER TABLE statement DROP COLUMN id;
ALTER TABLE statement ADD PRIMARY KEY (trial_id, member_id);
--rollback ALTER TABLE statement DROP CONSTRAINT statement_pkey;
--rollback ALTER TABLE statement ADD COLUMN id UUID NOT NULL DEFAULT gen_random_uuid();
--rollback ALTER TABLE statement ADD CONSTRAINT statement_pkey PRIMARY KEY (id);
--rollback ALTER TABLE statement ADD CONSTRAINT uk_statement_trial_member UNIQUE (trial_id, member_id);
