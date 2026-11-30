-- implements: AC-17
-- Rolls back V11; rehearsed by MigrationRollbackIT. Not a Flyway migration.
REVOKE SELECT (source_id, outcome, finished_at) ON comply.source_check FROM api_rw;
ALTER TABLE comply.outbox_event DROP CONSTRAINT IF EXISTS outbox_event_traceparent_format;
ALTER TABLE comply.outbox_event DROP COLUMN IF EXISTS traceparent;
DELETE FROM comply.flyway_schema_history WHERE version = '11';
