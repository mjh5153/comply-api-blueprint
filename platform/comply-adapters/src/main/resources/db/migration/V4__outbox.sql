-- implements: DATA-19, REL-02, SEC-02, SEC-03, REC-01
-- Open (P4, spec §11.4): the relay role and the cross-tenant outbox drain design are not decided here;
-- the grants below are the Phase 1 tenant-scoped minimum.
CREATE TABLE comply.outbox_event (
    tenant_id      uuid        NOT NULL REFERENCES comply.tenant (tenant_id),
    event_id       uuid        NOT NULL,
    event_type     text        NOT NULL CHECK (event_type ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$'),
    schema_version integer     NOT NULL CHECK (schema_version >= 1),
    payload        jsonb       NOT NULL CHECK (octet_length(payload::text) <= 2048),
    created_at     timestamptz NOT NULL,
    published_at   timestamptz,
    PRIMARY KEY (tenant_id, event_id)
);

ALTER TABLE comply.outbox_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE comply.outbox_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON comply.outbox_event
    USING (tenant_id = comply.current_tenant_id())
    WITH CHECK (tenant_id = comply.current_tenant_id());

GRANT SELECT, INSERT ON comply.outbox_event TO api_rw, worker_rw;
GRANT UPDATE (published_at) ON comply.outbox_event TO worker_rw;
