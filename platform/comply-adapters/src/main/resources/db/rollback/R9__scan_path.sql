-- implements: AC-17
-- Rolls back V9; rehearsed by MigrationRollbackIT. Not a Flyway migration.
-- Grants to worker_rw on tables that outlive V9.
REVOKE SELECT ON comply.catalog_version, comply.ruleset_version, comply.current_published, comply.catalog_rule,
    comply.fact_definition, comply.catalog_version_member, comply.normalized_unit FROM worker_rw;

-- Dropping the tables removes their triggers, policies, indexes and grants.
DROP TABLE IF EXISTS comply.evidence_bundle;
DROP TABLE IF EXISTS comply.applicability_result;
DROP TABLE IF EXISTS comply.scan_result;
DROP TABLE IF EXISTS comply.scan_idempotency_key;
DROP TABLE IF EXISTS comply.scan_admission;
DROP TABLE IF EXISTS comply.scan;
DROP TABLE IF EXISTS comply.scope_item;
DROP TABLE IF EXISTS comply.scope_regulation;
DROP TABLE IF EXISTS comply.assessment_scope_version;
DROP TABLE IF EXISTS comply.fact_assertion;
DROP TABLE IF EXISTS comply.operating_context_version;
DROP FUNCTION IF EXISTS comply.track_scan_admission();
DROP FUNCTION IF EXISTS comply.check_scan_update();

-- The outbox relay and the publish-once guard.
DROP TRIGGER IF EXISTS outbox_event_publish_once ON comply.outbox_event;
DROP FUNCTION IF EXISTS comply.check_outbox_publish();
DROP FUNCTION IF EXISTS comply.reject_record_change();
DROP POLICY IF EXISTS relay_publish ON comply.outbox_event;
DROP POLICY IF EXISTS relay_read ON comply.outbox_event;
REVOKE UPDATE (published_at) ON comply.outbox_event FROM api_rw;
REVOKE SELECT, UPDATE (published_at) ON comply.outbox_event FROM outbox_relay;
REVOKE EXECUTE ON FUNCTION comply.current_tenant_id() FROM outbox_relay;
REVOKE USAGE ON SCHEMA comply FROM outbox_relay;
DELETE FROM comply.flyway_schema_history WHERE version = '9';
