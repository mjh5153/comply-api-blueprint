-- implements: AC-17
-- Rolls back V12; rehearsed by MigrationRollbackIT. Not a Flyway migration.
DROP TABLE IF EXISTS comply.idp_tenant;
DELETE FROM comply.flyway_schema_history WHERE version = '12';
