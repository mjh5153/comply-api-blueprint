-- implements: AC-17
-- Rolls back V6; rehearsed by MigrationRollbackIT. Not a Flyway migration.
-- Dropping the tables removes their triggers, indexes and the grants made to ingestion_rw.
DROP TABLE IF EXISTS comply.catalog_draft;
DROP TABLE IF EXISTS comply.normalized_unit;
DROP TABLE IF EXISTS comply.normalization_run;
DROP FUNCTION IF EXISTS comply.reject_draft_identity_change();
DELETE FROM comply.flyway_schema_history WHERE version = '6';
