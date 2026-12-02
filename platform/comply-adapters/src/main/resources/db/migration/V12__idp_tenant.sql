-- implements: DEC-IDP, SEC-01, INV-07
-- P5b prerequisite: maps an Identity Platform tenant ID (a string) to Comply's tenant (a UUID). The API reads it
-- before any tenant is known, so it is a shared table without row-level security; it holds only the mapping. The
-- migrator writes it (docs/runbooks/operations.md). Rolled back by db/rollback/R12__idp_tenant.sql.
CREATE TABLE comply.idp_tenant (
    idp_tenant_id    text PRIMARY KEY CHECK (length(idp_tenant_id) BETWEEN 1 AND 128),
    comply_tenant_id uuid NOT NULL UNIQUE REFERENCES comply.tenant (tenant_id)
);
GRANT SELECT ON comply.idp_tenant TO api_rw;
