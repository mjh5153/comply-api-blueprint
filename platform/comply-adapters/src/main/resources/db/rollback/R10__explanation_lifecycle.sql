-- implements: AC-17
-- Rolls back V10; rehearsed by MigrationRollbackIT. Not a Flyway migration.
-- Grants to data_disposer on objects that outlive V10.
REVOKE SELECT (tenant_id) ON comply.tenant_audit_event FROM data_disposer;
REVOKE INSERT ON comply.tenant_audit_event FROM data_disposer;
REVOKE SELECT ON comply.agent_run FROM data_disposer;
REVOKE SELECT, DELETE ON comply.inference_run, comply.agent_tool_invocation FROM data_disposer;
REVOKE SELECT, DELETE ON comply.scan, comply.scan_result, comply.applicability_result, comply.scan_idempotency_key,
    comply.outbox_event, comply.operating_context_version, comply.fact_assertion, comply.assessment_scope_version,
    comply.scope_regulation, comply.scope_item FROM data_disposer;
REVOKE UPDATE (status) ON comply.tenant FROM data_disposer;
REVOKE SELECT ON comply.tenant FROM data_disposer;

DROP POLICY IF EXISTS disposer_read ON comply.tenant;
DROP TRIGGER IF EXISTS tenant_status_forward ON comply.tenant;
DROP FUNCTION IF EXISTS comply.guard_tenant_status();

-- Admission slot tracking as V9 left it.
DROP TRIGGER IF EXISTS scan_admission_track ON comply.scan;
CREATE OR REPLACE FUNCTION comply.track_scan_admission() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, comply
AS $$
DECLARE
    terminal constant text[] := ARRAY['COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED'];
    delta    integer := 0;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT NEW.status = ANY (terminal) THEN
            delta := 1;
        END IF;
    ELSIF NOT OLD.status = ANY (terminal) AND NEW.status = ANY (terminal) THEN
        delta := -1;
    END IF;
    IF delta <> 0 THEN
        UPDATE comply.scan_admission SET active_count = active_count + delta WHERE singleton;
    END IF;
    RETURN NULL;
END
$$;
CREATE TRIGGER scan_admission_track AFTER INSERT OR UPDATE OF status ON comply.scan
    FOR EACH ROW EXECUTE FUNCTION comply.track_scan_admission();

-- Immutability triggers as V8 and V9 left them.
DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['operating_context_version', 'fact_assertion', 'assessment_scope_version',
                             'scope_regulation', 'scope_item'] LOOP
        EXECUTE format('DROP TRIGGER IF EXISTS %I ON comply.%I', t || '_immutable', t);
        EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE OR DELETE ON comply.%I '
                       'FOR EACH ROW EXECUTE FUNCTION comply.reject_record_change()', t || '_immutable', t);
    END LOOP;
END
$$;
DROP TRIGGER IF EXISTS agent_tool_invocation_append_only ON comply.agent_tool_invocation;
CREATE TRIGGER agent_tool_invocation_append_only BEFORE UPDATE OR DELETE ON comply.agent_tool_invocation
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
DROP TRIGGER IF EXISTS inference_run_append_only ON comply.inference_run;
CREATE TRIGGER inference_run_append_only BEFORE UPDATE OR DELETE ON comply.inference_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
DROP FUNCTION IF EXISTS comply.reject_record_change_unless_disposer_delete();
DROP FUNCTION IF EXISTS comply.reject_mutation_unless_disposer_delete();

-- The supersession foreign keys come back.
DROP TRIGGER IF EXISTS assessment_scope_version_supersedes ON comply.assessment_scope_version;
DROP TRIGGER IF EXISTS operating_context_version_supersedes ON comply.operating_context_version;
DROP FUNCTION IF EXISTS comply.check_supersedes_exists();
ALTER TABLE comply.assessment_scope_version ADD CONSTRAINT assessment_scope_version_tenant_id_supersedes_fkey
    FOREIGN KEY (tenant_id, supersedes) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id);
ALTER TABLE comply.operating_context_version ADD CONSTRAINT operating_context_version_tenant_id_supersedes_fkey
    FOREIGN KEY (tenant_id, supersedes) REFERENCES comply.operating_context_version (tenant_id, context_version_id);

-- Dropping the tables removes their triggers, policies, indexes and grants.
DROP TABLE IF EXISTS comply.disposition_tombstone;
DROP TABLE IF EXISTS comply.tenant_deletion;
DROP TABLE IF EXISTS comply.legal_hold;
DROP TABLE IF EXISTS comply.tenant_model_usage;
DROP TABLE IF EXISTS comply.scan_explanation;
DROP FUNCTION IF EXISTS comply.guard_deletion_state();
DROP FUNCTION IF EXISTS comply.guard_hold_release();
DROP FUNCTION IF EXISTS comply.guard_usage_growth();
DROP FUNCTION IF EXISTS comply.guard_explanation_update();

REVOKE EXECUTE ON FUNCTION comply.current_tenant_id() FROM data_disposer;
REVOKE USAGE ON SCHEMA comply FROM data_disposer;
DELETE FROM comply.flyway_schema_history WHERE version = '10';
