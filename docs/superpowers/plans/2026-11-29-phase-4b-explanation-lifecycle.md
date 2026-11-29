# Phase 4b — Explanation and Data Lifecycle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- A tenant can ask for a plain-language explanation of a completed scan. The explanation can never change the result, and it is bounded by per-tenant limits.
- Operators can keep data only as long as configured policy allows, place legal holds, and delete a tenant. The deletion report accounts for every place the tenant's data lives.
- Every derived store is registered and can be rebuilt or reconciled.

**Architecture:**
- `comply-core`:
  - New `explanation.domain`, holding the key, input, output, status, limits, gate findings and errors.
  - New `explanation.application`, holding `ExplainScan`, `ExplanationGate`, `ExplanationInputs` and the ports `ExplanationStore` and `ExplanationCodec`.
  - `lifecycle.domain` grows `DispositionPolicies`, `LegalHold`, `Tombstone`, `TenantDeletion`, `DisposalStep` and the errors.
  - `lifecycle.application` grows `RetentionRun`, `LegalHolds` and `TenantDeletionService`, plus the ports `DisposalStore` and `TenantDisposal`.
  - `inference.domain.ModelResponse` gains thinking tokens.
  - `explanation` may read `scan`, `rules`, `inference` (the gateway, cost model, prompt templates and leak patterns), `shared` and `tenancy`.
  - `lifecycle` may read `shared`, `tenancy` and `audit`. Nothing reads `explanation` except the runtimes.
- `comply-adapters`:
  - the V10 migration;
  - `JdbcExplanationStore`, which is also the `DerivedCopy` `scan_explanation` (API pool);
  - `JdbcDisposalStore` on the new disposer pool (`DisposerPool`, role `data_disposer`);
  - `JacksonExplanationCodec` with the `explanation/1` schema;
  - `VertexModelGateway` reads `thoughtsTokenCount`.
- `comply-api`:
  - `ExplanationController`, `DispositionController` (`/internal/disposition/run`) and `TenantLifecycleController` (`/v1/admin/tenants/...`);
  - `TenantStatusInterceptor` (`TENANT_NOT_ACTIVE`);
  - configuration and startup checks;
  - `openapi/scan.yaml` additions and a new `openapi/lifecycle.yaml`;
  - meters.
- Terraform: the disposer secret container, its wiring and the daily `comply-disposition-run` scheduler job. These are written and checked by `InfraPolicyTest`, never planned or applied.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, Spring JDBC `JdbcClient` and `TransactionTemplate` (no `@Transactional`), Flyway, PostgreSQL in Testcontainers, Jackson (adapters and runtimes only), networknt `json-schema-validator` 1.5.9 via `OfflineJsonSchemas`, Micrometer, ArchUnit 1.4.1, Terraform text checked by `InfraPolicyTest`.

**Specs:**
- P4b phase spec: `docs/superpowers/specs/2026-11-29-phase-4b-explanation-lifecycle-design.md`. Gate A was approved on 2026-11-29 and recorded in d4879c5.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs; where the two disagree, the umbrella wins.
- Exceptions: DEC-EXPLAIN-ONDEMAND, DEC-THINKING-TOKENS and DEC-DISPOSER-ROLE amend the umbrella through decision-log rows (Task 1). The corrections below amend the P4b spec where Gate B approves them.

**Status:** Approved at Gate B (human, 2026-11-29, "Approve"; decisions 1–16 approved as written; subagent-driven execution).

## Global Constraints

### Code rules

- **Java 17 language level.** No pattern-matching `switch` and no record patterns; `instanceof` patterns are fine.
- **Requirement IDs in tests.**
  - Every requirement has an ID. A test method's name starts with the ID(s) without hyphens (`SEC06_...`) and carries one `@Tag("SEC-06")` per ID.
  - The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4).
  - An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
  - IDs with three parts lose every hyphen: `DECEXPLAINONDEMAND_`, `DECTHINKINGTOKENS_`, `DECDISPOSERROLE_`.
- **Implements markers.**
  - Every implementing class or file carries `@Implements({...})` (Java, including test Java).
  - Other files carry a first-line comment: `-- implements:` in `.sql`; `# implements:` in `.yaml`, `.yml` and `.tf`.
  - JSON files cannot carry a comment, so the class that loads them carries the IDs.
- **Verification kinds.**
  - `T` needs a passing tagged test **and** an implements location.
  - `C` needs a location or a test.
  - `P` needs a mention in `docs/superpowers/evidence/*`.
  - A skipped or not-run mapped test blocks `verified`, so never use JUnit assumptions on a tagged test.
- **Test keys** are `declaringClass#method`. No tagged `@Test` methods go in an abstract base class; shared test logic lives in static helpers.

### Architecture rules

- **`comply-core`** stays framework-free: no Spring, Jackson, Micrometer, OpenTelemetry, OkHttp or `com.google` classes.
- **Core packages.**
  - Every core class lives in a `CORE_PACKAGES` context and in `..domain..` or `..application..`.
  - `explanation` is added to `CORE_PACKAGES` (Task 4).
  - `application.port` holds interfaces only (ARCH-02). Domain fields are final.
- **Slices `comply.(*)` stay acyclic.**
  - `explanation` may depend on `scan`, `rules`, `inference`, `shared` and `tenancy`.
  - `lifecycle` may depend on `shared`, `tenancy` and `audit`, and never on `scan`, `explanation` or `inference`.
  - `scan` never depends on `explanation`.
- **New ArchUnit rules (Task 4 and Task 6):**
  - `explanation..` never calls `ScanResultRepository.insert` and never depends on `scan.domain.ScanState` or on the class `scan.application.ScanExecution`.
  - `lifecycle..` depends on no `javax.sql`, `java.sql` or `org.springframework` type (it reaches the database only through its ports).
- **API code** never takes a `TenantId` or `AuthenticatedPrincipal` parameter and never calls `TenantId.of` (`SEC01_INV07`). Admin endpoints pass the path tenant id as a `String` to core, which parses it (decision 10).
- **Only the classes `SEC01_INV07` names** construct an `AuthenticatedPrincipal`.
- **No `@Transactional`.**

### Safety

- **Network.** No test contacts Vertex, GCP or any network other than `localhost` (PRE-06, TEST-16). Tests use a scripted `ModelGateway`. Nothing is downloaded.
- **Cloud.** No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning (PRE-05).
- **Credentials.**
  - Never print or use credential values; refer to them by path:line, SHA-256 prefix and length.
  - Never add the DEC-CRED credential to any allowlist or ignore file. New allowlist entries need an explicit human decision.
  - Disposer settings come only from environment variables or Secret Manager references, never literals.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`, and `.github` except the append-only `ci.yml`) is not touched. P4b does not change `ci.yml`.
- **Git.**
  - Make per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/dev/.terraform.lock.hcl`, `infra/terraform/env/prod/.terraform.lock.hcl` or `.claude/settings.json`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines.
  - No destructive git, no bare `git stash`, no squash, rebase or amend.
- **Never weaken a test (PROC-04).**
  - Every changed assertion in an existing test is listed in `docs/superpowers/evidence/P4b-gate.md` with the reason.
  - Each task notes its own changes in its report, and Task 9 collects them.
  - The expected list is in decision 13.
- **What telemetry may carry.**
  - Logs, spans, metrics, problem responses and audit fields carry ids, codes, counts, hashes and versions only.
  - They never carry explanation summaries, model output, fact values, scope items, reason text or exception messages (OBS-03, DATA-32).
  - Exceptions are logged by simple class name only.
  - Tenants appear in logs only as the HMAC `tenant_ref`.
- **Code blocks** show the body of each file. Add the obvious imports and the package line that matches the path.

### Build commands

Run from the worktree root; never `cd`.

- Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P4a`
- Phase check while building P4b (it reports and does not fail on open rows): the same with `-Dcomply.phase=P4b`.
- Gate (Task 9 only): the same with `-Dcomply.phase=P4b -Dcomply.gate=true`.
- Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ExplanationGateTest -Dsurefire.failIfNoSpecifiedTests=false`
- Integration test: replace `test -Dtest=` with `verify -Dit.test=`, and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`.
- Run the full build once at the end of each task, not after every edit.

### Fixed values

#### Rows and endpoints

- **Phase order:** `P0 < P1 (P1+) < P2a < P2b < P3a < P3b < P4a < P4b < P5`.
- **P4b rows (20):**
  - AGT-19, AGT-20, SCAN-22, INV-10, AC-10, SEC-06, DATA-14, DATA-15, DATA-25, DATA-26, DATA-28, DATA-29, INV-13, INV-14, TEST-13, TEST-14, AC-12;
  - plus DEC-EXPLAIN-ONDEMAND, DEC-THINKING-TOKENS and DEC-DISPOSER-ROLE.
- **Tenant endpoints.** Each needs a tenant principal; another tenant's scan gives 404 `SCAN_NOT_FOUND`.
  - `POST /v1/scans/{scanId}/explanation`: 201 when newly created, 200 when cached.
  - `GET /v1/scans/{scanId}/explanation`: 200.
- **Internal endpoint:** `POST /internal/disposition/run`, for an operator-tenant principal with role `DATA_DISPOSER`. It returns 200 with the run summary.
- **Admin endpoints.** Each needs an operator-tenant principal with role `DATA_DISPOSER`, else 403 `NOT_OPERATOR`.
  - `POST /v1/admin/tenants/{tenantId}/holds`, body `{"reasonCode":"<code>"}`: 201 with `{"holdId","tenantId","reasonCode","placedAt"}` and `Location: /v1/admin/tenants/{tenantId}/holds/{holdId}`.
  - `POST /v1/admin/tenants/{tenantId}/holds/{holdId}/release`: 200 with the hold, including `releasedAt`. A repeat returns the same body.
  - `POST /v1/admin/tenants/{tenantId}/deletion`: 202 with the report on first request, 200 on a repeat, and 409 `LEGAL_HOLD` while a hold is active.
  - `GET /v1/admin/tenants/{tenantId}/deletion`: 200 with the report, or 404 `DELETION_NOT_FOUND`.

#### Errors

Errors use the `Problems` JSON with a `code` member and the P4a URN type form.

| Status | Code | Notes |
|---|---|---|
| 404 | `NOT_FOUND` | explanation flag off |
| 409 | `SCAN_NOT_COMPLETED` | |
| 409 | `EXPLANATION_IN_PROGRESS` | |
| 429 | `EXPLANATION_CONCURRENCY_LIMITED` | `Retry-After: 30` |
| 429 | `EXPLANATION_RATE_LIMITED` | `Retry-After: 60` |
| 422 | `EXPLANATION_TOO_LARGE` | |
| 429 | `EXPLANATION_BUDGET_EXCEEDED` | `Retry-After` = seconds to the next UTC month start, rounded up, at least 1 |
| 422 | `EXPLANATION_REJECTED` | the body carries `finding` = the finding code |
| 404 | `EXPLANATION_NOT_FOUND` | |
| 503 | `MODEL_UNAVAILABLE` | |
| 409 | `LEGAL_HOLD` | |
| 403 | `TENANT_NOT_ACTIVE` | |
| 503 | `DISPOSER_NOT_CONFIGURED` | |
| 404 | `TENANT_NOT_FOUND` | decision 15 |
| 404 | `HOLD_NOT_FOUND` | decision 15 |
| 404 | `DELETION_NOT_FOUND` | decision 15 |
| 400 | `INVALID_REQUEST` | existing code |

#### Explanation prompt, output and gate

- **Prompt version:** `explanation.v1`. **Output schema:** `explanation/1`, at `platform/comply-adapters/src/main/resources/comply/schemas/explanation/1/explanation.schema.json`.
- **Output shape:** `{"items":[{"ruleId":"<uuid>","summary":"<1..600 chars>","citedLocators":["<locator>", ...]}]}`. `additionalProperties: false` applies at every level, and `citedLocators` has at most 20 entries.
- **Gate finding codes, in check order:** `SCHEMA`, `RULE_SET`, `CITATION`, `STATUS`, `MISSING_FACT`, `AUTHORITY`, `LEAK`.
- **Non-gate outcomes:** `MODEL_ERROR` is stored on `FAILED`, and `LEASE_LAPSED` is stored on a lapsed `IN_PROGRESS` row.
- **Authority phrases** are matched case-insensitively on the summary: `legally binding`, `legally authoritative`, `binding on you`, `has the force of law`, `legal advice`, `you are legally required`, `official determination`.
- **Missing-fact words:** `missing`, `not provided`, `unknown`.
- **Sentences** split on `.`, `!`, `?` or a newline.

#### Limits and budgets

- **Input-token estimate:** `(utf8Bytes(renderedInstructions + inputJson) + 2) / 3`.
- **Call maximum:**
  - tokens: `maxInputTokens + maxOutputTokens`;
  - cost: `cost.costMicros(maxInputTokens, maxOutputTokens)`.
- **Monthly check:**
  - tokens: `monthTokens + (inFlight + 1) × callMaxTokens ≤ monthlyTokens`;
  - cost: `monthCost + (inFlight + 1) × callMaxCost ≤ monthlyCostMicros`.
- **Spend recorded after a call:**
  - tokens: `input + output + thinking`;
  - cost: `cost.costMicros(input, output + thinking)`.
- **A lapsed lease** is charged the call maximum (decision 8).
- **Lease:** an `IN_PROGRESS` row older than `2 × comply.ai.vertex.timeout` has lapsed.

#### Configuration

No limit amount is coded; empty means unset.

| Key | Value in `application.yaml` |
|---|---|
| `comply.ai.explanations.enabled` | `${COMPLY_EXPLANATIONS_ENABLED:false}` |
| `comply.ai.explanations.prompt-version` | `explanation.v1` |
| `comply.ai.explanations.limits.max-in-flight` | `${COMPLY_EXPLANATIONS_MAX_IN_FLIGHT:}` |
| `comply.ai.explanations.limits.per-minute` | `${COMPLY_EXPLANATIONS_PER_MINUTE:}` |
| `comply.ai.explanations.limits.max-input-tokens` | `${COMPLY_EXPLANATIONS_MAX_INPUT_TOKENS:}` |
| `comply.ai.explanations.limits.max-output-tokens` | `${COMPLY_EXPLANATIONS_MAX_OUTPUT_TOKENS:}` |
| `comply.ai.explanations.limits.monthly-tokens` | `${COMPLY_EXPLANATIONS_MONTHLY_TOKENS:}` |
| `comply.ai.explanations.limits.monthly-cost-micros` | `${COMPLY_EXPLANATIONS_MONTHLY_COST_MICROS:}` |
| `comply.disposition.policy.pol-ops-attempt` | `${COMPLY_RETENTION_OPS_ATTEMPT:}` (ISO-8601 duration) |
| `comply.disposition.policy.pol-outbox` | `${COMPLY_RETENTION_OUTBOX:}` |
| `comply.disposition.policy.pol-tenant-result` | `${COMPLY_RETENTION_TENANT_RESULT:}` |
| `comply.disposition.backup-retention` | `${COMPLY_BACKUP_RETENTION:}` |
| `comply.disposer-db.url` | `${COMPLY_DISPOSER_DB_URL:}` |
| `comply.disposer-db.username` | `${COMPLY_DISPOSER_DB_USERNAME:}` |
| `comply.disposer-db.password` | `${COMPLY_DISPOSER_DB_PASSWORD:}` |
| `comply.disposer-pool-size` | `1` |
| `comply.relay-pool-size` | `1` (was `2`; decision 1) |

- **Startup check:** with `enabled` true, the application refuses to start (`IllegalStateException`, message naming the key only) if any `limits.*` value is unset, not a positive integer, or `max-output-tokens > ModelRequest.MAX_OUTPUT_TOKENS`, or if `comply.ai.vertex.model-id` is blank.
- **Unparseable durations:** a set but unparseable policy duration or backup retention also refuses start.

#### Disposition

- **Policies the run disposes:** `POL-OPS-ATTEMPT`, `POL-OUTBOX`, `POL-TENANT-RESULT`. `POL-REG-EVIDENCE`, `POL-AUDIT` and `POL-TELEMETRY` are never disposed by the run.
- **Outcomes:** `DISPOSED`, `BLOCKED_BY_HOLD`, `NO_DURATION`, `WAITING_FOR_ACTIVE_SCANS` (decision 7).
- **Deletion states:** `REQUESTED` → `PURGED` → `COMPLETE`, forward only.
- **Steps, in order:** `results`, `explanations`, `scans`, `context_and_scope`, `usage`, `caches`, `exports`, `shared_evidence`, `audit`, `backups`.
- **Step outcomes:** `DONE`, `NOT_APPLICABLE`, `NOT_TENANT_DATA`, `RETAINED`.
- **Tombstone data classes:** `scan`, `operating_context_version`, `assessment_scope_version`.
- **Tombstone reasons:** `RETENTION`, `SUPERSEDED`, `TENANT_DELETION`.
- **Audit actions** (`tenant_audit_event`, outcome `SUCCEEDED`): `legal_hold.placed`, `legal_hold.released`, `tenant.deletion_requested`, `tenant.purged`, `tenant.deletion_completed`.

#### Telemetry and infrastructure

- **Metrics.** Tag keys must be in `ComplyMeterTagGuard.APPROVED_TAG_KEYS`. Task 5 adds `kind` and `policy` if they are absent; this is a list that grows, so it is not a PROC-04 entry.

  | Metric | Type | Tags |
  |---|---|---|
  | `comply.explanation.requests` | counter | `outcome` = `created`, `cached`, `rejected`, `failed`, `refused`; `reason` = an error code in lower case, or `none` |
  | `comply.explanation.tokens` | counter | `kind` = `input`, `output`, `thinking` |
  | `comply.explanation.cost_micros` | counter | none |
  | `comply.disposition.records` | counter | `policy` = the policy id in lower case; `outcome` = the outcome in lower case |
- **New log keys** (added to the `PurposeRegisterIT` allow-list and the register's `logAttributes`): `thinking_tokens`, `cost_micros`, `policy_id`, `record_count`, `finding_code`, `deletion_state`, `step`.
- **Terraform:**
  - secret `comply-db-disposer-credential`, accessed by `["api"]`;
  - API env `COMPLY_DISPOSER_DB_URL` and `COMPLY_DISPOSER_DB_USERNAME = "comply_disposer"`;
  - `COMPLY_DISPOSER_DB_PASSWORD` from Secret Manager;
  - scheduler job `google_cloud_scheduler_job "disposition_run"`, named `comply-disposition-run`, schedule `"17 3 * * *"`, time zone `Etc/UTC`, `POST` `${api_url}/internal/disposition/run`, with the same OIDC block as `outbox_drain`.

## Spec corrections and decisions for Gate B

Items marked **human** need an explicit decision at Gate B. The rest are corrections this plan makes; `P4b-gate.md` records them.

1. **human. Connection budget: disposer pool 1, relay pool 2 → 1.**
   - The spec gives the disposer pool "max 2". The P4a prod budget is already 48 of 50 (API 15, publisher 6, relay 6, worker 10, ingestion 2, Flyway 6, reserved 3), so 3 API instances × 2 would exceed it.
   - The disposer pool is therefore 1, and the relay pool drops from 2 to 1. The drain is sequential, and one connection suffices.
   - Prod stays at 48 (relay 3 + disposer 3) and dev at 21.
   - `InfraPolicyTest.connectionBudget` gains `apiInstances × disposerPoolSize()`. That makes it stricter, but it changes an existing helper, so it is listed under PROC-04.
2. **human. Supersession versus the self foreign keys.**
   - Disposing of a superseded context or scope version would break the successor's `supersedes` foreign key.
   - V10 drops `operating_context_version_tenant_id_supersedes_fkey` and `assessment_scope_version_tenant_id_supersedes_fkey`. The task verifies the names in `pg_constraint` first.
   - In their place, a `BEFORE INSERT` trigger raises `foreign_key_violation` (SQLSTATE 23503) when a new row's `supersedes` names a version the tenant does not have. Integrity at insert time is kept.
   - A later reader that follows `supersedes` to a disposed version finds its tombstone (reason `SUPERSEDED`).
3. **human. The scan idempotency index is not a `DerivedCopy`.**
   - The spec lists `JdbcScanIdempotencyIndex` as a derived copy, but `scan_idempotency_key` cannot be rebuilt from anything. It is the only record of the key-to-scan binding, and it is already registered as operational under `POL-OPS-ATTEMPT`. It stays operational.
   - The registered derived copies are `evidence_bundle` (worker, the only runtime that may write it) and `scan_explanation` (API).
   - Each `derivedCopies` entry in the purpose register gains `registeredIn` (`api`, `worker`, `ingestion` or `platform`).
   - DATA-25 boots the API and the worker, and asserts that each runtime's registry holds exactly the entries with its `registeredIn`.
   - `normalization_run` and `normalized_unit` get `registeredIn: ingestion`. The ingestion runtime has no registry yet, so DATA-25 checks them by inventory only, and the gate record says so.
   - The inventory gains three entries, each with `registeredIn: platform`:
     - `current_published_pointer` (the inventory name for the `current_published` table, which keeps its own name and class): shared and reconcilable;
     - `telemetry`: `POL-TELEMETRY`;
     - `cloud_sql_backups`: `comply.disposition.backup-retention`.
4. **When a context version can be disposed of.**
   - A context version is disposable only when it is superseded, no remaining scan references it, and no remaining scope version references it.
   - The disposal order inside a tenant transaction is:
     1. explanations;
     2. applicability results;
     3. scan results;
     4. idempotency keys;
     5. scans;
     6. scope items, scope regulations and scope versions;
     7. fact assertions and context versions.
5. **The disposer gets INSERT on `tenant_audit_event`**, to audit hold placement and release, deletion requests, purges and completions. It gets no UPDATE or DELETE there; the audit triggers are unchanged.
6. **Tenant status changes.** A V10 trigger on `comply.tenant` allows an UPDATE only of `status`, and only from `ACTIVE` or `SUSPENDED` to `DELETION_REQUESTED`. The disposer has `UPDATE (status)`.
7. **Deletion waits for active scans.**
   - A `REQUESTED` deletion purges only when the tenant has no non-terminal scan; otherwise the run records `WAITING_FOR_ACTIVE_SCANS`.
   - New scans are refused with 403 `TENANT_NOT_ACTIVE`, and running ones finish or expire within `comply.scan.expiry`.
8. **A lapsed `IN_PROGRESS` lease** becomes `FAILED` with finding `LEASE_LAPSED` the next time the tenant requests an explanation. It is charged the call maximum, because its real spend is unknown.
9. **Which triggers need disposer exceptions.**
   - The scan result tables have no append-only triggers (V9 created none).
   - Only the context and scope `_immutable` triggers and the `inference_run` and `agent_tool_invocation` triggers need disposer exceptions.
   - They are recreated with two new functions that let a DELETE through when the session role inherits the privileges of `data_disposer` and is not a superuser: `pg_has_role(current_user, 'data_disposer', 'USAGE') AND NOT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user)`. (`MEMBER` would also admit superusers and the migrator that created the role.)
   - The audit triggers, `reject_mutation()` and `reject_record_change()` are unchanged.
10. **Tenant ids in admin paths.**
    - Admin endpoints pass the path tenant id as a `String` to the core use cases, which parse it with `TenantId.of`.
    - A malformed id is 400 `INVALID_REQUEST`.
    - The API may not call `TenantId.of` (`SEC01_INV07`).
11. **human. Plan depth.**
    - Full code for: the core domain, `ExplanationGate`, the limits arithmetic, `DispositionPolicies`, `ModelResponse`, V10 and the trigger functions.
    - Contracts, behaviour lists and named tests for: the adapters, controllers and integration tests.
12. **`current_published` reconciliation.**
    - The expected pointer is the latest `catalog_version_status` row with status `PUBLISHED`, cross-checked against the newest `catalog.publish` audit event.
    - The reconciler reports drift (`Optional<Drift>`) and writes nothing.
    - The spec's "from the latest publication audit event" is kept as the cross-check.
13. **human. PROC-04: the expected list of changed assertions.**
    - `SchemaIT`:
      - the applied migrations grow to `"1".."10"`;
      - the exact policy set (`ARCH23_SEC03_INV05`) gains `("tenant","disposer_read","PERMISSIVE","SELECT","{data_disposer}","true",null)`;
      - the role lists and `GROUP_ROLES` gain `data_disposer`;
      - the table lists gain the five new tables.
    - `PostgresTestDatabase.GROUP_ROLES` gains `data_disposer`.
    - `ApiInfoIT:54` and `ApiRuntimeIT:119`: `schemaVersion` changes from `"9"` to `"10"`.
    - `InfraPolicyTest.connectionBudget` gains the disposer term.
    - `PurposeRegisterIT`: the log-key allow-list grows, and the `derivedCopies` check requires `registeredIn`.
    - `ArchitectureTest.CORE_PACKAGES` gains `.explanation..`.
    - `VertexModelGatewayTest`: only additions are expected.
    - `AgentWorkflowTest`: any budget expectation that moves because thinking tokens now count is listed with its old and new values.
14. **The connection budget after this phase.** Prod (3 API instances) is 48 of 50 and dev is 21. The relay and disposer terms are 1 per instance each; every other term is unchanged from P4a.
15. **Codes the spec omits.** `TENANT_NOT_FOUND`, `HOLD_NOT_FOUND` and `DELETION_NOT_FOUND` (404) are added for admin paths that name nothing. The run summary also gains `WAITING_FOR_ACTIVE_SCANS` (decision 7).
16. **The hold race.**
    - Placing a hold and running disposal for a tenant both lock the `comply.tenant` row first (`SELECT ... FOR NO KEY UPDATE`; human ruling 2026-11-29, so that inserts that reference the tenant row by foreign key are not blocked during disposal). Hold placement takes the same lock before it inserts.
    - A hold placed during a run therefore either blocks that tenant's transaction or waits for it, and no disposal commits after a hold that committed earlier (INV-14).

## File Structure

`comply-core` (`platform/comply-core/src/main/java/io/github/mjh5153/comply/`):

| File | Responsibility |
|---|---|
| `inference/domain/ModelResponse.java` (modify) | adds `thinkingTokens`, a 3-argument constructor and `billableOutputTokens()` |
| `inference/application/AgentWorkflow.java` (modify) | cost, token budget and telemetry use billable output |
| `inference/application/PromptTemplates.java` (modify) | adds the `explanation.v1` instructions |
| `explanation/domain/ExplanationKey.java` | `(scanId, resultHash, evidenceHash, promptVersion, modelId)` |
| `explanation/domain/ExplanationStatus.java` | `IN_PROGRESS`, `SUCCEEDED`, `REJECTED`, `FAILED` |
| `explanation/domain/ExplanationItem.java`, `Explanation.java` | the output |
| `explanation/domain/RuleEvidence.java`, `ExplanationInput.java` | the model input |
| `explanation/domain/GateFinding.java` | the finding codes, including `MODEL_ERROR` and `LEASE_LAPSED` |
| `explanation/domain/ExplanationLimits.java` | the six limits and the arithmetic |
| `explanation/domain/MonthUsage.java` | values for the limits check |
| `explanation/domain/ExplanationError.java`, `ExplanationException.java` | the error codes |
| `explanation/domain/StoredExplanation.java` | a stored row as core sees it |
| `explanation/application/ExplanationInputs.java` | builds the input from a `ScanResult` and its `EvidenceBundle` |
| `explanation/application/ExplanationGate.java` | the seven checks |
| `explanation/application/ExplainScan.java` | the use case (`explain`, `current`) |
| `explanation/application/ExplanationTelemetry.java` | the telemetry interface (with a no-op) |
| `explanation/application/port/ExplanationStore.java` | persistence and the usage lock |
| `explanation/application/port/ExplanationCodec.java` | input encoding and output decoding |
| `lifecycle/domain/DispositionPolicies.java` | policy id to optional duration |
| `lifecycle/domain/DispositionOutcome.java`, `RunSummary.java` | the run outcomes and counts |
| `lifecycle/domain/LegalHold.java`, `Tombstone.java`, `TombstoneTarget.java` | records |
| `lifecycle/domain/DeletionState.java`, `DisposalStep.java`, `StepOutcome.java`, `StepRecord.java`, `TenantDeletion.java` | the deletion and its report |
| `lifecycle/domain/LifecycleError.java`, `LifecycleException.java` | the error codes |
| `lifecycle/application/RetentionRun.java` | the run: tenants, holds, policies, deletions, the shared catalog |
| `lifecycle/application/LegalHolds.java` | place and release |
| `lifecycle/application/TenantDeletionService.java` | request and report |
| `lifecycle/application/PublishedPointerReconciler.java` | the `current_published` drift check |
| `lifecycle/application/port/DisposalStore.java`, `TenantDisposal.java` | the disposer's database access |
| `lifecycle/application/port/PublicationLedger.java` | reads for the reconciler |
| `tenancy/application/ActiveTenantCheck.java` | `requireActive()` for the API interceptor |

`comply-adapters`:

| File | Responsibility |
|---|---|
| `src/main/resources/db/migration/V10__explanation_lifecycle.sql` | the role, tables, triggers and grants |
| `src/main/resources/comply/schemas/explanation/1/explanation.schema.json` | the output schema |
| `src/main/resources/comply/purpose-register.yaml` (modify) | the new classes, `registeredIn`, inventory entries and log keys |
| `adapters/jdbc/DisposerPool.java` | like `RelayPool`, for `data_disposer` |
| `adapters/jdbc/JdbcExplanationStore.java` | `ExplanationStore` and `DerivedCopy` `scan_explanation` (API pool) |
| `adapters/jdbc/JdbcDisposalStore.java` | `DisposalStore` on the disposer pool |
| `adapters/jdbc/JdbcPublicationLedger.java` | `PublicationLedger` |
| `adapters/inference/JacksonExplanationCodec.java` | `ExplanationCodec` |
| `adapters/vertex/VertexModelGateway.java` (modify) | reads `thoughtsTokenCount` |

`comply-api`:

| File | Responsibility |
|---|---|
| `runtime/api/config/ExplanationConfiguration.java` | beans and the startup check |
| `runtime/api/config/LifecycleConfiguration.java` | the disposer pool, policies, registry and use cases |
| `runtime/api/web/ExplanationController.java`, `ExplanationProblems.java` | the tenant endpoints and their errors |
| `runtime/api/web/DispositionController.java`, `TenantLifecycleController.java`, `LifecycleProblems.java` | the internal and admin endpoints and their errors |
| `runtime/api/web/TenantStatusInterceptor.java` | `TENANT_NOT_ACTIVE` |
| `runtime/api/dto/ExplanationResponse.java`, `RunSummaryResponse.java`, `HoldResponse.java`, `DeletionReportResponse.java` | responses |
| `runtime/api/observability/MicrometerExplanationTelemetry.java` | the meters |
| `src/main/resources/application.yaml` (modify) | configuration |
| `src/main/resources/openapi/scan.yaml` (modify), `openapi/lifecycle.yaml` | contracts |

Other files:

| File | Responsibility |
|---|---|
| `comply-scan-worker/.../WorkerConfiguration.java` (modify) | a `DerivedCopyRegistry` bean, if absent |
| `infra/terraform/modules/comply-stack/main.tf` (modify) | the secret, env and scheduler job |
| `docs/runbooks/explanation-lifecycle.md` | operations |
| `docs/superpowers/evidence/P4b-gate.md` | the gate record |

## Requirement map

| ID | Task | Implements location | Verifying test(s) |
|---|---|---|---|
| DEC-EXPLAIN-ONDEMAND | 1, 5 | `ExplainScan`, `ExplanationController` | `ExplanationApiIT#DECEXPLAINONDEMAND_AGT19_explanationIsOnDemandAndNeverAScanStage` |
| DEC-THINKING-TOKENS | 3 | `ModelResponse`, `AgentWorkflow`, `VertexModelGateway` | `ModelResponseTest#DECTHINKINGTOKENS_billableOutputIncludesThinking`, `VertexModelGatewayTest#DECTHINKINGTOKENS_readsThoughtsTokenCount`, `AgentWorkflowTest#DECTHINKINGTOKENS_budgetAndCostCountThinking` |
| DEC-DISPOSER-ROLE | 2, 6 | V10, `DisposerPool`, `JdbcDisposalStore` | `DisposerRoleIT#DECDISPOSERROLE_disposerReachIsExactlyTheNamedTables`, `DisposerRoleIT#DECDISPOSERROLE_disposerCannotTouchAuditTables` |
| AGT-19 | 4, 5 | `ExplanationInputs`, `ExplainScan` | `ExplanationInputsTest#AGT19_inputHoldsOnlyResultAndEvidence`, `ExplanationApiIT#DECEXPLAINONDEMAND_AGT19_...` |
| AGT-20 | 4 | `ExplanationGate` | `ExplanationGateTest#AGT20_SCAN22_eachRefusalHasItsFindingCode` |
| SCAN-22 | 4, 5 | `ExplanationGate`, `ExplainScan` | `ExplanationGateTest#AGT20_SCAN22_...`, `ExplanationApiIT#SCAN22_rejectedOutputIsStoredWithoutBodyAnd422` |
| INV-10 | 4, 5 | `ExplainScan`, the ArchUnit rule | `ExplanationApiIT#INV10_AC10_resultRowsAndHashUnchangedByExplanation`, `ArchitectureTest#INV10_explanationNeverWritesResultsOrDrivesScanState` |
| AC-10 | 5 | `ExplainScan` | `ExplanationApiIT#INV10_AC10_...` |
| SEC-06 | 4, 5 | `ExplanationLimits`, `JdbcExplanationStore`, `ExplanationConfiguration` | `ExplanationLimitsTest#SEC06_monthlyChecksReserveEveryInFlightCall`, `ExplanationApiIT#SEC06_concurrencyRateSizeAndBudgetRefusals`, `ExplanationConfigurationTest#SEC06_flagOnWithAMissingLimitRefusesToStart` |
| DATA-14 | 6 | `RetentionRun`, `DispositionPolicies` | `DispositionPoliciesTest#DATA14_policyWithoutDurationDisposesNothing`, `RetentionRunIT#DATA14_TEST13_eachPolicyDisposesOnlyExpiredRecords` |
| DATA-28 | 6 | `Tombstone`, V10 | `RetentionRunIT#DATA28_tombstonesHoldIdsOnly` |
| TEST-13 | 6, 7 | `RetentionRunIT`, `TenantDeletionIT` | `RetentionRunIT#DATA14_TEST13_...`, `TenantDeletionIT#DATA15_DATA26_TEST13_deletionPurgesAndReports` |
| INV-14 | 6, 7 | `RetentionRun`, `LegalHolds` | `RetentionRunIT#INV14_holdBlocksEveryDisposal`, `TenantDeletionIT#INV14_holdBlocksDeletionUntilReleased` |
| DATA-15 | 7 | `TenantDeletionService`, `RetentionRun` | `TenantDeletionIT#DATA15_DATA26_TEST13_...` |
| DATA-26 | 7 | `TenantDeletion` | `TenantDeletionTest#DATA26_completeOnlyAfterBackupsExpire`, `TenantDeletionIT#DATA15_DATA26_TEST13_...` |
| DATA-29 | 7 | `JdbcDisposalStore` | `TenantDeletionIT#DATA29_otherTenantsAndSharedTablesUnchanged` |
| DATA-25 | 8 | `purpose-register.yaml`, the registry beans | `DerivedCopyInventoryIT#DATA25_everyDerivedStoreIsRegistered` (API), `WorkerDerivedCopyIT#DATA25_workerRegistryMatchesTheRegister` |
| AC-12 | 8 | `JdbcEvidenceBundleStore`, `PublishedPointerReconciler` | `DerivedCopyRebuildIT#AC12_TEST14_bundleCacheRebuildsWithIdenticalHashes` |
| INV-13 | 8 | `JdbcExplanationStore`, `PublishedPointerReconciler` | `DerivedCopyRebuildIT#INV13_newPromptVersionInvalidatesExplanations`, `DerivedCopyRebuildIT#INV13_currentPublishedReconciles` |
| TEST-14 | 8 | `DerivedCopyRebuildIT` | `DerivedCopyRebuildIT#AC12_TEST14_...` |

## Task 1: Record the three P4b decisions in the umbrella

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  - the phase map line 824;
  - the decision log after line 841;
  - the register after line 1532;
  - §6.3 after the scan state machine block (line 357).

**Interfaces:**
- Produces: three register rows with phase `P4b`, which Task 9's gate build checks. Afterwards `-Dcomply.phase=P4b` reports 20 rows.

- [ ] **Step 1: Change the phase map line**

Replace line 824:

```text
| P4b | Explanations, disposition and retention (17 rows) (DEC-P4-SPLIT) | Phase 4b approval |
```

with:

```text
| P4b | Explanations, disposition and retention (20 rows) (DEC-P4-SPLIT, DEC-EXPLAIN-ONDEMAND, DEC-THINKING-TOKENS, DEC-DISPOSER-ROLE) | Phase 4b approval |
```

- [ ] **Step 2: Add the decision-log rows after the `DEC-SCOPE-SEL` row (line 841)**

```text
| DEC-EXPLAIN-ONDEMAND | 2026-11-29 | Explanations are produced on demand by POST /v1/scans/{scanId}/explanation after a scan is COMPLETED, cached per (scanId, resultHash, evidenceHash, promptVersion, modelId) and stored in scan_explanation; EXPLAINING is not entered by the scan path in this release. | 6.3, 9.5 |
| DEC-THINKING-TOKENS | 2026-11-29 | Model thinking tokens count as output tokens in every output-token budget and every cost calculation, for the agents and for explanations; VertexModelGateway reads usageMetadata.thoughtsTokenCount (absent means 0). | 9 |
| DEC-DISPOSER-ROLE | 2026-11-29 | A dedicated NOLOGIN data_disposer role on its own pool runs retention, legal holds and tenant deletion tenant by tenant under tenant_isolation; its only cross-tenant read is the role-scoped disposer_read policy on tenant; it may delete only the tables the P4b spec §5.4 and §5.6 name; audit tables stay append-only for it. | 11.4, 12 |
```

- [ ] **Step 3: Add the register rows after the `DEC-SCOPE-SEL` register row (line 1532)**

```text
| DEC-EXPLAIN-ONDEMAND | P4b | (session decision) | 6.3 | T | PLANNED |
| DEC-THINKING-TOKENS | P4b | (session decision) | 9 | T | PLANNED |
| DEC-DISPOSER-ROLE | P4b | (session decision) | 11.4 | T | PLANNED |
```

- [ ] **Step 4: Add the §6.3 amendment**

After the paragraph that ends "rejected by the database check." (just after the scan block), insert:

```text
Amended by DEC-EXPLAIN-ONDEMAND (2026-11-29): the scan path goes from `RETRIEVING_EVIDENCE` to
`PERSISTING`; `EXPLAINING` stays a valid state but is not entered in this release. Explanations
are requested on demand once a scan is `COMPLETED` and never change its state or result.
```

- [ ] **Step 5: Check the edits**

Run: `grep -c "| P4b |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: the old count plus 3. Record the old count before editing with the same command.

Run: `grep -n "DEC-EXPLAIN-ONDEMAND\|DEC-THINKING-TOKENS\|DEC-DISPOSER-ROLE" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: 7 lines (phase map 1, decision log 3, register 3), plus 1 line for the §6.3 note.

- [ ] **Step 6: Full build with the phase check**

Run the normal build, then the phase check (`-Dcomply.phase=P4b`). Both must pass. The phase check lists the 20 P4b rows as open.

- [ ] **Step 7: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Record the three Phase 4b decisions in the umbrella spec"
```

## Task 2: V10 — the disposer role, the explanation and lifecycle tables, and the guards

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V10__explanation_lifecycle.sql`
- Modify: `platform/comply-adapters/src/main/resources/comply/purpose-register.yaml`
  - add the five new tables, with every column, under the classifications of spec §6;
  - add `registeredIn` to each `derivedCopies` entry, and the new entries of decision 3;
  - add the new log keys to `logAttributes`.
- Modify (PROC-04, decision 13):
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java`;
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/PostgresTestDatabase.java`;
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java`;
  - `ApiInfoIT` line 54 and `ApiRuntimeIT` line 119 (`"9"` → `"10"`).
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DisposerRoleIT.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/ExplanationSchemaIT.java`

**Interfaces:**
- Produces:
  - tables `comply.scan_explanation`, `comply.tenant_model_usage`, `comply.legal_hold`, `comply.tenant_deletion` and `comply.disposition_tombstone`;
  - role `data_disposer`;
  - functions `comply.reject_mutation_unless_disposer_delete()` and `comply.reject_record_change_unless_disposer_delete()`;
  - the trigger `track_scan_admission` with a DELETE branch.
- Test logins: `PostgresTestDatabase` gains a `comply_disposer_test` login in `data_disposer`, mirroring how it creates the relay test login. It must use the same password mechanism as the relay login and no new literal credential. If the relay login uses a generated password, do the same.

- [ ] **Step 1: Write the failing tests**

`DisposerRoleIT` (Testcontainers, Flyway to V10, connecting as the disposer test login). Each test is tagged `DEC-DISPOSER-ROLE`:

- `DECDISPOSERROLE_disposerReachIsExactlyTheNamedTables`:
  - Read `information_schema.role_table_grants` for grantee `data_disposer`.
  - Assert that the set of `(table, privilege)` equals exactly:

    ```text
    tenant: SELECT
    scan, scan_result, applicability_result, scan_idempotency_key, outbox_event, scan_explanation, tenant_model_usage,
      operating_context_version, fact_assertion, assessment_scope_version, scope_regulation, scope_item: SELECT, DELETE
    inference_run, agent_tool_invocation: SELECT, DELETE
    agent_run: SELECT
    legal_hold, tenant_deletion: SELECT, INSERT, UPDATE
    disposition_tombstone: SELECT, INSERT
    tenant_audit_event: INSERT
    ```

  - Read `information_schema.column_privileges` and assert that the only column-level UPDATE on `tenant` is `status`.
- `DECDISPOSERROLE_disposerCannotTouchAuditTables`:
  - As the disposer with `app.tenant_id` bound, insert one `tenant_audit_event`.
  - Assert that `DELETE` and `UPDATE` on `tenant_audit_event` both fail with SQLSTATE `42501`.
- `DECDISPOSERROLE_disposerDeletesImmutableRowsOthersCannot`:
  - Seed one context version, as `api_rw`.
  - `DELETE` it as `api_rw`: assert SQLSTATE `42501`, from the trigger message `'comply: DELETE on comply.operating_context_version rejected: the record is immutable'`, or from grants.
  - As the disposer, the same `DELETE` succeeds.
  - Repeat for `inference_run`, seeded as the ingestion role used by the P3b tests.
- `DECDISPOSERROLE_disposerUpdateOfImmutableRowsStillRejected`:
  - As the disposer, run `UPDATE ... SET created_at = created_at` on a context version.
  - Assert that it fails (no UPDATE grant: `42501`).
- `DECDISPOSERROLE_disposerSeesEveryTenantRowButOtherTablesOnlyInTenant`:
  - With no `app.tenant_id`, `select count(*) from comply.tenant` = all seeded tenants.
  - `select count(*) from comply.scan` = 0 without a binding, and equals tenant A's scans with A bound.

`ExplanationSchemaIT`. Each test is tagged as named:

- `SCAN22_liveKeyIsUniqueForInProgressAndSucceeded`:
  - Two `IN_PROGRESS` rows with the same key: the second fails `23505`.
  - A `REJECTED` and an `IN_PROGRESS` row with the same key both insert.
- `SCAN22_statusTransitionsAreForwardOnly`:
  - `IN_PROGRESS → SUCCEEDED` is allowed.
  - `SUCCEEDED → FAILED` fails with SQLSTATE `23514`.
  - Any update of the key columns fails.
- `SCAN22_bodyPresentIffSucceeded`: the check constraint.
- `DATA28_tombstonesAreAppendOnly`: `UPDATE` and `DELETE` of `disposition_tombstone` fail for every role, including the disposer.
- `INV14_holdReleaseIsOnceAndHoldsAreNeverDeleted`:
  - A second release fails.
  - `DELETE` fails for every role.
- `DATA26_deletionStateMovesForwardOnly`:
  - `PURGED → REQUESTED` fails.
  - `COMPLETE` requires `completed_at`.
- `DECDISPOSERROLE_tenantStatusOnlyMovesToDeletionRequested`:
  - `ACTIVE → DELETION_REQUESTED` is allowed as the disposer.
  - `DELETION_REQUESTED → ACTIVE` fails.
- `DATA14_supersedesMustNameAnExistingVersionAtInsert`: insert a context version whose `supersedes` is a random UUID, and assert SQLSTATE `23503`.
- `DATA15_admissionSlotIsReleasedWhenAnActiveScanIsDeleted`:
  - Insert an `ACCEPTED` scan; `scan_admission.active_count` goes up by 1.
  - Delete it as the disposer; the count goes back down.
  - Deleting a `COMPLETED` scan leaves the count unchanged.

- [ ] **Step 2: Run them to see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='DisposerRoleIT,ExplanationSchemaIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. The role and tables do not exist.

- [ ] **Step 3: Write V10**

```sql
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
GRANT SELECT ON comply.legal_hold, comply.tenant_deletion TO api_rw;
```

The trigger names `inference_run_append_only` and `agent_tool_invocation_append_only` come from V8 lines 277 and 281, and the `_immutable` names from V9 line 323. The two V10 functions raise the same messages as `reject_mutation()` (V1 line 43) and `reject_record_change()` (V9 line 50).

The FK constraints have no explicit name in V9, so they get PostgreSQL's default `<table>_<cols>_fkey`. Before relying on the names, confirm them against `pg_constraint` on a V9 database (for example in a scratch `SchemaIT` run).

If `tenant_audit_event` has an `actor_ref` or `action` constraint the disposer's audit rows would break, adjust the action names, not the constraint. The `scan_explanation` foreign key needs `comply.scan` to have a `(tenant_id, scan_id)` key; V9 line 128 has it.

- [ ] **Step 4: Update the purpose register**

- Classes, columns and log keys:
  - Add one class per new table, with every column, under the classifications of spec §6. Copy the field shape from the `scan_result` class.
  - Add the log keys from Global Constraints to `logAttributes`.
- Add `registeredIn` to every `derivedCopies` entry:
  - `normalization_run` and `normalized_unit` get `ingestion`;
  - `evidence_bundle` gets `worker`.
- Add these `derivedCopies` entries:

  ```yaml
    - name: scan_explanation
      rebuildFrom: on demand from scan_result and evidence_bundle (DEC-EXPLAIN-ONDEMAND)
      purgeBy: the disposer explanations step (tenant deletion) and the retention run (POL-TENANT-RESULT)
      registeredIn: api
    - name: current_published_pointer
      rebuildFrom: latest PUBLISHED catalog_version_status row, cross-checked with the catalog.publish audit event
      purgeBy: not tenant data; PublishedPointerReconciler reports drift
      registeredIn: platform
    - name: telemetry
      rebuildFrom: not rebuilt; opaque references only
      purgeBy: POL-TELEMETRY (Cloud Logging and Monitoring retention)
      registeredIn: platform
    - name: cloud_sql_backups
      rebuildFrom: not rebuilt
      purgeBy: expiry after comply.disposition.backup-retention
      registeredIn: platform
  ```

- [ ] **Step 5: Update the existing tests (PROC-04, decision 13)**

Update the tests exactly as decision 13 says, and nothing else:

- `SchemaIT`: migrations `"1".."10"`; the policy tuple; `data_disposer` in the role lists and `GROUP_ROLES`; the five tables in the table lists.
- `PostgresTestDatabase.GROUP_ROLES` gains `data_disposer`.
- `PurposeRegisterIT`:
  - the log-key allow-list gains the new keys;
  - the `derivedCopies` check additionally requires a non-blank `registeredIn` in {`api`, `worker`, `ingestion`, `platform`}.
- `ApiInfoIT:54` and `ApiRuntimeIT:119`: `"10"`.

Note each change in the task report with its file, line and old and new value.

- [ ] **Step 6: Run the new and changed tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='DisposerRoleIT,ExplanationSchemaIT,SchemaIT,PurposeRegisterIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 7: Full build and commit**

Run the normal build. Expected: PASS.

```bash
git add platform/comply-adapters/src/main/resources/db/migration/V10__explanation_lifecycle.sql platform/comply-adapters/src/main/resources/comply/purpose-register.yaml platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DisposerRoleIT.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/ExplanationSchemaIT.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/PostgresTestDatabase.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java
```

Also add the `ApiInfoIT` and `ApiRuntimeIT` paths, found with `find platform/comply-api -name 'ApiInfoIT.java' -o -name 'ApiRuntimeIT.java'`. Then:

```bash
git commit -m "Add V10 with the data_disposer role, explanation and lifecycle tables and their guards"
```

## Task 3: Count thinking tokens as output (DEC-THINKING-TOKENS)

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/domain/ModelResponse.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/application/AgentWorkflow.java` (lines 230-237, 341)
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/vertex/VertexModelGateway.java` (lines 72-79)
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/inference/domain/ModelResponseTest.java` (create)
- Test: `AgentWorkflowTest` and `VertexModelGatewayTest`, additions only.

**Interfaces:**
- Produces:
  - `ModelResponse(String outputJson, int inputTokens, int outputTokens, int thinkingTokens)`;
  - the 3-argument constructor `ModelResponse(String, int, int)`, which means thinking 0;
  - `int billableOutputTokens()`, which is `outputTokens + thinkingTokens`.
- Task 4 charges explanations with `billableOutputTokens()`.

- [ ] **Step 1: Write the failing tests**

`ModelResponseTest`:

```java
@Test
@Tag("DEC-THINKING-TOKENS")
void DECTHINKINGTOKENS_billableOutputIncludesThinking() {
    ModelResponse r = new ModelResponse("{}", 10, 20, 30);
    assertEquals(50, r.billableOutputTokens());
    assertEquals(0, new ModelResponse("{}", 10, 20).thinkingTokens());
    assertThrows(IllegalArgumentException.class, () -> new ModelResponse("{}", 1, 1, -1));
    assertFalse(r.toString().contains("{}"));
    assertTrue(r.toString().contains("thinkingTokens=30"));
}
```

`VertexModelGatewayTest#DECTHINKINGTOKENS_readsThoughtsTokenCount`:
- Use the existing stub-server fixture; do not add network access.
- A response whose `usageMetadata` has `thoughtsTokenCount: 7` yields `thinkingTokens() == 7`.
- A response without it yields `0`.
- A non-integral `thoughtsTokenCount` (for example `"x"`) fails exactly as a non-integral `candidatesTokenCount` does today.

`AgentWorkflowTest#DECTHINKINGTOKENS_budgetAndCostCountThinking`:
- Script one call returning `new ModelResponse(json, 100, 50, 1000)`.
- Set a `RunBudget` token limit of 1100, so input + output alone (150) is under it, but with thinking (1150) it is over.
- Assert the run fails closed with the token-budget `FailReason` that the existing token-budget test uses.
- In a second case with a large budget, assert that the recorded cost equals `new CostModel(...).costMicros(100, 1050)`, using the same `CostModel` as the fixture.

- [ ] **Step 2: Run them to see them fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='ModelResponseTest,AgentWorkflowTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: compile failure (no 4-argument constructor).

- [ ] **Step 3: Change `ModelResponse`**

```java
package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

/** Model output plus token usage. Top-level so port packages hold interfaces only (ARCH-02). */
@Implements({"NFR-08", "OBS-03", "DEC-THINKING-TOKENS"})
public record ModelResponse(String outputJson, int inputTokens, int outputTokens, int thinkingTokens) {

    public ModelResponse {
        if (inputTokens < 0 || outputTokens < 0 || thinkingTokens < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
    }

    public ModelResponse(String outputJson, int inputTokens, int outputTokens) {
        this(outputJson, inputTokens, outputTokens, 0);
    }

    /** Thinking tokens are billed as output (DEC-THINKING-TOKENS). */
    public int billableOutputTokens() {
        return Math.addExact(outputTokens, thinkingTokens);
    }

    /** Never prints the model output (OBS-03). */
    @Override
    public String toString() {
        return "ModelResponse[inputTokens=" + inputTokens + ", outputTokens=" + outputTokens
                + ", thinkingTokens=" + thinkingTokens + "]";
    }
}
```

- [ ] **Step 4: Change `AgentWorkflow`**

At lines 230-237, use `response.billableOutputTokens()` wherever `response.outputTokens()` feeds:
- the cost (`cost.costMicros(response.inputTokens(), response.billableOutputTokens())`);
- the token total (`tokens += response.inputTokens() + response.billableOutputTokens()`);
- `telemetry.modelCall`;
- `boundary(...)`.

At line 341, pass `c.response().billableOutputTokens()` as the inference record's output tokens. `inference_run.output_tokens` therefore records billable output; the runbook (Task 8) says so.

Add `"DEC-THINKING-TOKENS"` to the class's `@Implements`.

- [ ] **Step 5: Change `VertexModelGateway`**

After the existing validation, read `usage.path("thoughtsTokenCount")`:
- missing means 0;
- present but not an integral int means the same `MODEL_ERROR` path as an invalid `candidatesTokenCount`.

Pass it as the 4th argument. Add `"DEC-THINKING-TOKENS"` to `@Implements`.

- [ ] **Step 6: Run the tests**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='ModelResponseTest,AgentWorkflowTest,VertexModelGatewayTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: PASS.
- If an existing `AgentWorkflowTest` expectation changes, it must be because a fixture already set thinking tokens, which none does today. Do not change it. Report it instead (PROC-04).

- [ ] **Step 7: Full build and commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/domain/ModelResponse.java platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/application/AgentWorkflow.java platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/vertex/VertexModelGateway.java platform/comply-core/src/test/java/io/github/mjh5153/comply/inference/domain/ModelResponseTest.java
```

Add the two modified test files by their paths (`find platform -name 'AgentWorkflowTest.java' -o -name 'VertexModelGatewayTest.java'`). Then:

```bash
git commit -m "Count model thinking tokens as output in budgets and cost"
```

## Task 4: The explanation core — input, gate, limits, prompt and schema

**Files:**
- Create the `comply-core` files listed under `explanation/` in File Structure, except `ExplainScan` (Task 5).
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/application/PromptTemplates.java`, to add `"explanation.v1"`.
- Create: `platform/comply-adapters/src/main/resources/comply/schemas/explanation/1/explanation.schema.json`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/inference/JacksonExplanationCodec.java`
- Modify: `ArchitectureTest`:
  - add `".explanation.."` to `CORE_PACKAGES` (line 41);
  - add the rule `INV10_explanationNeverWritesResultsOrDrivesScanState`;
  - add the `lifecycle..` framework-free rule.
- Tests (core): `ExplanationInputsTest`, `ExplanationGateTest`, `ExplanationLimitsTest`. Adapters: `JacksonExplanationCodecTest`.

**Interfaces:**
- Consumes:
  - `ScanResult` and its outcomes, from `scan.domain` (read their accessors first);
  - `EvidenceBundle` (with `ruleSetHashOf`);
  - `ApplicabilityStatus`, `LeakPatterns`, `CostModel` and `ModelRequest.MAX_OUTPUT_TOKENS`.
- Produces:
  - `record ExplanationKey(UUID scanId, ContentHash resultHash, ContentHash evidenceHash, String promptVersion, String modelId)`
  - `enum ExplanationStatus { IN_PROGRESS, SUCCEEDED, REJECTED, FAILED }`
  - `enum GateFinding { SCHEMA, RULE_SET, CITATION, STATUS, MISSING_FACT, AUTHORITY, LEAK, MODEL_ERROR, LEASE_LAPSED }`
  - `record ExplanationItem(String ruleId, String summary, List<String> citedLocators)`; `record Explanation(List<ExplanationItem> items)`
  - `record RuleEvidence(String ruleId, ApplicabilityStatus status, List<String> trace, List<String> matched, List<String> missingFacts, List<String> locators)`
  - `record ExplanationInput(UUID scanId, List<RuleEvidence> rules, Map<String, String> evidenceByLocator)`
  - `ExplanationInputs.build(ScanResult result, Optional<EvidenceBundle> bundle) -> ExplanationInput`
  - `ExplanationGate.check(ExplanationInput input, String outputJson, ExplanationCodec codec) -> GateResult`, where `record GateResult(Optional<Explanation> explanation, Optional<GateFinding> finding)`
  - `record ExplanationLimits(int maxInFlight, int perMinute, int maxInputTokens, int maxOutputTokens, long monthlyTokens, long monthlyCostMicros)`
  - `record MonthUsage(long tokens, long costMicros, int inFlight, int lastMinute)`
  - `enum ExplanationError` with one constant per explanation code in Global Constraints, each carrying `int status`
  - `ExplanationException(ExplanationError error)`, plus `Optional<Duration> retryAfter()` and `Optional<GateFinding> finding()`
  - interface `ExplanationCodec { String encodeInput(ExplanationInput input); Explanation decode(String outputJson) throws InvalidExplanationException; }`

- [ ] **Step 1: Write the failing tests**

`ExplanationLimitsTest`. Every test carries `@Tag("SEC-06")`:

```java
private static final CostModel COST = new CostModel(300, 2500);
private static final ExplanationLimits LIMITS = new ExplanationLimits(2, 5, 1000, 500, 10_000, 1_000_000);

@Test
@Tag("SEC-06")
void SEC06_monthlyChecksReserveEveryInFlightCall() {
    long callMax = LIMITS.callMaxTokens();                               // 1500
    long monthTokensJustFits = 10_000 - 2 * callMax;                     // one in flight + this one
    assertEquals(Optional.empty(),
            LIMITS.refusal(new MonthUsage(monthTokensJustFits, 0, 1, 0), 900, COST));
    assertEquals(Optional.of(ExplanationError.EXPLANATION_BUDGET_EXCEEDED),
            LIMITS.refusal(new MonthUsage(monthTokensJustFits + 1, 0, 1, 0), 900, COST));
}

@Test
@Tag("SEC-06")
void SEC06_refusalOrderIsConcurrencyRateSizeBudget() {
    assertEquals(Optional.of(ExplanationError.EXPLANATION_CONCURRENCY_LIMITED),
            LIMITS.refusal(new MonthUsage(0, 0, 2, 99), 99_999, COST));
    assertEquals(Optional.of(ExplanationError.EXPLANATION_RATE_LIMITED),
            LIMITS.refusal(new MonthUsage(0, 0, 0, 5), 99_999, COST));
    assertEquals(Optional.of(ExplanationError.EXPLANATION_TOO_LARGE),
            LIMITS.refusal(new MonthUsage(0, 0, 0, 0), 1001, COST));
}

@Test
@Tag("SEC-06")
void SEC06_costBudgetUsesCallMaximumCost() {
    long callCost = COST.costMicros(1000, 500);
    assertEquals(Optional.of(ExplanationError.EXPLANATION_BUDGET_EXCEEDED),
            LIMITS.refusal(new MonthUsage(0, 1_000_000 - callCost + 1, 0, 0), 10, COST));
}

@Test
@Tag("SEC-06")
void SEC06_inputEstimateIsUtf8BytesOverThreeRoundedUp() {
    assertEquals(1, ExplanationLimits.estimateInputTokens("a", ""));
    assertEquals(2, ExplanationLimits.estimateInputTokens("abcd", ""));
    assertEquals(2, ExplanationLimits.estimateInputTokens("é", "é"));    // 4 bytes
}

@Test
@Tag("SEC-06")
void SEC06_limitsMustBePositiveAndOutputWithinModelMaximum() {
    assertThrows(IllegalArgumentException.class, () -> new ExplanationLimits(0, 5, 1000, 500, 1, 1));
    assertThrows(IllegalArgumentException.class,
            () -> new ExplanationLimits(1, 5, 1000, ModelRequest.MAX_OUTPUT_TOKENS + 1, 1, 1));
}
```

`ExplanationGateTest`:
- Build a fixed `ExplanationInput` with two rules:
  - `R-1`, APPLICABLE, locator `L-1`, no missing facts;
  - `R-2`, REQUIRES_MORE_INFORMATION, missing fact `employee_count`, locator `L-2`.
- Add one passing output and one failing output per finding.
- Test `AGT20_SCAN22_eachRefusalHasItsFindingCode`, tagged `AGT-20` and `SCAN-22`, asserts each of the following. The finding order is SCHEMA, RULE_SET, CITATION, STATUS, MISSING_FACT, AUTHORITY, LEAK; the first failing check wins.

  | Output | Expected |
  |---|---|
  | `{"items":[...],"extra":1}` | `SCHEMA` |
  | items for `R-1` only, or with an unknown `R-9` | `RULE_SET` (the items' rule ids must equal the input's rule ids as a set, each exactly once) |
  | `R-1` citing `L-2` (not in `R-1`'s locators) | `CITATION` |
  | `R-1` summary "This rule is not applicable to you." | `STATUS` (decision below) |
  | `R-2` summary that mentions no missing fact and none of the missing-fact words | `MISSING_FACT` |
  | any summary containing "legal advice" (case-insensitive) | `AUTHORITY` |
  | a summary containing `AKIA` + 16 uppercase alphanumerics | `LEAK` |
  | a well-formed output | `explanation` present and `finding` empty |

- `STATUS` rule (deterministic): a summary fails STATUS when it contains a status phrase for a status other than its rule's.
  - The phrases, matched case-insensitively on word boundaries:
    - "not applicable" → NOT_APPLICABLE;
    - "is applicable" or "applies to" → APPLICABLE;
    - "exempt" → EXEMPT;
    - "out of scope" → OUT_OF_SCOPE;
    - "requires more information" → REQUIRES_MORE_INFORMATION;
    - "potentially applicable" or "may apply" → POTENTIALLY_APPLICABLE.
  - "is applicable" inside "is not applicable" does not count as APPLICABLE: match "not applicable" first and remove it before matching the rest.
- `MISSING_FACT` rule: for a REQUIRES_MORE_INFORMATION rule, at least one sentence must mention one of its missing fact names or one of the missing-fact words. Sentences split on `.!?` or a newline.
- `LEAK` rule: `LeakPatterns` with every kind, where a UUID is accepted only if it equals (ignoring case) one of the input's rule ids. Any other UUID, the scan id included, is a `LEAK`, and `TENANT_REF` still catches tenant references (human ruling 2026-11-29). Write this choice in the class comment.

`ExplanationInputsTest#AGT19_inputHoldsOnlyResultAndEvidence`, tagged `AGT-19`:
- Build a `ScanResult` with two outcomes and a bundle with three locators, one of them not cited by any outcome.
- Assert that:
  - the input has exactly the two rules;
  - `evidenceByLocator` holds only the two cited locators;
  - `codec.encodeInput(input)` contains no tenant id, no context-version id and no facts beyond the missing-fact names.
- Without a bundle, `evidenceByLocator` is empty and the input still builds.

`JacksonExplanationCodecTest#AGT20_decodeRejectsAdditionalPropertiesAndLimits`:
- `decode` throws `InvalidExplanationException` for each of:
  - an extra property at any level;
  - a summary of 601 characters;
  - 21 cited locators;
  - an empty summary.
- `decode` accepts a valid body.
- Validation uses the schema file through the same JSON-schema validator the agent codecs use.

`ArchitectureTest#INV10_explanationNeverWritesResultsOrDrivesScanState`:
- `noClasses().that().resideInAPackage("..explanation..")` may call `ScanResultRepository.insert`;
- nor may they depend on `ScanState` or `ScanExecution`.

Add a second rule: `lifecycle..` classes have no dependency on `javax.sql..`, `java.sql..` or `org.springframework..`.

- [ ] **Step 2: Run them to see them fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='ExplanationLimitsTest,ExplanationGateTest,ExplanationInputsTest,JacksonExplanationCodecTest,ArchitectureTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: compile failure.

- [ ] **Step 3: Write `ExplanationLimits`**

```java
package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Per-tenant explanation limits; the monthly checks reserve the call maximum for every call in flight (SEC-06). */
@Implements({"SEC-06"})
public record ExplanationLimits(int maxInFlight, int perMinute, int maxInputTokens, int maxOutputTokens,
        long monthlyTokens, long monthlyCostMicros) {

    public ExplanationLimits {
        if (maxInFlight < 1 || perMinute < 1 || maxInputTokens < 1 || maxOutputTokens < 1
                || monthlyTokens < 1 || monthlyCostMicros < 1) {
            throw new IllegalArgumentException("explanation limits must be positive");
        }
        if (maxOutputTokens > ModelRequest.MAX_OUTPUT_TOKENS) {
            throw new IllegalArgumentException("max-output-tokens exceeds " + ModelRequest.MAX_OUTPUT_TOKENS);
        }
    }

    public static int estimateInputTokens(String instructions, String inputJson) {
        long bytes = (long) instructions.getBytes(StandardCharsets.UTF_8).length
                + inputJson.getBytes(StandardCharsets.UTF_8).length;
        return (int) Math.min(Integer.MAX_VALUE, (bytes + 2) / 3);
    }

    public long callMaxTokens() {
        return (long) maxInputTokens + maxOutputTokens;
    }

    public long callMaxCostMicros(CostModel cost) {
        return cost.costMicros(maxInputTokens, maxOutputTokens);
    }

    /** The first limit the request breaks, in the order concurrency, rate, size, budget. */
    public Optional<ExplanationError> refusal(MonthUsage usage, int estimatedInputTokens, CostModel cost) {
        if (usage.inFlight() >= maxInFlight) {
            return Optional.of(ExplanationError.EXPLANATION_CONCURRENCY_LIMITED);
        }
        if (usage.lastMinute() >= perMinute) {
            return Optional.of(ExplanationError.EXPLANATION_RATE_LIMITED);
        }
        if (estimatedInputTokens > maxInputTokens) {
            return Optional.of(ExplanationError.EXPLANATION_TOO_LARGE);
        }
        long reserved = usage.inFlight() + 1L;
        if (usage.tokens() + reserved * callMaxTokens() > monthlyTokens
                || usage.costMicros() + reserved * callMaxCostMicros(cost) > monthlyCostMicros) {
            return Optional.of(ExplanationError.EXPLANATION_BUDGET_EXCEEDED);
        }
        return Optional.empty();
    }
}
```

Check `CostModel`'s constructor before using it in the test (`grep -n "public CostModel\|record CostModel" platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/domain/CostModel.java`). Use the real argument order; the values are 300 and 2500 micros per 1k.

- [ ] **Step 4: Write `ExplanationError` and `ExplanationException`**

```java
@Implements({"SEC-06", "SCAN-22"})
public enum ExplanationError {
    NOT_FOUND(404),
    SCAN_NOT_COMPLETED(409),
    EXPLANATION_IN_PROGRESS(409),
    EXPLANATION_CONCURRENCY_LIMITED(429),
    EXPLANATION_RATE_LIMITED(429),
    EXPLANATION_TOO_LARGE(422),
    EXPLANATION_BUDGET_EXCEEDED(429),
    EXPLANATION_REJECTED(422),
    EXPLANATION_NOT_FOUND(404),
    MODEL_UNAVAILABLE(503);

    private final int status;

    ExplanationError(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }
}
```

`ExplanationException extends RuntimeException` has:
- fields `error`, `Duration retryAfter` (nullable) and `GateFinding finding` (nullable);
- the message `error.name()`, and no input text;
- static factories `of(ExplanationError)`, `retryAfter(ExplanationError, Duration)` and `rejected(GateFinding)`.

- [ ] **Step 5: Write the remaining domain records, `ExplanationInputs` and `ExplanationGate`**

Records:
- Each record validates non-null and copies its lists with `List.copyOf`.
- `ExplanationItem` requires a summary of 1..600 characters and at most 20 cited locators.
- `ExplanationKey` requires a non-blank `promptVersion` and `modelId`.

`ExplanationInputs.build`:
- Map each outcome to a `RuleEvidence`, in `ruleId` order.
- `evidenceByLocator` is a `TreeMap` restricted to the locators that the outcomes cite and the bundle has.
- Use the `ScanResult` accessors as they exist. Read `ScanResult.java` and its outcome type first, and keep the field mapping one-to-one.

`ExplanationGate.check`:
- Decode with the codec; an `InvalidExplanationException` → `SCHEMA`.
- Then run the six checks in order, as specified in Step 1.
- The authority phrases come from Global Constraints and match case-insensitively.
- Annotate with `@Implements({"AGT-20", "SCAN-22"})`.

- [ ] **Step 6: Add the prompt, schema and codec**

`PromptTemplates`: add `"explanation.v1"` in the same shape as the existing entries:

```text
You explain stored applicability results to a compliance analyst. Schema explanation/1.
For each rule in the input write one plain-language summary of why it has the stated status,
citing only that rule's evidence locators. Do not change, soften or contradict a status. For a rule
that requires more information, name the missing facts. You do not give legal advice and your text is
not a legal determination.
```

Append the existing `DATA_RULE` suffix exactly as the other entries do.

The schema file (`explanation/1/explanation.schema.json`), in the same draft and `$id` style as `verifier/1`:

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "comply:explanation/1",
  "type": "object",
  "additionalProperties": false,
  "required": ["items"],
  "properties": {
    "items": {
      "type": "array",
      "minItems": 1,
      "maxItems": 500,
      "items": {
        "type": "object",
        "additionalProperties": false,
        "required": ["ruleId", "summary", "citedLocators"],
        "properties": {
          "ruleId": {"type": "string", "minLength": 1, "maxLength": 128},
          "summary": {"type": "string", "minLength": 1, "maxLength": 600},
          "citedLocators": {
            "type": "array",
            "maxItems": 20,
            "items": {"type": "string", "minLength": 1, "maxLength": 512}
          }
        }
      }
    }
  }
}
```

Copy the `$schema` and `$id` style from `verifier/1` if it differs.

`JacksonExplanationCodec implements ExplanationCodec`:
- `encodeInput` writes `{"scanId","rules":[...],"evidence":{locator:text}}` with sorted keys.
- `decode` validates against the schema, then maps the result.

- [ ] **Step 7: Run the tests, then the full build, then commit**

Run the Step 2 command. Expected: PASS. Then run the normal full build.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/explanation platform/comply-core/src/main/java/io/github/mjh5153/comply/inference/application/PromptTemplates.java platform/comply-adapters/src/main/resources/comply/schemas/explanation/1/explanation.schema.json platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/inference/JacksonExplanationCodec.java
```

Also add the five test files and `ArchitectureTest` by their paths. Then:

```bash
git commit -m "Add the explanation input, gate, limits, prompt and output schema"
```

## Task 5: Explanations on demand — the use case, store, endpoint and limits

**Files:**
- Create (core):
  - `explanation/application/ExplainScan.java`
  - `explanation/application/ExplanationTelemetry.java`
  - `explanation/application/port/ExplanationStore.java`
  - `explanation/domain/StoredExplanation.java`
- Create (adapters): `adapters/jdbc/JdbcExplanationStore.java`
- Create (API), all under `runtime/api/`:
  - `config/ExplanationConfiguration.java`
  - `web/ExplanationController.java`
  - `web/ExplanationProblems.java`
  - `dto/ExplanationResponse.java`
  - `observability/MicrometerExplanationTelemetry.java`
- Modify:
  - `application.yaml` (the explanation keys from Global Constraints);
  - `openapi/scan.yaml` (both operations and every error response);
  - `ComplyMeterTagGuard.APPROVED_TAG_KEYS` (add `policy`, used in Task 6; `kind` already exists).
- Tests:
  - core `ExplainScanTest`;
  - adapters `JdbcExplanationStoreIT`;
  - API `ExplanationApiIT` and `ExplanationConfigurationTest`.

**Interfaces:**
- Consumes:
  - Task 4 types, Task 2 tables, `ScanReads.status(UUID)` and `ScanReads.result(UUID)`;
  - `ModelGateway` and `ModelRequest`;
  - `EvidenceBundleStore.find`;
  - `TenantContext`;
  - `CostModel` from `AiConfiguration`.
- Produces:
  - `ExplainScan.explain(UUID scanId) -> Outcome`, where `record Outcome(StoredExplanation explanation, boolean created)`;
  - `ExplainScan.current(UUID scanId) -> StoredExplanation`;
  - `ExplanationStore`, with these methods:

```java
public interface ExplanationStore {
    /** Locks the tenant's usage row for this month (creating it), lapses expired leases, and runs the callback
     *  in one transaction. */
    <T> T withUsageLock(YearMonth month, Instant now, Duration lease, long lapsedChargeTokens,
            long lapsedChargeCostMicros, Function<UsageWindow, T> work);

    Optional<StoredExplanation> live(ExplanationKey key);

    Optional<StoredExplanation> latestSucceeded(UUID scanId, String promptVersion, String modelId);

    void finish(UUID explanationId, ExplanationStatus status, Optional<GateFinding> finding,
            Optional<String> bodyJson, ModelResponse usage, long costMicros, long latencyMs, Instant finishedAt);

    void addUsage(YearMonth month, long tokens, long costMicros);

    interface UsageWindow {
        MonthUsage usage(Instant now);

        /** Inserts IN_PROGRESS; empty when the live key already exists (unique violation). */
        Optional<UUID> reserve(ExplanationKey key, Instant createdAt);
    }
}
```

`StoredExplanation`:

```java
record StoredExplanation(UUID explanationId, ExplanationKey key, ExplanationStatus status,
        Optional<GateFinding> finding, Optional<Explanation> body, Instant createdAt)
```

- [ ] **Step 1: Write the failing core test**

`ExplainScanTest` uses in-memory fakes for `ExplanationStore`, `ScanReads`, `EvidenceBundleStore` and `ModelGateway`, following the AgentFakes pattern. It covers:

- `SCAN22_successStoresBodyAndChargesBillableUsage`:
  - The model returns a valid body with `(100, 50, 25)` tokens.
  - The store records SUCCEEDED, the body and cost `costMicros(100, 75)`, and usage gains 175 tokens.
  - The outcome has `created=true`.
- `SCAN22_rejectedOutputIsStoredWithoutBodyAndRaised`:
  - The gate finds AUTHORITY.
  - The store records REJECTED with finding AUTHORITY and no body; usage is charged.
  - It throws `EXPLANATION_REJECTED` with `finding()` AUTHORITY.
- `SCAN22_modelFailureIsFailedAnd503`:
  - The gateway throws its model exception.
  - The store records FAILED/MODEL_ERROR; usage is charged with the input estimate and 0 output.
  - It throws `MODEL_UNAVAILABLE`.
- `SCAN22_cachedReturnsWithoutCallingTheModel`:
  - A SUCCEEDED row exists for the key.
  - The outcome has `created=false`, and the gateway was not called.
- `SCAN22_inProgressIs409`: an IN_PROGRESS row exists for the key, so it throws `EXPLANATION_IN_PROGRESS`.
- `SCAN22_notCompletedIs409`: a scan in EVALUATING throws `SCAN_NOT_COMPLETED`.
- `SEC06_lapsedLeaseIsFailedAndChargedTheCallMaximum`:
  - Create an IN_PROGRESS row older than `2 × timeout`.
  - The next request marks it FAILED/LEASE_LAPSED and adds `callMaxTokens` and `callMaxCostMicros` to usage.
- `SEC06_refusalsCarryRetryAfter`:
  - Concurrency is retry-after 30s; rate is 60s.
  - Budget is the seconds until the next UTC month, measured from the fixed clock 2026-11-29T12:00:00Z (`Duration.ofHours(36)`).
- `INV10_explanationLeavesTheResultUntouched`:
  - The fake `ScanReads.result` is read-only.
  - Assert that `ExplainScan` holds no `ScanResultRepository` and no `ScanExecution` dependency. The ArchUnit rule covers this; this test checks behaviour: the result hash before equals the hash after.

Tag each with its prefix IDs.

- [ ] **Step 2: Run it to see it fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ExplainScanTest -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: compile failure.

- [ ] **Step 3: Write `ExplainScan`**

The flow, which must match exactly:

1. `scans.status(scanId)`:
   - unknown or not visible → `NOT_FOUND`;
   - not `COMPLETED` → `SCAN_NOT_COMPLETED`.
2. `result = scans.result(scanId)`.
3. Find the bundle: `bundle = bundles.find(result.catalogVersion(), EvidenceBundle.ruleSetHashOf(ruleIds))`.
4. Build the input and key:
   - `input = ExplanationInputs.build(result, bundle)`;
   - `inputJson = codec.encodeInput(input)`;
   - `evidenceHash = ContentHash.of(inputJson)`;
   - `key = new ExplanationKey(scanId, result.resultHash(), evidenceHash, promptVersion, modelId)`.
5. Look up the live row with `store.live(key)`:
   - SUCCEEDED → return `(row, false)`, and count `cached`;
   - IN_PROGRESS → throw `EXPLANATION_IN_PROGRESS`.
6. Reserve inside `store.withUsageLock(YearMonth.now(UTC), now, 2 × timeout, limits.callMaxTokens(), limits.callMaxCostMicros(cost), w -> ...)`:
   - check `limits.refusal(w.usage(now), estimate, cost)`; throw with Retry-After;
   - `w.reserve(key, now)` returns empty → re-read `store.live(key)` and apply step 5.
7. Call `gateway.call(new ModelRequest(promptVersion, modelId, inputJson, limits.maxOutputTokens()))` outside the lock.
8. Gate, then `store.finish(...)` and `store.addUsage(...)`. These run in a second transaction inside the store.
9. Map to the outcome or the exception, and record telemetry. Telemetry records outcome, reason (the finding name or error name) and the token kinds; it never records text.

Use the existing `ModelGateway` method name and exception type; read the inference port first.

Annotate with `@Implements({"DEC-EXPLAIN-ONDEMAND", "AGT-19", "SCAN-22", "INV-10", "AC-10", "SEC-06"})`.

- [ ] **Step 4: Write `JdbcExplanationStore`**

It runs on the API `DataSource` with `TransactionTemplate` and `JdbcClient`, under the tenant binding the API already sets.

`withUsageLock`, in one transaction:
1. `INSERT INTO comply.tenant_model_usage (tenant_id, month) VALUES (comply.current_tenant_id(), ?) ON CONFLICT DO NOTHING`.
2. `SELECT tokens, cost_micros FROM comply.tenant_model_usage WHERE tenant_id = comply.current_tenant_id() AND month = ? FOR UPDATE`.
3. For each `IN_PROGRESS` row with `created_at < now - lease`:
   - `UPDATE ... SET status='FAILED', finding_code='LEASE_LAPSED', finished_at=?`;
   - add the lapsed charge to usage.
4. `inFlight` counts IN_PROGRESS rows; `lastMinute` counts rows with `created_at >= now - 1 minute`.
5. `reserve` inserts IN_PROGRESS. A SQLSTATE 23505 on `scan_explanation_live_key` → empty. Catch it inside a savepoint, so that the transaction survives.

`finish` and `addUsage` run in one transaction (the `UPDATE`s that the grants allow).

`JdbcExplanationStore` also implements `DerivedCopy`:
- `name()` = `"scan_explanation"`;
- `purge(TenantId)` is a no-op, because `api_rw` has no DELETE grant. The rows are deleted by the disposer's `explanations` step, which runs before the `caches` step (spec §5.6) calls `purge` on every registered copy. Say this in the Javadoc. Task 7's deletion IT asserts that no `scan_explanation` row survives.
- `invalidate(String key)` is a no-op. Rows are keyed by `promptVersion` and `modelId`; a new prompt version misses the cache by construction.
- `rebuild(String fromVersion)` is a no-op. Explanations are produced again on demand.

Annotate with `@Implements({"SCAN-22", "SEC-06", "INV-13", "DATA-25"})`.

`JdbcExplanationStoreIT`, tagged `SEC-06` and `SCAN-22`:
- `SEC06_usageLockSerializesReservations`: two threads, `maxInFlight=1`. Exactly one reserves; the other sees `inFlight=1`.
- `SCAN22_duplicateReserveReturnsEmpty`.
- `SEC06_lapsedLeaseChargedOnce`: the second lock call does not charge again.

- [ ] **Step 5: Write the configuration, controller and errors**

`ExplanationConfiguration`:
- It reads the Global Constraints keys.
- When `comply.ai.explanations.enabled` is true, it builds `ExplanationLimits`. If any limit is missing, the constructor's check fails and startup fails with a message naming the property; a blank model id also fails startup.
- When the flag is false, no `ExplainScan` bean exists.

`ExplanationConfigurationTest#SEC06_flagOnWithAMissingLimitRefusesToStart` uses `ApplicationContextRunner`:
- each of the six limits blank in turn → the context fails;
- all set → the context starts;
- the flag off → the context starts and has no `ExplainScan`.

`ExplanationController`:
- `POST /v1/scans/{scanId}/explanation` returns 201 with the body when created and 200 when cached.
- `GET` returns 200 with the latest SUCCEEDED row for the current prompt and model, else 404 `EXPLANATION_NOT_FOUND`.
- When there is no `ExplainScan` bean, both return 404 `NOT_FOUND`, with the same body as an unknown route.
- The `scanId` path variable parses with `UUID.fromString`; a bad value is 400 `INVALID_REQUEST`.

`ExplanationProblems` maps `ExplanationException` to `application/problem+json`:
- `code` = the enum name; the status from the enum;
- a `Retry-After` header in whole seconds when present;
- a `finding` member for `EXPLANATION_REJECTED`.

The response body is:

```json
{"scanId","promptVersion","modelId","resultHash","evidenceHash","items":[{"ruleId","summary","citedLocators"}],"createdAt"}
```

`openapi/scan.yaml`: add both operations with every response above. The existing OpenAPI contract test must stay green.

`MicrometerExplanationTelemetry`:
- `comply.explanation.requests{outcome, reason}`;
- `comply.explanation.tokens{kind}`;
- `comply.explanation.cost_micros`.

The values come from Global Constraints. Add `policy` to `ComplyMeterTagGuard.APPROVED_TAG_KEYS`.

- [ ] **Step 6: Write `ExplanationApiIT`**

It boots the API with Testcontainers Postgres and a scripted `ModelGateway` bean (the `ScriptedModelGateway` pattern), with no network. It seeds a COMPLETED scan with its result and evidence bundle, through the same fixtures the P4a scan ITs use.

- `DECEXPLAINONDEMAND_AGT19_explanationIsOnDemandAndNeverAScanStage`, tagged `DEC-EXPLAIN-ONDEMAND` and `AGT-19`:
  - A completed scan has no `scan_explanation` row, and the scan's state history never contains `EXPLAINING`.
  - POST → 201; a second POST → 200 with the same `createdAt`.
  - The scripted gateway saw exactly one request. Its `inputJson` contains no tenant id and no context-version id.
- `INV10_AC10_resultRowsAndHashUnchangedByExplanation`, tagged `INV-10` and `AC-10`:
  - Snapshot `scan_result`, `applicability_result` and `scan` (`status`, `version`) before.
  - POST an explanation, including one that is rejected.
  - The rows are byte-identical afterwards.
- `SCAN22_rejectedOutputIsStoredWithoutBodyAnd422`, tagged `SCAN-22`:
  - The scripted output says "this is legal advice".
  - The response is 422 `EXPLANATION_REJECTED` with `finding=AUTHORITY`.
  - The row is REJECTED with a null body.
  - A retry after changing the script creates a new row (201).
- `SEC06_concurrencyRateSizeAndBudgetRefusals`, tagged `SEC-06`. Set the limits small through test properties, then assert in turn:
  - per-minute 1: the second distinct scan → 429 `EXPLANATION_RATE_LIMITED` with `Retry-After: 60`;
  - max-input-tokens 10 → 422 `EXPLANATION_TOO_LARGE`;
  - a monthly-tokens value below the call maximum → 429 `EXPLANATION_BUDGET_EXCEEDED` with a positive `Retry-After`;
  - concurrency: a gateway that blocks on a latch holds one call in flight, so a second request → 429 `EXPLANATION_CONCURRENCY_LIMITED` with `Retry-After: 30`.
- `SEC06_flagOffIs404`: with the flag off, both endpoints → 404 `NOT_FOUND`.
- `SEC01_explanationIsTenantScoped`: tenant B posting tenant A's scan id → 404 `NOT_FOUND`.

- [ ] **Step 7: Run the tests, the full build, and commit**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='ExplanationApiIT,JdbcExplanationStoreIT' -DskipTests=false -Dtest='ExplainScanTest,ExplanationConfigurationTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: PASS. Then run the normal full build.

Stage every created or modified file by explicit path (list them with `git status --short`; never stage `.terraform.lock.hcl` or `.claude/settings.json`). Then:

```bash
git commit -m "Serve explanations on demand with per-tenant limits and a deterministic gate"
```

## Task 6: The retention run — policies, the disposer pool and `/internal/disposition/run`

**Files:**
- Create (core), all under `lifecycle/`:
  - `domain/DispositionPolicies.java`
  - `domain/DispositionOutcome.java`
  - `domain/RunSummary.java`
  - `domain/LegalHold.java`
  - `domain/Tombstone.java`
  - `domain/TombstoneTarget.java`
  - `domain/LifecycleError.java`
  - `domain/LifecycleException.java`
  - `application/RetentionRun.java`
  - `application/port/DisposalStore.java`
  - `application/port/TenantDisposal.java`
- Create (adapters): `adapters/jdbc/DisposerPool.java`, `adapters/jdbc/JdbcDisposalStore.java`
- Create (API):
  - `config/LifecycleConfiguration.java`
  - `web/DispositionController.java`
  - `web/LifecycleProblems.java`
  - `dto/RunSummaryResponse.java`
- Modify `application.yaml`:
  - `relay-pool-size: 1` (was 2; decision 1);
  - `disposer-pool-size: 1`;
  - `disposer-db.url`, `disposer-db.username` and `disposer-db.password`;
  - `comply.disposition.policy.pol-ops-attempt`, `pol-outbox` and `pol-tenant-result`;
  - `comply.disposition.backup-retention`.
- Tests: core `DispositionPoliciesTest` and `RetentionRunTest`; adapters `RetentionRunIT`; API `DispositionApiIT`.

**Interfaces:**
- Consumes:
  - `DispositionPolicyId`;
  - Task 2 tables and the role;
  - `ScanOperatorAccess.require(String role)` and `actorRef()`.
- Produces:

```java
public final class DispositionPolicies {
    public static DispositionPolicies of(Map<DispositionPolicyId, String> configured);  // ISO-8601 durations; blank = none
    public Optional<Duration> duration(DispositionPolicyId id);
}

public enum DispositionOutcome { DISPOSED, BLOCKED_BY_HOLD, NO_DURATION, WAITING_FOR_ACTIVE_SCANS }

public record RunSummary(Instant startedAt, Map<DispositionPolicyId, Map<DispositionOutcome, Long>> records,
        int tenantsVisited, int tenantsHeld, int deletionsAdvanced) {}

public record TombstoneTarget(String dataClass, UUID recordRef, DispositionPolicyId policy, String reason) {}

public interface DisposalStore {
    List<UUID> tenantIds();

    <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work);   // one transaction, tenant row FOR NO KEY UPDATE

    long deleteAgentRecordsEndedBefore(Instant cutoff);                       // shared catalog, POL-OPS-ATTEMPT
}

public interface TenantDisposal {
    TenantStatus status();
    Optional<LegalHold> activeHold();
    long deleteExpiredOutbox(Instant cutoff);                    // published_at < cutoff only
    long deleteExpiredIdempotencyKeys(Instant cutoff);
    long deleteExpiredExplanations(Instant cutoff);
    long deleteExpiredUsage(YearMonth before);
    List<UUID> terminalScansEndedBefore(Instant cutoff);         // coalesce(completed_at, status_changed_at)
    void deleteScan(UUID scanId);                                // explanations, results, keys, scan — in that order
    List<UUID> disposableScopeVersions(Instant supersededBefore);
    void deleteScopeVersion(UUID scopeVersionId);
    List<UUID> disposableContextVersions(Instant supersededBefore);
    void deleteContextVersion(UUID contextVersionId);
    void tombstone(TombstoneTarget target, Instant at, String actorRef);
    boolean hasActiveScans();
    Optional<TenantDeletion> deletion();                         // Task 7
    void saveDeletion(TenantDeletion deletion);                  // Task 7
    long purge(DisposalStep step);                               // Task 7
    long auditEventCount();                                      // Task 7
    void insertHold(LegalHold hold);                             // Task 7
    void releaseHold(UUID holdId, Instant at, String actorRef);  // Task 7
    void markDeletionRequested();                                // Task 7
    void audit(String action, String actorRef, Instant at, Map<String, String> attributes);
}
```

Declare the Task 7 methods now, and implement them in Task 7, so the port changes once. Until then, `JdbcDisposalStore` throws `UnsupportedOperationException` for them, and no Task 6 path calls them.

- [ ] **Step 1: Write the failing core tests**

`DispositionPoliciesTest`, tagged `DATA-14`:

```java
@Test
@Tag("DATA-14")
void DATA14_policyWithoutDurationDisposesNothing() {
    DispositionPolicies p = DispositionPolicies.of(Map.of(
            DispositionPolicyId.POL_OUTBOX, "P30D",
            DispositionPolicyId.POL_OPS_ATTEMPT, ""));
    assertEquals(Optional.of(Duration.ofDays(30)), p.duration(DispositionPolicyId.POL_OUTBOX));
    assertEquals(Optional.empty(), p.duration(DispositionPolicyId.POL_OPS_ATTEMPT));
    assertEquals(Optional.empty(), p.duration(DispositionPolicyId.POL_TENANT_RESULT));
}

@Test
@Tag("DATA-14")
void DATA14_unparseableOrNonPositiveDurationRefusesToStart() {
    assertThrows(IllegalArgumentException.class,
            () -> DispositionPolicies.of(Map.of(DispositionPolicyId.POL_OUTBOX, "thirty days")));
    assertThrows(IllegalArgumentException.class,
            () -> DispositionPolicies.of(Map.of(DispositionPolicyId.POL_OUTBOX, "PT0S")));
}
```

`RetentionRunTest` uses an in-memory `DisposalStore` fake and a fixed clock. Its tests:

- `DATA14_eachPolicyUsesItsOwnCutoff`. Set POL-OUTBOX P1D, POL-OPS-ATTEMPT P7D and POL-TENANT-RESULT P30D. The fake records the cutoffs it receives:
  - the outbox cutoff is now − 1 day;
  - keys, usage and agent records use now − 7 days;
  - scans, explanations and versions use now − 30 days.
- `DATA14_noDurationRecordsNoDurationAndCallsNothing`: with no policies, the fake receives no delete calls, and the summary counts `NO_DURATION` once per policy per tenant.
- `INV14_heldTenantIsSkippedEntirely`: tenant A has an active hold, so its fake records zero delete calls and its summary counts `BLOCKED_BY_HOLD`. Tenant B is disposed.
- `DATA28_eachDisposedScanAndVersionGetsATombstone`:
  - one tombstone per disposed scan, with `reason RETENTION`;
  - one per superseded version, with `reason SUPERSEDED`;
  - each with `policy POL-TENANT-RESULT`.

Each test is tagged with its prefix IDs.

The order inside a tenant, per the spec and decision 4:
1. lock the tenant (`withTenantLock`);
2. skip if a hold is active;
3. delete the outbox;
4. delete the keys;
5. delete the explanations;
6. delete scans, tombstoning each;
7. delete scope versions, tombstoning each;
8. delete context versions, tombstoning each;
9. delete usage months.

`deleteExpiredUsage` keeps the current month and the previous month. A month is disposed when its end is before the POL-OPS-ATTEMPT cutoff.

- [ ] **Step 2: Run them to see them fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='DispositionPoliciesTest,RetentionRunTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: compile failure.

- [ ] **Step 3: Write `DispositionPolicies`**

```java
package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** Owner-supplied durations per policy; a policy without one disposes nothing (DATA-14, DATA-27). */
@Implements({"DATA-14", "DATA-27"})
public final class DispositionPolicies {
    private final Map<DispositionPolicyId, Duration> durations;

    private DispositionPolicies(Map<DispositionPolicyId, Duration> durations) {
        this.durations = durations;
    }

    public static DispositionPolicies of(Map<DispositionPolicyId, String> configured) {
        Map<DispositionPolicyId, Duration> parsed = new EnumMap<>(DispositionPolicyId.class);
        configured.forEach((id, text) -> {
            if (text == null || text.isBlank()) {
                return;
            }
            Duration d;
            try {
                d = Duration.parse(text.trim());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("disposition policy " + id.id() + " is not an ISO-8601 duration");
            }
            if (d.isNegative() || d.isZero()) {
                throw new IllegalArgumentException("disposition policy " + id.id() + " must be positive");
            }
            parsed.put(id, d);
        });
        return new DispositionPolicies(parsed);
    }

    public Optional<Duration> duration(DispositionPolicyId id) {
        return Optional.ofNullable(durations.get(id));
    }
}
```

- [ ] **Step 4: Write `RetentionRun`**

`RunSummary run(String actorRef)`:
- For each `tenantIds()`, call `withTenantLock(tenant, d -> ...)`, applying the order in Step 1.
- Then call `deleteAgentRecordsEndedBefore(now − POL-OPS-ATTEMPT)` once for the shared catalog, if that policy has a duration.
- Then call `advanceDeletions` (Task 7; until then, a no-op private method).
- Accumulate the counts in `RunSummary`.
- A failure in one tenant's transaction rolls back that tenant only. The run then records it (log key `policy_id`, `record_count`; no tenant id, only the tenant ref the logging already uses) and continues. The endpoint returns 500 at the end if any tenant failed.

Annotate with `@Implements({"DATA-14", "DATA-28", "INV-14", "TEST-13"})`.

- [ ] **Step 5: Write `DisposerPool`, `JdbcDisposalStore` and the endpoint**

`DisposerPool` copies `RelayPool` exactly, with:
- the pool name `comply-disposer`;
- `@Implements({"DEC-DISPOSER-ROLE"})`;
- a Javadoc saying it is the data_disposer role's pool.

Wire it like `RelayPool`: find the bean with `grep -rn "RelayPool.configured" platform/comply-api/src/main/java`.

`JdbcDisposalStore` runs on the disposer pool's `DataSource` with a `TransactionTemplate`.
- `tenantIds()`: `SELECT tenant_id FROM comply.tenant ORDER BY tenant_id`. This works through the `disposer_read` policy.
- `withTenantLock`, in one transaction:
  1. `SELECT set_config('app.tenant_id', ?, true)`;
  2. `SELECT status FROM comply.tenant WHERE tenant_id = ? FOR NO KEY UPDATE`;
  3. the callback.
- Every statement names its table and relies on `tenant_isolation`. No statement takes a tenant id other than the bound one.
- `deleteScan` deletes, for the scan id:
  - `scan_explanation`;
  - `applicability_result`;
  - `scan_result`;
  - `scan_idempotency_key WHERE scan_id = ?` (check the column name in V9);
  - `scan`.
- `disposableContextVersions(cutoff)`: versions `v` where:
  - a successor row `s` exists with `s.supersedes = v.context_version_id` and `s.created_at < cutoff`;
  - no `scan` references `v`;
  - no `assessment_scope_version` references `v`.
- `disposableScopeVersions(cutoff)`: the same, without the scope check.
- `deleteContextVersion` deletes `fact_assertion` rows first, then the version.
- `deleteScopeVersion` deletes `scope_item` and `scope_regulation` rows first, then the version.
- `deleteAgentRecordsEndedBefore(cutoff)` runs in its own transaction without a tenant binding. The V8 agent tables are `SHARED_CATALOG`, with no RLS. It deletes, in this order:

  ```sql
  DELETE FROM comply.agent_tool_invocation WHERE agent_run_id IN
      (SELECT agent_run_id FROM comply.agent_run WHERE state IN ('STAGED', 'FAILED_CLOSED') AND ended_at < ?);
  DELETE FROM comply.inference_run WHERE agent_run_id IN
      (SELECT agent_run_id FROM comply.agent_run WHERE state IN ('STAGED', 'FAILED_CLOSED') AND ended_at < ?);
  ```

  `agent_run` itself is kept: it is the run's record, and the disposer has SELECT only. The method returns the total number of rows deleted.
- `tombstone` inserts `disposition_tombstone` with `gen_random_uuid()`, or a `UUID.randomUUID()` from Java to match the codebase.
- `audit` inserts `tenant_audit_event` in the same shape the existing audit writer uses (read it).

Annotate with `@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "DATA-28", "DATA-29"})`.

`DispositionController` copies `OutboxDrainController`:
- `ROLE = "DATA_DISPOSER"`;
- `access.require(ROLE)`;
- the configured check throws `LifecycleException(DISPOSER_NOT_CONFIGURED)` (503);
- then `retentionRun.run(access.actorRef())`, returning 200 with `RunSummaryResponse`.

`LifecycleProblems` maps `LifecycleError` to problem+json.

- [ ] **Step 6: Write `RetentionRunIT` and `DispositionApiIT`**

`RetentionRunIT` uses Testcontainers, connects as the disposer test login and seeds through `PostgresTestDatabase`:
- `DATA14_TEST13_eachPolicyDisposesOnlyExpiredRecords`, tagged `DATA-14` and `TEST-13`:
  - Seed, for two tenants, one expired and one fresh record of each kind: outbox (published and unpublished), keys, terminal scans with results and explanations, a running scan, superseded and current versions, usage months, and agent records.
  - Run.
  - Exactly the expired records are gone. Unpublished outbox rows and running scans remain, and fresh records remain.
- `DATA28_tombstonesHoldIdsOnly`, tagged `DATA-28`:
  - Every tombstone's columns are ids, class, policy, reason, time and actor.
  - The test reads `information_schema.columns` for the table and asserts the exact column list.
  - Every disposed scan id has exactly one tombstone.
- `INV14_holdBlocksEveryDisposal`, tagged `INV-14`:
  - With a hold on tenant A, nothing of A's changes and B's expired records go.
  - Concurrency: start the run on A in thread 1, blocked after the lock through a test hook in the fake clock or a latch in the callback. Place a hold from thread 2, which takes the same `FOR NO KEY UPDATE` tenant lock first. Assert that the hold waits until the run commits, then a second run disposes nothing new.
- `DATA14_secondRunIsANoOp`: a second run reports zero `DISPOSED`.

`DispositionApiIT`:
- `DECDISPOSERROLE_runRequiresTheDisposerRole`:
  - without the role → 403 `NOT_OPERATOR`;
  - with it but an unconfigured pool → 503 `DISPOSER_NOT_CONFIGURED`;
  - configured → 200 with a summary.

- [ ] **Step 7: Run the tests, the full build, and commit**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='RetentionRunIT,DispositionApiIT' -DskipTests=false -Dtest='DispositionPoliciesTest,RetentionRunTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: PASS. Then run the normal full build. `ApiRuntimeIT:153` asserts that the main Hikari pool is 5; it is unaffected, because the disposer pool is not the main pool.

Stage by explicit path, then:

```bash
git commit -m "Run retention per policy through the data_disposer role with tombstones and hold checks"
```

## Task 7: Legal holds, tenant deletion and `TENANT_NOT_ACTIVE`

**Files:**
- Create (core):
  - `lifecycle/domain/DeletionState.java`
  - `lifecycle/domain/DisposalStep.java`
  - `lifecycle/domain/StepOutcome.java`
  - `lifecycle/domain/StepRecord.java`
  - `lifecycle/domain/TenantDeletion.java`
  - `lifecycle/application/LegalHolds.java`
  - `lifecycle/application/TenantDeletionService.java`
  - `tenancy/application/ActiveTenantCheck.java`
- Modify:
  - `RetentionRun`: replace the Task 6 no-op `advanceDeletions`;
  - `JdbcDisposalStore`: implement the Task 7 methods.
- Create (API):
  - `web/TenantLifecycleController.java`
  - `web/TenantStatusInterceptor.java`
  - `dto/HoldResponse.java`
  - `dto/DeletionReportResponse.java`
  - `openapi/lifecycle.yaml`
- Modify (API):
  - `LifecycleConfiguration`: add a `DerivedCopyRegistry` bean (the API has none today) and pass it to `RetentionRun`. Register the `JdbcExplanationStore` instance with it where that bean is created, so the explanation store gets exactly one registration. Task 8 tests the inventory;
  - the `WebMvcConfigurer` that registers interceptors (find it with `grep -rln "addInterceptors" platform/comply-api/src/main/java`), to register `TenantStatusInterceptor` for `/v1/**` excluding `/v1/admin/**`;
  - `LifecycleProblems`: add the new codes.
- Tests:
  - core `TenantDeletionTest`, `LegalHoldsTest` and `ActiveTenantCheckTest`;
  - adapters `TenantDeletionIT`;
  - API `TenantLifecycleApiIT`.

**Interfaces:**
- Consumes: the Task 6 port (`DisposalStore`, `TenantDisposal`), `DerivedCopyRegistry`, `TenantContext.requireCurrent()` and `TenantDirectory.statusOf(TenantId)`.
- Produces:
  - `LegalHolds.place(String tenantId, String reasonCode, String actorRef) -> LegalHold`;
  - `LegalHolds.release(String tenantId, String holdId, String actorRef) -> LegalHold`;
  - `TenantDeletionService.request(String tenantId, String actorRef) -> Requested`, where `record Requested(TenantDeletion deletion, boolean created)`;
  - `TenantDeletionService.report(String tenantId) -> TenantDeletion`;
  - `ActiveTenantCheck.requireActive()`, which throws `LifecycleException(TENANT_NOT_ACTIVE)`;
  - `LifecycleError`, with these codes:
    - `LEGAL_HOLD` 409;
    - `TENANT_NOT_ACTIVE` 403;
    - `DISPOSER_NOT_CONFIGURED` 503;
    - `TENANT_NOT_FOUND`, `HOLD_NOT_FOUND` and `DELETION_NOT_FOUND` 404;
    - `INVALID_REQUEST` 400.

- [ ] **Step 1: Write the failing core tests**

`TenantDeletionTest`:

```java
private static final Instant T0 = Instant.parse("2026-11-29T00:00:00Z");

@Test
@Tag("DATA-26")
void DATA26_completeOnlyAfterBackupsExpire() {
    TenantDeletion d = TenantDeletion.requested(T0, "op-1");
    for (DisposalStep step : DisposalStep.values()) {
        if (step != DisposalStep.BACKUPS) {
            d = d.record(new StepRecord(step, StepOutcome.DONE, 0, ""));
        }
    }
    d = d.purged(T0.plusSeconds(60), Optional.of(Duration.ofDays(35)));
    assertEquals(DeletionState.PURGED, d.state());
    assertEquals(Optional.of(T0.plusSeconds(60).plus(Duration.ofDays(35))), d.backupsExpireAt());
    assertEquals(DeletionState.PURGED, d.completeIfBackupsExpired(T0.plus(Duration.ofDays(35))).state());
    assertEquals(DeletionState.COMPLETE, d.completeIfBackupsExpired(T0.plus(Duration.ofDays(36))).state());
}

@Test
@Tag("DATA-26")
void DATA26_unknownBackupRetentionStaysPurged() {
    TenantDeletion d = TenantDeletion.requested(T0, "op-1").purged(T0, Optional.empty());
    assertEquals(DeletionState.PURGED, d.completeIfBackupsExpired(T0.plus(Duration.ofDays(3650))).state());
    assertEquals(StepOutcome.RETAINED, d.step(DisposalStep.BACKUPS).orElseThrow().outcome());
}

@Test
@Tag("DATA-15")
void DATA15_nextStepResumesAfterTheLastRecordedStep() {
    TenantDeletion d = TenantDeletion.requested(T0, "op-1")
            .record(new StepRecord(DisposalStep.RESULTS, StepOutcome.DONE, 3, ""));
    assertEquals(Optional.of(DisposalStep.EXPLANATIONS), d.nextStep());
}
```

`LegalHoldsTest`:
- `INV14_reasonCodeMustMatchThePattern`: `"legal"` and `"A"` fail with `INVALID_REQUEST`; `"LITIGATION_2026"` passes.
- `INV14_releaseOfAReleasedHoldIsIdempotent`: a second release returns the same row and writes no second audit event.
- `DATA15_malformedTenantIdIsInvalidRequest`.

`ActiveTenantCheckTest`:
- `DATA15_deletionRequestedTenantIsNotActive`:
  - `DELETION_REQUESTED` throws `TENANT_NOT_ACTIVE`;
  - `ACTIVE` and `SUSPENDED` pass. The existing behaviour for SUSPENDED is unchanged by this phase.

- [ ] **Step 2: Run them to see them fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='TenantDeletionTest,LegalHoldsTest,ActiveTenantCheckTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: compile failure.

- [ ] **Step 3: Write the deletion domain**

```java
public enum DeletionState { REQUESTED, PURGED, COMPLETE }

/** Report lines in execution order (spec §5.6). */
public enum DisposalStep {
    RESULTS, EXPLANATIONS, SCANS, CONTEXT_AND_SCOPE, USAGE, CACHES, EXPORTS, SHARED_EVIDENCE, AUDIT, BACKUPS;

    public String reportName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}

public enum StepOutcome { DONE, NOT_APPLICABLE, NOT_TENANT_DATA, RETAINED }

public record StepRecord(DisposalStep step, StepOutcome outcome, long count, String note) {
    public StepRecord {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(outcome, "outcome");
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        note = note == null ? "" : note;
    }
}
```

```java
package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** A tenant's deletion: steps recorded one at a time, PURGED after the last data step, COMPLETE once backups expire. */
@Implements({"DATA-15", "DATA-26"})
public record TenantDeletion(DeletionState state, Instant requestedAt, String requestedBy, Optional<Instant> purgedAt,
        Optional<Instant> completedAt, Optional<Instant> backupsExpireAt, List<StepRecord> steps) {

    public TenantDeletion {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(requestedAt, "requestedAt");
        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("requestedBy is required");
        }
        steps = List.copyOf(steps);
    }

    public static TenantDeletion requested(Instant at, String actorRef) {
        return new TenantDeletion(DeletionState.REQUESTED, at, actorRef, Optional.empty(), Optional.empty(),
                Optional.empty(), List.of());
    }

    /** The first purge step not yet recorded; BACKUPS is recorded by {@link #purged}. */
    public Optional<DisposalStep> nextStep() {
        if (state != DeletionState.REQUESTED) {
            return Optional.empty();
        }
        return Arrays.stream(DisposalStep.values())
                .filter(s -> s != DisposalStep.BACKUPS && step(s).isEmpty())
                .findFirst();
    }

    public Optional<StepRecord> step(DisposalStep s) {
        return steps.stream().filter(r -> r.step() == s).findFirst();
    }

    public TenantDeletion record(StepRecord r) {
        if (state != DeletionState.REQUESTED || step(r.step()).isPresent()) {
            throw new IllegalStateException("step " + r.step() + " cannot be recorded in " + state);
        }
        List<StepRecord> next = new ArrayList<>(steps);
        next.add(r);
        return new TenantDeletion(state, requestedAt, requestedBy, purgedAt, completedAt, backupsExpireAt, next);
    }

    public TenantDeletion purged(Instant at, Optional<Duration> backupRetention) {
        if (state != DeletionState.REQUESTED) {
            throw new IllegalStateException("only a requested deletion can be purged");
        }
        Optional<Instant> expires = backupRetention.map(at::plus);
        StepRecord backups = expires
                .map(e -> new StepRecord(DisposalStep.BACKUPS, StepOutcome.RETAINED, 0, "expires " + e))
                .orElseGet(() -> new StepRecord(DisposalStep.BACKUPS, StepOutcome.RETAINED, 0,
                        "backup expiry unknown: comply.disposition.backup-retention is not configured"));
        List<StepRecord> next = new ArrayList<>(steps);
        next.removeIf(r -> r.step() == DisposalStep.BACKUPS);
        next.add(backups);
        return new TenantDeletion(DeletionState.PURGED, requestedAt, requestedBy, Optional.of(at), Optional.empty(),
                expires, next);
    }

    public TenantDeletion completeIfBackupsExpired(Instant now) {
        if (state != DeletionState.PURGED || backupsExpireAt.isEmpty() || !now.isAfter(backupsExpireAt.get())) {
            return this;
        }
        return new TenantDeletion(DeletionState.COMPLETE, requestedAt, requestedBy, purgedAt, Optional.of(now),
                backupsExpireAt, steps);
    }
}
```

In the test, `purged(T0, Optional.empty())` is called with no steps recorded. That is allowed: `purged` only requires `REQUESTED`. `RetentionRun` calls it only when `nextStep()` is empty.

- [ ] **Step 4: Write `LegalHolds`, `TenantDeletionService`, `ActiveTenantCheck` and the run's deletion phase**

`LegalHolds` and `TenantDeletionService` share these rules:
- Parse the tenant with `TenantId.of`; on failure, throw `INVALID_REQUEST`.
- Check the tenant exists: the tenant id appears in `store.tenantIds()`, or `withTenantLock` finds no row. Otherwise throw `TENANT_NOT_FOUND`.
- All work happens inside `store.withTenantLock` (decision 16).

`place`:
- Validate the reason code against `^[A-Z][A-Z0-9_]{1,63}$`.
- Lock the tenant row first (`FOR NO KEY UPDATE`, decision 16), then insert the hold with a new UUID.
- Audit `legal_hold.placed` with the attributes `hold_id` and `reason_code`.

`release`:
- An unknown id → `HOLD_NOT_FOUND`.
- Releasing an already released hold returns it unchanged.
- Otherwise update the hold and audit `legal_hold.released`.

`request`:
- An active hold → `LEGAL_HOLD`.
- An existing deletion → return it with `created=false`.
- Otherwise: `markDeletionRequested()`, save `TenantDeletion.requested`, and audit `tenant.deletion_requested`.

`report`: an absent deletion → `DELETION_NOT_FOUND`.

`ActiveTenantCheck.requireActive()`: `directory.statusOf(TenantContext.requireCurrent())` returns `DELETION_REQUESTED` → `TENANT_NOT_ACTIVE`. Annotate with `@Implements({"DATA-15"})`.

`RetentionRun.advanceDeletions(actorRef)`: for each tenant with a deletion, loop. Each pass of the loop is one `withTenantLock` transaction, and therefore one commit per step.
- If a hold is active → count `BLOCKED_BY_HOLD` and stop for this tenant.
- If the state is `REQUESTED` and `hasActiveScans()` → count `WAITING_FOR_ACTIVE_SCANS` and stop.
- If `nextStep()` is present, run the step:

  | Step | Action and record |
  |---|---|
  | `CACHES` | outside the tenant transaction, call `registry.all().forEach(c -> c.purge(TenantId.of(tenant)))`; record `DONE`, with the count = the number of copies and the note = their names |
  | `EXPORTS` | `NOT_APPLICABLE`, with the note "no export feature exists in this release" |
  | `SHARED_EVIDENCE` | `NOT_TENANT_DATA` |
  | `AUDIT` | `RETAINED`, with the count `auditEventCount()` and the note "retained under POL-AUDIT" |
  | any other step | `DONE`, with the count `purge(step)` |

  Save the deletion with the step record.
- If no step is left in `REQUESTED` → `purged(now, policies.backupRetention())`, then save and audit `tenant.purged`.
- If the state is `PURGED` → `completeIfBackupsExpired(now)`; if it changed, save and audit `tenant.deletion_completed`.

`backupRetention` comes from `comply.disposition.backup-retention`, parsed with the same rules as `DispositionPolicies`. Add `Optional<Duration> backupRetention()` to `DispositionPolicies`, through a second factory argument; update the Task 6 call sites.

`JdbcDisposalStore.purge(step)` deletes per spec §5.6, under the tenant binding:

| Step | Deletes, in order |
|---|---|
| `RESULTS` | `applicability_result`, `scan_result` |
| `EXPLANATIONS` | `scan_explanation` |
| `SCANS` | `scan_idempotency_key`, `scan`, `outbox_event` |
| `CONTEXT_AND_SCOPE` | `scope_item`, `scope_regulation`, `assessment_scope_version`, `fact_assertion`, `operating_context_version` |
| `USAGE` | `tenant_model_usage` |

Before each `SCANS` and `CONTEXT_AND_SCOPE` deletion, write tombstones (`reason TENANT_DELETION`, `policy POL-TENANT-RESULT`) for every scan and version id. Insert them with `ON CONFLICT (tenant_id, data_class, record_ref) DO NOTHING`, so that a resumed step is safe.

The deletion row's `report` is the JSON `{"steps":[{"step","outcome","count","note"}]}`, with `step` in `reportName()` form.

- [ ] **Step 5: Write the endpoints and the interceptor**

`TenantLifecycleController`:
- Every method calls `access.require("DATA_DISPOSER")` first, then the pool-configured check (`DISPOSER_NOT_CONFIGURED`).
- The responses are exactly those in Global Constraints:

| Request | Response |
|---|---|
| `POST /v1/admin/tenants/{tenantId}/holds`, body `{"reasonCode"}` | 201 with `{"holdId","tenantId","reasonCode","placedAt"}` and `Location: /v1/admin/tenants/{tenantId}/holds/{holdId}` |
| `POST /v1/admin/tenants/{tenantId}/holds/{holdId}/release` | 200 with the hold, plus `releasedAt` |
| `POST /v1/admin/tenants/{tenantId}/deletion` | 202 when created, 200 on a repeat; the body is the report |
| `GET /v1/admin/tenants/{tenantId}/deletion` | 200 with the report |

- The report body:

```json
{"tenantId","state","requestedAt","purgedAt","completedAt","backupsExpireAt","steps":[{"step","outcome","count","note"}]}
```

- Path variables stay `String` and go to core unparsed (decision 10). A body without `reasonCode` → 400 `INVALID_REQUEST`.

`TenantStatusInterceptor.preHandle` calls `activeTenantCheck.requireActive()`. The exception maps to 403 `TENANT_NOT_ACTIVE` through `LifecycleProblems`.

`openapi/lifecycle.yaml` documents the four admin operations and `/internal/disposition/run`, with every response code. Add it to the OpenAPI contract test's file list, if that test enumerates files.

- [ ] **Step 6: Write `TenantDeletionIT` and `TenantLifecycleApiIT`**

`TenantDeletionIT` (adapters, the disposer login):
- `DATA15_DATA26_TEST13_deletionPurgesAndReports`, tagged `DATA-15`, `DATA-26` and `TEST-13`:
  - Seed tenant A fully: scans, results, explanations, keys, outbox, context and scope versions, usage, and audit events. Seed tenant B the same way.
  - Request deletion for A, then run with backup retention P35D at a fixed clock.
  - Every A row in the §5.6 tables is gone. The `tenant` row, holds, tombstones, the deletion row and the audit events remain.
  - The report lists the ten steps in order, with their outcomes; `audit` is `RETAINED` with the audit count.
  - The state is `PURGED`. A run with the clock moved 36 days later makes it `COMPLETE`.
- `DATA29_otherTenantsAndSharedTablesUnchanged`, tagged `DATA-29`:
  - Hash every B row and every shared-catalog table (`catalog_*`, `evidence_bundle`, `agent_run`, `normalized_unit`), through `md5(string_agg(t::text, ',' ORDER BY t::text))` per table, before and after.
  - The hashes are equal.
- `INV14_holdBlocksDeletionUntilReleased`, tagged `INV-14`:
  - A hold placed after the request leaves the deletion `REQUESTED`, with no step recorded and the outcome `BLOCKED_BY_HOLD`.
  - Release the hold; the next run purges.
- `DATA15_deletionWaitsForActiveScans`: a running scan gives `WAITING_FOR_ACTIVE_SCANS`; once the scan is completed, the run purges.
- `DATA15_failedStepResumes`:
  - Make the `CONTEXT_AND_SCOPE` step fail once, for example by holding a row lock from another connection with `lock_timeout` set.
  - The report keeps the earlier steps, and the next run resumes at `CONTEXT_AND_SCOPE`.

`TenantLifecycleApiIT` (API):
- `DATA15_requestThenRepeatThenNotActive`:
  - POST deletion → 202; again → 200 with the same `requestedAt`.
  - The tenant's own `POST /v1/scans` → 403 `TENANT_NOT_ACTIVE`; `GET /v1/me` → 403 too.
- `INV14_deletionUnderHoldIs409`.
- `INV14_holdLifecycle`: place → 201 with a `Location` header; release → 200; release again → 200, unchanged.
- `DECDISPOSERROLE_adminEndpointsRequireTheRole`: each endpoint without the role → 403 `NOT_OPERATOR`.
- `DATA15_unknownTenantHoldAndDeletionAre404`: `TENANT_NOT_FOUND`, `HOLD_NOT_FOUND` and `DELETION_NOT_FOUND`; a malformed tenant id → 400.

- [ ] **Step 7: Run the tests, the full build, and commit**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='TenantDeletionIT,TenantLifecycleApiIT,RetentionRunIT' -DskipTests=false -Dtest='TenantDeletionTest,LegalHoldsTest,ActiveTenantCheckTest,RetentionRunTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: PASS. Then run the normal full build.

Stage by explicit path, then:

```bash
git commit -m "Add legal holds, tenant deletion with a step report, and TENANT_NOT_ACTIVE"
```

## Task 8: Derived-copy inventory, rebuild and reconcile, Terraform and the runbook

**Files:**
- Create (core):
  - `lifecycle/application/port/PublicationLedger.java`
  - `lifecycle/application/PublishedPointerReconciler.java`
- Create (adapters): `adapters/jdbc/JdbcPublicationLedger.java`
- Modify: `comply-scan-worker/.../WorkerConfiguration.java`. Add a `DerivedCopyRegistry` bean. The existing `evidenceBundleStore` bean (line 104) already registers itself through `ObjectProvider<DerivedCopyRegistry>`, so no other change is needed.
- Modify: `infra/terraform/modules/comply-stack/main.tf`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java`
- Create: `docs/runbooks/explanation-lifecycle.md`
- Tests:
  - core `PublishedPointerReconcilerTest`;
  - adapters `DerivedCopyRebuildIT`;
  - API `DerivedCopyInventoryIT`;
  - worker `WorkerDerivedCopyIT`.

**Interfaces:**
- Consumes:
  - `DerivedCopy` and `DerivedCopyRegistry`;
  - `JdbcEvidenceBundleStore.rebuild(String)`, `invalidate(String)` and `put`;
  - `PublishedPointer(CatalogVersionId catalog, RulesetVersionId ruleset)`;
  - `PublishedRulesetReader.current()`;
  - `PublicationService.AUDIT_ACTION` = `"catalog.publish"`, which is written to `comply.catalog_audit_event`;
  - the purpose register's `derivedCopies` entries with `registeredIn` (Task 2).
- Produces:

```java
public interface PublicationLedger {
    /** The pointer the current_published row holds, if any. */
    Optional<PublishedPointer> pointer();

    /** The newest catalog_version_status row with status PUBLISHED, with its ruleset. */
    Optional<PublishedPointer> latestPublishedStatus();

    /** The target of the newest catalog.publish audit event with outcome SUCCEEDED. */
    Optional<PublishedPointer> latestPublishAudit();
}

public final class PublishedPointerReconciler {
    public PublishedPointerReconciler(PublicationLedger ledger);
    public Optional<Drift> check();

    public record Drift(Optional<PublishedPointer> actual, Optional<PublishedPointer> expected, String reason) {}
}
```

- [ ] **Step 1: Write the failing reconciler test**

`PublishedPointerReconcilerTest`, tagged `INV-13`. Use an in-memory `PublicationLedger` built from three `Optional`s:
- `INV13_agreeingLedgerHasNoDrift`: all three equal → `Optional.empty()`.
- `INV13_pointerBehindStatusIsDrift`: the pointer is on version A, the status and the audit on B → drift with reason `"pointer differs from the latest PUBLISHED status"`.
- `INV13_statusAndAuditDisagreeIsDrift`: the pointer equals the status, the audit differs → reason `"latest PUBLISHED status differs from the latest catalog.publish audit event"`.
- `INV13_nothingPublishedIsNoDrift`: all three empty → `Optional.empty()`.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=PublishedPointerReconcilerTest -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: compile failure.

- [ ] **Step 2: Write the reconciler**

```java
package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.PublicationLedger;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import java.util.Objects;
import java.util.Optional;

/** Reports when current_published has drifted from the publication record (decision 12); writes nothing. */
@Implements({"INV-13", "AC-12"})
public final class PublishedPointerReconciler {
    private final PublicationLedger ledger;

    public PublishedPointerReconciler(PublicationLedger ledger) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    public Optional<Drift> check() {
        Optional<PublishedPointer> actual = ledger.pointer();
        Optional<PublishedPointer> expected = ledger.latestPublishedStatus();
        if (!actual.equals(expected)) {
            return Optional.of(new Drift(actual, expected, "pointer differs from the latest PUBLISHED status"));
        }
        Optional<PublishedPointer> audited = ledger.latestPublishAudit();
        if (!expected.equals(audited)) {
            return Optional.of(new Drift(expected, audited,
                    "latest PUBLISHED status differs from the latest catalog.publish audit event"));
        }
        return Optional.empty();
    }

    public record Drift(Optional<PublishedPointer> actual, Optional<PublishedPointer> expected, String reason) {
        public Drift {
            Objects.requireNonNull(actual, "actual");
            Objects.requireNonNull(expected, "expected");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
```

`JdbcPublicationLedger(DataSource)`, read-only, on whichever pool the caller gives it:
- `pointer()`: the same query as `JdbcPublishedRulesetReader.current()`.
- `latestPublishedStatus()`: the newest `comply.catalog_version_status` row with status `PUBLISHED`, joined to its ruleset version. Read the V7 columns at `V7__review_and_publication.sql:49` before writing the SQL, and order by the status row's recorded time, then by its id.
- `latestPublishAudit()`: the newest `comply.catalog_audit_event` row with action `catalog.publish` and a successful outcome. Read the target columns at `V3__audit_events.sql:23` and map them to a pointer. If the audit row does not carry the ruleset id, take it from the status row of the same catalog version.

- [ ] **Step 3: Write the rebuild and inventory tests**

`DerivedCopyRebuildIT` (adapters, Testcontainers, existing seeds from `ScanSeeds` and `JdbcEvidenceBundleStoreIT`):
- `AC12_TEST14_bundleCacheRebuildsWithIdenticalHashes`, tagged `AC-12` and `TEST-14`:
  - Seed a published catalog and put two bundles; record `(rule_set_hash, bundle_hash)` for each.
  - Call `invalidate(catalogVersionId)`; the table is empty for that version.
  - Rebuild each bundle through the worker's build path (the same call `ScanExecution` makes to build and `put` a bundle).
  - The recorded pairs are equal to the new pairs.
  - Then call `rebuild(catalogVersionId)`; both rows survive, because their hashes reproduce.
- `INV13_newPromptVersionInvalidatesExplanations`, tagged `INV-13`:
  - Store a `SUCCEEDED` explanation under prompt version `scan-explanation.v1`.
  - `latestSucceeded(scanId, "scan-explanation.v2", modelId)` is empty; under `v1` it is present.
  - The v1 row still exists, and the Task 7 `explanations` step deletes it with its scan.
- `INV13_currentPublishedReconciles`, tagged `INV-13`:
  - After a normal publication, `new PublishedPointerReconciler(new JdbcPublicationLedger(ds)).check()` is empty.
  - As the migration owner (the Testcontainers superuser), point `current_published` at an older version → drift with reason `"pointer differs from the latest PUBLISHED status"`.
  - Restore the row; the drift is gone.

`DerivedCopyInventoryIT` (API, `@SpringBootTest`, the existing API IT base):
- `DATA25_everyDerivedStoreIsRegistered`, tagged `DATA-25`:
  - Load `comply/purpose-register.yaml` through the existing register loader used by `PurposeRegisterIT`.
  - The set of `derivedCopies` names with `registeredIn: api` equals the set of `registry.all()` names. Today both are `{"scan_explanation"}`.
  - Every entry with `registeredIn: platform` or `ingestion` has a non-blank `purgeBy`.
  - The inventory names the pointer `current_published_pointer`; the `current_published` table and its systemOfRecord class keep their names, and the name check in `PurposeRegisterIT` is unchanged.

`WorkerDerivedCopyIT` (worker, `@SpringBootTest`, the existing worker IT base):
- `DATA25_workerRegistryMatchesTheRegister`, tagged `DATA-25`: the names with `registeredIn: worker` equal the worker registry's names, `{"evidence_bundle"}`.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api,comply-scan-worker -am verify -Dit.test='DerivedCopyRebuildIT,DerivedCopyInventoryIT,WorkerDerivedCopyIT' -DskipTests=false -Dtest=PublishedPointerReconcilerTest -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected before Step 4: `WorkerDerivedCopyIT` fails (no worker registry bean). Expected after Step 4: PASS.

- [ ] **Step 4: Add the worker registry bean**

In `WorkerConfiguration`:

```java
/** The worker's derived copies (DATA-25): the evidence bundle cache registers itself here. */
@Bean
DerivedCopyRegistry derivedCopyRegistry() {
    return new DerivedCopyRegistry();
}
```

- [ ] **Step 5: Terraform and the budget test**

In `infra/terraform/modules/comply-stack/main.tf`:
- Add `"comply-db-disposer-credential" = ["api"]` to `accessors` (line 111), next to the relay credential.
- Add to the API environment, next to the `COMPLY_RELAY_DB_*` lines (163-175):
  - `COMPLY_DISPOSER_DB_URL`, with the same value as `COMPLY_RELAY_DB_URL`;
  - `COMPLY_DISPOSER_DB_USERNAME = "comply_disposer"`;
  - `COMPLY_DISPOSER_DB_PASSWORD = module.secrets.ids["comply-db-disposer-credential"]`, in the same secret block as the relay password.
- Add the job after `outbox_drain` (line 259):

```hcl
# implements: DATA-14
# The retention run (DEC-DISPOSER-ROLE): once a day the scheduler asks the API to apply the disposition policies and
# advance tenant deletions. Same OIDC identity as the outbox drain.
resource "google_cloud_scheduler_job" "disposition_run" {
  project   = var.project_id
  region    = var.region
  name      = "comply-disposition-run"
  schedule  = "17 3 * * *"
  time_zone = "Etc/UTC"

  retry_config {
    retry_count = 0
  }

  http_target {
    http_method = "POST"
    uri         = "${module.api.uri}/internal/disposition/run"

    oidc_token {
      service_account_email = module.iam.emails["scheduler"]
      audience              = module.api.uri
    }
  }

  depends_on = [module.services]
}
```

If `main.tf` carries a single file-level `# implements:` header instead of per-resource comments, add `DATA-14` to that header and drop the first line above.

The `comply_disposer` login role (a member of `data_disposer`) is created by the operator with the secret's value, as for `comply_relay`. The runbook says so. No `terraform plan` or `apply` (standing rule).

In `InfraPolicyTest`:
- Add, after `relayPoolSize()`:

```java
    /** The disposer's own pool (DEC-DISPOSER-ROLE, decision 1): every API instance may hold this many extra connections. */
    static int disposerPoolSize() throws IOException {
        String yaml = Files.readString(RepoPaths.platformRoot()
                .resolve("comply-api").resolve("src/main/resources/application.yaml"));
        Matcher m = Pattern.compile("(?m)^\\s*disposer-pool-size:\\s*(\\d+)\\s*$").matcher(yaml);
        assertThat(m.find()).as("comply-api disposer-pool-size").isTrue();
        return Integer.parseInt(m.group(1));
    }
```

- In `connectionBudget` (line 69), add `+ apiInstances * disposerPoolSize()` after the relay term. This is the PROC-04 entry of decision 1.
- If a test asserts the Terraform secret list or the scheduler jobs by exact set, add the new entries there and list them under PROC-04.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.phase=P4a`
Expected: PASS, with prod at 48 of 50 and dev at 21.

- [ ] **Step 6: Write the runbook**

`docs/runbooks/explanation-lifecycle.md`, in the style of the existing runbooks in `docs/runbooks/`. Sections:
1. **Explanations:**
   - the feature flag and the required limits (Global Constraints);
   - the refusal codes and what to do about each;
   - lapsed leases (decision 8);
   - `inference_run.output_tokens` now records billable output, thinking included (DEC-THINKING-TOKENS). Costs compared across the change must allow for this.
2. **The disposer:**
   - creating the `comply_disposer` login and the `comply-db-disposer-credential` secret value;
   - `DISPOSER_NOT_CONFIGURED`;
   - the pool budget (decision 1).
3. **Retention runs:** the scheduler job, the policies and their configuration keys, reading a `RunSummary`, `NO_DURATION`, `BLOCKED_BY_HOLD`.
4. **Holds and deletion:**
   - the four admin endpoints;
   - the step report;
   - `WAITING_FOR_ACTIVE_SCANS`;
   - resuming a failed step;
   - `PURGED` versus `COMPLETE`, and a missing backup retention.
5. **Derived copies:**
   - the inventory and `registeredIn`;
   - rebuilding the bundle cache;
   - a `current_published` drift report (inventory entry `current_published_pointer`) and how to correct it. A human publishes again; the reconciler never writes.
6. **DEC-CRED:** two leaked database passwords remain in git history and must be rotated before the first deployment.

The runbook names no credential value.

- [ ] **Step 7: Full build and commit**

Run the normal full build (`-Dcomply.phase=P4a`). Expected: PASS.

Stage by explicit path, then:

```bash
git commit -m "Register every derived copy, reconcile the published pointer, and schedule the retention run"
```

## Task 9: Phase gate record and the P4b gate build

**Files:**
- Create: `docs/superpowers/evidence/P4b-gate.md`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. Set the 20 P4b register rows to `IMPLEMENTED`, as P4a did for its rows.

**Interfaces:**
- Consumes: every task report in `.superpowers/sdd/2026-11-29-phase-4b-explanation-lifecycle/`, and `docs/superpowers/evidence/P4a-gate.md` as the template.
- Produces: the gate record and a green gate build, for the human PROC-08 decision.

- [ ] **Step 1: Write `P4b-gate.md`**

Follow the section layout of `P4a-gate.md`:
1. **Scope:** the 20 rows, with commit SHAs from `git log --oneline d4879c5..HEAD`.
2. **Requirement evidence:** one line per ID: the implementing location and the verifying test, from the Requirement map, with the test result.
3. **Decisions:** the 16 decisions of this plan. Mark each **human** item with the Gate B ruling.
4. **PROC-04:** every changed assertion in an existing test, gathered from the task reports, each with the file, the old value, the new value and the reason. Compare the list with decision 13. Any entry missing from decision 13, or the other way round, is called out, not silently merged.
5. **Known gaps and carry-overs:**
   - DATA-25 checks the ingestion copies by inventory only (decision 3);
   - the reconciler reports and never writes (decision 12);
   - the `comply_disposer` login is created by hand;
   - the P4a carry-overs that remain open. Copy them from `P4a-gate.md` §5, and mark the thinking-token budget as closed by DEC-THINKING-TOKENS.
6. **DEC-CRED:** two leaked database passwords remain in git history, at `.github/copilot-instructions.md:524` (SHA-256 prefix `42dd643193d2`, length 13) and `Readme.md:213` (SHA-256 prefix `4da337632304`, length 13). They must be rotated before the first deployment. Never print the values.
7. **Gate build:** the command, its result, and the test counts.

- [ ] **Step 2: Set the register rows**

Change the 20 rows from `PLANNED` to `IMPLEMENTED`. Touch no other row.

Run: `grep -c "| P4b |.*| IMPLEMENTED |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `20`.

- [ ] **Step 3: Run the gate build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P4b -Dcomply.gate=true`
Expected: BUILD SUCCESS, with the traceability check reporting 20 P4b rows, each with implementing code and a passing tagged test. Record the result in §7 of the gate record. On failure, fix the cause in the task it belongs to; never loosen an assertion (PROC-04).

- [ ] **Step 4: Commit**

Stage `docs/superpowers/evidence/P4b-gate.md` and the umbrella spec by explicit path, then:

```bash
git commit -m "Record the Phase 4b gate evidence"
```

- [ ] **Step 5: Stop for PROC-08**

Present the gate record to the human with:
- the build result;
- the PROC-04 list;
- the open carry-overs;
- DEC-CRED.

Wait for explicit approval. Silence is not approval. Record the approval in a separate commit only after it is given.

