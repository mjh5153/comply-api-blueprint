-- implements: OBS-25, DATA-20, INV-06, SEC-07, SEC-02, SEC-03, REC-01
CREATE TABLE comply.tenant_audit_event (
    tenant_id      uuid        NOT NULL REFERENCES comply.tenant (tenant_id),
    audit_id       uuid        NOT NULL,
    actor_ref      text        NOT NULL CHECK (length(actor_ref) BETWEEN 1 AND 200),
    action         text        NOT NULL CHECK (length(action) <= 64 AND action ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    target_type    text        NOT NULL CHECK (length(target_type) BETWEEN 1 AND 64),
    target_ref     text        NOT NULL CHECK (length(target_ref) BETWEEN 1 AND 200),
    target_version text                 CHECK (length(target_version) BETWEEN 1 AND 64),
    outcome        text        NOT NULL CHECK (outcome IN ('SUCCEEDED', 'REJECTED', 'FAILED')),
    occurred_at    timestamptz NOT NULL,
    trace_ref      text                 CHECK (length(trace_ref) BETWEEN 1 AND 64),
    PRIMARY KEY (tenant_id, audit_id)
);

ALTER TABLE comply.tenant_audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE comply.tenant_audit_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON comply.tenant_audit_event
    USING (tenant_id = comply.current_tenant_id())
    WITH CHECK (tenant_id = comply.current_tenant_id());

-- Shared-catalog accountability (source changes, validation, approval, publication): no tenant column.
CREATE TABLE comply.catalog_audit_event (
    audit_id       uuid        PRIMARY KEY,
    actor_ref      text        NOT NULL CHECK (length(actor_ref) BETWEEN 1 AND 200),
    action         text        NOT NULL CHECK (length(action) <= 64 AND action ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    target_type    text        NOT NULL CHECK (length(target_type) BETWEEN 1 AND 64),
    target_ref     text        NOT NULL CHECK (length(target_ref) BETWEEN 1 AND 200),
    target_version text                 CHECK (length(target_version) BETWEEN 1 AND 64),
    outcome        text        NOT NULL CHECK (outcome IN ('SUCCEEDED', 'REJECTED', 'FAILED')),
    occurred_at    timestamptz NOT NULL,
    trace_ref      text                 CHECK (length(trace_ref) BETWEEN 1 AND 64)
);

-- Append-only is enforced by triggers against plain DML (UPDATE, DELETE, TRUNCATE). The table owner or a
-- superuser can still ALTER TABLE ... DISABLE TRIGGER; Task 16 owns the owner/migrator credential and its custody.
CREATE TRIGGER tenant_audit_event_append_only
    BEFORE UPDATE OR DELETE ON comply.tenant_audit_event
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER tenant_audit_event_no_truncate
    BEFORE TRUNCATE ON comply.tenant_audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_audit_event_append_only
    BEFORE UPDATE OR DELETE ON comply.catalog_audit_event
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_audit_event_no_truncate
    BEFORE TRUNCATE ON comply.catalog_audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

GRANT SELECT, INSERT ON comply.tenant_audit_event TO api_rw, worker_rw;
GRANT SELECT, INSERT ON comply.catalog_audit_event TO ingestion_rw, publisher;
GRANT SELECT ON comply.catalog_audit_event TO api_rw;
