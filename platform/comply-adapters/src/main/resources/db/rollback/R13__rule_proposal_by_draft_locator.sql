-- implements: AC-17
-- Rolls back V13; rehearsed by MigrationRollbackIT. Not a Flyway migration.
DROP INDEX IF EXISTS comply.rule_proposal_by_draft_locator;
DELETE FROM comply.flyway_schema_history WHERE version = '13';
