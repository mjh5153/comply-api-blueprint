# ADR-003: PostgreSQL RLS plus application tenant filters

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: SEC-02, SEC-03, SEC-04, SEC-08, ARCH-23, INV-05, FR-12

## Context
Tenant isolation must hold in every persistence path (FR-12). A missing `WHERE tenant_id = ?` must not leak data.

## Options
1. Application filters only.
2. A database or schema per tenant.
3. Shared tables with `tenant_id` in every key, `ENABLE` + `FORCE ROW LEVEL SECURITY`, policies on `comply.current_tenant_id()`, plus a service guard (`TenantGuard`) and repository predicates.

## Decision
Option 3. The tenant comes from the authenticated identity only. It is set transaction-locally with `set_config('app.tenant_id', ?, true)`. Missing context fails closed: `current_tenant_id()` returns NULL, so no rows are visible and writes are rejected.

Role model (Flyway migration `V1__roles_functions_domains.sql`): the runtime roles `api_rw`, `worker_rw`, `ingestion_rw` and `publisher`, and the `migrator` role, are NOLOGIN groups without BYPASSRLS, superuser or other elevated attributes. Deployment LOGIN users are granted membership in them by a deploy-time step that runs after Flyway V1, not by Terraform (TRACK (deploy), Task 16). Flyway runs as a separate migrator login, never as a runtime login.

## Consequences
Every tenant query runs inside `TenantScopedJdbc.inCurrentTenant`, the only tenant transaction boundary: it opens the transaction and binds `app.tenant_id` from `TenantContext`, and it rejects joining a transaction it did not open. `@Transactional` around or inside tenant work is forbidden by `ArchitectureTest`. `TenantGuard` (core) adds a service-layer check on top of RLS (SEC-08). Tests use non-superuser logins, because superusers bypass RLS.

## Note (2026-11-22): who creates database logins

Terraform creates no database logins and grants no role membership. The comment on line 2 of
`V1__roles_functions_domains.sql` predates that decision and is kept unchanged because editing an applied
migration changes its Flyway checksum. Login users and their membership in the NOLOGIN group roles
(`api_rw`, `worker_rw`, `ingestion_rw`, `publisher`, `migrator`) are a human provisioning step before the
first deployment, recorded in the deployment runbook.
