# ADR-011: Cloud SQL sizing and connection budget (no managed pooling)

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: GCP-13, REL-09, TF-08, GCP-05

## Context
Cloud Run scales instances, and each instance holds a Hikari pool. Unbounded scaling exhausts PostgreSQL connections (REL-09). The default `max_connections` depends on instance memory, so it is not a stable contract.

## Options
1. Enable Cloud SQL managed connection pooling. This requires the Enterprise Plus edition and costs more than the MVP needs.
2. Run PgBouncer as a sidecar or separate service. Another component to operate.
3. Use the Enterprise edition, set `max_connections` explicitly, and cap every runtime's instances × pool so the sum stays under it.

## Decision
Option 3 (GCP-13: no Enterprise Plus solely for pooling). `max_connections = 50`, set as a database flag (set in Terraform by Task 16). The edition must also be set explicitly to Enterprise there, because for PostgreSQL 16 and later Cloud SQL defaults to Enterprise Plus when no edition is given (see References).

Pool sizes are the values in each runtime's `application.yaml`. Maximum instances are the planned Terraform limits (set in Terraform by Task 16).

| Consumer | Max instances | Pool | Connections |
|---|---|---|---|
| comply-api | 3 | 5 | 15 |
| comply-scan-worker | 2 | 5 | 10 |
| comply-ingestion (job, parallelism 1) | 1 | 2 | 2 |
| Flyway migrator (per API instance at startup, not pooled; the default transactional lock adds a second connection) | 3 | 2 | 6 |
| Reserved for Cloud SQL maintenance and an operator session | — | — | 3 |
| **Total** | | | **36 ≤ 50** |

The machine tier is chosen (set in Terraform by Task 16). This ADR fixes only the connection contract: whatever tier is chosen, `max_connections` is set explicitly to 50 rather than left to the memory-dependent default.

`InfraPolicyTest.REL09_TF08_connectionBudgetStaysBelowCloudSqlMaxConnections` (added in Task 16; `InfraPolicyTest` enforces it) recomputes this table from the Terraform environment files and the runtime `application.yaml` files on every build. The pool bounds are also pinned by `ApiRuntimeIT`, `ScanWorkerIT` and `IngestionJobIT`.

## Revisit trigger
The Phase 5 load test shows pool wait time above 100 ms at the target load. Then raise the tier and `max_connections` together, or write a new ADR for pooling.

## References
Each page was fetched on 2026-11-21. Google redirects `cloud.google.com/...` to `docs.cloud.google.com/...`.
- https://cloud.google.com/sql/docs/postgres/flags (fetched 2026-11-21). `max_connections` is in the supported-flags table, and: "The default value depends on the amount of memory of the largest instance in the chain of primaries."
- https://cloud.google.com/sql/docs/postgres/managed-connection-pooling (fetched 2026-11-21). Requirements: "Your instance must be a Cloud SQL Enterprise Plus edition instance."
- https://cloud.google.com/sql/docs/postgres/editions-intro (fetched 2026-11-21). The database versions row for the Enterprise edition lists "PostgreSQL 9.6, 10, 11, 12, 13, 14, 15, 16, 17, 18", and: "If the database version for your instance is PostgreSQL 16 or later, then the default Cloud SQL edition is Enterprise Plus."
