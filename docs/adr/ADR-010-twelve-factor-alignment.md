# ADR-010: Twelve-factor alignment record

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: TF-01, TF-06, TF-02, TF-03, TF-04, TF-05, TF-07, TF-08, TF-10, TF-11

| Factor | Requirement | How it is met | Evidence |
|---|---|---|---|
| Codebase | TF-01 | One repository. The `platform/` reactor has independently deployable `comply-api`, `comply-ingestion` and `comply-scan-worker` | `ReactorStructureTest` |
| Dependencies | TF-02 | Maven wrapper; versions pinned by the Boot parent and parent POM; Enforcer `requirePluginVersions` | Enforcer in `platform/pom.xml`; CI (Task 17) |
| Config | TF-03 | Environment variables and Secret Manager (Task 16); no secrets in the repository | `.gitleaks.toml`, `RepositoryHygieneTest` |
| Backing services | TF-04 | Cloud SQL, GCS, Pub/Sub and Vertex only behind core ports | `CoreRecordsPresenceTest`, `ArchitectureTest` |
| Build, release, run | TF-05 | `/actuator/info` binds build and schema version. Immutable images pinned by digest (Task 16/17) | `ApiInfoIT`, `ApiRuntimeIT`; `InfraPolicyTest` (Task 16) |
| Processes | TF-06 | Stateless API and workers; the ingestion job writes no local files; durable state lives in PostgreSQL and GCS | `IngestionJobIT` |
| Port binding | TF-07 | Each service exposes HTTP health and metrics | `ApiRuntimeIT`, `ScanWorkerIT` |
| Concurrency | TF-08 | Cloud Run max instances (Task 16) × bounded Hikari pools and Tomcat threads | `ApiRuntimeIT`, `ScanWorkerIT`, `IngestionJobIT` (pool and thread bounds); `InfraPolicyTest` (Task 16) |
| Disposability | TF-09 | Graceful shutdown (configured for API and scan worker); redelivery safety (Phase 4) | Phase 4 plan |
| Dev/prod parity | TF-10 | PostgreSQL 16 in Testcontainers, the same as Cloud SQL | `SchemaIT` |
| Logs | TF-11 | JSON event stream on stdout only | `ObservabilityIT`, `LoggingConfigurationTest`, `IngestionJobIT` |
| Admin processes | TF-12 | Migrations, publication and backfill as audited one-off jobs (Phase 3) | Phase 3 plan |
