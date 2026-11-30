# Phase 5a — Operational Readiness (local evidence) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- An operator can see from data how long a scan takes, whether it fails, what it costs, whether derived state is fresh, and when to be paged.
- Every claim in the platform README is labelled with how it is known.
- Everything is built and proven on one machine. Nothing is planned, applied, pushed or deployed.

**Architecture:**
- `comply-core`:
  - `shared.domain.CostModel` becomes the single cost model (moved from `inference.domain`), with a runtime rate.
  - `scan.domain.ScanMeasurement` and `scan.domain.ScanCostPolicy`.
  - `ScanExecution` records a measurement whenever its own compare-and-set moves a scan to a terminal state, and takes the Pub/Sub delivery attempt.
  - `scan.application.DerivedStateCheck` runs `PublishedPointerReconciler` and reads catalog freshness through a new port `SourceFreshness`.
- `comply-adapters`:
  - V11: `outbox_event.traceparent` and a column-level grant on `source_check` to `api_rw`;
  - `JdbcScanRepository` (the outbox insert), `JdbcOutboxRelayRepository` and `PendingEvent` carry the traceparent;
  - `JdbcPublishedRulesetReader.catalogPublishedAt`, `JdbcSourceFreshness`;
  - rollback scripts for V6–V11 under `db/rollback/`.
- `comply-observability`: `Traceparents`, the `scan_accepted` log event, and the new approved tag keys.
- `comply-api`: `DerivedStateController`, `PoolUsageReporter`, `ThrottleLoggingModelGateway`, `TracingCommandPublisher`, one `CostModel` bean.
- `comply-scan-worker`: the `scan_completed` event and meters, a tenant-ref hasher, trace continuation in `PushController`, and the load harness (test tree).
- Terraform: log-based metrics, five alert policies and a dashboard in `modules/monitoring`; the derived-state scheduler job and the worker's tenant-ref secret in `modules/comply-stack`. Checked as text by `InfraPolicyTest`, never planned or applied.
- CI: one appended `images` job (SEC-22).
- Docs: `docs/runbooks/operations.md`, `platform/README.md`, the load report and the gate record.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, Spring JDBC `JdbcClient` and `TransactionTemplate` (no `@Transactional`), Flyway, PostgreSQL 16 in Testcontainers, Micrometer and Micrometer Tracing with the OpenTelemetry bridge, logstash-logback-encoder, ArchUnit 1.4.1, Terraform text checked by `InfraPolicyTest`, GitHub Actions text checked by `CiWorkflowTest`.

**Specs:**
- P5a phase spec: `docs/superpowers/specs/2026-11-29-phase-5a-operational-readiness-design.md`. Gate A was approved on 2026-11-29 and recorded in 2469d98.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs; where the two disagree, the umbrella wins.
- Exceptions: DEC-P5-SPLIT, DEC-LOAD-HARNESS and DEC-LOG-METRICS amend the umbrella through decision-log rows (Task 1). The corrections below amend the P5a spec where Gate B approves them.

**Status:** Awaiting Gate B.

## Global Constraints

### Code rules

- **Java 17 language level.** No pattern-matching `switch` and no record patterns; `instanceof` patterns are fine.
- **Requirement IDs in tests.**
  - A test method's name starts with the ID(s) without hyphens (`FR14_...`) and carries one `@Tag("FR-14")` per ID.
  - The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An unknown tag is an error (rule 5), so there is no `LOAD` tag.
  - An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
  - IDs with three parts lose every hyphen: `DECP5SPLIT_`, `DECLOADHARNESS_`, `DECLOGMETRICS_`.
- **Implements markers.**
  - Every implementing class or file carries `@Implements({...})` (Java, including test Java).
  - Other files carry a first-line comment: `-- implements:` in `.sql`; `# implements:` in `.yaml`, `.yml` and `.tf`; `<!-- implements: ... -->` in `.md` files that implement a row.
- **Verification kinds.**
  - `T` needs a passing tagged test **and** an implements location.
  - `C` needs a location or a test.
  - `P` needs a mention in `docs/superpowers/evidence/*`.
  - A skipped or not-run mapped test blocks `verified` (rule 6), so never use JUnit assumptions on a tagged test, and never tag a test that the normal build does not run.
- **Test keys** are `declaringClass#method`. No tagged `@Test` methods go in an abstract base class.

### Architecture rules

- **`comply-core`** stays framework-free: no Spring, Jackson, Micrometer, OpenTelemetry, OkHttp or `com.google` classes.
- **Core packages.** Every core class lives in a `CORE_PACKAGES` context and in `..domain..` or `..application..`. `application.port` holds interfaces only. Domain fields are final.
- **Slices `comply.(*)` stay acyclic.** `scan` may read `shared`, `rules` and `tenancy`; `inference` and `explanation` read `shared.domain.CostModel`; nothing in `shared` reads another slice.
- **API code** never takes a `TenantId` or `AuthenticatedPrincipal` parameter and never calls `TenantId.of` (`SEC01_INV07`).
- **No `@Transactional`.**

### Safety

- **Network.** No test contacts Vertex, GCP or any host other than `localhost`. Nothing is downloaded. The load harness runs only against Testcontainers and in-process applications.
- **Cloud.** No `terraform init`, `validate`, `plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning. The CI job is written and tested as text; it is never run locally.
- **Credentials.**
  - Never print or use credential values; refer to them by path:line, SHA-256 prefix and length.
  - Never add the DEC-CRED credential to any allowlist or ignore file. New allowlist entries need an explicit human decision.
  - The worker's tenant-ref key comes only from `${COMPLY_TENANT_REF_KEY}` / Secret Manager; tests use the existing test key literal `test-tenant-ref-key-0123456789abcdef0123456789`.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. The root `Readme.md` is not edited.
- **`ci.yml` is append-only.** Task 7 appends one job after the last line; no existing line changes. `CiWorkflowTest.DECPROTO_...` checks this.
- **Git.**
  - Per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json` or `.superpowers/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
- **Never weaken a test (PROC-04).** Every changed assertion in an existing test is listed in `docs/superpowers/evidence/P5a-gate.md` with the reason. Each task notes its own changes in its report, and Task 11 collects them. The expected list is decision 14.
- **What telemetry may carry.** Logs, spans, metrics and problem responses carry ids, codes, counts, durations, hashes and versions only. Tenants appear in logs only as the HMAC `tenant_ref`; no meter has a tenant tag. Exceptions are logged by simple class name only.
- **Code blocks** show the body of each file. Add the obvious imports and the package line that matches the path.

### Build commands

Run from the worktree root; never `cd`. Check `pgrep -fl plexus-classworlds` first and never run two Maven builds at once.

- Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a`
- Gate (Task 11 only): the same with `-Dcomply.gate=true`.
- Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ScanMeasurementTest -Dsurefire.failIfNoSpecifiedTests=false`
- Integration test: replace `test -Dtest=` with `verify -Dit.test=`, and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`.
- Load harness (Task 9 and Task 11 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am -Pcomply-load test-compile exec:java -DskipTests`
- Run the full build once at the end of each task, not after every edit.

### Fixed values

#### Rows

- **Phase order:** `P0 < P1 < P2a < P2b < P3a < P3b < P4a < P4b < P5a < P5b`. `P5` is no longer a valid label.
- **P5a rows (22):**
  - FR-14, NFR-02, NFR-03, NFR-09, DATA-42, GCP-12, SEC-22, REL-13, OBS-16, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, TEST-10, AC-03, AC-17, AC-18, PROC-09 (19);
  - plus DEC-P5-SPLIT, DEC-LOAD-HARNESS and DEC-LOG-METRICS.
- **P5b rows (4):** NFR-01, AC-16, DATA-43, AC-14. They stay `PLANNED`.

#### Endpoint and errors

- `POST /internal/derived-state/check`, for an operator-tenant principal with role `DERIVED_STATE_CHECK`, else 403 `NOT_OPERATOR`; 401 without a token.
- 200 body: `{"pointer":{"status":"AGREE"|"DRIFT","reason":<string or null>},"catalogAgeSeconds":{"<sourceId>":<long or null>},"checkedAt":"<instant>"}`. Drift is data, so it is still 200.
- 500 `DERIVED_STATE_CHECK_FAILED` when the check throws; the log line carries `error_type` (simple class name) only.

#### Configuration

| Property | Default | Read by |
|---|---|---|
| `comply.ai.cost.input-micros-per-1k` (existing) | `300` | API, worker |
| `comply.ai.cost.output-micros-per-1k` (existing) | `2500` | API, worker |
| `comply.cost.runtime-micros-per-second` | `30` | API, worker |
| `comply.cost.scan-budget-micros` | `5000` | worker |
| `comply.tenant-ref-key` | `${COMPLY_TENANT_REF_KEY}` | API, worker (new) |
| `comply.observability.pool-usage-interval` | `PT60S` | API |

The two token properties keep their existing names and defaults (`application.yaml:107-109`, and the `@Value` defaults in `AiConfiguration:56-57` and `ExplanationConfiguration:106-107`). The two new properties sit under `comply.cost` because they are not AI settings.

#### Telemetry

- **Meters (worker):** `comply.scan.accept_to_terminal{outcome}` (timer, percentiles 0.5/0.95/0.99), `comply.scan.retries{outcome}`, `comply.scan.catalog_age_seconds`, `comply.scan.cost_micros` (distribution summaries).
- **Meters (API):** `comply.derived_state.drift{copy="published_pointer"}` (gauge 0/1).
- **Log events:**

| Event | Emitted by | Fields |
|---|---|---|
| `scan_accepted` | API, on a newly accepted scan | `scan_id`, `tenant_ref`, `trace_id` |
| `scan_completed` | worker, on each terminal move it makes | `scan_id`, `tenant_ref`, `trace_id`, `outcome`, `duration_ms`, `retries`, `catalog_age_s` (omitted when unknown), `billable_tokens`, `cost_micros`, `over_budget` |
| `db_pool_usage` | API, every 60 s per pool | `pool`, `active`, `max`, `usage_pct` |
| `model_throttled` | API, on a model 429 | `kind` |
| `derived_state_checked` | API | `copy`, `status`, `drift_reason_code`, `sources` |
| `derived_state_check.failed` | API | `error_type` |

- **Outcomes** in `scan_completed`: `COMPLETED`, `FAILED_PERMANENT`, `EXPIRED`, `CANCELLED`. Failure for OBS-21 means `FAILED_PERMANENT` or `EXPIRED`.
- **Pool names:** `main`, `publisher`, `relay`, `disposer`.
- **Approved tag keys** gain `copy` and `pool`.
- **Traceparent format:** `^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$`, Pub/Sub attribute name `traceparent`.

## Spec corrections and decisions for Gate B

**Gate B: approved 2026-11-29.** Human decisions 1, 2, 13, 15 and 17 approved as written; the `ArchitectureTest` item of 14 is pre-approved for `DerivedStateController` only; execution is subagent-driven.

Items marked **human** need an explicit ruling. The others are recorded for approval with the plan.

1. **human — Load harness shape (corrects §1.2, §4 and §5.4).** A JUnit suite tagged `LOAD` cannot exist: rule 5 rejects an unknown tag, and rule 6 fails any `T` row whose mapped test does not run in the gate build. So:
   - The harness is a plain `main` class, `io.github.mjh5153.comply.runtime.worker.load.LoadHarness`, in the worker test tree. It reuses the worker and API test fixtures the ITs use. There is no `comply-load-test` module.
   - It runs through a new worker-pom profile `comply-load` using `org.codehaus.mojo:exec-maven-plugin:3.5.0` (goal `java`, `classpathScope=test`). **This is a new build plugin and needs approval.**
   - It writes `docs/superpowers/evidence/P5a-load.md`, which is committed.
   - A tagged unit test, `LoadReportTest`, reads the committed report in every build and asserts the envelope (NFR-02, NFR-03, NFR-09, TEST-10, REL-13). The harness itself carries no tags.
   - "Large" context is a synthetic 300-rule ruleset seeded through `ScanSeeds`, not the full NIST and HIPAA catalog: the fixtures hold no full catalog, and nothing is downloaded. Small is 1 rule; normal is the 3-rule ruleset of `ScanEndToEndIT`.
2. **human — V11 migration.** Two changes, both additive:
   - `ALTER TABLE comply.outbox_event ADD COLUMN traceparent text NULL CHECK (traceparent ~ '^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$')`, registered in the purpose register;
   - `GRANT SELECT (source_id, outcome, finished_at) ON comply.source_check TO api_rw`, so the derived-state check can compute catalog freshness. Today only `ingestion_rw` can read `source_check`.
3. **Trace propagation.** Propagation is missing today. The API writes the current traceparent on the outbox row; a `TracingCommandPublisher` adds it to the fast-path publish; the drain sends the stored one; the worker's `PushController` continues it with the Micrometer `Propagator`. Asserted by `ScanTraceCorrelationIT`.
4. **Retries** are the Pub/Sub `deliveryAttempt` minus 1. An envelope without `deliveryAttempt` (dead-lettering disabled, or tests) counts as attempt 1.
5. **What is measured (narrows §5.1).** Only terminal moves the worker makes are measured: `COMPLETED`, `FAILED_PERMANENT`, `EXPIRED` and `CANCELLED` from `ScanExecution`. The API's lazy expiry and stale-cancel moves are not measured; this is a documented gap in the gate record.
6. **`invalid_input` is dropped (corrects §5.1 and §5.3).** Invalid input is refused with 400 at intake and never becomes a scan, so every `scan_completed` would carry `false`. OBS-21 is failed (`FAILED_PERMANENT` or `EXPIRED`) over all terminal outcomes.
7. **Catalog age** is the scan's `acceptedAt` minus the pinned catalog version's `published_at`, read through `PublishedRulesetReader.catalogPublishedAt`. When unknown, the meter is not recorded and the log field is omitted.
8. **One CostModel.** `inference.domain.CostModel` moves to `shared.domain.CostModel(inputMicrosPer1k, outputMicrosPer1k, runtimeMicrosPerSecond)`, with a two-argument constructor (runtime rate 0) so existing constructions only change imports. The API builds one `CostModel` bean from `comply.ai.cost.*` and `comply.cost.runtime-micros-per-second`, and both `AiConfiguration` and `ExplanationConfiguration` inject it. This closes the P4b carry-over about duplicated defaults.
9. **Derived-state endpoint.** Role `DERIVED_STATE_CHECK`; `catalogAgeSeconds` per source is seconds since the last non-`FAILED` `finished_at` (null when the source never succeeded); the gauge `comply.derived_state.drift{copy="published_pointer"}`; the 500 code `DERIVED_STATE_CHECK_FAILED` joins `LifecycleError`; documented in `openapi/lifecycle.yaml`; scheduler job `comply-derived-state-check` at `47 3 * * *`, `retry_count = 0`, built like `disposition_run`.
10. **OBS-23 source.** `ThrottleLoggingModelGateway` decorates the API's `ModelGateway` and logs `model_throttled` when the delegate throws `ModelCallException` of kind `RATE_LIMITED` (Vertex 429), then rethrows. `RESOURCE_EXHAUSTED` arrives as a 429 from Vertex, so one kind covers both.
11. **OBS-22 source.** `PoolUsageReporter` logs `db_pool_usage` every 60 s for each Hikari pool the API has: `main`, `publisher`, `relay`, `disposer` (the last two only when configured). It logs `usage_pct = active × 100 ÷ max` as an integer, because a log-based metric cannot divide.
12. **Rollback rehearsal (extends §5.8).** V11 now exists, so there are six rollback scripts, V6 to V11. Each deletes its own `flyway_schema_history` row and drops nothing outside schema `comply` (cluster roles stay; their grants are revoked). `MigrationRollbackIT` rolls back from V11 one step at a time down to V5, compares each schema snapshot with a fresh database migrated to that version, then migrates forward again and compares with a fresh V11.
13. **human — SEC-22 image build.** There is no image build configuration today. The appended `images` job uses `spring-boot:build-image` (Paketo buildpacks) for `comply-api`, `comply-scan-worker` and `comply-ingestion`, tags them with `${{ github.sha }}` only, pushes them to Artifact Registry through `google-github-actions/auth@v2` with the existing WIF provider, signs them with cosign keylessly and attaches the CycloneDX SBOM as an attestation. It runs only on a push to `main`. It reads three repository variables the human must create before it can succeed: `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY`. Nothing is run locally.
14. **PROC-04 expected list.** Each is a change to an existing assertion or guard list, not a loosening:
    - `Phase.ORDER`: `P5` replaced by `P5a`, `P5b`;
    - `RegisterRulesTest:60`: `Phase.isDue("—", "P5")` becomes `"P5a"`;
    - `RegisterRulesTest:103`: `rank("P4b") < rank("P5")` becomes `rank("P4b") < rank("P5a")`;
    - `ComplyMeterTagGuard.APPROVED_TAG_KEYS`: adds `copy` and `pool`;
    - `purpose-register.yaml` `logAttributes`: adds the new event fields;
    - `infra/terraform/modules/comply-stack/main.tf` accessor list for `comply-tenant-ref-key`: `["api"]` becomes `["api", "scan"]`, and any `InfraPolicyTest` assertion that pins it;
    - `ScanExecutionTest` and the other two construction sites of `ScanExecution` change their constructor call (no assertion changes).
    - Possibly `ArchitectureTest`, if an allow-list names controllers or core packages explicitly. **Gate B ruling (2026-11-29): pre-approved.** The implementer may add only `DerivedStateController` to the existing allow-list, and lists the change under PROC-04. Any other `ArchitectureTest` change still stops for a human ruling.
15. **human — Worker tenant-ref key.** `scan_completed` needs `tenant_ref`, and the worker has no hasher. The worker reads `comply.tenant-ref-key: ${COMPLY_TENANT_REF_KEY}`; Terraform grants the scan service account access to the existing `comply-tenant-ref-key` secret and adds it to the worker's `env_from_sm`. This is an infrastructure change.
16. **Count correction.** The umbrella has 23 `P5` rows, not 24, and P5a has 19 non-decision rows, not 20. With the three decision rows, P5a has 22 rows and P5b 4. The gate count is 22.
17. **human — A new Terraform module for the operations alerts (corrects §4 and §5.3).** The seven log metrics, the five OBS-20..OBS-24 policies and the dashboard go into a new module `infra/terraform/modules/operations-monitoring`, called from `comply-stack`, instead of the existing `monitoring` module. The existing alert-count assertions (`InfraPolicyTest:249`, 8 in `monitoring`; `:431`, 3 in `comply-stack`) stay unchanged, so PROC-04 has nothing to list for them. Each policy's documentation links to its section of `docs/runbooks/operations.md` through `var.runbook_url`. Nothing is planned or applied.

## File Structure

| Path | Responsibility | Task |
|---|---|---|
| `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` | phase map, decision log, register | 1, 11 |
| `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java` | phase order | 1 |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java` | phase tests | 1 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/CostModel.java` | the one cost model | 2 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/domain/ScanMeasurement.java` | per-scan measurement | 2 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/domain/ScanCostPolicy.java` | rates and budget for scans | 2 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/ScanExecution.java` | terminal measurement, delivery attempt | 2 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/port/ScanTelemetry.java` | `terminal`, `accepted` | 2, 3 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/port/PublishedRulesetReader.java` | `catalogPublishedAt` | 2 |
| `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/testing/LogCapture.java` | JSON log capture for tests (API test-jar) | 2 |
| `platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/{MicrometerWorkerTelemetry,WorkerScanTelemetry,WorkerConfiguration,PushController}.java` | meters, event, hasher, trace | 2, 3 |
| `platform/comply-adapters/src/main/resources/db/migration/V11__operational_readiness.sql` | traceparent, source_check grant | 3 |
| `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/Traceparents.java` | W3C traceparent helper | 3 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/application/port/TraceparentSource.java` | current traceparent port | 3 |
| `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/{JdbcScanRepository,JdbcOutboxRelayRepository}.java` | traceparent on the outbox | 3 |
| `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/WorkerTraceContinuationIT.java` and `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/observability/ScanTraceCorrelationIT.java` | GCP-12 tests | 3 |
| `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/TracingCommandPublisher.java` | fast-path traceparent | 3 |
| `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/DerivedStateCheck.java` and `.../port/SourceFreshness.java` | derived-state report | 4 |
| `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/DerivedStateController.java` | endpoint | 4 |
| `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcSourceFreshness.java` | last good check per source | 4 |
| `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/{PoolUsageReporter,ThrottleLoggingModelGateway}.java` | OBS-22, OBS-23 sources | 5 |
| `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/PoolUsage.java` | Hikari pool usage | 5 |
| `infra/terraform/modules/operations-monitoring/{main,variables}.tf` | log metrics, alerts, dashboard (decision 17) | 5 |
| `infra/terraform/modules/comply-stack/main.tf` | worker secret, scheduler job, `operations_monitoring` module call | 2, 4, 5 |
| `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java` | AC-03 audit | 6 |
| `.github/workflows/ci.yml` (append) and `CiWorkflowTest.java` | SEC-22 | 7 |
| `platform/comply-adapters/src/main/resources/db/rollback/R6..R11` and `MigrationRollbackIT.java` | AC-17 rollback | 8 |
| `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/DeadLetterReplayIT.java` | AC-17 DLQ replay | 8 |
| `docs/runbooks/operations.md` and `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RunbookTest.java` | runbook and its anchor check | 8 |
| `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/*` | load harness and report test | 9 |
| `docs/superpowers/evidence/P5a-load.md` | load report | 9 |
| `platform/README.md` and `ReadmeTruthLabelsTest.java` | truth labels | 10 |
| `docs/superpowers/evidence/P5a-gate.md` | gate record | 11 |

## Requirement map

| ID | Task | Implements location | Verifying test(s) |
|---|---|---|---|
| DEC-P5-SPLIT | 1 | `Phase` | `RegisterRulesTest#DECP5SPLIT_PROC02_phaseFiveSlicesFollowP4bAndP5IsUnknown` |
| DEC-LOAD-HARNESS | 9 | `LoadHarness`, worker `pom.xml` profile `comply-load` | `LoadReportTest#DECLOADHARNESS_TEST10_reportCoversTheWholeMatrix` |
| DEC-LOG-METRICS | 5 | `modules/operations-monitoring/main.tf` | `InfraPolicyTest#DECLOGMETRICS_OBS20_OBS21_OBS22_OBS23_OBS24_AC17_alertsAreBuiltOnLogMetrics` |
| FR-14 | 2 | `ScanMeasurement`, `ScanExecution` | `ScanMeasurementTest#FR14_OBS16_*`, `ScanExecutionTest#FR14_*`, `ScanMeasurementIT#FR14_OBS16_*` |
| OBS-16 | 2 | `ScanMeasurement`, `CostModel` | `ScanMeasurementTest#FR14_OBS16_*`, `CostModelTest#OBS16_*` |
| GCP-12 | 3 | `Traceparents`, `PushController`, `JdbcScanRepository`, `TracingCommandPublisher` | `ScanTraceCorrelationIT#GCP12_*`, `WorkerTraceContinuationIT#GCP12_*`, `TraceparentsTest#GCP12_*`, `OutboxRelayTest#GCP12_*` |
| DATA-42 | 4 | `DerivedStateCheck`, `DerivedStateController` | `DerivedStateCheckTest#DATA42_*`, `DerivedStateCheckIT#DATA42_*`, `InfraPolicyTest#DATA42_*` |
| OBS-20..OBS-24 | 5 | `modules/operations-monitoring/main.tf`, `PoolUsageReporter`, `ThrottleLoggingModelGateway` | `InfraPolicyTest#DECLOGMETRICS_*`, `PoolUsageReporterTest#OBS22_*`, `ThrottleLoggingModelGatewayTest#OBS23_*` |
| AC-03 | 6 | `purpose-register.yaml` | `PurposeRegisterIT#AC03_*` |
| SEC-22 | 7 | `ci.yml` `images` job | `CiWorkflowTest#SEC22_*` |
| AC-17 | 5, 8 | `operations-monitoring`, rollback scripts, `operations.md` | `MigrationRollbackIT#AC17_*`, `DeadLetterReplayIT#AC17_*`, `RunbookTest#AC17_*`, `InfraPolicyTest#DECLOGMETRICS_*` |
| TEST-10, NFR-02, NFR-03, NFR-09, REL-13 | 9 | `LoadHarness` | `LoadReportTest#*` |
| AC-18, PROC-09 | 10 | `platform/README.md` | `ReadmeTruthLabelsTest#AC18_PROC09_*`, `ReadmeTruthLabelsTest#AC18_*`; evidence mention in `P5a-gate.md` |

---

### Task 1: The P5a/P5b split and the three decisions

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (phase map line 829, decision log after line 848, register DEC rows after line 1542, the 23 `| P5 |` rows)
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java:60,103` (PROC-04 entries)

**Interfaces:**
- Produces: the labels `P5a` and `P5b`, used by `-Dcomply.phase=P5a` in every later task.

- [ ] **Step 1: Write the failing test**

Add to `RegisterRulesTest`:

```java
    @Test
    @Tag("DEC-P5-SPLIT")
    @Tag("PROC-02")
    void DECP5SPLIT_PROC02_phaseFiveSlicesFollowP4bAndP5IsUnknown() {
        assertThat(Phase.rank("P4b")).isLessThan(Phase.rank("P5a"));
        assertThat(Phase.rank("P5a")).isLessThan(Phase.rank("P5b"));
        assertThatThrownBy(() -> Phase.rank("P5")).isInstanceOf(IllegalArgumentException.class);
    }
```

Add `"DEC-P5-SPLIT"` to the test class's `@Implements` if it has one.

Change the two existing assertions (PROC-04, decision 14), and nothing else in those methods:
- line 60: `assertThat(Phase.isDue("—", "P5")).isFalse();` → `assertThat(Phase.isDue("—", "P5a")).isFalse();`
- line 103: `assertThat(Phase.rank("P4b")).isLessThan(Phase.rank("P5"));` → `assertThat(Phase.rank("P4b")).isLessThan(Phase.rank("P5a"));`

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=RegisterRulesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL with `IllegalArgumentException` for `P5a`.

- [ ] **Step 3: Change `Phase`**

```java
    private static final List<String> ORDER = List.of("P0", "P1", "P2a", "P2b", "P3a", "P3b", "P4a", "P4b", "P5a",
            "P5b");
```

Add `"DEC-P5-SPLIT"` to the class's `@Implements`, and one sentence to its Javadoc: "P5 is split into P5a (local evidence) and P5b (deployed stack) by DEC-P5-SPLIT."

- [ ] **Step 4: Edit the umbrella spec**

Replace phase-map line 829 with two lines:

```
| P5a | Per-scan measurement and cost, log-metric alerts and dashboard, trace correlation, local load harness, derived-state check, purpose audit, image signing, migration-rollback and DLQ-replay rehearsals, README truth labels | P5a gate (PROC-08) |
| P5b | Availability, the envelope on deployed infrastructure, point-in-time restore, mixed-version rollout and restore/replay on a deployed stack | Launch approval |
```

Append to the decision log after line 848 (DEC-DISPOSER-ROLE):

```
| DEC-P5-SPLIT | 2026-11-29 | Phase 5 is split. P5a holds the rows provable on one machine with no cloud access; P5b holds NFR-01, AC-16, DATA-43 and AC-14, which need a deployed stack and run after the DEC-CRED rotation. Launch approval (PROC-09) follows P5b. | 15.6, 16 |
| DEC-LOAD-HARNESS | 2026-11-29 | A Java load harness against the Testcontainers stack (real PostgreSQL, API and worker in-process, model stubbed) replaces k6. It writes a committed report; a tagged test checks the report in every build. Amends 15.2. | 14, 15.2 |
| DEC-LOG-METRICS | 2026-11-29 | With no OTLP metrics pipeline, alerts are built on log-based metrics from structured events. Micrometer meters stay for local use and future export. | 14 |
```

Append to the register after line 1542 (the DEC-DISPOSER-ROLE row):

```
| DEC-P5-SPLIT | P5a | (session decision) | 15.6, 16 | T | PLANNED |
| DEC-LOAD-HARNESS | P5a | (session decision) | 14, 15.2 | T | PLANNED |
| DEC-LOG-METRICS | P5a | (session decision) | 14 | T | PLANNED |
```

Move the 23 `| P5 |` rows with a scratch script (in the session scratchpad, run with `python3 -I`): rows whose ID is `NFR-01`, `AC-16`, `DATA-43` or `AC-14` get `| P5b |`; every other `| P5 |` row gets `| P5a |`. Change only the phase cell.

- [ ] **Step 5: Check the counts**

- `grep -c "^| [A-Z0-9-]* | P5 |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` → `0`
- `grep -c "^| [A-Z0-9-]* | P5a |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` → `22`
- `grep -c "^| [A-Z0-9-]* | P5b |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` → `4`

If the traceability build reports a stale recorded source hash for the register (`SpecRegister.recordedSourceHash()`), update it the way the P4b split commit did (find it with `git log --oneline -S "DEC-P4-SPLIT" -- docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`).

- [ ] **Step 6: Run the tests**

Run the Step 2 command. Expected: PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS; the traceability report lists the 22 P5a rows as open without failing.

- [ ] **Step 7: Commit**

Stage the three files by explicit path, then commit with the message "Split Phase 5 into P5a and P5b".

### Task 2: Per-scan measurement and cost (FR-14, OBS-16)

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/CostModel.java`
- Delete (`git rm`): `platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/domain/CostModel.java`. Its users change imports only: `AiConfiguration`, `ExplanationConfiguration`, `ExplanationLimits`, `ExplainScan`, `AgentWorkflow`, and the tests `ExplanationLimitsTest`, `ExplainScanTest`, `RunBudgetTest`, `AgentWorkflowTest`, `AgentEvaluationTest` (`grep -rln "inference.domain.CostModel" platform` lists them).
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/domain/ScanMeasurement.java`, `.../scan/domain/ScanCostPolicy.java`
- Modify: `.../scan/application/ScanExecution.java`, `.../scan/application/port/ScanTelemetry.java`, `.../scan/application/port/PublishedRulesetReader.java`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcPublishedRulesetReader.java`
- Modify: worker `MicrometerWorkerTelemetry`, `WorkerScanTelemetry`, `WorkerConfiguration`, `PushController`, `src/main/resources/application.yaml`; worker test `WorkerTestSupport.workerDatabase`
- Modify: API `AiConfiguration`, `ExplanationConfiguration`, `src/main/resources/application.yaml`
- Modify: `infra/terraform/modules/comply-stack/main.tf` (accessor line 118; `module "scan_worker"` `env_from_sm`); `InfraPolicyTest` (one new test)
- Modify: `platform/data-dictionary/purpose-register.yaml` (`logAttributes`)
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/CostModelTest.java`, `.../scan/domain/ScanMeasurementTest.java`, `ScanExecutionTest` (three new tests), the adapter IT for `JdbcPublishedRulesetReader` (one new test), `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/testing/LogCapture.java` (in the API test-jar, which the worker tests already depend on), `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/ScanMeasurementIT.java`

**Interfaces:**
- Produces:
  - `shared.domain.CostModel(long inputMicrosPer1k, long outputMicrosPer1k, long runtimeMicrosPerSecond)`; `CostModel(long, long)`; `long costMicros(long inputTokens, long outputTokens)` (unchanged); `long scanCostMicros(Duration runtime, long billableTokens)`.
  - `scan.domain.ScanCostPolicy(CostModel model, long budgetMicros)`; `static ScanCostPolicy free()`.
  - `scan.domain.ScanMeasurement(TenantId tenantId, UUID scanId, ScanState outcome, Duration acceptToTerminal, int retries, Optional<Duration> catalogAge, long billableTokens, long costMicros, boolean overBudget)`; `static ScanMeasurement of(Scan terminal, Instant terminalAt, int deliveryAttempt, Optional<Instant> catalogPublishedAt, long billableTokens, ScanCostPolicy cost)`.
  - `ScanTelemetry.terminal(ScanMeasurement)`, default no-op.
  - `PublishedRulesetReader.catalogPublishedAt(CatalogVersionId)`, default `Optional.empty()`.
  - `ScanExecution(..., ScanSettings settings, ScanCostPolicy cost, Clock clock)`; `handle(ScanRequested message, int deliveryAttempt)`; `handle(ScanRequested)` calls it with 1.
  - Worker bean `TenantRefHasher`; test helper `io.github.mjh5153.comply.runtime.api.testing.LogCapture`: `public static LogCapture start()`, `List<Map<String, Object>> events(String event)`, `void stop()`. Task 3 uses both.

- [ ] **Step 1: Write the failing core tests**

`CostModelTest`:

```java
@Implements({"OBS-16"})
class CostModelTest {
    @Test
    @Tag("OBS-16")
    void OBS16_scanCostIsRuntimeTimesRatePlusTokensTimesOutputRate() {
        CostModel model = new CostModel(300, 2500, 30);
        assertThat(model.scanCostMicros(Duration.ofMillis(2500), 0)).isEqualTo(75);
        assertThat(model.scanCostMicros(Duration.ofSeconds(2), 1000)).isEqualTo(60 + 2500);
        assertThat(model.scanCostMicros(Duration.ZERO, 0)).isZero();
        assertThat(new CostModel(300, 2500).costMicros(1000, 1000)).isEqualTo(2800);
        assertThat(new CostModel(300, 2500).runtimeMicrosPerSecond()).isZero();
        assertThatThrownBy(() -> new CostModel(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CostModel(0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
```

Runtime cost is `runtimeMillis × runtimeMicrosPerSecond ÷ 1000`; token cost is `billableTokens × outputMicrosPer1k ÷ 1000`; both use integer division. Billable tokens are output plus thinking (DEC-THINKING-TOKENS), priced at the output rate.

`ScanMeasurementTest`:

```java
@Implements({"FR-14", "OBS-16"})
class ScanMeasurementTest {
    static final TenantId TENANT = TenantId.of("8d3c1f6e-2b4a-4e8f-9c7d-1a2b3c4d5e6f");
    static final Instant ACCEPTED = Instant.parse("2026-11-29T10:00:00Z");
    static final ScanCostPolicy COST = new ScanCostPolicy(new CostModel(300, 2500, 30), 100);

    /** A scan accepted at ACCEPTED and walked through the legal moves to {@code end}. */
    static Scan scan(ScanState... path) {
        Scan scan = Scan.accepted(TENANT, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CatalogVersionId.of(UUID.randomUUID().toString()),
                        RulesetVersionId.of(UUID.randomUUID().toString()), "engine/1", null, null, null),
                ScanFakes.hash("fingerprint"), ScanOptions.none().hash(), ACCEPTED);
        for (ScanState next : path) {
            scan = scan.moveTo(next, ACCEPTED);
        }
        return scan;
    }

    static Scan completed() {
        return scan(ScanState.QUEUED, ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE, ScanState.PERSISTING,
                ScanState.COMPLETED);
    }

    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aCompletedScanIsMeasuredFromAcceptanceWithRetriesCatalogAgeAndCost() {
        ScanMeasurement m = ScanMeasurement.of(completed(), ACCEPTED.plusMillis(1800), 3,
                Optional.of(ACCEPTED.minus(Duration.ofHours(5))), 0, COST);
        assertThat(m.outcome()).isEqualTo(ScanState.COMPLETED);
        assertThat(m.acceptToTerminal()).isEqualTo(Duration.ofMillis(1800));
        assertThat(m.retries()).isEqualTo(2);
        assertThat(m.catalogAge()).contains(Duration.ofHours(5));
        assertThat(m.billableTokens()).isZero();
        assertThat(m.costMicros()).isEqualTo(54);
        assertThat(m.overBudget()).isFalse();
        assertThat(m.tenantId()).isEqualTo(TENANT);
    }

    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aScanOverTheBudgetIsFlaggedAndAnUnknownCatalogAgeIsEmpty() {
        ScanMeasurement m = ScanMeasurement.of(scan(ScanState.EXPIRED), ACCEPTED.plusSeconds(4), 1,
                Optional.empty(), 0, COST);
        assertThat(m.costMicros()).isEqualTo(120);
        assertThat(m.overBudget()).isTrue();
        assertThat(m.catalogAge()).isEmpty();
        assertThat(m.retries()).isZero();
        assertThat(m.outcome()).isEqualTo(ScanState.EXPIRED);
    }

    @Test
    @Tag("FR-14")
    void FR14_onlyTerminalOutcomesAreMeasuredAttemptsStartAtOneAndSkewIsClampedToZero() {
        assertThatThrownBy(() -> ScanMeasurement.of(scan(ScanState.QUEUED, ScanState.EVALUATING), ACCEPTED, 1,
                Optional.empty(), 0, COST)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ScanMeasurement.of(completed(), ACCEPTED, 0, Optional.empty(), 0, COST))
                .isInstanceOf(IllegalArgumentException.class);
        ScanMeasurement skewed = ScanMeasurement.of(completed(), ACCEPTED.minusSeconds(1), 1,
                Optional.of(ACCEPTED.plusSeconds(10)), 0, COST);
        assertThat(skewed.acceptToTerminal()).isEqualTo(Duration.ZERO);
        assertThat(skewed.catalogAge()).contains(Duration.ZERO);
    }
}
```

Match the id constructors (`CatalogVersionId.of`, `RulesetVersionId.of`, `TenantId.of`) and `ScanFakes.hash` to what `ScanExecutionTest` uses; read its constants `CATALOG`, `RULESET`, `TENANT_A` first.

- [ ] **Step 2: Run them to see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='CostModelTest,ScanMeasurementTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (the classes do not exist).

- [ ] **Step 3: Write the core classes**

`shared/domain/CostModel.java` (read the old class first and keep any extra member it has, unchanged):

```java
/** The one cost model: model tokens and runtime, in micro-dollars. Rates are configuration (OBS-14, OBS-16). */
@Implements({"OBS-14", "EVAL-07", "OBS-16"})
public record CostModel(long inputMicrosPer1k, long outputMicrosPer1k, long runtimeMicrosPerSecond) {
    public CostModel {
        if (inputMicrosPer1k < 0 || outputMicrosPer1k < 0 || runtimeMicrosPerSecond < 0) {
            throw new IllegalArgumentException("cost rates must not be negative");
        }
    }

    /** Token-only model, as the inference and explanation code built it before P5a. */
    public CostModel(long inputMicrosPer1k, long outputMicrosPer1k) {
        this(inputMicrosPer1k, outputMicrosPer1k, 0);
    }

    public long costMicros(long inputTokens, long outputTokens) {
        return (inputTokens * inputMicrosPer1k + outputTokens * outputMicrosPer1k) / 1000;
    }

    /** Runtime plus billable (output and thinking) tokens. */
    public long scanCostMicros(Duration runtime, long billableTokens) {
        return runtime.toMillis() * runtimeMicrosPerSecond / 1000 + billableTokens * outputMicrosPer1k / 1000;
    }
}
```

Then `git rm` the old file and fix every import.

`scan/domain/ScanCostPolicy.java`:

```java
@Implements({"OBS-16", "OBS-24"})
public record ScanCostPolicy(CostModel model, long budgetMicros) {
    public ScanCostPolicy {
        Objects.requireNonNull(model, "model");
        if (budgetMicros < 0) {
            throw new IllegalArgumentException("budgetMicros must not be negative");
        }
    }

    public static ScanCostPolicy free() {
        return new ScanCostPolicy(new CostModel(0, 0, 0), Long.MAX_VALUE);
    }
}
```

`scan/domain/ScanMeasurement.java`:

```java
/** What one scan cost and how long it took, built when the worker moves it to a terminal state (FR-14, OBS-16). */
@Implements({"FR-14", "OBS-16"})
public record ScanMeasurement(TenantId tenantId, UUID scanId, ScanState outcome, Duration acceptToTerminal,
                              int retries, Optional<Duration> catalogAge, long billableTokens, long costMicros,
                              boolean overBudget) {
    public ScanMeasurement {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(acceptToTerminal, "acceptToTerminal");
        Objects.requireNonNull(catalogAge, "catalogAge");
        if (!outcome.terminal()) {
            throw new IllegalArgumentException("not a terminal outcome: " + outcome);
        }
    }

    public static ScanMeasurement of(Scan terminal, Instant terminalAt, int deliveryAttempt,
                                     Optional<Instant> catalogPublishedAt, long billableTokens, ScanCostPolicy cost) {
        if (deliveryAttempt < 1) {
            throw new IllegalArgumentException("deliveryAttempt starts at 1");
        }
        Duration took = nonNegative(Duration.between(terminal.acceptedAt(), terminalAt));
        Optional<Duration> age = catalogPublishedAt.map(p -> nonNegative(Duration.between(p, terminal.acceptedAt())));
        long micros = cost.model().scanCostMicros(took, billableTokens);
        return new ScanMeasurement(terminal.tenantId(), terminal.scanId(), terminal.status(), took,
                deliveryAttempt - 1, age, billableTokens, micros, micros > cost.budgetMicros());
    }

    private static Duration nonNegative(Duration d) {
        return d.isNegative() ? Duration.ZERO : d;
    }
}
```

`ScanTelemetry` gains:

```java
    /** A scan reached a terminal state through the worker (FR-14). */
    default void terminal(ScanMeasurement measurement) {
    }
```

`PublishedRulesetReader` gains:

```java
    /** When the catalog version was published, if known (FR-14 catalog age). */
    default Optional<Instant> catalogPublishedAt(CatalogVersionId catalog) {
        return Optional.empty();
    }
```

- [ ] **Step 4: Run the core tests**

Run the Step 2 command. Expected: PASS.

- [ ] **Step 5: Write the failing `ScanExecutionTest` tests**

In `ScanExecutionTest`:
- `RecordingExecutionTelemetry` (line 690) gains `final List<ScanMeasurement> terminals = new ArrayList<>();` and `public void terminal(ScanMeasurement m) { terminals.add(m); }`.
- The fixture's reader gains `Instant publishedAt = NOW.minus(Duration.ofDays(1));` and overrides `catalogPublishedAt` to return `Optional.ofNullable(publishedAt)`.
- The fixture's `new ScanExecution(...)` (line 98) passes `new ScanCostPolicy(new CostModel(300, 2500, 30), 5000)` after `ScanFakes.settings(Set.of())`. This is a construction change, not an assertion change.

```java
    @Test
    @Tag("FR-14")
    void FR14_aCompletedScanIsMeasuredOnceWithItsDeliveryAttemptAndCatalogAge() {
        Fixture f = new Fixture();
        Scan accepted = f.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));

        assertThat(asTenantA(() -> f.execution.handle(f.messageFor(accepted), 3)))
                .isEqualTo(DeliveryOutcome.PROCESSED);

        assertThat(f.telemetry.terminals).hasSize(1);
        ScanMeasurement m = f.telemetry.terminals.get(0);
        assertThat(m.scanId()).isEqualTo(accepted.scanId());
        assertThat(m.outcome()).isEqualTo(ScanState.COMPLETED);
        assertThat(m.retries()).isEqualTo(2);
        assertThat(m.acceptToTerminal()).isEqualTo(Duration.between(NOW.minusSeconds(60), CLOCK.instant()));
        assertThat(m.catalogAge()).contains(Duration.between(f.reader.publishedAt, NOW.minusSeconds(60)));
        assertThat(m.billableTokens()).isZero();
    }

    @Test
    @Tag("FR-14")
    void FR14_aPermanentFailureACancelAndAnExpiryAreMeasuredButARetryableFailureIsNot() {
        Fixture permanent = new Fixture();
        Scan queued = permanent.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        permanent.reader.catalogPresent = false;
        assertThat(permanent.deliver(permanent.messageFor(queued))).isEqualTo(DeliveryOutcome.PERMANENT);
        assertThat(permanent.telemetry.terminals).extracting(ScanMeasurement::outcome)
                .containsExactly(ScanState.FAILED_PERMANENT);

        Fixture cancel = new Fixture();
        Scan requested = cancel.scanIn(ScanState.CANCEL_REQUESTED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(cancel.deliver(cancel.messageFor(requested))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(cancel.telemetry.terminals).extracting(ScanMeasurement::outcome)
                .containsExactly(ScanState.CANCELLED);

        Fixture stale = new Fixture();
        Scan abandoned = stale.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)),
                NOW.minus(LEASE).minusSeconds(1));
        assertThat(stale.deliver(stale.messageFor(abandoned))).isEqualTo(DeliveryOutcome.EXPIRED);
        assertThat(stale.telemetry.terminals).extracting(ScanMeasurement::outcome)
                .containsExactly(ScanState.EXPIRED);

        Fixture flaky = new Fixture();
        Scan hit = flaky.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        flaky.reader.failRules = new TransientFailure("DB_UNAVAILABLE");
        assertThat(flaky.deliver(flaky.messageFor(hit))).isEqualTo(DeliveryOutcome.TRANSIENT);
        assertThat(flaky.stored(hit).status()).isEqualTo(ScanState.FAILED_RETRYABLE);
        assertThat(flaky.telemetry.terminals).isEmpty();
    }

    @Test
    @Tag("FR-14")
    void FR14_aTerminalWriteThatLosesItsCompareAndSetIsNotMeasured() {
        Fixture race = new Fixture();
        Scan queued = race.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        race.reader.catalogPresent = false;
        race.reader.whileCheckingCatalog = () -> {
            Scan current = race.rows.rows.get(queued.scanId());
            race.rows.rows.put(queued.scanId(), current.moveTo(ScanState.CANCEL_REQUESTED, NOW));
        };
        assertThat(race.deliver(race.messageFor(queued))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(race.telemetry.terminals).as("only the winning CANCELLED write is measured")
                .extracting(ScanMeasurement::outcome).containsExactly(ScanState.CANCELLED);
    }
```

If `Fixture` keeps `execution` private, make it package-private; that is not an assertion change. If `DeliveryOutcome` has no `PERMANENT` value, use the value `failed()` returns (read the enum).

- [ ] **Step 6: Change `ScanExecution`**

- Add a constructor parameter `ScanCostPolicy cost` after `ScanSettings settings` (`Objects.requireNonNull`). Update the only other construction site, `WorkerConfiguration:120`.
- Add `public DeliveryOutcome handle(ScanRequested message, int deliveryAttempt)` holding today's body; the existing `handle(ScanRequested)` becomes `return handle(message, 1);`. Pass the attempt into `Run` (a new final field `deliveryAttempt`), and to `failed`/`retryable`.
- Route every compare-and-set through one method, so a terminal move is measured exactly when this delivery's write wins:

```java
    /** The only writer of scan status here; measures a terminal move this delivery made (FR-14). */
    private boolean write(Scan next, long expectedVersion, int deliveryAttempt) {
        if (!scans.update(next, expectedVersion)) {
            return false;
        }
        if (next.status().terminal()) {
            measure(next, deliveryAttempt);
        }
        return true;
    }

    private void measure(Scan terminal, int deliveryAttempt) {
        try {
            Optional<Instant> published = reader.catalogPublishedAt(terminal.pinned().catalog());
            telemetry.terminal(ScanMeasurement.of(terminal, clock.instant(), deliveryAttempt, published, 0, cost));
        } catch (RuntimeException e) {
            // Measurement never changes the outcome of a delivery.
        }
    }
```

- Replace the four `scans.update(` calls (lines 97, 120, 295, 314) with `write(...)`. The billable token count is 0, because scans make no model call (spec §5.1).
- Add `"FR-14"` to the class's `@Implements`.

- [ ] **Step 7: Run the core tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test`
Expected: PASS, with every existing `ScanExecutionTest` test unchanged.

- [ ] **Step 8: Read `catalog_version.published_at` in the adapter**

In `JdbcPublishedRulesetReader`:

```java
    @Override
    public Optional<Instant> catalogPublishedAt(CatalogVersionId catalog) {
        return jdbc.sql("select published_at from comply.catalog_version where catalog_version_id = :id")
                .param("id", catalog.value())
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }
```

Match the `.param` value type to the one `catalogExists` (line 112) uses. `worker_rw` already has `SELECT` on `comply.catalog_version` (V9:340).

Add one test to the adapter IT that already covers `JdbcPublishedRulesetReader` (find it with `grep -rl "JdbcPublishedRulesetReader" platform/comply-adapters/src/test`):

```java
    @Test
    @Tag("FR-14")
    void FR14_catalogPublishedAtIsTheCatalogVersionsPublicationTime() {
        Published published = ScanSeeds.publishedRuleset(DB, List.of(predicate), LOCATORS);
        OffsetDateTime stored = DB.admin().sql("select published_at from comply.catalog_version where catalog_version_id = :id")
                .param("id", UUID.fromString(published.catalogVersionId())).query(OffsetDateTime.class).single();
        assertThat(reader.catalogPublishedAt(CatalogVersionId.of(published.catalogVersionId())))
                .contains(stored.toInstant());
        assertThat(reader.catalogPublishedAt(CatalogVersionId.of(UUID.randomUUID().toString()))).isEmpty();
    }
```

Use the predicate, locator list and `reader` set-up the IT already has.

- [ ] **Step 9: Worker meters, event and hasher**

`MicrometerWorkerTelemetry` gains:

```java
    @Override
    public void terminal(ScanMeasurement m) {
        String outcome = m.outcome().name();
        Timer.builder("comply.scan.accept_to_terminal").tag("outcome", outcome)
                .publishPercentiles(0.5, 0.95, 0.99).register(registry).record(m.acceptToTerminal());
        DistributionSummary.builder("comply.scan.retries").tag("outcome", outcome).register(registry)
                .record(m.retries());
        m.catalogAge().ifPresent(age -> DistributionSummary.builder("comply.scan.catalog_age_seconds")
                .register(registry).record(age.toSeconds()));
        DistributionSummary.builder("comply.scan.cost_micros").register(registry).record(m.costMicros());
        logs.terminal(m);
    }
```

`WorkerScanTelemetry` takes a `TenantRefHasher` in its constructor and gains:

```java
    @Override
    public void terminal(ScanMeasurement m) {
        List<Object> fields = new ArrayList<>(List.of(
                kv("event", "scan_completed"),
                kv("scan_id", m.scanId().toString()),
                kv("tenant_ref", hasher.refFor(m.tenantId())),
                kv("trace_id", String.valueOf(MDC.get("traceId"))),
                kv("outcome", m.outcome().name()),
                kv("duration_ms", m.acceptToTerminal().toMillis()),
                kv("retries", m.retries()),
                kv("billable_tokens", m.billableTokens()),
                kv("cost_micros", m.costMicros()),
                kv("over_budget", m.overBudget())));
        m.catalogAge().ifPresent(age -> fields.add(kv("catalog_age_s", age.toSeconds())));
        LOG.info("scan completed", fields.toArray());
    }
```

`WorkerConfiguration`:

```java
    @Bean
    TenantRefHasher tenantRefHasher(@Value("${comply.tenant-ref-key}") String key) {
        return TenantRefHasher.fromConfiguredKey(key);
    }

    @Bean
    ScanCostPolicy scanCostPolicy(@Value("${comply.ai.cost.input-micros-per-1k:300}") long input,
                                  @Value("${comply.ai.cost.output-micros-per-1k:2500}") long output,
                                  @Value("${comply.cost.runtime-micros-per-second:30}") long runtime,
                                  @Value("${comply.cost.scan-budget-micros:5000}") long budget) {
        return new ScanCostPolicy(new CostModel(input, output, runtime), budget);
    }
```

The `scanTelemetry` bean takes the hasher: `new MicrometerWorkerTelemetry(registry, new WorkerScanTelemetry(hasher))`. `scanExecution(...)` takes the `ScanCostPolicy`. Add `"FR-14", "OBS-16"` to the `@Implements` of each changed worker class.

Worker `application.yaml`, under `comply:`:

```yaml
  tenant-ref-key: ${COMPLY_TENANT_REF_KEY}
  ai:
    cost:
      input-micros-per-1k: 300
      output-micros-per-1k: 2500
  cost:
    runtime-micros-per-second: 30
    scan-budget-micros: ${COMPLY_SCAN_BUDGET_MICROS:5000}
```

Every worker test context now needs the key. Add to `WorkerTestSupport.workerDatabase`:

```java
        registry.add("COMPLY_TENANT_REF_KEY", () -> "test-tenant-ref-key-0123456789abcdef0123456789");
```

Any worker test that builds a context without `workerDatabase` gets the same property.

`PushController`: read the envelope root's `deliveryAttempt` (`root.path("deliveryAttempt").asInt(1)`, and 1 when it is below 1) and call `execution.handle(scanRequested, attempt)` inside the existing `TenantContext.callAs`.

- [ ] **Step 10: One API `CostModel` bean**

In `AiConfiguration`, add:

```java
    @Bean
    CostModel costModel(@Value("${comply.ai.cost.input-micros-per-1k:300}") long inputMicros,
                        @Value("${comply.ai.cost.output-micros-per-1k:2500}") long outputMicros,
                        @Value("${comply.cost.runtime-micros-per-second:30}") long runtimeMicros) {
        return new CostModel(inputMicros, outputMicros, runtimeMicros);
    }
```

The bean methods that took the two `@Value` longs (`AiConfiguration:54-59`, `ExplanationConfiguration:101-112`) take `CostModel costModel` instead and stop constructing their own. Add `comply.cost.runtime-micros-per-second: 30` to the API `application.yaml`. Existing tests pass unchanged.

- [ ] **Step 11: Terraform: the worker reads the tenant-ref key (decision 15)**

In `infra/terraform/modules/comply-stack/main.tf`:
- secret accessors, line 118: `"comply-tenant-ref-key" = ["api"]` → `"comply-tenant-ref-key" = ["api", "scan"]`, keeping the file's alignment;
- `module "scan_worker"` `env_from_sm`: add `COMPLY_TENANT_REF_KEY = module.secrets.ids["comply-tenant-ref-key"]`, in the style of the API's entry.

If an existing `InfraPolicyTest` assertion pins the accessor list, update it and record it (PROC-04). Add:

```java
    @Test
    @Tag("FR-14")
    void FR14_theScanWorkerReadsTheTenantRefKeyFromSecretManager() throws Exception {
        String stack = module("comply-stack");
        assertThat(stack).containsPattern("\"comply-tenant-ref-key\"\\s*=\\s*\\[\"api\", \"scan\"\\]");
        String worker = block(stack, "module \"scan_worker\" {");
        assertThat(worker).containsPattern(
                "COMPLY_TENANT_REF_KEY\\s*=\\s*module\\.secrets\\.ids\\[\"comply-tenant-ref-key\"\\]");
    }
```

Check `module(...)` and `block(...)`'s real signatures in `InfraPolicyTest` and adapt the calls.

- [ ] **Step 12: Register the log attributes**

In `platform/data-dictionary/purpose-register.yaml`, add any of `scan_id`, `tenant_ref`, `trace_id`, `outcome`, `duration_ms`, `retries`, `catalog_age_s`, `billable_tokens`, `cost_micros`, `over_budget` that the `logAttributes` allow-list lacks (PROC-04 list).

- [ ] **Step 13: Write the worker IT**

`LogCapture` (API test tree, package `io.github.mjh5153.comply.runtime.api.testing`, public so the worker tests can use it):

```java
/** Test only: collects the structured fields of every log event in this JVM while started. */
@Implements({"FR-14", "GCP-12"})
public final class LogCapture {
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final ch.qos.logback.classic.Logger root =
            (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    public static LogCapture start() {
        LogCapture capture = new LogCapture();
        capture.appender.start();
        capture.root.addAppender(capture.appender);
        return capture;
    }

    public List<Map<String, Object>> events(String event) {
        List<Map<String, Object>> found = new ArrayList<>();
        for (ILoggingEvent e : List.copyOf(appender.list)) {
            Map<String, Object> fields = new LinkedHashMap<>(e.getMDCPropertyMap());
            Object[] args = e.getArgumentArray();
            if (args != null) {
                for (Object arg : args) {
                    if (arg instanceof ObjectAppendingMarker marker) {
                        fields.put(marker.getFieldName(), marker.getFieldValue());
                    }
                }
            }
            if (event.equals(fields.get("event"))) {
                found.add(fields);
            }
        }
        return found;
    }

    public void stop() {
        root.detachAppender(appender);
        appender.stop();
    }
}
```

`ObjectAppendingMarker` is `net.logstash.logback.marker.ObjectAppendingMarker`; `kv(...)` returns one. If `getFieldValue()` is not public in the encoder version on the classpath, read the value with `marker.toString()` and parse `name=value`.

`ScanMeasurementIT` (worker): `@SpringBootTest(webEnvironment = RANDOM_PORT)`, `@Import(TestPushAuthenticator.class)`, `@Implements({"FR-14", "OBS-16"})`, with `@DynamicPropertySource` calling `WorkerTestSupport.workerDatabase`, an `@Autowired TestRestTemplate http` and `@Autowired MeterRegistry registry`, and `@AfterAll` calling `ScanSeeds.retireActiveScans(DB.admin())`, as `ScanWorkerIT` does.

```java
    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aCompletedScanLogsScanCompletedAndRecordsTheMetersWithoutATenantTag() throws Exception {
        LogCapture logs = LogCapture.start();
        try {
            Seeded seeded = WorkerTestSupport.acceptedScan(WorkerTestSupport.publishRuleset());
            ObjectNode root = (ObjectNode) JSON.readTree(WorkerTestSupport.envelope(WorkerTestSupport.data(seeded.message()),
                    Map.of("eventType", "scan.requested", "schemaVersion", "1")));
            root.put("deliveryAttempt", 2);
            int status = WorkerTestSupport.post(http, JSON.writeValueAsString(root),
                    TestPushAuthenticator.HEADER);
            assertThat(status).isBetween(200, 299);

            List<Map<String, Object>> events = logs.events("scan_completed");
            assertThat(events).hasSize(1);
            Map<String, Object> e = events.get(0);
            assertThat(e.get("scan_id")).isEqualTo(seeded.scanId().toString());
            assertThat(e.get("outcome")).isEqualTo("COMPLETED");
            assertThat(e.get("retries")).isEqualTo(1);
            assertThat(String.valueOf(e.get("tenant_ref"))).doesNotContain(seeded.tenantId().value().toString());
            assertThat(e).containsKeys("duration_ms", "catalog_age_s", "billable_tokens", "cost_micros",
                    "over_budget", "trace_id");
            assertThat(e.get("billable_tokens")).isEqualTo(0L);
            assertThat(registry.find("comply.scan.accept_to_terminal").tag("outcome", "COMPLETED").timer())
                    .isNotNull();
            assertThat(registry.find("comply.scan.cost_micros").summary().count()).isPositive();
            for (String name : List.of("comply.scan.accept_to_terminal", "comply.scan.retries",
                    "comply.scan.catalog_age_seconds", "comply.scan.cost_micros")) {
                registry.find(name).meters().forEach(m -> assertThat(m.getId().getTags())
                        .extracting(io.micrometer.core.instrument.Tag::getKey)
                        .doesNotContain("tenant", "tenant_id", "tenant_ref"));
            }
        } finally {
            logs.stop();
        }
    }
```

`JSON` is a test-local `ObjectMapper`. Read `WorkerTestSupport` before writing this: use its real helpers for seeding an accepted scan, encoding the payload as base64 `data`, and the `Seeded` accessors (`message()`, `scanId()`, the tenant). The names above are the contract the assertions rely on, not the helper names.

- [ ] **Step 14: Run the module tests, then the full build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am verify -Dit.test=ScanMeasurementIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS.

- [ ] **Step 15: Commit**

Stage every file listed above by explicit path (the old `CostModel` is already staged by `git rm`), then commit with the message "Measure each terminal scan and estimate its cost".

### Task 3: V11 and trace correlation (GCP-12)

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V11__operational_readiness.sql`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/application/port/TraceparentSource.java`
- Create: `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/Traceparents.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/TracingCommandPublisher.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/PendingEvent.java` (nullable `traceparent`, five-argument constructor kept)
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/OutboxRelay.java` (drain sends the stored traceparent)
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/ScanAcceptance.java` (`telemetry.accepted`)
- Modify: `.../scan/application/port/ScanTelemetry.java` (`accepted`)
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcScanRepository.java` (stamps the traceparent on the outbox insert), `JdbcOutboxRelayRepository.java` (reads it), `ScanAdapters.java` (factory overload and bean)
- Modify: `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/LoggingScanTelemetry.java` (`scan_accepted`)
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ScanConfiguration.java` (`TraceparentSource` bean; `OutboxRelay` wraps its publisher)
- Modify: `platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/PushController.java` (continues the trace)
- Modify: `platform/data-dictionary/purpose-register.yaml` (`outbox_event.traceparent`; `logAttributes`)
- Test: `platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/TraceparentsTest.java`, `OutboxRelayTest` (one new test), `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/observability/ScanTraceCorrelationIT.java`, `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/WorkerTraceContinuationIT.java`

**Interfaces:**
- Consumes: `LogCapture` (Task 2); the `scan_completed` event and its `trace_id` field (Task 2).
- Produces:
  - `shared.application.port.TraceparentSource`: `Optional<String> current()`; `static TraceparentSource none()`.
  - `observability.Traceparents`: `static final Pattern FORMAT`; `static boolean valid(String)`; `static Optional<String> current(Tracer)`; `static String traceId(String traceparent)`.
  - `PendingEvent(TenantId, UUID, String, int, String payloadJson, String traceparent)`, nullable `traceparent`; the five-argument constructor passes `null`.
  - `ScanTelemetry.accepted(TenantId tenant, UUID scanId)`, default no-op.
  - Column `comply.outbox_event.traceparent text NULL`; `api_rw` gets `SELECT (source_id, outcome, finished_at)` on `comply.source_check` (Task 4 reads it).

- [ ] **Step 1: Write the failing `TraceparentsTest`**

```java
@Implements({"GCP-12"})
class TraceparentsTest {
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    @Tag("GCP-12")
    void GCP12_aTraceparentIsW3cVersionZeroAndItsTraceIdIsTheSecondField() {
        assertThat(Traceparents.valid("00-" + TRACE + "-00f067aa0ba902b7-01")).isTrue();
        assertThat(Traceparents.valid("00-" + TRACE.toUpperCase() + "-00f067aa0ba902b7-01")).isFalse();
        assertThat(Traceparents.valid("01-" + TRACE + "-00f067aa0ba902b7-01")).isFalse();
        assertThat(Traceparents.valid("00-" + TRACE + "-00f067aa0ba902b7")).isFalse();
        assertThat(Traceparents.valid(null)).isFalse();
        assertThat(Traceparents.traceId("00-" + TRACE + "-00f067aa0ba902b7-01")).isEqualTo(TRACE);
        assertThatThrownBy(() -> Traceparents.traceId("nonsense")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("GCP-12")
    void GCP12_theCurrentTraceparentComesFromTheCurrentSpanAndIsEmptyWithoutOne() {
        Tracer tracer = mock(Tracer.class);
        assertThat(Traceparents.current(tracer)).isEmpty();

        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn(TRACE);
        when(context.spanId()).thenReturn("00f067aa0ba902b7");
        when(context.sampled()).thenReturn(Boolean.TRUE);
        assertThat(Traceparents.current(tracer)).contains("00-" + TRACE + "-00f067aa0ba902b7-01");
        when(context.sampled()).thenReturn(null);
        assertThat(Traceparents.current(tracer)).contains("00-" + TRACE + "-00f067aa0ba902b7-00");
    }
}
```

`Tracer`, `Span` and `TraceContext` are `io.micrometer.tracing.*`. If `comply-observability` has no Mockito test dependency, add `org.mockito:mockito-core` with `test` scope (managed by the Spring Boot BOM, so no version).

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-observability -am test -Dtest=TraceparentsTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Write `Traceparents` and `TraceparentSource`**

```java
/** W3C trace context, version 00 only (GCP-12). */
@Implements({"GCP-12"})
public final class Traceparents {
    public static final Pattern FORMAT = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$");

    private Traceparents() {
    }

    public static boolean valid(String traceparent) {
        return traceparent != null && FORMAT.matcher(traceparent).matches();
    }

    public static String traceId(String traceparent) {
        Matcher m = traceparent == null ? null : FORMAT.matcher(traceparent);
        if (m == null || !m.matches()) {
            throw new IllegalArgumentException("not a traceparent");
        }
        return m.group(1);
    }

    public static Optional<String> current(Tracer tracer) {
        Span span = tracer.currentSpan();
        if (span == null) {
            return Optional.empty();
        }
        TraceContext context = span.context();
        String flags = Boolean.TRUE.equals(context.sampled()) ? "01" : "00";
        String value = "00-" + context.traceId() + "-" + context.spanId() + "-" + flags;
        return valid(value) ? Optional.of(value) : Optional.empty();
    }
}
```

`TraceparentSource` (core, no framework types):

```java
/** The current W3C traceparent, if a trace is active (GCP-12). Core never sees the tracing library. */
@Implements({"GCP-12"})
@FunctionalInterface
public interface TraceparentSource {
    Optional<String> current();

    static TraceparentSource none() {
        return Optional::empty;
    }
}
```

- [ ] **Step 4: Run it**

Run the Step 2 command. Expected: PASS.

- [ ] **Step 5: Write V11**

```sql
-- implements: GCP-12, DATA-42
-- P5a: the trace context of the request that wrote an outbox row, and read access to catalog freshness for the
-- derived-state check. Both additive; rolled back by db/rollback/R11__operational_readiness.sql.

ALTER TABLE comply.outbox_event
    ADD COLUMN traceparent text NULL
        CONSTRAINT outbox_event_traceparent_format
        CHECK (traceparent ~ '^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$');

GRANT SELECT (source_id, outcome, finished_at) ON comply.source_check TO api_rw;
```

`api_rw`, `worker_rw` and `outbox_relay` already hold table-level `SELECT`/`INSERT` on `outbox_event` (V4:21, V9:21), so the new column needs no grant. `source_check` has no row-level security (it is `SHARED_CATALOG`).

Register the column in `purpose-register.yaml` under `outbox_event`:

```yaml
      traceparent: {purpose: "W3C trace context of the request that wrote the row, sent as a Pub/Sub attribute (GCP-12)", missing: store SQL NULL when no trace is active, unknown: store SQL NULL, notApplicable: store SQL NULL, stale: not applicable}
```

- [ ] **Step 6: Carry the traceparent through the outbox**

`PendingEvent` gains a sixth component `String traceparent` (nullable; when not null it must satisfy the format, else `IllegalArgumentException`), plus:

```java
    public PendingEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson) {
        this(tenantId, eventId, eventType, schemaVersion, payloadJson, null);
    }
```

Its `toString` stays as it is (it never prints the payload; the traceparent is not printed either). Core cannot use `Traceparents`; copy the regex into a private constant in `PendingEvent`.

`JdbcScanRepository` gains a constructor `JdbcScanRepository(TenantScopedJdbc scoped, DataSource dataSource, TraceparentSource traceparents)`; the existing two-argument constructor passes `TraceparentSource.none()`. `insertEvent` writes the column:

```java
    private void insertEvent(OutboxEvent event) {
        jdbc.sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at,
                    traceparent)
                values (:tenant, :event, :type, :version, cast(:payload as jsonb), :created, :traceparent)""")
                .param("tenant", event.tenantId().value())
                .param("event", event.eventId())
                .param("type", event.eventType())
                .param("version", event.schemaVersion())
                .param("payload", event.payloadJson())
                .param("created", offset(event.createdAt()))
                .param("traceparent", traceparents.current().orElse(null), Types.VARCHAR)
                .update();
    }
```

`ScanAdapters` gains `public static JdbcScanRepository scanRepository(DataSource dataSource, TraceparentSource traceparents)`, and its `jdbcScanRepository` bean becomes:

```java
    @Bean
    JdbcScanRepository jdbcScanRepository(DataSource dataSource, ObjectProvider<TraceparentSource> traceparents) {
        return scanRepository(dataSource, traceparents.getIfAvailable(TraceparentSource::none));
    }
```

`JdbcOutboxRelayRepository.publishOldest` selects `traceparent` and builds the six-argument `PendingEvent`.

`OutboxRelay.drain` sends the stored value:

```java
                var sent = outbox.publishOldest(settings.drainAge(), clock.instant(), event -> publisher.publish(
                        topic, event.payloadJson(), attributes(event.eventType(), event.schemaVersion(),
                                event.traceparent())));
```

```java
    private static Map<String, String> attributes(String eventType, int schemaVersion) {
        return Map.of("eventType", eventType, "schemaVersion", Integer.toString(schemaVersion));
    }

    private static Map<String, String> attributes(String eventType, int schemaVersion, String traceparent) {
        if (traceparent == null) {
            return attributes(eventType, schemaVersion);
        }
        return Map.of("eventType", eventType, "schemaVersion", Integer.toString(schemaVersion),
                "traceparent", traceparent);
    }
```

The fast path is unchanged in core: it runs on the request thread, so the API's `TracingCommandPublisher` adds the current traceparent. Add `"GCP-12"` to the `@Implements` of each changed class.

Add to `OutboxRelayTest` (extend `ScanFakes`' fake outbox with an `add(TenantId, String payload, Instant created, String traceparent)` overload that builds the six-argument `PendingEvent`):

```java
    @Test
    @Tag("GCP-12")
    void GCP12_theDrainSendsTheStoredTraceparentAndNoneWhenTheRowHasNone() {
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        outbox.add(TENANT_A, "{\"n\":1}", NOW.minusSeconds(300), traceparent);
        outbox.add(TENANT_A, "{\"n\":2}", NOW.minusSeconds(200));

        assertThat(relay.drain()).isEqualTo(new DrainReport(2, 0));

        assertThat(publisher.published.get(0).attributes()).isEqualTo(Map.of("eventType", "scan.requested",
                "schemaVersion", "1", "traceparent", traceparent));
        assertThat(publisher.published.get(1).attributes())
                .isEqualTo(Map.of("eventType", "scan.requested", "schemaVersion", "1"));
    }
```

The existing assertions at `OutboxRelayTest:66` and `:108` stay as they are: those rows carry no traceparent.

- [ ] **Step 7: The `scan_accepted` event**

`ScanTelemetry` gains:

```java
    /** A new scan was accepted (not deduplicated); the log event that opens the scan's trace (GCP-12). */
    default void accepted(TenantId tenant, UUID scanId) {
    }
```

`ScanAcceptance`, in the `Kind.ACCEPTED` branch, before `relay.fastPath(...)`:

```java
            telemetry.accepted(tenant, outcome.scan().scanId());
```

`LoggingScanTelemetry` overrides it:

```java
    @Override
    public void accepted(TenantId tenant, UUID scanId) {
        LOG.info("scan accepted",
                kv("event", "scan_accepted"),
                kv("scan_id", scanId.toString()),
                kv("tenant_ref", hasher.refFor(tenant)),
                kv("trace_id", String.valueOf(MDC.get("traceId"))));
    }
```

If the API's `MicrometerScanTelemetry` wraps `LoggingScanTelemetry` rather than the other way round, forward `accepted` to it as the other log methods are forwarded. Add `scan_accepted`'s fields to `logAttributes` if missing.

- [ ] **Step 8: The API stamps and publishes the traceparent**

`TracingCommandPublisher`:

```java
/** Adds the current traceparent to a fast-path publish, which runs on the request thread (GCP-12). */
@Implements({"GCP-12"})
public final class TracingCommandPublisher implements CommandPublisher {
    private final CommandPublisher delegate;
    private final TraceparentSource traceparents;

    public TracingCommandPublisher(CommandPublisher delegate, TraceparentSource traceparents) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.traceparents = Objects.requireNonNull(traceparents, "traceparents");
    }

    @Override
    public void publish(String topic, String messageJson, Map<String, String> attributes) {
        if (attributes.containsKey("traceparent")) {
            delegate.publish(topic, messageJson, attributes);
            return;
        }
        Optional<String> current = traceparents.current();
        if (current.isEmpty()) {
            delegate.publish(topic, messageJson, attributes);
            return;
        }
        Map<String, String> traced = new HashMap<>(attributes);
        traced.put("traceparent", current.get());
        delegate.publish(topic, messageJson, Map.copyOf(traced));
    }
}
```

In `ScanConfiguration`:

```java
    @Bean
    TraceparentSource traceparentSource(ObjectProvider<Tracer> tracer) {
        return () -> {
            Tracer t = tracer.getIfAvailable();
            return t == null ? Optional.empty() : Traceparents.current(t);
        };
    }
```

and the `outboxRelay` bean takes `TraceparentSource traceparents` and passes `new TracingCommandPublisher(publisher, traceparents)` instead of `publisher`. Wrapping at this one construction site means a test's `RecordingCommandPublisher` bean is wrapped too.

Production keeps Spring Boot's default sampling; for a request that arrives with a traceparent, its sampled flag decides. Only the ITs set `management.tracing.sampling.probability=1.0`, in their `@SpringBootTest` properties.

- [ ] **Step 9: The worker continues the trace**

In `PushController.decode`, also return the `traceparent` attribute when it is valid. Change the private return type to a small private record `Decoded(ScanRequested message, String traceparent, int deliveryAttempt)` (Task 2 already reads `deliveryAttempt`; keep both reads in this one place). The constructor gains `Tracer tracer` and `Propagator propagator` (`io.micrometer.tracing`). Around the `TenantContext.callAs(...)` call:

```java
            Span span = decoded.traceparent() == null
                    ? tracer.nextSpan().name("scan.deliver")
                    : propagator.extract(Map.of("traceparent", decoded.traceparent()), Map::get)
                            .name("scan.deliver").start();
            try (Tracer.SpanInScope scope = tracer.withSpan(span.start())) {
                outcome = TenantContext.callAs(principal,
                        () -> execution.handle(decoded.message(), decoded.deliveryAttempt()));
            } finally {
                span.end();
            }
```

(`Span.start()` on an already started span returns it unchanged.) An invalid `traceparent` is ignored, never a poison message. Add `"GCP-12"` to `@Implements`.

If the worker context has no `Tracer` or `Propagator` bean, stop and report: adding a tracing dependency to the worker is a build change that needs approval.

- [ ] **Step 10: Write the API IT**

`ScanTraceCorrelationIT` (API, `@SpringBootTest(webEnvironment = RANDOM_PORT, properties = "management.tracing.sampling.probability=1.0")`, built like `ScanApiIT`: same database registration, `RecordingCommandPublisher` bean and token helper; read `ScanApiIT` and `ScanIntake` first and reuse their helpers to create a context, a scope and a scan):

```java
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String INCOMING = "00-" + TRACE + "-00f067aa0ba902b7-01";

    @Test
    @Tag("GCP-12")
    void GCP12_anAcceptedScanCarriesTheCallersTraceIntoItsLogEventOutboxRowAndPublish() {
        LogCapture logs = LogCapture.start();
        try {
            // POST the scan with the header "traceparent: " + INCOMING, through the ScanIntake helper (extend it
            // with an overload that takes extra headers if it has none).
            UUID scanId = acceptScanWithHeader("traceparent", INCOMING);

            List<Map<String, Object>> accepted = logs.events("scan_accepted");
            assertThat(accepted).extracting(e -> e.get("scan_id")).contains(scanId.toString());
            Map<String, Object> event = accepted.stream()
                    .filter(e -> scanId.toString().equals(e.get("scan_id"))).findFirst().orElseThrow();
            assertThat(event.get("trace_id")).isEqualTo(TRACE);

            String stored = DB.admin().sql("""
                    select o.traceparent from comply.outbox_event o
                     where o.payload->>'scanId' = :scan""")
                    .param("scan", scanId.toString()).query(String.class).single();
            assertThat(Traceparents.traceId(stored)).isEqualTo(TRACE);

            assertThat(publisher.published()).anySatisfy(p -> {
                assertThat(p.messageJson()).contains(scanId.toString());
                assertThat(Traceparents.traceId(p.attributes().get("traceparent"))).isEqualTo(TRACE);
            });
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("GCP-12")
    void GCP12_aScanAcceptedWithoutAnIncomingTraceStillGetsAValidTraceparent() {
        UUID scanId = acceptScanWithHeader("x-no-trace", "1");
        String stored = DB.admin().sql("select traceparent from comply.outbox_event where payload->>'scanId' = :scan")
                .param("scan", scanId.toString()).query(String.class).single();
        assertThat(Traceparents.valid(stored)).isTrue();
    }
```

Read the `ScanRequested` codec for the real JSON member name of the scan id in the payload (`scanId` is assumed) and use it in both queries.

- [ ] **Step 11: Write the worker IT**

`WorkerTraceContinuationIT` (worker; set up like `ScanMeasurementIT`, with `properties = "management.tracing.sampling.probability=1.0"`):

```java
    @Test
    @Tag("GCP-12")
    void GCP12_theWorkerContinuesTheTraceFromThePubSubAttributeIntoScanCompleted() throws Exception {
        String trace = "0af7651916cd43dd8448eb211c80319c";
        LogCapture logs = LogCapture.start();
        try {
            // Seed an accepted scan exactly as ScanMeasurementIT does, then post its envelope with the extra
            // attribute "traceparent" = "00-" + trace + "-b7ad6b7169203331-01".
            UUID scanId = deliverWithAttributes(Map.of("eventType", "scan.requested", "schemaVersion", "1",
                    "traceparent", "00-" + trace + "-b7ad6b7169203331-01"));

            Map<String, Object> completed = logs.events("scan_completed").stream()
                    .filter(e -> scanId.toString().equals(e.get("scan_id"))).findFirst().orElseThrow();
            assertThat(completed.get("trace_id")).isEqualTo(trace);
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("GCP-12")
    void GCP12_anInvalidTraceparentIsIgnoredAndTheScanStillCompletes() throws Exception {
        LogCapture logs = LogCapture.start();
        try {
            UUID scanId = deliverWithAttributes(Map.of("eventType", "scan.requested", "schemaVersion", "1",
                    "traceparent", "not-a-traceparent"));
            Map<String, Object> completed = logs.events("scan_completed").stream()
                    .filter(e -> scanId.toString().equals(e.get("scan_id"))).findFirst().orElseThrow();
            assertThat(completed.get("outcome")).isEqualTo("COMPLETED");
            assertThat(String.valueOf(completed.get("trace_id"))).matches("[0-9a-f]{32}");
        } finally {
            logs.stop();
        }
    }
```

`deliverWithAttributes` is a private helper in the test: it seeds an accepted scan through `WorkerTestSupport`, posts its envelope with the given attributes, asserts a 2xx status and returns the scan id.

- [ ] **Step 12: Run the module tests, then the full build**

Run each IT narrowly first:
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=ScanTraceCorrelationIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am verify -Dit.test=WorkerTraceContinuationIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`

Expected: PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS. `PurposeRegisterIT` must pass with the new column registered.

- [ ] **Step 13: Commit**

Stage every file listed above by explicit path, then commit with the message "Carry the trace from scan acceptance to the worker".

### Task 4: The derived-state check (DATA-42)

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/DerivedStateCheck.java`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/scan/application/port/SourceFreshness.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcSourceFreshness.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/DerivedStateController.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/lifecycle/domain/LifecycleError.java` (`DERIVED_STATE_CHECK_FAILED(500)`)
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ScanConfiguration.java` (beans)
- Modify: `platform/comply-api/src/main/resources/openapi/lifecycle.yaml`
- Modify: `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/ComplyMeterTagGuard.java` (`copy`; `pool` is added in Task 5)
- Modify: `infra/terraform/modules/comply-stack/main.tf` (scheduler job)
- Modify: `platform/data-dictionary/purpose-register.yaml` (`logAttributes` for `derived_state_checked`)
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/scan/application/DerivedStateCheckTest.java`, `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/DerivedStateCheckIT.java`, `InfraPolicyTest` (one new test)

**Interfaces:**
- Consumes: the V11 grant `SELECT (source_id, outcome, finished_at) ON comply.source_check TO api_rw` (Task 3); `PublishedPointerReconciler` and `JdbcPublicationLedger` (P4b).
- Produces:
  - `scan.application.port.SourceFreshness`: `Map<String, Optional<Instant>> lastSuccessBySource()`, sorted by source id; a source whose every check failed maps to `Optional.empty()`.
  - `scan.application.DerivedStateCheck(PublishedPointerReconciler, SourceFreshness, Clock)` with `Report run()`.
  - `DerivedStateCheck.Report(Optional<PublishedPointerReconciler.Drift> pointerDrift, Map<String, Optional<Long>> catalogAgeSeconds, Instant checkedAt)`, `boolean drifted()`.
  - Endpoint `POST /internal/derived-state/check`, role `DERIVED_STATE_CHECK`, body `{"pointer":{"status":"AGREE"|"DRIFT","reason":string|null},"catalogAgeSeconds":{source:number|null},"checkedAt":string}`.
  - Gauge `comply.derived_state.drift{copy="published_pointer"}`, 0 or 1; log event `derived_state_checked` with `drift` (boolean), `reason` (when drifted), `sources` (count) and `stalest_age_seconds` (when any source succeeded).

- [ ] **Step 1: Write the failing core test**

```java
@Implements({"DATA-42"})
class DerivedStateCheckTest {
    static final Instant NOW = Instant.parse("2026-11-29T03:47:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    final FakeLedger ledger = new FakeLedger();

    @Test
    @Tag("DATA-42")
    void DATA42_agreementAndCatalogAgePerSourceAreReportedAndNothingIsWritten() {
        PublishedPointer p = new PublishedPointer(CatalogVersionId.of(UUID.randomUUID()),
                RulesetVersionId.of(UUID.randomUUID()));
        ledger.pointer = Optional.of(p);
        ledger.status = Optional.of(p);
        ledger.audit = Optional.of(p);
        Map<String, Optional<Instant>> last = new TreeMap<>();
        last.put("hhs-hipaa", Optional.of(NOW.minusSeconds(3600)));
        last.put("nist-sp800-53", Optional.empty());

        DerivedStateCheck.Report report = new DerivedStateCheck(new PublishedPointerReconciler(ledger),
                () -> last, CLOCK).run();

        assertThat(report.drifted()).isFalse();
        assertThat(report.pointerDrift()).isEmpty();
        assertThat(report.catalogAgeSeconds()).containsExactly(
                entry("hhs-hipaa", Optional.of(3600L)), entry("nist-sp800-53", Optional.empty()));
        assertThat(report.checkedAt()).isEqualTo(NOW);
        assertThat(ledger.writes).isZero();
    }

    @Test
    @Tag("DATA-42")
    void DATA42_aPointerThatDiffersFromTheLatestPublishedStatusIsDrift() {
        PublishedPointer older = new PublishedPointer(CatalogVersionId.of(UUID.randomUUID()),
                RulesetVersionId.of(UUID.randomUUID()));
        PublishedPointer newer = new PublishedPointer(CatalogVersionId.of(UUID.randomUUID()),
                RulesetVersionId.of(UUID.randomUUID()));
        ledger.pointer = Optional.of(older);
        ledger.status = Optional.of(newer);
        ledger.audit = Optional.of(newer);

        DerivedStateCheck.Report report = new DerivedStateCheck(new PublishedPointerReconciler(ledger),
                Map::of, CLOCK).run();

        assertThat(report.drifted()).isTrue();
        assertThat(report.pointerDrift().orElseThrow().reason())
                .isEqualTo("pointer differs from the latest PUBLISHED status");
        assertThat(report.catalogAgeSeconds()).isEmpty();
    }

    @Test
    @Tag("DATA-42")
    void DATA42_aSuccessInTheFutureIsAgeZeroNotNegative() {
        ledger.pointer = Optional.empty();
        ledger.status = Optional.empty();
        ledger.audit = Optional.empty();
        DerivedStateCheck.Report report = new DerivedStateCheck(new PublishedPointerReconciler(ledger),
                () -> Map.of("hhs-hipaa", Optional.of(NOW.plusSeconds(5))), CLOCK).run();
        assertThat(report.catalogAgeSeconds()).containsExactly(entry("hhs-hipaa", Optional.of(0L)));
    }

    static final class FakeLedger implements PublicationLedger {
        Optional<PublishedPointer> pointer = Optional.empty();
        Optional<PublishedPointer> status = Optional.empty();
        Optional<PublishedPointer> audit = Optional.empty();
        int writes;

        @Override
        public Optional<PublishedPointer> pointer() {
            return pointer;
        }

        @Override
        public Optional<PublishedPointer> latestPublishedStatus() {
            return status;
        }

        @Override
        public Optional<PublishedPointer> latestPublishAudit() {
            return audit;
        }
    }
}
```

`PublicationLedger` is read-only today (three methods). If it has any other abstract method, implement it in the fake by incrementing `writes` and returning a neutral value. Read `PublishedPointer`'s package and the value-type factories (`CatalogVersionId.of`, `RulesetVersionId.of`) from `PublishedPointerReconciler`'s imports.

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=DerivedStateCheckTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Write `SourceFreshness` and `DerivedStateCheck`**

```java
/** When each catalog source last succeeded (DATA-42). Read-only. */
@Implements({"DATA-42"})
@FunctionalInterface
public interface SourceFreshness {
    /** Source id to the latest non-FAILED finish; empty when the source has never succeeded. */
    Map<String, Optional<Instant>> lastSuccessBySource();
}
```

```java
/** The daily derived-state check (DATA-42): the published pointer and catalog freshness. Writes nothing. */
@Implements({"DATA-42"})
public final class DerivedStateCheck {
    private final PublishedPointerReconciler reconciler;
    private final SourceFreshness freshness;
    private final Clock clock;

    public DerivedStateCheck(PublishedPointerReconciler reconciler, SourceFreshness freshness, Clock clock) {
        this.reconciler = Objects.requireNonNull(reconciler, "reconciler");
        this.freshness = Objects.requireNonNull(freshness, "freshness");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Report run() {
        Instant now = clock.instant();
        Optional<PublishedPointerReconciler.Drift> drift = reconciler.check();
        Map<String, Optional<Long>> ages = new TreeMap<>();
        freshness.lastSuccessBySource().forEach((source, last) -> ages.put(source,
                last.map(at -> Math.max(0L, Duration.between(at, now).getSeconds()))));
        return new Report(drift, Collections.unmodifiableMap(ages), now);
    }

    public record Report(Optional<PublishedPointerReconciler.Drift> pointerDrift,
            Map<String, Optional<Long>> catalogAgeSeconds, Instant checkedAt) {
        public Report {
            Objects.requireNonNull(pointerDrift, "pointerDrift");
            Objects.requireNonNull(catalogAgeSeconds, "catalogAgeSeconds");
            Objects.requireNonNull(checkedAt, "checkedAt");
        }

        public boolean drifted() {
            return pointerDrift.isPresent();
        }
    }
}
```

- [ ] **Step 4: Run it**

Run the Step 2 command. Expected: PASS.

- [ ] **Step 5: Write `JdbcSourceFreshness`**

```java
/** Catalog freshness from comply.source_check, through the api_rw column grant of V11 (DATA-42). */
@Implements({"DATA-42"})
public final class JdbcSourceFreshness implements SourceFreshness {
    private final JdbcClient jdbc;

    public JdbcSourceFreshness(DataSource dataSource) {
        this.jdbc = JdbcClient.create(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public Map<String, Optional<Instant>> lastSuccessBySource() {
        Map<String, Optional<Instant>> result = new TreeMap<>();
        jdbc.sql("""
                select source_id, max(finished_at) filter (where outcome <> 'FAILED') as last_success
                  from comply.source_check
                 group by source_id
                 order by source_id""")
                .query((rs, n) -> {
                    OffsetDateTime last = rs.getObject("last_success", OffsetDateTime.class);
                    result.put(rs.getString("source_id"), Optional.ofNullable(last).map(OffsetDateTime::toInstant));
                    return null;
                })
                .list();
        return Collections.unmodifiableMap(result);
    }
}
```

`source_check` is `SHARED_CATALOG` with no row-level security, so the main (tenant-scoped) pool reads it without a tenant context. If `finished_at` is nullable, the `max` ignores nulls, which is the intended result.

- [ ] **Step 6: Wire the endpoint**

`LifecycleError` gains `DERIVED_STATE_CHECK_FAILED(500)` (before `INVALID_REQUEST`).

`ScanConfiguration`:

```java
    @Bean
    DerivedStateCheck derivedStateCheck(DataSource dataSource) {
        return new DerivedStateCheck(new PublishedPointerReconciler(new JdbcPublicationLedger(dataSource)),
                new JdbcSourceFreshness(dataSource), Clock.systemUTC());
    }
```

`DerivedStateController`:

```java
@RestController
@Implements({"DATA-42"})
public class DerivedStateController {
    static final String ROLE = "DERIVED_STATE_CHECK";
    private static final Logger LOG = LoggerFactory.getLogger(DerivedStateController.class);

    private final DerivedStateCheck check;
    private final ScanOperatorAccess access;
    private final AtomicInteger drift = new AtomicInteger();

    public DerivedStateController(DerivedStateCheck check, ScanOperatorAccess access, MeterRegistry registry) {
        this.check = check;
        this.access = access;
        Gauge.builder("comply.derived_state.drift", drift, AtomicInteger::get)
                .tag("copy", "published_pointer")
                .description("1 when current_published disagrees with the publication record at the last check")
                .register(registry);
    }

    @PostMapping("/internal/derived-state/check")
    public DerivedStateResponse check() {
        access.require(ROLE);
        DerivedStateCheck.Report report;
        try {
            report = check.run();
        } catch (RuntimeException e) {
            LOG.error("derived-state check failed", kv("event", "derived_state_check_failed"),
                    kv("error", e.getClass().getSimpleName()));
            throw new LifecycleException(LifecycleError.DERIVED_STATE_CHECK_FAILED);
        }
        drift.set(report.drifted() ? 1 : 0);
        OptionalLong stalest = report.catalogAgeSeconds().values().stream()
                .flatMap(Optional::stream).mapToLong(Long::longValue).max();
        List<StructuredArgument> fields = new ArrayList<>(List.of(
                kv("event", "derived_state_checked"),
                kv("drift", report.drifted()),
                kv("sources", report.catalogAgeSeconds().size())));
        report.pointerDrift().ifPresent(d -> fields.add(kv("reason", d.reason())));
        stalest.ifPresent(s -> fields.add(kv("stalest_age_seconds", s)));
        LOG.info("derived state checked", fields.toArray());
        return DerivedStateResponse.of(report);
    }

    public record DerivedStateResponse(Pointer pointer, Map<String, Long> catalogAgeSeconds, String checkedAt) {
        static DerivedStateResponse of(DerivedStateCheck.Report report) {
            Map<String, Long> ages = new LinkedHashMap<>();
            report.catalogAgeSeconds().forEach((source, age) -> ages.put(source, age.orElse(null)));
            Pointer pointer = report.pointerDrift()
                    .map(d -> new Pointer("DRIFT", d.reason()))
                    .orElse(new Pointer("AGREE", null));
            return new DerivedStateResponse(pointer, ages, report.checkedAt().toString());
        }
    }

    public record Pointer(String status, String reason) {
    }
}
```

`kv` is `net.logstash.logback.argument.StructuredArguments.kv`, as in `LoggingScanTelemetry`. Check how `RunSummaryResponse` serializes nulls (the API's Jackson may use `NON_NULL`); the contract below requires `reason: null` and null ages to be present, so annotate the two records with `@JsonInclude(JsonInclude.Include.ALWAYS)` if the default omits nulls.

Add `copy` to `ComplyMeterTagGuard.APPROVED_TAG_KEYS` (decision 14).

Register `derived_state_checked` and `derived_state_check_failed` with their fields under `logAttributes` in `purpose-register.yaml`, in the format of the existing entries.

- [ ] **Step 7: Document the endpoint in `openapi/lifecycle.yaml`**

After `/internal/disposition/run`:

```yaml
  /internal/derived-state/check:
    post:
      operationId: checkDerivedState
      responses:
        "200": {description: The published pointer and catalog age per source; nothing is written, content: {application/json: {schema: {$ref: '#/components/schemas/DerivedStateReport'}}}}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "500": {$ref: '#/components/responses/Problem'}
```

and under `components.schemas`:

```yaml
    DerivedStateReport:
      type: object
      additionalProperties: false
      required: [pointer, catalogAgeSeconds, checkedAt]
      properties:
        pointer:
          type: object
          additionalProperties: false
          required: [status, reason]
          properties:
            status: {type: string, enum: [AGREE, DRIFT]}
            reason: {type: [string, "null"]}
        catalogAgeSeconds:
          type: object
          additionalProperties: {type: [integer, "null"], minimum: 0}
        checkedAt: {type: string, format: date-time}
```

Match the file's OpenAPI version: if it is 3.0.x, write `nullable: true` instead of the `[x, "null"]` type lists. If the code list of the `Problem` schema enumerates codes, add `DERIVED_STATE_CHECK_FAILED`.

- [ ] **Step 8: Write the API IT**

`DerivedStateCheckIT` (built like `DispositionApiIT`; if the API has an OpenAPI response validator used by the lifecycle ITs, validate both responses against `checkDerivedState`):

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"DATA-42"})
class DerivedStateCheckIT {
    static final String CHECK = "/internal/derived-state/check";
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    MeterRegistry registry;

    ResponseEntity<String> check(String role) {
        return ScanIntake.send(http, HttpMethod.POST, CHECK,
                TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", role), null, null);
    }

    @Test
    @Tag("DATA-42")
    void DATA42_onlyTheDerivedStateRoleMayCheck() throws Exception {
        ResponseEntity<String> wrongRole = check("DATA_DISPOSER");
        assertThat(wrongRole.getStatusCode().value()).as(wrongRole.getBody()).isEqualTo(403);
        assertThat(ContextScopeApiIT.tree(wrongRole).path("code").asText()).isEqualTo("NOT_OPERATOR");
    }

    @Test
    @Tag("DATA-42")
    void DATA42_agreementDriftAndCatalogAgeAreReportedAndTheGaugeFollows() throws Exception {
        String source = "p5a-fresh-" + Long.toHexString(System.nanoTime()).substring(0, 6);
        insertSourceCheck(source, "CHANGED_STORED", Instant.now().minusSeconds(7200));
        insertSourceCheck(source, "FAILED", Instant.now().minusSeconds(60));
        Published older = publishAndAudit();
        Published newer = publishAndAudit();

        ResponseEntity<String> agree = check("DERIVED_STATE_CHECK");
        assertThat(agree.getStatusCode().value()).as(agree.getBody()).isEqualTo(200);
        JsonNode body = ContextScopeApiIT.tree(agree);
        assertThat(body.path("pointer").path("status").asText()).isEqualTo("AGREE");
        assertThat(body.path("catalogAgeSeconds").path(source).asLong()).isBetween(7190L, 7300L);
        assertThat(body.path("checkedAt").asText()).isNotBlank();
        assertThat(gauge()).isEqualTo(0.0);

        pointAt(older);
        try {
            JsonNode drifted = ContextScopeApiIT.tree(check("DERIVED_STATE_CHECK"));
            assertThat(drifted.path("pointer").path("status").asText()).isEqualTo("DRIFT");
            assertThat(drifted.path("pointer").path("reason").asText())
                    .isEqualTo("pointer differs from the latest PUBLISHED status");
            assertThat(gauge()).isEqualTo(1.0);
        } finally {
            pointAt(newer);
        }
        assertThat(ContextScopeApiIT.tree(check("DERIVED_STATE_CHECK")).path("pointer").path("status").asText())
                .isEqualTo("AGREE");
        assertThat(gauge()).isEqualTo(0.0);
    }

    double gauge() {
        return registry.get("comply.derived_state.drift").tag("copy", "published_pointer").gauge().value();
    }
}
```

Helpers, private in the test:
- `insertSourceCheck(source, outcome, finishedAt)` inserts one `comply.source_check` row through `DB.admin()`. Read the `source_check` DDL (in the migration that creates it) for every `NOT NULL` column and fill them with valid constants (`request_key` `"p5a"`, `scheduled_date` today, `request_uri` `"https://example.invalid/p5a"`, a `failure_class` only for `FAILED`).
- `publishAndAudit()` calls `ScanSeeds.publishedRuleset(DB, List.of(<a predicate>), List.of("nist:ac-1"))` and inserts the `catalog.publish` audit event, both exactly as `DerivedCopyRebuildIT.auditPublication` does.
- `pointAt(published)` runs `DerivedCopyRebuildIT`'s `update comply.current_published ... version = version + 1` through `DB.admin()`.

The drift test always restores the pointer in `finally`, so the shared test database is left in agreement.

- [ ] **Step 9: Add the scheduler job and its policy test**

In `infra/terraform/modules/comply-stack/main.tf`, after `disposition_run`, with a first-line comment `# implements: DATA-42`:

```hcl
resource "google_cloud_scheduler_job" "derived_state_check" {
  project   = var.project_id
  region    = var.region
  name      = "comply-derived-state-check"
  schedule  = "47 3 * * *"
  time_zone = "Etc/UTC"

  retry_config {
    retry_count = 0
  }

  http_target {
    http_method = "POST"
    uri         = "${module.api.uri}/internal/derived-state/check"

    oidc_token {
      service_account_email = module.iam.emails["scheduler"]
      audience              = module.api.uri
    }
  }

  depends_on = [module.services]
}
```

If the scheduler principal's roles come from a mapping (look at how the API maps the scheduler service account to `DATA_DISPOSER` and `OUTBOX_RELAY`, in Terraform env or Java config), add `DERIVED_STATE_CHECK` the same way.

Add to `InfraPolicyTest`:

```java
    @Test
    @Tag("DATA-42")
    void DATA42_theDerivedStateCheckRunsDailyWithoutRetries() throws IOException {
        String stack = module("comply-stack");
        String job = block(stack, "resource \"google_cloud_scheduler_job\" \"derived_state_check\"");
        assertSetting(job, "name", "\"comply-derived-state-check\"");
        assertSetting(job, "schedule", "\"47 3 * * *\"");
        assertSetting(job, "time_zone", "\"Etc/UTC\"");
        assertSetting(job, "http_method", "\"POST\"");
        assertSetting(job, "uri", "\"${module.api.uri}/internal/derived-state/check\"");
        assertSetting(job, "service_account_email", "module.iam.emails[\"scheduler\"]");
        assertSetting(job, "audience", "module.api.uri");
        assertSetting(block(job, "retry_config {"), "retry_count", "0");
    }
```

Do not run any `terraform` command.

- [ ] **Step 10: Run the tests, then the full build**

- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=DerivedStateCheckIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`

Expected: PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS. If `ArchitectureTest` fails because of the new controller or core class, stop and report (decision 14).

- [ ] **Step 11: Commit**

Stage every file listed above by explicit path, then commit with the message "Add the daily derived-state check".

### Task 5: Alert sources, log metrics, alerts and dashboard (OBS-20 to OBS-24, DEC-LOG-METRICS)

**Files:**
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/PoolUsage.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/PoolUsageReporter.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/ThrottleLoggingModelGateway.java`
- Create: `infra/terraform/modules/operations-monitoring/main.tf`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/{PublisherPool,RelayPool,DisposerPool}.java` (public `Optional<PoolUsage> usage(String name)`)
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/AiConfiguration.java` (wraps the gateway)
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/ObservabilityConfiguration.java` (reporter bean)
- Modify: `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/ComplyMeterTagGuard.java` (`pool`)
- Modify: `infra/terraform/modules/comply-stack/main.tf` (`module "operations_monitoring"`)
- Modify: `platform/data-dictionary/purpose-register.yaml` (`logAttributes` for `db_pool_usage`, `model_throttled`)
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/observability/PoolUsageReporterTest.java`, `ThrottleLoggingModelGatewayTest.java`, `InfraPolicyTest` (one new test)

**Interfaces:**
- Consumes: the `scan_completed` fields of Task 2 (`outcome`, `duration_ms`, `cost_micros`, `over_budget`); `derived_state_checked.stalest_age_seconds` (Task 4); `LogCapture` (Task 2).
- Produces:
  - `adapters.jdbc.PoolUsage(String pool, int active, int max)`, `int usagePct()` = `active * 100 / max` (0 when `max` is 0); `static Optional<PoolUsage> of(String pool, DataSource)` (empty unless the data source is a running `HikariDataSource`).
  - Log events `db_pool_usage` (`pool`, `active`, `max`, `usage_pct`) and `model_throttled` (`model_kind` = `RATE_LIMITED`).
  - Terraform module `operations-monitoring` with inputs `project_id`, `notification_channels`, `runbook_url`.

**Decision 17 (human; corrects §4 and §5.3).** The new log metrics, the five policies and the dashboard go into a **new** module `infra/terraform/modules/operations-monitoring`, called from `comply-stack`. The existing `monitoring` module and `comply-stack` each have an `InfraPolicyTest` assertion that counts their alert policies (`InfraPolicyTest:249` expects 8 in `monitoring`, `:431` expects 3 in `comply-stack`). A new module leaves both assertions unchanged, so PROC-04 has nothing to list.

- [ ] **Step 1: Write the failing unit tests**

`PoolUsageReporterTest` (API, unit, uses `LogCapture`):

```java
@Implements({"OBS-22"})
class PoolUsageReporterTest {
    @Test
    @Tag("OBS-22")
    void OBS22_eachConfiguredPoolLogsItsUsageAsAWholePercentage() {
        LogCapture logs = LogCapture.start();
        try {
            new PoolUsageReporter(List.of(
                    () -> Optional.of(new PoolUsage("main", 8, 10)),
                    () -> Optional.of(new PoolUsage("relay", 0, 1)),
                    Optional::empty)).report();

            List<Map<String, Object>> events = logs.events("db_pool_usage");
            assertThat(events).hasSize(2);
            assertThat(events.get(0)).containsEntry("pool", "main").containsEntry("active", 8)
                    .containsEntry("max", 10).containsEntry("usage_pct", 80);
            assertThat(events.get(1)).containsEntry("pool", "relay").containsEntry("usage_pct", 0);
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("OBS-22")
    void OBS22_aPoolThatFailsToReportIsSkippedAndTheOthersStillLog() {
        LogCapture logs = LogCapture.start();
        try {
            new PoolUsageReporter(List.of(
                    () -> {
                        throw new IllegalStateException("closed");
                    },
                    () -> Optional.of(new PoolUsage("main", 3, 10)))).report();
            assertThat(logs.events("db_pool_usage")).extracting(e -> e.get("pool")).containsExactly("main");
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("OBS-22")
    void OBS22_usageIsActiveTimesHundredDividedByMaxRoundedDown() {
        assertThat(new PoolUsage("p", 2, 3).usagePct()).isEqualTo(66);
        assertThat(new PoolUsage("p", 0, 0).usagePct()).isZero();
    }
}
```

Numbers in `LogCapture` events are whatever `LogCapture` parses them as; if it yields `Long` or `Integer` differently, compare with `((Number) e.get("usage_pct")).intValue()` instead of changing `LogCapture`.

`ThrottleLoggingModelGatewayTest`:

```java
@Implements({"OBS-23"})
class ThrottleLoggingModelGatewayTest {
    @Test
    @Tag("OBS-23")
    void OBS23_aRateLimitedCallIsLoggedAsModelThrottledAndRethrownUnchanged() {
        ModelCallException limited = new ModelCallException(ModelCallException.Kind.RATE_LIMITED);
        ThrottleLoggingModelGateway gateway = new ThrottleLoggingModelGateway(request -> {
            throw limited;
        });
        LogCapture logs = LogCapture.start();
        try {
            assertThatThrownBy(() -> gateway.invoke(null)).isSameAs(limited);
            assertThat(logs.events("model_throttled")).singleElement()
                    .satisfies(e -> assertThat(e).containsEntry("model_kind", "RATE_LIMITED"));
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("OBS-23")
    void OBS23_otherFailuresAndSuccessesAreNotThrottling() {
        ModelCallException timeout = new ModelCallException(ModelCallException.Kind.TIMEOUT);
        LogCapture logs = LogCapture.start();
        try {
            assertThatThrownBy(() -> new ThrottleLoggingModelGateway(request -> {
                throw timeout;
            }).invoke(null)).isSameAs(timeout);
            assertThat(new ThrottleLoggingModelGateway(request -> null).invoke(null)).isNull();
            assertThat(logs.events("model_throttled")).isEmpty();
        } finally {
            logs.stop();
        }
    }
}
```

- [ ] **Step 2: Run them to see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am test '-Dtest=PoolUsageReporterTest,ThrottleLoggingModelGatewayTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Write `PoolUsage`, the pool accessors, the reporter and the gateway**

```java
/** One Hikari pool's in-use connections against its maximum (OBS-22). */
@Implements({"OBS-22"})
public record PoolUsage(String pool, int active, int max) {
    public PoolUsage {
        Objects.requireNonNull(pool, "pool");
    }

    /** A whole percentage, rounded down: a log-based metric cannot divide. */
    public int usagePct() {
        return max <= 0 ? 0 : active * 100 / max;
    }

    public static Optional<PoolUsage> of(String pool, DataSource dataSource) {
        if (!(dataSource instanceof HikariDataSource)) {
            return Optional.empty();
        }
        HikariDataSource hikari = (HikariDataSource) dataSource;
        HikariPoolMXBean bean = hikari.getHikariPoolMXBean();
        if (hikari.isClosed() || bean == null) {
            return Optional.empty();
        }
        return Optional.of(new PoolUsage(pool, bean.getActiveConnections(), hikari.getMaximumPoolSize()));
    }
}
```

Each of `PublisherPool`, `RelayPool` and `DisposerPool` gains:

```java
    /** In-use connections, without exposing the pool itself (OBS-22). Empty when the pool is not configured. */
    public Optional<PoolUsage> usage(String name) {
        return dataSource == null ? Optional.empty() : PoolUsage.of(name, dataSource);
    }
```

`PublisherPool.dataSource()` stays package-private: the publisher's connection is never handed out.

```java
/** Logs one db_pool_usage event per configured pool every 60 s (OBS-22, DEC-LOG-METRICS). */
@Implements({"OBS-22"})
public final class PoolUsageReporter {
    private static final Logger LOG = LoggerFactory.getLogger(PoolUsageReporter.class);

    private final List<Supplier<Optional<PoolUsage>>> pools;

    public PoolUsageReporter(List<Supplier<Optional<PoolUsage>>> pools) {
        this.pools = List.copyOf(pools);
    }

    @Scheduled(fixedDelayString = "PT60S", initialDelayString = "PT60S")
    public void report() {
        for (Supplier<Optional<PoolUsage>> pool : pools) {
            Optional<PoolUsage> usage;
            try {
                usage = pool.get();
            } catch (RuntimeException e) {
                continue;
            }
            usage.ifPresent(u -> LOG.info("db pool usage",
                    kv("event", "db_pool_usage"),
                    kv("pool", u.pool()),
                    kv("active", u.active()),
                    kv("max", u.max()),
                    kv("usage_pct", u.usagePct())));
        }
    }
}
```

`@EnableScheduling` is already on `ReviewConfiguration`, so the `@Scheduled` method runs in the API context.

Bean in `ObservabilityConfiguration`:

```java
    @Bean
    PoolUsageReporter poolUsageReporter(DataSource dataSource, PublisherPool publisher, RelayPool relay,
            DisposerPool disposer) {
        return new PoolUsageReporter(List.of(
                () -> PoolUsage.of("main", dataSource),
                () -> publisher.usage("publisher"),
                () -> relay.usage("relay"),
                () -> disposer.usage("disposer")));
    }
```

If the main `DataSource` bean is wrapped (a proxy, not a `HikariDataSource`), unwrap it with `dataSource.unwrap(HikariDataSource.class)` inside a `try`, falling back to `Optional.empty()`.

```java
/** Logs model_throttled when the model refuses for rate (Vertex 429, RESOURCE_EXHAUSTED), then rethrows (OBS-23). */
@Implements({"OBS-23"})
public final class ThrottleLoggingModelGateway implements ModelGateway {
    private static final Logger LOG = LoggerFactory.getLogger(ThrottleLoggingModelGateway.class);

    private final ModelGateway delegate;

    public ThrottleLoggingModelGateway(ModelGateway delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public ModelResponse invoke(ModelRequest request) {
        try {
            return delegate.invoke(request);
        } catch (ModelCallException e) {
            if (e.kind() == ModelCallException.Kind.RATE_LIMITED) {
                LOG.warn("model throttled", kv("event", "model_throttled"), kv("model_kind", e.kind().name()));
            }
            throw e;
        }
    }
}
```

In `AiConfiguration.modelGateway`, wrap both returns: `return new ThrottleLoggingModelGateway(new UnconfiguredModelGateway());` and `return new ThrottleLoggingModelGateway(new VertexModelGateway(...));`. If any test or bean looks the gateway up by its concrete type (`grep -rn "VertexModelGateway\|UnconfiguredModelGateway" platform/comply-api/src`), stop and report instead of changing that test.

Add `pool` to `ComplyMeterTagGuard.APPROVED_TAG_KEYS` (decision 14; no meter uses it yet, it is reserved for the pool gauge if OTLP export arrives — if the guard test pins the exact key set, do not add it and record that instead). Register `db_pool_usage` and `model_throttled` under `logAttributes`.

- [ ] **Step 4: Run the unit tests**

Run the Step 2 command. Expected: PASS.

- [ ] **Step 5: Write the failing policy test**

Add to `InfraPolicyTest`:

```java
    @Test
    @Tag("DEC-LOG-METRICS")
    @Tag("OBS-20")
    @Tag("OBS-21")
    @Tag("OBS-22")
    @Tag("OBS-23")
    @Tag("OBS-24")
    @Tag("AC-17")
    void DECLOGMETRICS_OBS20_OBS21_OBS22_OBS23_OBS24_AC17_alertsAreBuiltOnLogMetrics() throws IOException {
        String ops = module("operations-monitoring");
        String stack = module("comply-stack");

        String wiring = block(stack, "module \"operations_monitoring\"");
        assertSetting(wiring, "source", "\"../operations-monitoring\"");
        assertSetting(wiring, "notification_channels", "var.notification_channels");

        // Log-based metrics: the only metrics pipeline (DEC-LOG-METRICS).
        String duration = block(ops, "resource \"google_logging_metric\" \"scan_duration\"");
        assertSetting(duration, "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"scan_completed\\\" AND jsonPayload.outcome=\\\"COMPLETED\\\"\"");
        assertSetting(duration, "value_extractor", "\"EXTRACT(jsonPayload.duration_ms)\"");
        String scans = block(ops, "resource \"google_logging_metric\" \"scans_terminal\"");
        assertSetting(scans, "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"scan_completed\\\"\"");
        assertThat(scans).contains("outcome = \"EXTRACT(jsonPayload.outcome)\"");
        String pool = block(ops, "resource \"google_logging_metric\" \"db_pool_usage\"");
        assertSetting(pool, "value_extractor", "\"EXTRACT(jsonPayload.usage_pct)\"");
        assertThat(pool).contains("pool = \"EXTRACT(jsonPayload.pool)\"");
        assertSetting(block(ops, "resource \"google_logging_metric\" \"model_throttled\""), "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"model_throttled\\\"\"");
        assertSetting(block(ops, "resource \"google_logging_metric\" \"scans_over_budget\""), "filter",
                "\"resource.type=\\\"cloud_run_revision\\\" AND jsonPayload.event=\\\"scan_completed\\\" AND jsonPayload.over_budget=true\"");

        // OBS-20: p95 accept-to-COMPLETED above 30 s for 15 minutes.
        String latency = block(ops, "resource \"google_monitoring_alert_policy\" \"scan_latency_p95\"");
        assertSetting(latency, "threshold_value", "30000");
        assertSetting(latency, "duration", "\"900s\"");
        assertSetting(latency, "per_series_aligner", "\"ALIGN_PERCENTILE_95\"");
        // OBS-21: failed (FAILED_PERMANENT or EXPIRED) over all terminal scans above 1 % over 15 minutes.
        String failures = block(ops, "resource \"google_monitoring_alert_policy\" \"scan_failure_rate\"");
        assertThat(failures).contains("metric.label.outcome = one_of(\\\"FAILED_PERMANENT\\\", \\\"EXPIRED\\\")");
        assertThat(failures).contains("denominator_filter");
        assertSetting(failures, "threshold_value", "0.01");
        assertSetting(failures, "alignment_period", "\"900s\"");
        // OBS-22: any pool above 80 % for 5 minutes.
        String pools = block(ops, "resource \"google_monitoring_alert_policy\" \"db_pool_usage\"");
        assertSetting(pools, "threshold_value", "80");
        assertSetting(pools, "duration", "\"300s\"");
        // OBS-23: throttling in every minute for 5 minutes.
        String throttled = block(ops, "resource \"google_monitoring_alert_policy\" \"model_throttled\"");
        assertSetting(throttled, "threshold_value", "0");
        assertSetting(throttled, "duration", "\"300s\"");
        assertSetting(throttled, "alignment_period", "\"60s\"");
        // OBS-24: any over-budget scan in an hour.
        String budget = block(ops, "resource \"google_monitoring_alert_policy\" \"scan_over_budget\"");
        assertSetting(budget, "threshold_value", "0");
        assertSetting(budget, "alignment_period", "\"3600s\"");

        // AC-17: every policy links the runbook.
        Matcher policies = Pattern.compile("resource \"google_monitoring_alert_policy\" \"(\\w+)\"").matcher(ops);
        int count = 0;
        while (policies.find()) {
            count++;
            String policy = block(ops, policies.group());
            assertThat(block(policy, "documentation {")).as(policies.group(1)).contains("${var.runbook_url}#");
        }
        assertThat(count).isEqualTo(5);

        // One dashboard with the seven tiles of §5.3.
        String dashboard = block(ops, "resource \"google_monitoring_dashboard\" \"operations\"");
        assertThat(dashboard).contains("\"Scan latency p50 and p95\"", "\"Scan failure rate\"", "\"DB pool usage\"",
                "\"Model throttling\"", "\"Cost per scan\"", "\"Catalog age\"", "\"Outbox age\"");
    }
```

`block`, `assertSetting` and `module` are the existing helpers. If `assertSetting` cannot match a value that contains escaped quotes, use `assertThat(block).contains("filter = " + expected)` for those lines instead of changing the helper.

- [ ] **Step 6: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL, the module does not exist.

- [ ] **Step 7: Write the module**

`infra/terraform/modules/operations-monitoring/main.tf`:

```hcl
# implements: DEC-LOG-METRICS, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, AC-17
# Alerts on log-based metrics from the services' structured events: there is no OTLP metrics pipeline yet.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

variable "runbook_url" {
  type    = string
  default = "https://github.com/mjh5153/comply-api-blueprint/blob/main/docs/runbooks/operations.md"
}

resource "google_logging_metric" "scan_duration" {
  project         = var.project_id
  name            = "comply_scan_duration_ms"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\" AND jsonPayload.outcome=\"COMPLETED\""
  value_extractor = "EXTRACT(jsonPayload.duration_ms)"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "ms"
  }
  bucket_options {
    exponential_buckets {
      num_finite_buckets = 40
      growth_factor      = 1.4
      scale              = 10
    }
  }
}

resource "google_logging_metric" "scans_terminal" {
  project = var.project_id
  name    = "comply_scans_terminal"
  filter  = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\""
  label_extractors = {
    outcome = "EXTRACT(jsonPayload.outcome)"
  }
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    labels {
      key        = "outcome"
      value_type = "STRING"
    }
  }
}

resource "google_logging_metric" "scan_cost" {
  project         = var.project_id
  name            = "comply_scan_cost_micros"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\""
  value_extractor = "EXTRACT(jsonPayload.cost_micros)"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
  }
  bucket_options {
    exponential_buckets {
      num_finite_buckets = 30
      growth_factor      = 2
      scale              = 1
    }
  }
}

resource "google_logging_metric" "scans_over_budget" {
  project = var.project_id
  name    = "comply_scans_over_budget"
  filter  = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\" AND jsonPayload.over_budget=true"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

resource "google_logging_metric" "db_pool_usage" {
  project         = var.project_id
  name            = "comply_db_pool_usage_pct"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"db_pool_usage\""
  value_extractor = "EXTRACT(jsonPayload.usage_pct)"
  label_extractors = {
    pool = "EXTRACT(jsonPayload.pool)"
  }
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "%"
    labels {
      key        = "pool"
      value_type = "STRING"
    }
  }
  bucket_options {
    linear_buckets {
      num_finite_buckets = 20
      width              = 5
      offset             = 0
    }
  }
}

resource "google_logging_metric" "model_throttled" {
  project = var.project_id
  name    = "comply_model_throttled"
  filter  = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"model_throttled\""
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

resource "google_logging_metric" "catalog_age" {
  project         = var.project_id
  name            = "comply_catalog_stalest_age_seconds"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"derived_state_checked\""
  value_extractor = "EXTRACT(jsonPayload.stalest_age_seconds)"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "s"
  }
  bucket_options {
    exponential_buckets {
      num_finite_buckets = 30
      growth_factor      = 2
      scale              = 60
    }
  }
}

resource "google_monitoring_alert_policy" "scan_latency_p95" {
  project               = var.project_id
  display_name          = "comply: scan p95 accept-to-COMPLETED above 30 s (OBS-20)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-20-scan-latency"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "scan p95 > 30 s for 15 min"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scan_duration.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 30000
      duration        = "900s"
      aggregations {
        alignment_period     = "300s"
        per_series_aligner   = "ALIGN_PERCENTILE_95"
        cross_series_reducer = "REDUCE_MAX"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "scan_failure_rate" {
  project               = var.project_id
  display_name          = "comply: more than 1% of scans failed or expired (OBS-21)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-21-scan-failures"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "failed / terminal > 1% over 15 min"
    condition_threshold {
      filter             = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scans_terminal.name}\" AND metric.label.outcome = one_of(\"FAILED_PERMANENT\", \"EXPIRED\")"
      denominator_filter = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scans_terminal.name}\""
      comparison         = "COMPARISON_GT"
      threshold_value    = 0.01
      duration           = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
      denominator_aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "db_pool_usage" {
  project               = var.project_id
  display_name          = "comply: a database pool above 80% for 5 min (OBS-22)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-22-pool-saturation"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "pool usage > 80% for 5 min"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.db_pool_usage.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 80
      duration        = "300s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_PERCENTILE_99"
        cross_series_reducer = "REDUCE_MAX"
        group_by_fields      = ["metric.label.pool"]
      }
    }
  }
}

resource "google_monitoring_alert_policy" "model_throttled" {
  project               = var.project_id
  display_name          = "comply: model throttling in every minute for 5 min (OBS-23)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-23-model-throttling"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "model_throttled present for 5 min"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.model_throttled.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "300s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "scan_over_budget" {
  project               = var.project_id
  display_name          = "comply: a scan went over its cost budget (OBS-24)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-24-over-budget"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "over-budget scan in the last hour"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scans_over_budget.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "3600s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
}

locals {
  log_metric = "logging.googleapis.com/user"
}

resource "google_monitoring_dashboard" "operations" {
  project = var.project_id
  dashboard_json = jsonencode({
    displayName = "comply: operations"
    mosaicLayout = {
      columns = 12
      tiles = [
        { xPos = 0, yPos = 0, width = 6, height = 4, widget = {
          title = "Scan latency p50 and p95"
          xyChart = { dataSets = [
            { timeSeriesQuery = { timeSeriesFilter = {
              filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scan_duration.name}\""
              aggregation = { alignmentPeriod = "300s", perSeriesAligner = "ALIGN_PERCENTILE_50" } } } },
            { timeSeriesQuery = { timeSeriesFilter = {
              filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scan_duration.name}\""
              aggregation = { alignmentPeriod = "300s", perSeriesAligner = "ALIGN_PERCENTILE_95" } } } }
          ] } } },
        { xPos = 6, yPos = 0, width = 6, height = 4, widget = {
          title = "Scan failure rate"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scans_terminal.name}\""
            aggregation = { alignmentPeriod = "900s", perSeriesAligner = "ALIGN_SUM", crossSeriesReducer = "REDUCE_SUM", groupByFields = ["metric.label.outcome"] } } } }] } } },
        { xPos = 0, yPos = 4, width = 6, height = 4, widget = {
          title = "DB pool usage"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.db_pool_usage.name}\""
            aggregation = { alignmentPeriod = "60s", perSeriesAligner = "ALIGN_PERCENTILE_99", crossSeriesReducer = "REDUCE_MAX", groupByFields = ["metric.label.pool"] } } } }] } } },
        { xPos = 6, yPos = 4, width = 6, height = 4, widget = {
          title = "Model throttling"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.model_throttled.name}\""
            aggregation = { alignmentPeriod = "60s", perSeriesAligner = "ALIGN_SUM", crossSeriesReducer = "REDUCE_SUM" } } } }] } } },
        { xPos = 0, yPos = 8, width = 4, height = 4, widget = {
          title = "Cost per scan"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scan_cost.name}\""
            aggregation = { alignmentPeriod = "3600s", perSeriesAligner = "ALIGN_PERCENTILE_50" } } } }] } } },
        { xPos = 4, yPos = 8, width = 4, height = 4, widget = {
          title = "Catalog age"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.catalog_age.name}\""
            aggregation = { alignmentPeriod = "86400s", perSeriesAligner = "ALIGN_PERCENTILE_99" } } } }] } } },
        { xPos = 8, yPos = 8, width = 4, height = 4, widget = {
          title = "Outbox age"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"workload.googleapis.com/comply.outbox.oldest_unpublished_age\""
            aggregation = { alignmentPeriod = "60s", perSeriesAligner = "ALIGN_MAX" } } } }] } } }
      ]
    }
  })
}
```

The "Outbox age" tile reads the same metric as the existing `outbox_oldest_unpublished` alert, which has data only once an OTLP metrics export exists; the gate record lists this as a known gap.

In `comply-stack/main.tf`, after `module "monitoring"`:

```hcl
module "operations_monitoring" {
  source                = "../operations-monitoring"
  project_id            = var.project_id
  notification_channels = var.notification_channels
  depends_on            = [module.services]
}
```

Run `terraform fmt` only if it is already used by the build; never `init`, `validate`, `plan` or `apply`.

- [ ] **Step 8: Run the policy test, then the full build**

Run the Step 6 command. Expected: PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS.

- [ ] **Step 9: Commit**

Stage every file listed above by explicit path, then commit with the message "Add alerts and a dashboard built on log metrics".

### Task 6: The purpose audit (AC-03)

**Files:**
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java` (one new test)
- Modify: `platform/data-dictionary/purpose-register.yaml` (only if the new test finds a gap; header `implements:` gains `AC-03`)

**Interfaces:**
- Consumes: the V11 column registered in Task 3; the log attributes registered in Tasks 2 to 5.
- Produces: nothing new for later tasks.

The existing `DATA01_DATA02_DATA03_...` test already compares the registered columns with `information_schema.columns` in both directions and checks consumers. AC-03 adds what it does not check: every **table** has exactly one class (a table with no registered column would pass today if it had no columns in the comparison set, which cannot happen, but a class pointing at a dropped table must fail), and every class names its owner and a disposition policy as non-blank values. It is a new test; the existing test is not changed.

- [ ] **Step 1: Write the test**

```java
    @Test
    @Tag("AC-03")
    void AC03_everyTableHasOneClassWithAPurposeConsumerOwnerAndRetentionPolicyAndNoClassNamesAMissingTable() {
        Set<String> databaseTables = new TreeSet<>(DB.admin().sql("""
                select table_name from information_schema.tables
                where table_schema = 'comply' and table_type = 'BASE TABLE' and table_name <> 'flyway_schema_history'""")
                .query(String.class).list());
        Map<String, Integer> classesPerTable = new TreeMap<>();
        for (Map<String, Object> c : classes()) {
            String name = (String) c.get("name");
            String table = ((String) c.get("table")).replace("comply.", "");
            classesPerTable.merge(table, 1, Integer::sum);
            assertThat(c.get("owner")).as("owner of " + name).isInstanceOf(String.class);
            assertThat((String) c.get("owner")).as("owner of " + name).isNotBlank();
            assertThat(c.get("dispositionPolicyId")).as("retention policy of " + name).isInstanceOf(String.class);
            assertThat((String) c.get("dispositionPolicyId")).as("retention policy of " + name).isNotBlank();
            assertThat((List<String>) c.get("consumers")).as("consumers of " + name).isNotEmpty();
            Map<String, Map<String, String>> columns = (Map<String, Map<String, String>>) c.get("columns");
            assertThat(columns).as("columns of " + name).isNotEmpty();
            columns.forEach((column, meta) -> assertThat(meta.get("purpose")).as(table + "." + column + " purpose")
                    .isNotBlank());
        }
        assertThat(classesPerTable.keySet()).as("tables with a class").isEqualTo(databaseTables);
        assertThat(classesPerTable).as("one class per table").allSatisfy((table, n) -> assertThat(n).isEqualTo(1));
    }
```

Add `"AC-03"` to the class's `@Implements` if the class has one (it has none today: add `@Implements({"AC-03"})` only if the traceability check requires an implementing location for `AC-03` outside the register; the register header carries it).

Add `AC-03` to the `# implements:` header line of `purpose-register.yaml`.

- [ ] **Step 2: Run it**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=PurposeRegisterIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`

Expected: PASS. If it fails, the gap is in the register: add the missing class, owner or policy to `purpose-register.yaml` (an existing `DispositionPolicyId`, never a new one without a human decision). Never loosen the test (PROC-04). Views (`table_type = 'VIEW'`) are excluded on purpose: they hold no data. If a view must be registered by spec §7, stop and report.

- [ ] **Step 3: Commit**

Stage the two files by explicit path, then commit with the message "Audit that every table has a registered purpose".

### Task 7: Image build, signing and SBOM attestation (SEC-22)

**Files:**
- Modify: `.github/workflows/ci.yml` (append the `images` job only; no existing line changes)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java` (one new test)

**Interfaces:**
- Consumes: the `platform` job's SBOM step (`platform/target/bom.*`); the deploy service account's `roles/artifactregistry.writer` (already granted in `modules/artifact-registry`); the WIF provider, which admits only `refs/heads/main` of this repository.
- Produces: repository variables the human must create: `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA`, `COMPLY_REGISTRY` (the registry module's output, `<region>-docker.pkg.dev/<project>/comply`).

Decision 13 (human): this task adds a CI job that pushes and signs images. Nothing is run locally, and the job cannot succeed until the three variables exist.

- [ ] **Step 1: Write the failing test**

```java
    @Test
    @Tag("SEC-22")
    void SEC22_imagesAreBuiltOnMainOnlyTaggedByCommitSignedKeylesslyAndCarryTheSbom() throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(CI));
        String images = job(workflow, "images");

        assertThat(images).isNotEmpty().contains(
                "needs: platform",
                "if: github.event_name == 'push' && github.ref == 'refs/heads/main'",
                "id-token: write",
                "contents: read",
                "google-github-actions/auth@v2",
                "workload_identity_provider: ${{ vars.COMPLY_WIF_PROVIDER }}",
                "service_account: ${{ vars.COMPLY_DEPLOY_SA }}",
                "sigstore/cosign-installer@v3",
                "cosign sign --yes",
                "cosign attest --yes --type cyclonedx --predicate platform/target/bom.json");
        assertThat(images).contains("for module in comply-api comply-scan-worker comply-ingestion; do");
        // Images are tagged by the commit only, and signed by digest, never by a moving tag.
        assertThat(images).contains(":${{ github.sha }}").doesNotContain(":latest");
        assertThat(images).containsPattern("cosign sign --yes \"\\$\\{?\\w+\\}?@\\$\\{?\\w+\\}?\"");
        // No long-lived key: no secrets are read by this job.
        assertThat(images).doesNotContain("secrets.");
    }
```

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=CiWorkflowTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL, `images` job is empty.

- [ ] **Step 3: Append the job**

Append exactly this to the end of `.github/workflows/ci.yml` (the file ends with a newline; keep one blank line before the job, as before `platform:`):

```yaml

  images:
    # implements: SEC-22
    # Builds the three service images on main only, tags them with the commit, signs them keylessly by digest and
    # attaches the CycloneDX SBOM as an attestation. Needs the repository variables COMPLY_WIF_PROVIDER,
    # COMPLY_DEPLOY_SA and COMPLY_REGISTRY.
    needs: platform
    if: github.event_name == 'push' && github.ref == 'refs/heads/main'
    runs-on: ubuntu-latest
    permissions:
      contents: read
      id-token: write
    steps:
      - uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
          cache: maven

      - name: Authenticate to Google Cloud (workload identity federation)
        id: auth
        uses: google-github-actions/auth@v2
        with:
          workload_identity_provider: ${{ vars.COMPLY_WIF_PROVIDER }}
          service_account: ${{ vars.COMPLY_DEPLOY_SA }}
          token_format: access_token

      - name: Log in to Artifact Registry
        uses: docker/login-action@v3
        with:
          registry: ${{ vars.COMPLY_REGISTRY }}
          username: oauth2accesstoken
          password: ${{ steps.auth.outputs.access_token }}

      - name: Install cosign
        uses: sigstore/cosign-installer@v3

      - name: SBOM (CycloneDX)
        run: ./platform/mvnw -B -f platform/pom.xml org.cyclonedx:cyclonedx-maven-plugin:2.9.3:makeAggregateBom

      - name: Build, push, sign and attest
        env:
          REGISTRY: ${{ vars.COMPLY_REGISTRY }}
        run: |
          set -euo pipefail
          for module in comply-api comply-scan-worker comply-ingestion; do
            ref="$REGISTRY/$module:${{ github.sha }}"
            ./platform/mvnw -B -f platform/pom.xml -pl $module -am -DskipTests spring-boot:build-image \
              -Dspring-boot.build-image.imageName="$ref"
            docker push "$ref"
            image="$REGISTRY/$module"
            digest="$(docker inspect --format='{{index .RepoDigests 0}}' "$ref" | cut -d@ -f2)"
            cosign sign --yes "${image}@${digest}"
            cosign attest --yes --type cyclonedx --predicate platform/target/bom.json "${image}@${digest}"
          done
```

`-pl $module -am` builds the module with its dependencies; `spring-boot:build-image` runs only where the Spring Boot plugin is declared, which all three modules do. If `-am` makes `build-image` fail on a non-boot module, change the build line to install first (`install -DskipTests -pl $module -am`) and then run `spring-boot:build-image` with `-pl $module` alone.

The `DECPROTO_` prefix test still passes: nothing above the appended lines changes.

- [ ] **Step 4: Run the tests**

Run the Step 2 command. Expected: PASS for all `CiWorkflowTest` tests.

- [ ] **Step 5: Commit**

Stage the two files by explicit path, then commit with the message "Build, sign and attest service images on main".

### Task 8: Rehearsals and the operations runbook (AC-17)

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/rollback/R6__normalization.sql`, `R7__review_and_publication.sql`, `R8__agent_proposals.sql`, `R9__scan_path.sql`, `R10__explanation_lifecycle.sql`, `R11__operational_readiness.sql`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java`
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/DeadLetterReplayIT.java`
- Create: `docs/runbooks/operations.md`
- Create: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RunbookTest.java`

**Interfaces:**
- Consumes: V6 to V11 (V11 from Task 3); the five runbook anchors used by the alert policies of Task 5 (`#obs-20-scan-latency`, `#obs-21-scan-failures`, `#obs-22-pool-saturation`, `#obs-23-model-throttling`, `#obs-24-over-budget`); `ScanReplay`, `OutboxRelay`, `JdbcScanAudit`; `WorkerTestSupport`.
- Produces: nothing later tasks call.

**Rollback script rules** (decision 12):
- File `R<n>__<same description as V<n>>.sql`, first line `-- implements: AC-17`, second line `-- Rolls back V<n>; rehearsed by MigrationRollbackIT. Not a Flyway migration.`
- Undo the migration's statements in reverse order: drop what it created (policies, triggers, functions, indexes, tables, columns, types, domains), restore what it altered (re-create a dropped constraint or function body exactly as the previous migration left it), and `REVOKE` what it granted. Use `IF EXISTS` on every drop.
- Never drop or alter a cluster role (`outbox_relay`, `data_disposer` and any other `CREATE ROLE` stay); revoke their grants and memberships inside the database only.
- Nothing outside schema `comply` changes.
- The last statement deletes the migration's own history row: `DELETE FROM comply.flyway_schema_history WHERE version = '<n>';`
- Each script runs as the migrator login in one transaction (the IT wraps it), with rows present.

The IT is the definition of correct: each script is right when the schema snapshot after it equals the snapshot of a database migrated fresh to the previous version. Write each script by reading its migration top to bottom, then run the IT, and fix the script until the snapshots match.

- [ ] **Step 1: Write the failing rollback IT**

```java
/**
 * AC-17 rollback rehearsal (decision 12): from V11, each rollback script in turn must leave the schema identical to a
 * database migrated fresh to the previous version, down to V5; migrating forward again must equal a fresh V11.
 */
@Implements({"AC-17"})
class MigrationRollbackIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final int FIRST_ROLLED_BACK = 6;
    static final int LATEST = 11;

    @Test
    @Tag("AC-17")
    void AC17_eachRollbackScriptRestoresThePreviousSchemaAndForwardMigrationRestoresTheLatest() throws Exception {
        Map<Integer, List<String>> reference = new TreeMap<>();
        Login ref = scratchDatabase("rb_reference");
        for (int v = FIRST_ROLLED_BACK - 1; v <= LATEST; v++) {
            migrate(ref, v);
            reference.put(v, snapshot(ref));
        }

        Login rehearsal = scratchDatabase("rb_rehearsal");
        migrate(rehearsal, LATEST);
        seed(rehearsal);
        for (int v = LATEST; v >= FIRST_ROLLED_BACK; v--) {
            rollBack(rehearsal, v);
            assertThat(snapshot(rehearsal)).as("after R%d the schema equals a fresh V%d", v, v - 1)
                    .containsExactlyElementsOf(reference.get(v - 1));
        }

        migrate(rehearsal, LATEST);
        assertThat(snapshot(rehearsal)).as("forward again equals a fresh V%d", LATEST)
                .containsExactlyElementsOf(reference.get(LATEST));
    }

    @Test
    @Tag("AC-17")
    void AC17_everyMigrationSinceV6HasExactlyOneRollbackScriptWithTheSameDescription() throws Exception {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        for (int v = FIRST_ROLLED_BACK; v <= LATEST; v++) {
            Resource[] migrations = resolver.getResources("classpath:db/migration/V" + v + "__*.sql");
            Resource[] rollbacks = resolver.getResources("classpath:db/rollback/R" + v + "__*.sql");
            assertThat(migrations).as("V%d", v).hasSize(1);
            assertThat(rollbacks).as("R%d", v).hasSize(1);
            assertThat(rollbacks[0].getFilename().substring(1)).isEqualTo(migrations[0].getFilename().substring(1));
            String text = rollbacks[0].getContentAsString(StandardCharsets.UTF_8);
            assertThat(text).startsWith("-- implements: AC-17")
                    .contains("DELETE FROM comply.flyway_schema_history WHERE version = '" + v + "';")
                    .doesNotContainPattern("(?i)\\bDROP\\s+ROLE\\b")
                    .doesNotContainPattern("(?i)\\bALTER\\s+ROLE\\b");
        }
    }

    /** A new database in the shared container, owned so that the migrator login may create schema comply in it. */
    static Login scratchDatabase(String name) {
        JdbcClient root = JdbcClient.create(DB.superuser().dataSource());
        root.sql("DROP DATABASE IF EXISTS " + name).update();
        root.sql("CREATE DATABASE " + name).update();
        root.sql("GRANT CREATE ON DATABASE " + name + " TO " + DB.migrator().username()).update();
        String url = DB.migrator().url().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
        return new Login(url, DB.migrator().username(), DB.migrator().password());
    }

    static void migrate(Login login, int version) {
        Flyway.configure()
                .dataSource(login.url(), login.username(), login.password())
                .schemas("comply")
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(Integer.toString(version)))
                .load()
                .migrate();
    }

    static void rollBack(Login login, int version) throws Exception {
        Resource[] scripts = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/rollback/R" + version + "__*.sql");
        String sql = scripts[0].getContentAsString(StandardCharsets.UTF_8);
        try (Connection c = login.dataSource().getConnection()) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute(sql);
            }
            c.commit();
        }
    }

    /** One tenant row, so the scripts run against a database that holds data. */
    static void seed(Login login) {
        JdbcClient jdbc = JdbcClient.create(login.dataSource());
        jdbc.sql("insert into comply.tenant (tenant_id, status) values (:t, 'ACTIVE')")
                .param("t", UUID.randomUUID()).update();
    }

    static List<String> snapshot(Login login) {
        JdbcClient jdbc = JdbcClient.create(login.dataSource());
        List<String> rows = new ArrayList<>();
        for (String query : SNAPSHOT) {
            rows.addAll(jdbc.sql(query).query(String.class).list());
        }
        Collections.sort(rows);
        return rows;
    }

    static final List<String> SNAPSHOT = List.of(
            """
            select 'column ' || table_name || '.' || column_name || ' ' || udt_name || ' null=' || is_nullable
                   || ' default=' || coalesce(column_default, '-')
              from information_schema.columns where table_schema = 'comply'""",
            """
            select 'constraint ' || coalesce(nullif(conrelid, 0)::regclass::text, contypid::regtype::text) || ' '
                   || conname || ' ' || pg_get_constraintdef(oid)
              from pg_constraint where connamespace = 'comply'::regnamespace""",
            "select 'index ' || indexname || ' ' || indexdef from pg_indexes where schemaname = 'comply'",
            """
            select 'trigger ' || tgrelid::regclass::text || ' ' || tgname || ' ' || pg_get_triggerdef(t.oid)
              from pg_trigger t join pg_class c on c.oid = t.tgrelid
             where not t.tgisinternal and c.relnamespace = 'comply'::regnamespace""",
            """
            select 'function ' || p.proname || '(' || pg_get_function_identity_arguments(p.oid) || ') '
                   || md5(pg_get_functiondef(p.oid)) || ' acl=' || coalesce(p.proacl::text, '-')
              from pg_proc p where p.pronamespace = 'comply'::regnamespace and p.prokind in ('f', 'p')""",
            """
            select 'policy ' || tablename || ' ' || policyname || ' ' || cmd || ' ' || roles::text || ' '
                   || coalesce(qual, '-') || ' ' || coalesce(with_check, '-')
              from pg_policies where schemaname = 'comply'""",
            """
            select 'relation ' || relname || ' kind=' || relkind || ' rls=' || relrowsecurity || ' force='
                   || relforcerowsecurity || ' acl=' || coalesce(relacl::text, '-')
              from pg_class where relnamespace = 'comply'::regnamespace and relkind in ('r', 'v', 'm', 'S', 'p')""",
            """
            select 'column-acl ' || c.relname || '.' || a.attname || ' ' || a.attacl::text
              from pg_attribute a join pg_class c on c.oid = a.attrelid
             where c.relnamespace = 'comply'::regnamespace and a.attacl is not null""",
            """
            select 'type ' || typname || ' ' || typtype || ' ' || format_type(typbasetype, typtypmod)
              from pg_type where typnamespace = 'comply'::regnamespace and typtype in ('d', 'e')""",
            """
            select 'enum ' || t.typname || ' ' || string_agg(e.enumlabel, ',' order by e.enumsortorder)
              from pg_enum e join pg_type t on t.oid = e.enumtypid
             where t.typnamespace = 'comply'::regnamespace group by t.typname""",
            "select 'schema-acl ' || coalesce(nspacl::text, '-') from pg_namespace where nspname = 'comply'",
            """
            select 'default-acl ' || defaclrole::regrole::text || ' ' || defaclobjtype || ' ' || defaclacl::text
              from pg_default_acl where defaclnamespace in (0, 'comply'::regnamespace)""",
            """
            select 'history ' || version || ' ' || description from comply.flyway_schema_history
             where success""");
}
```

`Login` is `PostgresTestDatabase.Login`; `Flyway` and `MigrationVersion` are `org.flywaydb.core.*`; the resolver is Spring's `PathMatchingResourcePatternResolver`. If `Login.dataSource()` caches nothing and opens a `DriverManagerDataSource`, it is fine to call it per step. If the shared container's JDBC URL has no database segment the regex can replace, build the URL from `DB.superuser().url()` the same way and assert it changed.

The `history` rows make the snapshot fail if a script forgets its `DELETE`. The `installed_on` and `execution_time` columns are not in the snapshot.

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=MigrationRollbackIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL, no rollback scripts.

- [ ] **Step 3: Write `R11`, then each earlier script, running the IT after each**

`R11__operational_readiness.sql` in full:

```sql
-- implements: AC-17
-- Rolls back V11; rehearsed by MigrationRollbackIT. Not a Flyway migration.
REVOKE SELECT (source_id, outcome, finished_at) ON comply.source_check FROM api_rw;
ALTER TABLE comply.outbox_event DROP CONSTRAINT IF EXISTS outbox_event_traceparent_format;
ALTER TABLE comply.outbox_event DROP COLUMN IF EXISTS traceparent;
DELETE FROM comply.flyway_schema_history WHERE version = '11';
```

Then R10, R9, R8, R7, R6, in that order, each written from its migration by the rules above. After each script, run the IT: the first failing `as(...)` message names the step, and the `containsExactlyElementsOf` diff names the objects still differing. When a migration replaced a function or constraint defined earlier (`CREATE OR REPLACE FUNCTION`, `DROP CONSTRAINT` then `ADD CONSTRAINT`), the rollback restores the earlier definition verbatim from the migration that introduced it.

Expected at the end: PASS for both tests.

- [ ] **Step 4: Write the failing dead-letter replay IT**

`DeadLetterReplayIT` (worker; set up like `ScanMeasurementIT` and `WorkerTestSupport`):

```java
/**
 * AC-17 dead-letter rehearsal. Pub/Sub dead-letters a scan.requested after its delivery limit; the operator then replays
 * the scan through the outbox. Locally there is no Pub/Sub, so "dead-lettered" means: accepted, its message never
 * delivered successfully. The replayed message completes the scan once; the dead-lettered original, if it is also
 * pushed again (an operator draining the DLQ subscription), changes nothing.
 */
@Implements({"AC-17"})
class DeadLetterReplayIT {
    @Test
    @Tag("AC-17")
    void AC17_aDeadLetteredScanIsReplayedThroughTheOutboxCompletesOnceAndTheReplayIsAudited() throws Exception {
        // 1. Seed an accepted scan with its outbox row, exactly as ScanMeasurementIT seeds one; keep its original
        //    message JSON. Do not deliver it.
        // 2. Replay it as the API does (ScanConfiguration lines 90-100): a ScanReplay over an OutboxRelay whose
        //    publisher is a recording CommandPublisher (RecordingCommandPublisher from the API test-jar), with the
        //    worker test database's api login, JdbcScanAudit and Clock.systemUTC().
        // 3. Push the recorded replay message to /pubsub/push with deliveryAttempt 1.
        // 4. Push the original message with deliveryAttempt 5 (the dead-letter limit).
    }
}
```

Write the body with these assertions, in this order (read `ScanReplayIT` for the replay wiring and audit query, and `WorkerTestSupport` for the envelope and push helpers):

```java
        OutboxEvent replayed = replay.replay(scanId, "ops-dlq");
        assertThat(publisher.published()).hasSize(1);
        assertThat(push(publisher.published().get(0).messageJson(), 1).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(state(scanId)).isEqualTo("COMPLETED");
        int resultRows = resultCount(scanId);
        assertThat(resultRows).isPositive();

        assertThat(push(originalMessage, 5).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(state(scanId)).isEqualTo("COMPLETED");
        assertThat(resultCount(scanId)).as("the dead-lettered original changes nothing").isEqualTo(resultRows);

        assertThat(DB.admin().sql("""
                select count(*) from comply.tenant_audit_event
                 where target_ref = :s and action = 'scan.replay' and outcome = 'SUCCEEDED'""")
                .param("s", scanId.toString()).query(Integer.class).single()).isEqualTo(1);
        assertThat(DB.admin().sql("select count(*) from comply.outbox_event where payload->>'scanId' = :s")
                .param("s", scanId.toString()).query(Integer.class).single()).isEqualTo(2);
```

`state(scanId)` reads `comply.scan.state`, `resultCount(scanId)` counts the scan's result rows (read `ScanEndToEndIT` for the result table and column names); `push(message, attempt)` wraps `WorkerTestSupport.envelope(...)` with the root field `deliveryAttempt`. Use the real JSON member for the scan id in the outbox payload, as in Task 3.

If the worker test classpath has no `RecordingCommandPublisher` or `ScanReplay` wiring can't be built without the API main classes, stop and report: do not add a dependency.

- [ ] **Step 5: Run it**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am verify -Dit.test=DeadLetterReplayIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS. It may pass on first run: the replay and idempotency exist since P3. That is the point of a rehearsal; record it in the gate record.

- [ ] **Step 6: Write the runbook and its test**

`RunbookTest` (traceability check, unit):

```java
@Implements({"AC-17"})
class RunbookTest {
    @Test
    @Tag("AC-17")
    void AC17_theRunbookHasASectionForEveryAlertAnchorAndEveryRehearsal() throws Exception {
        Path root = RepoPaths.repoRoot();
        String runbook = Files.readString(root.resolve("docs/runbooks/operations.md"));
        String ops = Files.readString(root.resolve("infra/terraform/modules/operations-monitoring/main.tf"));

        Set<String> anchors = new TreeSet<>();
        Matcher m = Pattern.compile("\\$\\{var\\.runbook_url}#([a-z0-9-]+)").matcher(ops);
        while (m.find()) {
            anchors.add(m.group(1));
        }
        assertThat(anchors).hasSize(5);
        Set<String> headings = new TreeSet<>();
        runbook.lines().filter(l -> l.startsWith("## ") || l.startsWith("### ")).forEach(l -> headings.add(
                l.replaceFirst("^#+\\s+", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 -]", "")
                        .trim().replace(' ', '-')));
        assertThat(headings).containsAll(anchors);
        assertThat(runbook).contains("db/rollback/R11__operational_readiness.sql", "MigrationRollbackIT",
                "DeadLetterReplayIT", "/v1/admin/scans/{scanId}/replay", "/internal/derived-state/check",
                "cost_micros", "over_budget", "P5b");
    }
}
```

`docs/runbooks/operations.md` has these sections, in this order, each with what the signal means, the first three checks, and where to look:
- `## Alerts`, with one `###` per alert, titled exactly `OBS-20 scan latency`, `OBS-21 scan failures`, `OBS-22 pool saturation`, `OBS-23 model throttling`, `OBS-24 over budget` (their GitHub anchors are the five above). Each names the log query (`jsonPayload.event="scan_completed"` and the relevant field), the dashboard tile and the first action (for OBS-22, which pool and the connection budget of decision 14; for OBS-23, the Vertex quota page and that the worker retries; for OBS-24, `cost_micros` against `comply.cost.scan-budget-micros`).
- `## Cost per scan`: how `cost_micros` is computed (decision 8 rates), where the budget is configured, how to read the "Cost per scan" tile.
- `## Rolling back a migration`: the scripts under `platform/comply-adapters/src/main/resources/db/rollback/`, run newest first as the migrator login in one transaction, after a backup; that `MigrationRollbackIT` rehearses them in every build; that roles are never dropped; and that P5b owes the deployed restore drill (DATA-43).
- `## Dead letters and replay`: how to list the dead-letter subscription's messages, why a replay goes through `POST /v1/admin/scans/{scanId}/replay` (outbox, audit) rather than re-publishing, that a re-pushed original is harmless, and that `DeadLetterReplayIT` rehearses it.
- `## Derived-state check`: the daily job `comply-derived-state-check`, `POST /internal/derived-state/check`, the `comply.derived_state.drift` gauge and `derived_state_checked` log event, and what to do on `DRIFT` (the P4b reconciler reasons; never edit `current_published` by hand without the publication record).
- `## What P5b still owes`: NFR-01, AC-16, DATA-43, AC-14 and the Cloud Trace view of GCP-12, with the reason each needs a deployed stack.

Do not put any credential, project id or service account email in the runbook.

- [ ] **Step 7: Run the runbook test, then the full build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=RunbookTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS.

- [ ] **Step 8: Commit**

Stage every file listed above by explicit path, then commit with the message "Rehearse rollback and dead-letter replay, and add the operations runbook".

### Task 9: The local load harness and its report (TEST-10, NFR-02, NFR-03, NFR-09, REL-13, DEC-LOAD-HARNESS)

**Files:**
- Modify: `platform/comply-scan-worker/pom.xml` (profile `comply-load` only)
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/LoadStats.java`
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/LoadReport.java`
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/LoadStack.java`
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/LoadPushAuthenticator.java`
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/LoadHarness.java`
- Create: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/load/LoadReportTest.java`
- Create (by running the harness): `docs/superpowers/evidence/P5a-load.md`

**Interfaces:**
- Consumes: the `comply.scan.cost_micros` summary of Task 2 (the harness reads the worker's `MeterRegistry`); `ScanSeeds`, `PostgresTestDatabase`, `RecordingCommandPublisher`, `TestTenantAuthenticator`, `WorkerTestSupport.envelope/base64/post`; the API startup of `ScanEndToEndIT.startApi()`.
- Produces: `docs/superpowers/evidence/P5a-load.md`, which Task 10 cites for the "Measured (locally)" label and Task 11 regenerates once at the gate. `LoadReport.parse(String)` and `LoadReport.Cell`, used by `LoadReportTest` only.

Decision 1 (human): the harness is a plain `main`, not a JUnit suite, and runs through a new profile with `exec-maven-plugin` 3.5.0. Only `LoadReportTest` is tagged and runs in every build; it reads the committed report.

**Matrix and definitions** (spec §5.4 as corrected by decision 1):
- Sizes: `small` is 1 rule; `normal` is the 3-rule ruleset of `ScanEndToEndIT`; `large` is a synthetic 300-rule ruleset seeded through `ScanSeeds`.
- Concurrency 1, 10 and 25; 24 scans per cell (spec minimum 20). Tenants per cell: ⌈concurrency ÷ 2⌉, each with at most 2 scans in flight.
- One scan = a fresh operating-context version (its `observedAt` differs by scan index, so the fingerprint differs and nothing is deduplicated), one scope, `POST /v1/scans`, then poll `GET /v1/scans/{id}` with backoff (50 ms doubling to 800 ms) until `COMPLETED`. Latency is from the `202` response to the first poll that sees `COMPLETED` (§5.1's accept-to-terminal, client side).
- Error: any `POST /v1/scans` answer other than `202` and `ADMISSION_LIMIT`, any duplicate `scanId`, or any scan not `COMPLETED` within 120 s. `ADMISSION_LIMIT` is a designed refusal: counted separately, retried after `Retry-After`, and the latency clock starts at the retried `202`.
- Cost: the mean of `comply.scan.cost_micros` over the cell (difference of the summary's `totalAmount` and `count` before and after the cell).
- Cached pass: after the matrix, 200 sequential `GET /v1/scans/{id}/result` of one completed normal scan; p95 of those.
- Percentiles are nearest-rank: the value at index ⌈p × n⌉ − 1 of the sorted sample.

- [ ] **Step 1: Write the failing report tests**

`LoadReportTest` reads the committed report. Until the harness has run once the file is missing and every test fails; that is the intended red state, because the gate needs the measurement.

```java
/**
 * Reads the committed local load report (docs/superpowers/evidence/P5a-load.md) in every build and checks the
 * envelope against it. The harness that writes the report is LoadHarness; it is run by hand for the gate.
 */
@Implements({"TEST-10", "NFR-02", "NFR-03", "NFR-09", "REL-13", "DEC-LOAD-HARNESS"})
class LoadReportTest {
    static final Path REPORT = RepoRoot.find().resolve("docs/superpowers/evidence/P5a-load.md");

    static LoadReport report() throws IOException {
        return LoadReport.parse(Files.readString(REPORT));
    }

    @Test
    @Tag("TEST-10")
    void TEST10_percentilesAreNearestRank() {
        List<Long> sample = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            sample.add(i * 100);
        }
        Collections.shuffle(sample, new Random(7));
        assertThat(LoadStats.percentile(sample, 0.50)).isEqualTo(1000);
        assertThat(LoadStats.percentile(sample, 0.95)).isEqualTo(1900);
        assertThat(LoadStats.percentile(List.of(42L), 0.95)).isEqualTo(42);
        assertThatThrownBy(() -> LoadStats.percentile(List.of(), 0.5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("TEST-10")
    void TEST10_aReportSurvivesRenderingAndParsing() {
        LoadReport written = new LoadReport("machine", 8, "17.0.12",
                List.of(new LoadReport.Cell(25, "large", 24, 1200, 2900, 0, 3, 410)),
                new LoadReport.Cached(200, 35));
        assertThat(LoadReport.parse(written.render())).isEqualTo(written);
    }

    @Test
    @Tag("DEC-LOAD-HARNESS")
    @Tag("TEST-10")
    void DECLOADHARNESS_TEST10_reportCoversTheWholeMatrix() throws IOException {
        LoadReport report = report();
        Set<String> cells = new TreeSet<>();
        for (LoadReport.Cell cell : report.cells()) {
            cells.add(cell.concurrency() + "/" + cell.size());
            assertThat(cell.scans()).as(cell.concurrency() + "/" + cell.size()).isGreaterThanOrEqualTo(20);
        }
        assertThat(cells).containsExactlyInAnyOrder("1/small", "1/normal", "1/large", "10/small", "10/normal",
                "10/large", "25/small", "25/normal", "25/large");
        assertThat(report.cached().gets()).isEqualTo(200);
    }

    @Test
    @Tag("NFR-02")
    void NFR02_scanLatencyIsBelowTenSecondsMedianAndThirtySecondsP95AtEveryCell() throws IOException {
        assertThat(report().cells()).isNotEmpty().allSatisfy(cell -> {
            assertThat(cell.p50Ms()).as("p50 " + cell.concurrency() + "/" + cell.size()).isLessThan(10_000);
            assertThat(cell.p95Ms()).as("p95 " + cell.concurrency() + "/" + cell.size()).isLessThan(30_000);
        });
    }

    @Test
    @Tag("NFR-03")
    void NFR03_cachedResultRetrievalIsBelowOneSecondP95() throws IOException {
        assertThat(report().cached().p95Ms()).isLessThan(1_000);
    }

    @Test
    @Tag("NFR-09")
    void NFR09_twentyFiveConcurrentScansCompleteWithNoErrorBeyondDesignedRefusals() throws IOException {
        List<LoadReport.Cell> at25 = report().cells().stream().filter(c -> c.concurrency() == 25).toList();
        assertThat(at25).hasSize(3).allSatisfy(cell -> assertThat(cell.errors()).as(cell.size()).isZero());
        assertThat(report().cells()).allSatisfy(cell -> assertThat(cell.errors()).isZero());
    }

    @Test
    @Tag("REL-13")
    void REL13_theReportSaysItIsALocalMeasurementAndNotAGuarantee() throws IOException {
        String text = Files.readString(REPORT);
        assertThat(text).contains(LoadReport.HEADER)
                .contains("CPUs:").contains("JDK:").contains("Machine:")
                .doesNotContainIgnoringCase("guarantee");
    }
}
```

`RepoRoot.find()` is whatever the worker tests already use to find the repository root; if there is none in the worker test tree, use `RepoPaths.repoRoot()` from the traceability check only if it is already on the worker test classpath; otherwise walk up from `Path.of("").toAbsolutePath()` until a directory holds `docs/superpowers`, in a private static method.

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am test -Dtest=LoadReportTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (`LoadStats`, `LoadReport` missing).

- [ ] **Step 3: Write `LoadStats` and `LoadReport`**

```java
/** Nearest-rank percentiles over a latency sample in milliseconds. */
@Implements({"TEST-10"})
final class LoadStats {
    private LoadStats() {
    }

    static long percentile(List<Long> sample, double p) {
        if (sample.isEmpty()) {
            throw new IllegalArgumentException("empty sample");
        }
        List<Long> sorted = new ArrayList<>(sample);
        Collections.sort(sorted);
        int rank = (int) Math.ceil(p * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }
}
```

```java
/** The local load report: a header, the machine, one table row per matrix cell and the cached pass. */
@Implements({"TEST-10", "REL-13"})
record LoadReport(String machine, int cpus, String jdk, List<Cell> cells, Cached cached) {
    static final String HEADER = "local, single machine, model stubbed, not a production measurement";

    record Cell(int concurrency, String size, int scans, long p50Ms, long p95Ms, int errors, int refusals,
                long meanCostMicros) {
    }

    record Cached(int gets, long p95Ms) {
    }

    LoadReport {
        cells = List.copyOf(cells);
    }

    String render() {
        StringBuilder out = new StringBuilder();
        out.append("# P5a local load report\n\n");
        out.append("> ").append(HEADER).append(".\n\n");
        out.append("Machine: ").append(machine).append("\n");
        out.append("CPUs: ").append(cpus).append("\n");
        out.append("JDK: ").append(jdk).append("\n\n");
        out.append("Written by `LoadHarness`; checked in every build by `LoadReportTest`. ");
        out.append("Latency is accept to COMPLETED, measured by the client. Percentiles are nearest-rank.\n\n");
        out.append("| concurrency | size | scans | p50 ms | p95 ms | errors | refusals | mean cost micros |\n");
        out.append("|---|---|---|---|---|---|---|---|\n");
        for (Cell c : cells) {
            out.append("| ").append(c.concurrency()).append(" | ").append(c.size()).append(" | ").append(c.scans())
                    .append(" | ").append(c.p50Ms()).append(" | ").append(c.p95Ms()).append(" | ").append(c.errors())
                    .append(" | ").append(c.refusals()).append(" | ").append(c.meanCostMicros()).append(" |\n");
        }
        out.append("\nCached result retrieval: ").append(cached.gets()).append(" GETs, p95 ")
                .append(cached.p95Ms()).append(" ms\n");
        return out.toString();
    }

    static LoadReport parse(String text) {
        String machine = field(text, "Machine: ");
        int cpus = Integer.parseInt(field(text, "CPUs: "));
        String jdk = field(text, "JDK: ");
        List<Cell> cells = new ArrayList<>();
        Matcher row = Pattern.compile("(?m)^\\| (\\d+) \\| (\\w+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\|$")
                .matcher(text);
        while (row.find()) {
            cells.add(new Cell(Integer.parseInt(row.group(1)), row.group(2), Integer.parseInt(row.group(3)),
                    Long.parseLong(row.group(4)), Long.parseLong(row.group(5)), Integer.parseInt(row.group(6)),
                    Integer.parseInt(row.group(7)), Long.parseLong(row.group(8))));
        }
        Matcher cached = Pattern.compile("Cached result retrieval: (\\d+) GETs, p95 (\\d+) ms").matcher(text);
        if (!cached.find()) {
            throw new IllegalArgumentException("no cached pass in the report");
        }
        return new LoadReport(machine, cpus, jdk, cells,
                new Cached(Integer.parseInt(cached.group(1)), Long.parseLong(cached.group(2))));
    }

    private static String field(String text, String prefix) {
        return text.lines().filter(l -> l.startsWith(prefix)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no '" + prefix.trim() + "' line"))
                .substring(prefix.length()).trim();
    }
}
```

Run the Step 2 command. Expected: `TEST10_percentilesAreNearestRank` and `TEST10_aReportSurvivesRenderingAndParsing` PASS; the five report tests FAIL with `NoSuchFileException`.

- [ ] **Step 4: Add the profile**

In `platform/comply-scan-worker/pom.xml`, add (create `<profiles>` if absent; change nothing else):

```xml
    <profiles>
        <!-- implements: DEC-LOAD-HARNESS -->
        <profile>
            <id>comply-load</id>
            <build>
                <plugins>
                    <plugin>
                        <groupId>org.codehaus.mojo</groupId>
                        <artifactId>exec-maven-plugin</artifactId>
                        <version>3.5.0</version>
                        <configuration>
                            <mainClass>io.github.mjh5153.comply.runtime.worker.load.LoadHarness</mainClass>
                            <classpathScope>test</classpathScope>
                            <cleanupDaemonThreads>false</cleanupDaemonThreads>
                            <arguments>
                                <argument>${maven.multiModuleProjectDirectory}/../docs/superpowers/evidence/P5a-load.md</argument>
                            </arguments>
                        </configuration>
                    </plugin>
                </plugins>
            </build>
        </profile>
    </profiles>
```

`maven.multiModuleProjectDirectory` is `platform/` when run with `-f platform/pom.xml`. If the project's enforcer or dependency-convergence rules reject the plugin, stop and report.

- [ ] **Step 5: Write `LoadStack`**

`LoadStack` starts what `ScanEndToEndIT` starts, outside JUnit, and closes it:
- `PostgresTestDatabase.get()`; seed the operator tenant as `ScanEndToEndIT.startApi()` does.
- The API: copy `ScanEndToEndIT.startApi()` verbatim (same `SpringApplicationBuilder`, the same arguments, the same `application.yaml` location trick), keeping `RecordingCommandPublisher`.
- The worker: `new SpringApplicationBuilder(ComplyScanWorkerApplication.class, LoadPushAuthenticator.class).profiles("test").run(...)` with `--server.port=0`, `--COMPLY_MANAGEMENT_PORT=0` if the worker reads it, and `COMPLY_DB_URL/USER/PASSWORD` of `DB.loginAs("worker_rw")` (what `WorkerTestSupport.workerDatabase` registers). Read every property the worker ITs get from `@SpringBootTest`, `@TestPropertySource` and the worker's `test` profile, and pass the same ones; include `COMPLY_TENANT_REF_KEY` (Task 2).
- `LoadPushAuthenticator`: a `@Configuration(proxyBeanMethods = false)` in package `load` with a `@Bean @Primary PushAuthenticator` accepting `"Bearer load-push"` (the worker's `TestPushAuthenticator` is package-private; do not change its visibility).
- A bridge like `ScanEndToEndIT.Bridge`, except each recorded message is forwarded on a 32-thread pool, so 25 concurrent scans are not serialised by the bridge. It counts non-2xx push answers as errors.
- Accessors: `apiPort()`, `workerRegistry()` (the worker context's `MeterRegistry`), `publisher()`.

Everything binds to `localhost` only.

- [ ] **Step 6: Write `LoadHarness`**

```java
/**
 * The local load harness (DEC-LOAD-HARNESS): the API and the worker in one JVM over one PostgreSQL container, the model
 * stubbed, Pub/Sub replaced by an in-process bridge. Runs the 3 x 3 matrix and a cached-retrieval pass and writes the
 * report given as the only argument. Not a JUnit test; run by hand through the comply-load profile.
 */
@Implements({"TEST-10", "NFR-02", "NFR-03", "NFR-09", "DEC-LOAD-HARNESS"})
public final class LoadHarness {
    static final int SCANS_PER_CELL = 24;
    static final int[] CONCURRENCY = {1, 10, 25};
    static final Duration SCAN_TIMEOUT = Duration.ofSeconds(120);

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]).normalize();
        try (LoadStack stack = LoadStack.start()) {
            List<LoadReport.Cell> cells = new ArrayList<>();
            String cachedScan = null;
            for (String size : List.of("small", "normal", "large")) {
                publish(stack, size);
                for (int concurrency : CONCURRENCY) {
                    CellRun run = runCell(stack, concurrency, size);
                    cells.add(run.cell());
                    if (size.equals("normal")) {
                        cachedScan = run.anyCompleted();
                    }
                }
            }
            LoadReport report = new LoadReport(machine(), Runtime.getRuntime().availableProcessors(),
                    System.getProperty("java.version"), cells, cachedPass(stack, cachedScan));
            Files.writeString(out, report.render());
            System.out.println("Wrote " + out);
        }
        System.exit(0);
    }
}
```

Write the rest of the class from the matrix definitions above:
- `publish(stack, size)`: `ScanSeeds.publishedRuleset` plus `ScanSeeds.withUnits` (as `ScanEndToEndIT.publish()` does) with 1 predicate (`fact.equals hipaa.covered_entity true`, locator `nist:ac-1`), the 3 predicates and locators of `ScanEndToEndIT`, or 300 predicates cycling through those three shapes with locators `nist:ld-1` … `nist:ld-300`. Retire active scans (`ScanSeeds.retireActiveScans`) before each publish.
- `runCell`: ⌈concurrency ÷ 2⌉ fresh ACTIVE tenants (`DB.seedTenant`, `TestTenantAuthenticator.tokenFor(id, "load")`), a fixed pool of `concurrency` threads, `SCANS_PER_CELL` tasks; task *i* runs as tenant *i mod tenants*, creates its context (two assertions as in `ScanEndToEndIT`, `observedAt` = start-of-run minus *i* seconds) and scope, submits with key `load-<size>-<concurrency>-<i>`, and polls. Collect latencies, errors, refusals, scan ids; read the cost summary before and after. `meanCostMicros` = Δ`totalAmount` ÷ Δ`count`, 0 when Δ`count` is 0.
- `cachedPass`: 200 sequential `GET /v1/scans/{id}/result` as the owning tenant, each timed with `System.nanoTime()`; every answer must be 200, otherwise count it and fail the run by throwing (the report would be wrong).
- `machine()`: `System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch")`. No host name, user name or path.
- A run that cannot start the stack throws; it never writes a partial report.

- [ ] **Step 7: Run the harness**

Check that no other Maven build is running (`pgrep -fl plexus-classworlds`), then run:
`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am -Pcomply-load test-compile exec:java -DskipTests`
Expected: `Wrote …/docs/superpowers/evidence/P5a-load.md`, about 220 scans in total. Read the report. If any cell misses the envelope, do not change a threshold (PROC-04): stop and report the cell, its p50/p95 and errors.

- [ ] **Step 8: Run the report tests, then the full build**

Run the Step 2 command. Expected: all 7 `LoadReportTest` tests PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS. The full build does not run the harness.

- [ ] **Step 9: Commit**

Stage the worker `pom.xml`, the six Java files and `docs/superpowers/evidence/P5a-load.md` by explicit path, then commit with the message "Add the local load harness and its report".

### Task 10: README truth labels (AC-18, PROC-09)

**Files:**
- Create: `platform/README.md`
- Create: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReadmeTruthLabelsTest.java`

**Interfaces:**
- Consumes: `SpecRegister.parse(String)`, `SpecRegister.rows()`, `RequirementRow.id()/phase()/status()`; `RepoPaths.repoRoot()`; the umbrella spec path; `docs/superpowers/evidence/P5a-load.md` (Task 9).
- Produces: the capability table Task 11 relabels when it sets the P5a rows to `IMPLEMENTED`.

The root `Readme.md` is not edited (it holds a DEC-CRED line). Labels must be true at every commit: the P5a rows are still `PLANNED` in this task, so the two P5a capability rows are written as **Planned** here and relabelled in Task 11, in the same commit that sets their rows to `IMPLEMENTED`.

**Label rules** (spec §5.9), checked by the test:
- A row cites register rows in its "Register rows" cell as a comma-separated list of IDs (`NFR-02`) and phase references (`phase:P4a`, meaning every register row of that phase). Every cited ID must exist; every phase reference must match at least one row.
- **Implemented**: every cited row is `IMPLEMENTED`.
- **Measured (locally)**: every cited row is `IMPLEMENTED`, the Evidence cell names `docs/superpowers/evidence/P5a-load.md`, and that file exists.
- **Planned**: at least one cited row is `PLANNED`.
- **Excluded**: every cited ID starts with `NG-`.
- Coverage: every register row whose status is `PLANNED` is cited by a **Planned** row, so nothing unbuilt hides in another row.
- PROC-09: the README contains the line `**Not production-ready.**`, and every occurrence of `production-ready` or `production ready` (any case) is directly preceded by `not ` or `Not `.

- [ ] **Step 1: Write the failing test**

```java
/** AC-18 and PROC-09: the platform README's capability labels agree with the register; it never claims readiness. */
@Implements({"AC-18", "PROC-09"})
class ReadmeTruthLabelsTest {
    static final String UMBRELLA = "docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md";
    static final String LOAD_REPORT = "docs/superpowers/evidence/P5a-load.md";
    static final Pattern ROW = Pattern.compile("^\\| ([^|]+?) \\| (Implemented|Measured \\(locally\\)|Planned|Excluded) \\| ([^|]+?) \\| ([^|]*?) \\|$");

    record Capability(String name, String label, List<String> cited, String evidence) {
    }

    static List<Capability> capabilities(String readme) {
        List<Capability> rows = new ArrayList<>();
        for (String line : readme.lines().toList()) {
            Matcher m = ROW.matcher(line);
            if (m.matches()) {
                rows.add(new Capability(m.group(1), m.group(2),
                        Arrays.stream(m.group(3).split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList(),
                        m.group(4)));
            }
        }
        return rows;
    }

    /** Resolves IDs and phase:Pn references to register rows; unknown references are errors. */
    static List<RequirementRow> resolve(List<String> cited, List<RequirementRow> register, List<String> errors) {
        List<RequirementRow> rows = new ArrayList<>();
        for (String ref : cited) {
            List<RequirementRow> matched = ref.startsWith("phase:")
                    ? register.stream().filter(r -> r.phase().equals(ref.substring(6))).toList()
                    : register.stream().filter(r -> r.id().equals(ref)).toList();
            if (matched.isEmpty()) {
                errors.add("unknown register reference " + ref);
            }
            rows.addAll(matched);
        }
        return rows;
    }

    static List<String> violations(String readme, List<RequirementRow> register, boolean loadReportExists) {
        List<String> errors = new ArrayList<>();
        List<Capability> capabilities = capabilities(readme);
        if (capabilities.isEmpty()) {
            errors.add("no capability table");
        }
        Set<String> citedByPlanned = new HashSet<>();
        for (Capability c : capabilities) {
            List<RequirementRow> rows = resolve(c.cited(), register, errors);
            boolean allImplemented = !rows.isEmpty() && rows.stream().allMatch(RequirementRow::isImplemented);
            switch (c.label()) {
                case "Implemented":
                    if (!allImplemented) {
                        errors.add(c.name() + ": Implemented but not every cited row is IMPLEMENTED");
                    }
                    break;
                case "Measured (locally)":
                    if (!allImplemented) {
                        errors.add(c.name() + ": Measured but not every cited row is IMPLEMENTED");
                    }
                    if (!c.evidence().contains(LOAD_REPORT) || !loadReportExists) {
                        errors.add(c.name() + ": Measured without the load report");
                    }
                    break;
                case "Planned":
                    if (rows.stream().noneMatch(r -> r.status().equals("PLANNED"))) {
                        errors.add(c.name() + ": Planned but nothing it cites is PLANNED");
                    }
                    rows.forEach(r -> citedByPlanned.add(r.id()));
                    break;
                default:
                    if (c.cited().isEmpty() || !c.cited().stream().allMatch(id -> id.startsWith("NG-"))) {
                        errors.add(c.name() + ": Excluded must cite only NG- rows");
                    }
            }
        }
        register.stream().filter(r -> r.status().equals("PLANNED")).map(RequirementRow::id)
                .filter(id -> !citedByPlanned.contains(id))
                .forEach(id -> errors.add(id + " is PLANNED but no Planned capability cites it"));
        if (!readme.contains("**Not production-ready.**")) {
            errors.add("missing the Not production-ready statement");
        }
        Matcher claim = Pattern.compile("(?i)production[- ]ready").matcher(readme);
        while (claim.find()) {
            String before = readme.substring(Math.max(0, claim.start() - 4), claim.start());
            if (!before.equalsIgnoreCase("not ")) {
                errors.add("claims readiness at offset " + claim.start());
            }
        }
        return errors;
    }

    @Test
    @Tag("AC-18")
    @Tag("PROC-09")
    void AC18_PROC09_theReadmeLabelsAgreeWithTheRegisterAndClaimNoReadiness() throws Exception {
        Path root = RepoPaths.repoRoot();
        List<RequirementRow> register = SpecRegister.parse(Files.readString(root.resolve(UMBRELLA))).rows();
        String readme = Files.readString(root.resolve("platform/README.md"));
        assertThat(violations(readme, register, Files.exists(root.resolve(LOAD_REPORT)))).isEmpty();
        assertThat(capabilities(readme)).extracting(Capability::label).contains("Implemented", "Planned", "Excluded");
    }

    @Test
    @Tag("AC-18")
    void AC18_theLabelParserRejectsEachKindOfFalseLabel() {
        List<RequirementRow> register = List.of(
                new RequirementRow("FR-01", "P1", "q", "1", "T", "IMPLEMENTED"),
                new RequirementRow("NFR-02", "P5a", "q", "14", "T", "PLANNED"),
                new RequirementRow("NG-01", "P2a", "q", "8.3", "T", "IMPLEMENTED"));
        String ok = "**Not production-ready.**\n"
                + "| Base | Implemented | phase:P1 | gate |\n"
                + "| Speed | Planned | NFR-02 | - |\n"
                + "| Crawl | Excluded | NG-01 | - |\n";
        assertThat(violations(ok, register, false)).isEmpty();

        assertThat(violations(ok.replace("| Speed | Planned |", "| Speed | Implemented |"), register, false))
                .anyMatch(e -> e.contains("Implemented but not every cited row"))
                .anyMatch(e -> e.contains("NFR-02 is PLANNED but no Planned capability"));
        assertThat(violations(ok.replace("| Speed | Planned | NFR-02 | - |",
                "| Speed | Measured (locally) | FR-01 | - |"), register, true))
                .anyMatch(e -> e.contains("Measured without the load report"));
        assertThat(violations(ok.replace("| Base | Implemented |", "| Base | Planned |"), register, false))
                .anyMatch(e -> e.contains("Planned but nothing it cites is PLANNED"));
        assertThat(violations(ok.replace("NG-01 | - |", "FR-01 | - |"), register, false))
                .anyMatch(e -> e.contains("Excluded must cite only NG- rows"));
        assertThat(violations(ok.replace("phase:P1", "phase:P9"), register, false))
                .anyMatch(e -> e.contains("unknown register reference phase:P9"));
        assertThat(violations(ok + "It is production-ready.\n", register, false))
                .anyMatch(e -> e.startsWith("claims readiness"));
        assertThat(violations(ok.replace("**Not production-ready.**\n", ""), register, false))
                .anyMatch(e -> e.contains("missing the Not production-ready statement"));
    }
}
```

Java 17: the `switch` is a statement over strings, not a pattern switch. If `RequirementRow`'s constructor is not public, build the register in the second test with `SpecRegister.parse` of a three-row markdown table copied from the umbrella's header format instead.

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ReadmeTruthLabelsTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the parser test PASSES; `AC18_PROC09_…` FAILS with `NoSuchFileException` for `platform/README.md`.

- [ ] **Step 3: Write `platform/README.md`**

```markdown
<!-- implements: AC-18, PROC-09 -->
# Comply platform

The Comply platform crawls allow-listed regulatory sources, normalizes them into reviewed rule catalogs, and scans a
company's declared operating context against a published ruleset. This README describes the multi-module build under
`platform/`; the Render prototype at the repository root is separate and unchanged.

**Not production-ready.** Nothing here has run in a deployed environment. This statement stays until launch approval
(PROC-09) is recorded after phase P5b.

## What is built, measured, planned and excluded

Each capability is labelled with how it is known, and cites the requirement rows of
`docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` it rests on (`phase:Pn` means every row of
that phase). `ReadmeTruthLabelsTest` checks every label against those rows in each build.

- **Implemented**: every cited row is implemented and passed its phase gate.
- **Measured (locally)**: implemented, and backed by the local load report. Measured on one machine with the model
  stubbed; not a production figure, and not a commitment.
- **Planned**: at least one cited row is not built yet.
- **Excluded**: a non-goal.

| Capability | Label | Register rows | Evidence |
|---|---|---|---|
| Discovery and platform foundation: reactor, tenancy, outbox, audit, CI checks | Implemented | phase:P0, phase:P1, phase:P1+ | P1 gate record |
| Source registry, secure fetching, source checks and freshness alerts | Implemented | phase:P2a | P2a gate record |
| NIST and HIPAA normalization with golden tests | Implemented | phase:P2b | P2b gate record |
| Validation, review, separation of duties and atomic publication | Implemented | phase:P3a | P3a gate record |
| AI rule proposals, off by default, never self-publishing | Implemented | phase:P3b | P3b gate record |
| Company scans: context, scope, evaluation, outbox, worker, evidence | Implemented | phase:P4a | P4a gate record |
| Explanations, disposition and retention | Implemented | phase:P4b | P4b gate record |
| Operations: per-scan cost, alerts and dashboard, trace correlation, derived-state check, purpose audit, signed images, rollback and dead-letter rehearsals, these labels | Planned | FR-14, OBS-16, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, GCP-12, DATA-42, AC-03, SEC-22, AC-17, AC-18, PROC-09, DEC-P5-SPLIT, DEC-LOG-METRICS | P5a gate record |
| Scan latency, cached retrieval and 25 concurrent scans | Planned | NFR-02, NFR-03, NFR-09, TEST-10, REL-13, DEC-LOAD-HARNESS | docs/superpowers/evidence/P5a-load.md |
| Production availability, restore drill, SLO report and launch | Planned | phase:P5b | - |
| General-purpose or caller-directed web crawling | Excluded | NG-01, NG-02 | - |
| Crawling during a company scan; inferring facts from authority documents or the analyst | Excluded | NG-03, NG-10, NG-11 | - |
| License-sensitive corpora (ISO, CIS, CSA) | Excluded | NG-04 | - |
| Autonomous publication of AI-generated rules; a generic agent swarm | Excluded | NG-05, NG-06 | - |
| Kubernetes, multi-region active-active, a dedicated vector database | Excluded | NG-07, NG-08, NG-09 | - |

## Building

Run from the repository root; integration tests need Docker.

    ./platform/mvnw -B -f platform/pom.xml clean verify

The local load report is regenerated by hand with the `comply-load` profile of `comply-scan-worker`; see
`docs/superpowers/evidence/P5a-load.md`.

## Operations

`docs/runbooks/operations.md` covers the alerts, cost per scan, rolling back a migration, dead letters and replay, and
the derived-state check. `docs/runbooks/` holds the earlier runbooks.
```

Before writing it, check three things and adjust the table, never the test:
- The P5a decision rows that Task 1 added (`DEC-P5-SPLIT`, `DEC-LOG-METRICS`, `DEC-LOAD-HARNESS`): if any was recorded as `IMPLEMENTED` in Task 1, it may stay in its row, because each Planned row still cites a `PLANNED` row.
- The P0 and P1+ phase names as they appear in the register's Phase column (`P0`, `P1+`); use them exactly.
- `docs/superpowers/evidence/` gate-record file names; the Evidence cells name them in words only, so nothing is checked there except the load report.

The `<!-- implements: -->` first line follows the project rule for non-Java files; if `CodeScanner` does not read `.md` comments, the test class's `@Implements` is the implementing location and the comment stays harmless.

- [ ] **Step 4: Run the tests, then the full build**

Run the Step 2 command. Expected: both tests PASS. Then the full build with `-Dcomply.phase=P5a`. Expected: BUILD SUCCESS.

- [ ] **Step 5: Commit**

Stage `platform/README.md` and `ReadmeTruthLabelsTest.java` by explicit path, then commit with the message "Add the platform README with truth labels".

### Task 11: Phase gate record and the P5a gate build

**Files:**
- Create: `docs/superpowers/evidence/P5a-gate.md`
- Modify: `docs/superpowers/evidence/P5a-load.md` (regenerated once on the final code)
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. Set the 22 P5a register rows to `IMPLEMENTED`, as P4b did for its rows. The 4 P5b rows stay `PLANNED`.
- Modify: `platform/README.md` (relabel the two P5a capability rows only)

**Interfaces:**
- Consumes: every task report in `.superpowers/sdd/2026-11-29-phase-5a-operational-readiness/`, and `docs/superpowers/evidence/P4b-gate.md` as the template.
- Produces: the gate record, the final load report and a green gate build, for the human PROC-08 decision.

- [ ] **Step 1: Regenerate the load report**

Check that no other Maven build is running (`pgrep -fl plexus-classworlds`), then run:
`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am -Pcomply-load test-compile exec:java -DskipTests`
Expected: the report is rewritten. If any cell misses the envelope, stop and report; never change a threshold.

- [ ] **Step 2: Set the register rows and relabel the README**

Change the 22 P5a rows from `PLANNED` to `IMPLEMENTED`. Touch no other row.

Run: `grep -c "| P5a |.*| IMPLEMENTED |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `22`.

Run: `grep -c "| P5b |.*| PLANNED |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `4`.

In `platform/README.md`, change exactly two cells:
- the "Operations: …" row: `Planned` → `Implemented`;
- the "Scan latency, cached retrieval and 25 concurrent scans" row: `Planned` → `Measured (locally)`.

The **Not production-ready** statement stays (launch approval follows P5b).

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ReadmeTruthLabelsTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS. A failure here means a label or a row status is wrong; fix the README or the row, never the test.

- [ ] **Step 3: Write `P5a-gate.md`**

Follow the section layout of `P4b-gate.md`:
1. **Scope:** the 22 rows (19 requirement rows and `DEC-P5-SPLIT`, `DEC-LOG-METRICS`, `DEC-LOAD-HARNESS`), with commit SHAs from `git log --oneline 2469d98..HEAD`. Name the 4 P5b rows (NFR-01, AC-16, DATA-43, AC-14) as out of scope and why each needs a deployed stack.
2. **Requirement evidence:** one line per ID: the implementing location and the verifying test, from the Requirement map, with the test result.
3. **Load results:** the nine cells and the cached pass from `P5a-load.md`, with its header sentence ("local, single machine, model stubbed, not a production measurement") quoted, and the machine line.
4. **Decisions:** the 17 decisions of this plan. Mark each **human** item (1, 2, 13, 15, 17 and the `ArchitectureTest` entry of 14) with the Gate B ruling.
5. **PROC-04:** every changed assertion in an existing test, gathered from the task reports, each with the file, the old value, the new value and the reason. Compare the list with decision 14. Any entry missing from decision 14, or the other way round, is called out, not silently merged.
6. **Known gaps and carry-overs:**
   - only the worker's terminal moves are measured; the API's lazy expiry and stale-cancel moves are not (decision 5);
   - the dashboard's outbox-age tile reads the existing workload metric, not a log metric;
   - the load figures are local and the model is stubbed; P5b re-measures on the deployed stack (NFR-01);
   - the `images` job cannot succeed until the repository variables `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY` exist, and nothing was pushed or signed in this phase;
   - the rehearsals ran against Testcontainers; the deployed restore drill is DATA-43 (P5b);
   - `DeadLetterReplayIT` result, including whether it passed on first run (Task 8 Step 5);
   - the P4b carry-overs that remain open. Copy them from `P4b-gate.md` §5, and mark the duplicated cost defaults as closed by decision 8.
7. **DEC-CRED:** two leaked database passwords remain in git history, at `.github/copilot-instructions.md:524` (SHA-256 prefix `42dd643193d2`, length 13) and `Readme.md:213` (SHA-256 prefix `4da337632304`, length 13). They must be rotated before the first deployment, and before any P5b work touches a deployed stack. Never print the values.
8. **Gate build:** the command, its result, and the test counts.

- [ ] **Step 4: Run the gate build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
Expected: BUILD SUCCESS, with the traceability check reporting 22 P5a rows, each with implementing code and a passing tagged test. Record the result in §8 of the gate record. On failure, fix the cause in the task it belongs to; never loosen an assertion (PROC-04).

- [ ] **Step 5: Commit**

Stage `docs/superpowers/evidence/P5a-gate.md`, `docs/superpowers/evidence/P5a-load.md`, `platform/README.md` and the umbrella spec by explicit path, then commit with the message "Record the Phase 5a gate evidence".

- [ ] **Step 6: Stop for PROC-08**

Present the gate record to the human with:
- the build result;
- the load results;
- the PROC-04 list;
- the open carry-overs and the three repository variables;
- DEC-CRED.

Wait for explicit approval. Silence is not approval. Record the approval in a separate commit only after it is given.
