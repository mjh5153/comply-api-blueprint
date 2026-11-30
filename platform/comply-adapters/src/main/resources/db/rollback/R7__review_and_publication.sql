-- implements: AC-17
-- Rolls back V7; rehearsed by MigrationRollbackIT. Not a Flyway migration.
-- Grants made to api_rw and publisher on V6 tables would outlive V7, so they are revoked first.
REVOKE UPDATE (state, version) ON comply.catalog_draft FROM api_rw, publisher;
REVOKE SELECT ON comply.normalization_run, comply.normalized_unit, comply.catalog_draft FROM api_rw, publisher;
DROP TABLE IF EXISTS comply.current_published;
DROP TABLE IF EXISTS comply.catalog_version_status;
DROP TABLE IF EXISTS comply.ruleset_version;
DROP TABLE IF EXISTS comply.catalog_version_member;
DROP TABLE IF EXISTS comply.catalog_version;
DROP TABLE IF EXISTS comply.review_decision;
DROP FUNCTION IF EXISTS comply.check_current_published_advance();
DELETE FROM comply.flyway_schema_history WHERE version = '7';
