-- implements: DEC-DISPOSER-ROLE, DEC-EXPLAIN-ONDEMAND, SCAN-22, SEC-06, DATA-14, DATA-15, DATA-26, DATA-28, INV-14
-- P4b: explanations, model usage, legal holds, tenant deletion, tombstones and the data_disposer role.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'data_disposer') THEN
        CREATE ROLE data_disposer NOLOGIN;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'data_disposer'
               AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolreplication
                    OR EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member = pg_roles.oid))) THEN
        RAISE EXCEPTION 'comply: role data_disposer has unexpected attributes';
    END IF;
END
$$;
GRANT USAGE ON SCHEMA comply TO data_disposer;
GRANT EXECUTE ON FUNCTION comply.current_tenant_id() TO data_disposer;

-- Explanations (DEC-EXPLAIN-ONDEMAND). Derived from the stored result; never an input to it.
CREATE TABLE comply.scan_explanation (
    tenant_id        uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    explanation_id   uuid                NOT NULL,
    scan_id          uuid                NOT NULL,
    result_hash      comply.content_hash NOT NULL,
    evidence_hash    comply.content_hash NOT NULL,
    prompt_version   text                NOT NULL CHECK (prompt_version ~ '^[a-z][a-z0-9-]*\.v[0-9]+$'),
    model_id         text                NOT NULL CHECK (length(model_id) BETWEEN 1 AND 128),
    status           text                NOT NULL CHECK (status IN ('IN_PROGRESS', 'SUCCEEDED', 'REJECTED', 'FAILED')),
    finding_code     text                CHECK (finding_code IN ('SCHEMA', 'RULE_SET', 'CITATION', 'STATUS', 'MISSING_FACT',
                                                                 'AUTHORITY', 'LEAK', 'MODEL_ERROR', 'LEASE_LAPSED')),
    body             jsonb               CHECK (body IS NULL OR octet_length(body::text) <= 262144),
    input_tokens     integer             NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    output_tokens    integer             NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    thinking_tokens  integer             NOT NULL DEFAULT 0 CHECK (thinking_tokens >= 0),
    cost_micros      bigint              NOT NULL DEFAULT 0 CHECK (cost_micros >= 0),
    latency_ms       integer             CHECK (latency_ms >= 0),
    created_at       timestamptz         NOT NULL,
    finished_at      timestamptz,
    PRIMARY KEY (tenant_id, explanation_id),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id),
    CHECK ((status = 'SUCCEEDED') = (body IS NOT NULL)),
    CHECK ((status = 'IN_PROGRESS') = (finished_at IS NULL)),
    CHECK ((status IN ('REJECTED', 'FAILED')) = (finding_code IS NOT NULL))
);
CREATE UNIQUE INDEX scan_explanation_live_key ON comply.scan_explanation
    (tenant_id, scan_id, result_hash, evidence_hash, prompt_version, model_id)
    WHERE status IN ('IN_PROGRESS', 'SUCCEEDED');
CREATE INDEX scan_explanation_tenant_created ON comply.scan_explanation (tenant_id, created_at);

CREATE FUNCTION comply.guard_explanation_update() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, comply AS $$
BEGIN
    IF (NEW.tenant_id, NEW.explanation_id, NEW.scan_id, NEW.result_hash, NEW.evidence_hash, NEW.prompt_version,
        NEW.model_id, NEW.created_at)
       IS DISTINCT FROM (OLD.tenant_id, OLD.explanation_id, OLD.scan_id, OLD.result_hash, OLD.evidence_hash,
        OLD.prompt_version, OLD.model_id, OLD.created_at) THEN
        RAISE EXCEPTION 'comply: explanation key columns are immutable' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status <> 'IN_PROGRESS' THEN
        RAISE EXCEPTION 'comply: explanation % is final', OLD.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER scan_explanation_forward_only BEFORE UPDATE ON comply.scan_explanation
    FOR EACH ROW EXECUTE FUNCTION comply.guard_explanation_update();

-- Monthly model usage per tenant (SEC-06). Grows only, except by disposal.
CREATE TABLE comply.tenant_model_usage (
    tenant_id   uuid   NOT NULL REFERENCES comply.tenant (tenant_id),
    month       date   NOT NULL CHECK (extract(day FROM month) = 1),
    tokens      bigint NOT NULL DEFAULT 0 CHECK (tokens >= 0),
    cost_micros bigint NOT NULL DEFAULT 0 CHECK (cost_micros >= 0),
    PRIMARY KEY (tenant_id, month)
);
CREATE FUNCTION comply.guard_usage_growth() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, comply AS $$
BEGIN
    IF NEW.tenant_id <> OLD.tenant_id OR NEW.month <> OLD.month
       OR NEW.tokens < OLD.tokens OR NEW.cost_micros < OLD.cost_micros THEN
        RAISE EXCEPTION 'comply: model usage only grows' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER tenant_model_usage_grows BEFORE UPDATE ON comply.tenant_model_usage
    FOR EACH ROW EXECUTE FUNCTION comply.guard_usage_growth();

-- Legal holds (INV-14). Placed, released once, never deleted.
CREATE TABLE comply.legal_hold (
    tenant_id   uuid        NOT NULL REFERENCES comply.tenant (tenant_id),
    hold_id     uuid        NOT NULL,
    reason_code text        NOT NULL CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{1,63}$'),
    placed_at   timestamptz NOT NULL,
    placed_by   text        NOT NULL CHECK (length(placed_by) BETWEEN 1 AND 128),
    released_at timestamptz,
    released_by text        CHECK (length(released_by) BETWEEN 1 AND 128),
    PRIMARY KEY (tenant_id, hold_id),
    CHECK ((released_at IS NULL) = (released_by IS NULL))
);
CREATE FUNCTION comply.guard_hold_release() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, comply AS $$
BEGIN
    IF OLD.released_at IS NOT NULL OR NEW.released_at IS NULL
       OR (NEW.tenant_id, NEW.hold_id, NEW.reason_code, NEW.placed_at, NEW.placed_by)
          IS DISTINCT FROM (OLD.tenant_id, OLD.hold_id, OLD.reason_code, OLD.placed_at, OLD.placed_by) THEN
        RAISE EXCEPTION 'comply: a legal hold is released once and otherwise immutable' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER legal_hold_release_once BEFORE UPDATE ON comply.legal_hold
    FOR EACH ROW EXECUTE FUNCTION comply.guard_hold_release();
CREATE TRIGGER legal_hold_no_delete BEFORE DELETE ON comply.legal_hold
    FOR EACH ROW EXECUTE FUNCTION comply.reject_record_change();

-- Tenant deletion (DATA-15, DATA-26). One row per tenant, forward only.
CREATE TABLE comply.tenant_deletion (
    tenant_id         uuid        PRIMARY KEY REFERENCES comply.tenant (tenant_id),
    state             text        NOT NULL CHECK (state IN ('REQUESTED', 'PURGED', 'COMPLETE')),
    requested_at      timestamptz NOT NULL,
    requested_by      text        NOT NULL CHECK (length(requested_by) BETWEEN 1 AND 128),
    purged_at         timestamptz,
    completed_at      timestamptz,
    backups_expire_at timestamptz,
    report            jsonb       NOT NULL CHECK (octet_length(report::text) <= 16384),
    CHECK ((state = 'REQUESTED') = (purged_at IS NULL)),
    CHECK ((state = 'COMPLETE') = (completed_at IS NOT NULL))
);
CREATE FUNCTION comply.guard_deletion_state() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, comply AS $$
DECLARE rank_old integer := array_position(ARRAY['REQUESTED','PURGED','COMPLETE'], OLD.state);
        rank_new integer := array_position(ARRAY['REQUESTED','PURGED','COMPLETE'], NEW.state);
BEGIN
    IF rank_new < rank_old OR NEW.tenant_id <> OLD.tenant_id OR NEW.requested_at <> OLD.requested_at
       OR NEW.requested_by <> OLD.requested_by THEN
        RAISE EXCEPTION 'comply: tenant deletion moves forward only' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER tenant_deletion_forward_only BEFORE UPDATE ON comply.tenant_deletion
    FOR EACH ROW EXECUTE FUNCTION comply.guard_deletion_state();
CREATE TRIGGER tenant_deletion_no_delete BEFORE DELETE ON comply.tenant_deletion
    FOR EACH ROW EXECUTE FUNCTION comply.reject_record_change();

-- Tombstones (DATA-28): ids only, never content. Append-only for every role.
CREATE TABLE comply.disposition_tombstone (
    tenant_id    uuid        NOT NULL REFERENCES comply.tenant (tenant_id),
    tombstone_id uuid        NOT NULL,
    data_class   text        NOT NULL CHECK (data_class IN ('scan', 'operating_context_version', 'assessment_scope_version')),
    record_ref   uuid        NOT NULL,
    policy_id    text        NOT NULL CHECK (policy_id IN ('POL-OPS-ATTEMPT', 'POL-OUTBOX', 'POL-TENANT-RESULT')),
    reason       text        NOT NULL CHECK (reason IN ('RETENTION', 'SUPERSEDED', 'TENANT_DELETION')),
    disposed_at  timestamptz NOT NULL,
    actor_ref    text        NOT NULL CHECK (length(actor_ref) BETWEEN 1 AND 128),
    PRIMARY KEY (tenant_id, tombstone_id),
    UNIQUE (tenant_id, data_class, record_ref)
);
CREATE TRIGGER disposition_tombstone_append_only BEFORE UPDATE OR DELETE ON comply.disposition_tombstone
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER disposition_tombstone_no_truncate BEFORE TRUNCATE ON comply.disposition_tombstone
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['scan_explanation', 'tenant_model_usage', 'legal_hold', 'tenant_deletion',
                             'disposition_tombstone'] LOOP
        EXECUTE format('ALTER TABLE comply.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE comply.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON comply.%I USING (tenant_id = comply.current_tenant_id()) '
                       || 'WITH CHECK (tenant_id = comply.current_tenant_id())', t);
    END LOOP;
END
$$;

-- Supersession without self foreign keys (decision 2): integrity is checked at insert.
ALTER TABLE comply.operating_context_version DROP CONSTRAINT operating_context_version_tenant_id_supersedes_fkey;
ALTER TABLE comply.assessment_scope_version DROP CONSTRAINT assessment_scope_version_tenant_id_supersedes_fkey;
CREATE FUNCTION comply.check_supersedes_exists() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, comply AS $$
DECLARE found boolean;
BEGIN
    IF NEW.supersedes IS NULL THEN
        RETURN NEW;
    END IF;
    IF TG_TABLE_NAME = 'operating_context_version' THEN
        SELECT EXISTS (SELECT 1 FROM comply.operating_context_version
                       WHERE tenant_id = NEW.tenant_id AND context_version_id = NEW.supersedes) INTO found;
    ELSE
        SELECT EXISTS (SELECT 1 FROM comply.assessment_scope_version
                       WHERE tenant_id = NEW.tenant_id AND scope_version_id = NEW.supersedes) INTO found;
    END IF;
    IF NOT found THEN
        RAISE EXCEPTION 'comply: % supersedes a version the tenant does not have', TG_TABLE_NAME
            USING ERRCODE = 'foreign_key_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER operating_context_version_supersedes BEFORE INSERT ON comply.operating_context_version
    FOR EACH ROW EXECUTE FUNCTION comply.check_supersedes_exists();
CREATE TRIGGER assessment_scope_version_supersedes BEFORE INSERT ON comply.assessment_scope_version
    FOR EACH ROW EXECUTE FUNCTION comply.check_supersedes_exists();

-- Disposer exceptions (decision 9). Audit tables keep reject_mutation() unchanged. Only a role that inherits
-- data_disposer deletes: USAGE, not MEMBER, because MEMBER is also true for superusers and for the migrator that created the role.
CREATE FUNCTION comply.reject_mutation_unless_disposer_delete() RETURNS trigger LANGUAGE plpgsql
    SET search_path = pg_catalog, comply AS $$
BEGIN
    IF TG_OP = 'DELETE' AND pg_has_role(current_user, 'data_disposer', 'USAGE')
       AND NOT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'comply: % on %.% rejected: audit tables are append-only', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END $$;
CREATE FUNCTION comply.reject_record_change_unless_disposer_delete() RETURNS trigger LANGUAGE plpgsql
    SET search_path = pg_catalog, comply AS $$
BEGIN
    IF TG_OP = 'DELETE' AND pg_has_role(current_user, 'data_disposer', 'USAGE')
       AND NOT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'comply: % on %.% rejected: the record is immutable', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END $$;

DROP TRIGGER inference_run_append_only ON comply.inference_run;
CREATE TRIGGER inference_run_append_only BEFORE UPDATE OR DELETE ON comply.inference_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation_unless_disposer_delete();
DROP TRIGGER agent_tool_invocation_append_only ON comply.agent_tool_invocation;
CREATE TRIGGER agent_tool_invocation_append_only BEFORE UPDATE OR DELETE ON comply.agent_tool_invocation
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation_unless_disposer_delete();

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['operating_context_version', 'fact_assertion', 'assessment_scope_version',
                             'scope_regulation', 'scope_item'] LOOP
        EXECUTE format('DROP TRIGGER %I ON comply.%I', t || '_immutable', t);
        EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE OR DELETE ON comply.%I FOR EACH ROW '
                       || 'EXECUTE FUNCTION comply.reject_record_change_unless_disposer_delete()', t || '_immutable', t);
    END LOOP;
END
$$;

-- Admission slot release on delete (spec §5.6, step scans).
CREATE OR REPLACE FUNCTION comply.track_scan_admission() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER
    SET search_path = pg_catalog, comply AS $$
DECLARE terminal constant text[] := ARRAY['COMPLETED','CANCELLED','FAILED_PERMANENT','EXPIRED']; delta integer := 0;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT NEW.status = ANY (terminal) THEN delta := 1; END IF;
    ELSIF TG_OP = 'DELETE' THEN
        IF NOT OLD.status = ANY (terminal) THEN delta := -1; END IF;
    ELSIF NOT OLD.status = ANY (terminal) AND NEW.status = ANY (terminal) THEN
        delta := -1;
    END IF;
    IF delta <> 0 THEN UPDATE comply.scan_admission SET active_count = active_count + delta WHERE singleton; END IF;
    RETURN NULL;
END $$;
DROP TRIGGER scan_admission_track ON comply.scan;
CREATE TRIGGER scan_admission_track AFTER INSERT OR UPDATE OF status OR DELETE ON comply.scan
    FOR EACH ROW EXECUTE FUNCTION comply.track_scan_admission();

-- Tenant status (decision 6): only status, only to DELETION_REQUESTED.
CREATE FUNCTION comply.guard_tenant_status() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, comply AS $$
BEGIN
    IF NEW.tenant_id <> OLD.tenant_id
       OR NOT (NEW.status = OLD.status OR (NEW.status = 'DELETION_REQUESTED' AND OLD.status IN ('ACTIVE', 'SUSPENDED'))) THEN
        RAISE EXCEPTION 'comply: tenant status may only move to DELETION_REQUESTED' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER tenant_status_forward BEFORE UPDATE ON comply.tenant
    FOR EACH ROW EXECUTE FUNCTION comply.guard_tenant_status();

-- Trigger functions run without EXECUTE; no role needs to call them (same rule as V1-V9).
REVOKE EXECUTE ON FUNCTION comply.guard_explanation_update() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.guard_usage_growth() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.guard_hold_release() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.guard_deletion_state() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.check_supersedes_exists() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.reject_mutation_unless_disposer_delete() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.reject_record_change_unless_disposer_delete() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.track_scan_admission() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION comply.guard_tenant_status() FROM PUBLIC;

-- The disposer reads every tenant row; every other table only under its tenant binding.
CREATE POLICY disposer_read ON comply.tenant AS PERMISSIVE FOR SELECT TO data_disposer USING (true);

-- Grants.
GRANT SELECT, INSERT ON comply.scan_explanation TO api_rw;
GRANT UPDATE (status, finding_code, body, input_tokens, output_tokens, thinking_tokens, cost_micros, latency_ms,
              finished_at) ON comply.scan_explanation TO api_rw;
GRANT SELECT, INSERT ON comply.tenant_model_usage TO api_rw;
GRANT UPDATE (tokens, cost_micros) ON comply.tenant_model_usage TO api_rw;

GRANT SELECT ON comply.tenant TO data_disposer;
GRANT UPDATE (status) ON comply.tenant TO data_disposer;
GRANT SELECT, DELETE ON comply.scan, comply.scan_result, comply.applicability_result, comply.scan_idempotency_key,
    comply.outbox_event, comply.scan_explanation, comply.tenant_model_usage, comply.operating_context_version,
    comply.fact_assertion, comply.assessment_scope_version, comply.scope_regulation, comply.scope_item
    TO data_disposer;
GRANT SELECT, DELETE ON comply.inference_run, comply.agent_tool_invocation TO data_disposer;
GRANT SELECT ON comply.agent_run TO data_disposer;
GRANT SELECT, INSERT, UPDATE ON comply.legal_hold, comply.tenant_deletion TO data_disposer;
GRANT SELECT, INSERT ON comply.disposition_tombstone TO data_disposer;
GRANT INSERT ON comply.tenant_audit_event TO data_disposer;
-- The deletion report counts the retained audit events (DATA-15): the tenant id column only, under the tenant policy.
GRANT SELECT (tenant_id) ON comply.tenant_audit_event TO data_disposer;
GRANT SELECT ON comply.legal_hold, comply.tenant_deletion TO api_rw;
