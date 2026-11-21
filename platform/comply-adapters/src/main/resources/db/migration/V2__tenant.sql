-- implements: SEC-02, SEC-03, INV-05, FR-12, REC-01
CREATE TABLE comply.tenant (
    tenant_id uuid PRIMARY KEY,
    status    text NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETION_REQUESTED'))
);

ALTER TABLE comply.tenant ENABLE ROW LEVEL SECURITY;
ALTER TABLE comply.tenant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON comply.tenant
    USING (tenant_id = comply.current_tenant_id())
    WITH CHECK (tenant_id = comply.current_tenant_id());

GRANT SELECT ON comply.tenant TO api_rw, worker_rw;
