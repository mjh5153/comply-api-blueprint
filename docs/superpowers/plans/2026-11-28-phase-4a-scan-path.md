# Phase 4a — Scan Path Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A tenant submits verified operating-context facts and a regulation-prefix assessment scope, starts an asynchronous, idempotent scan, and later reads a reproducible, traced applicability result for every rule in the published ruleset. Acceptance is durable before 202; delivery is at-least-once through a transactional outbox, a dedicated relay role and Pub/Sub; a push worker evaluates with a pure, deterministic Kleene engine.

**Architecture:**
- `comply-core`:
  - `rules.domain` gains the evaluator: `FactValue`, `Kleene`, `TraceNode`, `Evaluation`, `ScopeSelection`, `PredicateEvaluator`, `ApplicabilityStatus`, `ReviewStatus`, `ApplicabilityMapper`, `RuleOutcome`.
  - `scan.domain` holds the records and the state machine.
  - `scan.application` holds `ContextService`, `ScopeService`, `ScanAcceptance`, `ScanReads`, `OutboxRelay`, `ScanExecution` and `EvidenceAssembler`.
  - `scan.application.port` holds the repository and telemetry ports.
  - `scan` reads `rules`, `shared`, `tenancy` and `lifecycle`. `rules` never reads `scan`.
- `comply-adapters`:
  - the V9 migration;
  - the JDBC adapters: API and worker pools, plus a relay pool for the new `outbox_relay` role;
  - the `ScanRequestedV1` codec;
  - `PubSubRestPublisher`, in `adapters.fetch` and on OkHttp, tested only against a local stub;
  - `ScanCommandAuthenticator`, in `adapters.identity`, which binds the worker to a message's tenant.
- `comply-api`: the tenant, admin and drain endpoints, `openapi/scan.yaml` and the scan telemetry.
- `comply-scan-worker`: the push endpoint and the vertical-slice end-to-end test.
- Terraform: a new `modules/pubsub` with its wiring and alerts. It is written and checked by `InfraPolicyTest`, never planned or applied.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, Spring JDBC `JdbcClient` and `TransactionTemplate` (no `@Transactional`), Flyway, PostgreSQL in Testcontainers, Jackson (Boot-managed, adapters and runtimes only), OkHttp (present) for Pub/Sub REST, WireMock standalone (present, test), Micrometer, ArchUnit 1.4.1, networknt `json-schema-validator` 1.5.9 via `OfflineJsonSchemas` (OpenAPI contract checks), Terraform text checked by `InfraPolicyTest`.

**Specs:** `docs/superpowers/specs/2026-11-28-phase-4a-scan-path-design.md` (P4a). Gate A was approved on 2026-11-28 and recorded in 29b5c5f. The umbrella spec `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` governs; where the two disagree, the umbrella wins. The exceptions are DEC-P4-SPLIT, DEC-RELAY-ROLE and DEC-SCOPE-SEL, which amend the umbrella through decision-log rows (Task 1).

**Status:** Approved at Gate B (human, 2026-11-28, "Approve all"; decisions 1–13 approved as written; subagent-driven execution).

## Global Constraints

- Java 17 language level: no pattern-matching `switch`, no record patterns; `instanceof` patterns are fine.
- Every requirement has an ID. A test method's name starts with the ID(s) without hyphens (`SCAN15_...`) and carries one `@Tag("SCAN-15")` per ID. The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`. IDs with three parts lose every hyphen (`DECRELAYROLE_`, `DECSCOPESEL_`, `DECP4SPLIT_`).
- Every implementing class or file carries `@Implements({...})` (Java, including test Java) or a first-line `# implements:` / `-- implements:` comment (`.yaml`, `.yml`, `.sql`, `.tf` uses `# implements:`). JSON files cannot carry a comment: the class that loads them carries the IDs.
- Verification kinds:
  - `T` needs a passing tagged test **and** an implements location.
  - `C` needs a location or a test.
  - `P` needs a mention in `docs/superpowers/evidence/*`.
  - A skipped or not-run mapped test blocks `verified`, so never use JUnit assumptions on a tagged test.
- Test keys are `declaringClass#method`. No tagged `@Test` methods in an abstract base class; shared test logic lives in static helpers.
- Architecture rules:
  - `comply-core` stays framework-free: no Spring, Jackson, Micrometer, OpenTelemetry, OkHttp or `com.google` classes.
  - Every core class lives in a CORE_PACKAGES context and in `..domain..` or `..application..`. `application.port` holds interfaces only (ARCH-02). Domain fields are final.
  - Slices `comply.(*)` stay acyclic:
    - `scan` may depend on `rules`, `shared`, `tenancy`, `audit` and `lifecycle`;
    - `scan` never depends on `inference`, `review.application`, `ingestion`, `normalization` or the object-store port;
    - `rules` never depends on `scan`.
  - Only classes assignable to `TenantAuthenticator` in `runtime.api.security` or `adapters.identity` construct an `AuthenticatedPrincipal` (SEC01_INV07).
  - API code never takes a `TenantId` or `AuthenticatedPrincipal` parameter and never calls `TenantId.of`.
  - OkHttp is used only in `adapters.fetch`.
  - No `@Transactional`.
- No test contacts a live authority, Pub/Sub, GCP or any network other than `localhost` (PRE-06, TEST-16). Nothing is downloaded.
- No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning (PRE-05). Terraform is written and checked as text only.
- Credentials:
  - Never print or use credential values; refer to them by path:line, SHA-256 prefix and length.
  - Never add the DEC-CRED credential to any allowlist or ignore file. New `.gitleaksignore` or allowlist entries need an explicit human decision.
  - Relay and Pub/Sub settings come only from environment variables or Secret Manager references, never literals.
- The Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`, and `.github` except the append-only `ci.yml`) is not touched. P4a does not change `ci.yml`.
- Git:
  - Per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/dev/.terraform.lock.hcl`, `infra/terraform/env/prod/.terraform.lock.hcl` or `.claude/settings.json`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines.
  - No destructive git, no bare `git stash`, no squash, rebase or amend.
- Never weaken a test (PROC-04). Every changed assertion in an existing test is listed in `docs/superpowers/evidence/P4a-gate.md` with the reason. Task 10 collects them; each task notes its own in its report. The expected list is in decision 13.
- Logs, spans, metrics, problem responses and audit fields carry ids, codes, counts, hashes and versions only. They never carry fact values, subjects, scope items, scope reasons, clause text, evidence references, raw tenant ids or exception messages (OBS-03, DATA-32). Exceptions are logged by simple class name only. Tenants appear in logs only as the HMAC `tenant_ref` (`TenantRefHasher`).
- Code blocks show the body of each file. Add the obvious imports and the package line that matches the path.
- Build commands (run from the worktree root; never `cd`):
  - Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P3b`
  - Phase check while building P4a (reports, does not fail on open rows): same with `-Dcomply.phase=P4a`
  - Gate (Task 10 only): same with `-Dcomply.phase=P4a -Dcomply.gate=true`
  - Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=PredicateEvaluatorTest -Dsurefire.failIfNoSpecifiedTests=false`
  - Integration test: replace `test -Dtest=` with `verify -Dit.test=` and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`.
  - Run the full build once at the end of each task, not after every edit.
- Fixed values:
  - Phase order: `P0 < P1 (P1+) < P2a < P2b < P3a < P3b < P4a < P4b < P5`; `P4` is invalid after Task 1.
  - P4b rows (17): AGT-19, AGT-20, SCAN-22, INV-10, AC-10, SEC-06, DATA-14, DATA-15, DATA-25, DATA-26, DATA-28, DATA-29, INV-13, INV-14, TEST-13, TEST-14, AC-12. Every other `P4` register row (81) becomes `P4a`.
  - Tenant endpoints. Each needs a tenant principal; another tenant's id gives 404:
    - `POST /v1/operating-contexts` → 201 + `Location`;
    - `GET /v1/operating-contexts/{contextVersionId}`;
    - `POST /v1/assessment-scopes` → 201 + `Location`;
    - `GET /v1/assessment-scopes/{scopeVersionId}`;
    - `POST /v1/scans` (header `Idempotency-Key` required) → 202 + `Location: /v1/scans/{scanId}`;
    - `GET /v1/scans/{scanId}`;
    - `GET /v1/scans/{scanId}/result`;
    - `POST /v1/scans/{scanId}/cancel` → 202.
  - Operator endpoints. The principal belongs to the `comply.operator-tenant-id` tenant and holds the role:
    - `POST /v1/admin/scans/{scanId}/replay`: role `SCAN_OPERATOR`, audited as action `scan.replay`;
    - `POST /internal/outbox/drain`: role `OUTBOX_RELAY`.
  - Worker endpoint: `POST /internal/pubsub/scan-commands`, guarded by the `PushAuthenticator` port (deny-all by default).
  - Errors use the `Problems` JSON with a `code` member:
    - 400 `TENANT_ID_NOT_ALLOWED`: a `tenantId` member anywhere in a request body;
    - 400 `IDEMPOTENCY_KEY_REQUIRED`: the header is missing or does not match `^[A-Za-z0-9._:-]{8,128}$`;
    - 400 `INVALID_REQUEST`: schema, size or format violations, including unknown JSON members;
    - 404 `CONTEXT_NOT_FOUND`, 404 `SCOPE_NOT_FOUND`, 404 `SCAN_NOT_FOUND`;
    - 422 `SCOPE_CONTEXT_MISMATCH`: the scope does not reference the context;
    - 422 `FACT_UNDEFINED`, 422 `FACT_NOT_REQUIRED`, 422 `FACT_VALUE_INVALID`;
    - 409 `NO_PUBLISHED_RULESET`;
    - 422 `IDEMPOTENCY_KEY_REUSED`;
    - 429 `ADMISSION_LIMIT` with `Retry-After: 30`;
    - 409 `RESULT_NOT_READY`;
    - 409 `SCAN_TERMINAL` (replay only);
    - 403 `NOT_OPERATOR`;
    - 503 `RELAY_NOT_CONFIGURED` (drain only);
    - 500 `SCAN_RULE_INVALID` and 500 `PINNED_VERSION_MISSING`: worker failure codes recorded on the scan, never returned to a tenant.
  - 202 body: `{"scanId","status","catalogVersion","rulesetVersion","estimatedCompletionSeconds","acknowledgment":"DURABLY_ACCEPTED"}`. A deduplicated or idempotent repeat gives 200 with the same members plus `"deduplicated": true`. `GET` gives `acknowledgment` `RESULT_PERSISTED` when `COMPLETED`, else `DURABLY_ACCEPTED`.
  - Admission: tenant active scans `< 2`, global active scans `< 25`. Active means `ACCEPTED`, `QUEUED`, `EVALUATING`, `RETRIEVING_EVIDENCE`, `EXPLAINING`, `PERSISTING`, `CANCEL_REQUESTED` or `FAILED_RETRYABLE`.
  - Context limits:
    - at most 200 assertions;
    - `subject` matches `^[a-z][a-z0-9_.:-]{0,127}$`;
    - a string value has at most 256 characters;
    - `evidenceRef` matches `^[a-z][a-z0-9+.-]*:[^\s]{1,500}$`;
    - `verifierRef` has at most 128 characters;
    - `source` ∈ {`ORGANIZATION`, `THIRD_PARTY_ATTESTATION`};
    - `method` ∈ {`DECLARED`, `DOCUMENT_REVIEW`, `SYSTEM_INVENTORY`, `ATTESTATION`};
    - `verification` ∈ {`UNVERIFIED`, `SELF_ATTESTED`, `VERIFIED`};
    - `value` is `{"state":"KNOWN","value":…}`, `{"state":"UNKNOWN"}` or `{"state":"ABSENT"}`;
    - `late` = `receivedAt − observedAt > comply.context.late-threshold` (default `P7D`).
  - Scope limits:
    - at most 50 regulation prefixes, each matching `^[a-z0-9][a-z0-9:._()-]{0,199}$`;
    - at most 200 items;
    - `kind` ∈ {`ENTITY`, `SYSTEM`, `DATASET`, `PROCESS`, `LOCATION`};
    - `ref` matches `^[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}$`;
    - `reason` has 1–500 characters.
  - Configuration:

    | Key | Value |
    |---|---|
    | `comply.scan.expiry` | `PT1H` |
    | `comply.scan.stage-lease` | `PT5M` |
    | `comply.scan.estimated-completion-seconds` | `60` |
    | `comply.relay.batch` | `100` |
    | `comply.relay.drain-age` | `PT30S` |
    | `comply.relay-pool-size` | `2` |
    | `comply.relay-db.url` | `${COMPLY_RELAY_DB_URL:}` |
    | `comply.relay-db.username` | `${COMPLY_RELAY_DB_USERNAME:}` |
    | `comply.relay-db.password` | `${COMPLY_RELAY_DB_PASSWORD:}` |
    | `comply.pubsub.project` | `${COMPLY_PUBSUB_PROJECT:}` |
    | `comply.pubsub.topic` | `comply-scan-commands` |
    | `comply.pubsub.endpoint` | `https://pubsub.googleapis.com` |
    | `comply.pubsub.timeout` | `PT10S` |
    | `comply.context.late-threshold` | `P7D` |
    | `comply.context.named-use-cases` | `[]` |
  - Message: event type `scan.requested`, schema version 1, payload `{"schemaVersion":1,"scanId":"<uuid>","tenantRef":"<tenant uuid>","fingerprint":"sha256:<64 hex>"}`, attributes `{"eventType":"scan.requested","schemaVersion":"1"}`. A consumer ignores unknown members and refuses any `schemaVersion` other than 1.
  - Pub/Sub:
    - topic `comply-scan-commands`;
    - push subscription `comply-scan-commands-worker`: ack deadline 60 s, retry backoff 10 s–600 s, `max_delivery_attempts = 5`, OIDC push identity = the scan-worker service account;
    - dead-letter topic `comply-scan-commands-dlq` with pull subscription `comply-scan-commands-dlq-ops`;
    - Scheduler job `comply-outbox-drain`, schedule `* * * * *`, OIDC.
  - Engine version constant: `PredicateEvaluator.ENGINE_VERSION = "engine/1"`.
  - Metrics. Every tag key is already in `ComplyMeterTagGuard.APPROVED_TAG_KEYS`, so the guard does not change:

    | Metric | Type | Tags |
    |---|---|---|
    | `comply.scan.requests` | counter | `outcome` = `accepted`, `deduplicated` or `rejected`; `reason` = an error code in lower case, or `none` |
    | `comply.scan.active` | gauge, global | none |
    | `comply.scan.tenant_active` | distribution summary, recorded at each admission | none |
    | `comply.scan.duration` | timer, percentiles 0.5/0.95/0.99 | `stage` = `end_to_end`, `evaluating`, `retrieving_evidence` or `persisting` |
    | `comply.outbox.oldest_unpublished_age` | gauge, seconds | none |
    | `comply.outbox.publish` | counter | `outcome` = `published` or `failed`; `kind` = `fast_path` or `drain` |
    | `comply.scan.deliveries` | counter | `outcome` = `processed`, `duplicate`, `stale`, `poison`, `transient`, `permanent`, `cancelled` or `expired` |
    | `comply.scan.results` | counter | `status` = the result enum, in lower case |
    | `comply.scan.rule_count` | distribution summary | none |
    | `comply.scan.missing_fact_rate` | distribution summary | none |
  - New log keys (added to the `PurposeRegisterIT` allow-list and the register's `logAttributes`): `rule_count`, `active_tenant`, `active_global`, `published_count`.
  - Retention:
    - `POL-TENANT-RESULT`: context, scope, scan and result tables;
    - `POL-OPS-ATTEMPT`: `scan_idempotency_key` and `scan_admission`;
    - `POL-REG-EVIDENCE`: `evidence_bundle`.

## Spec corrections and decisions for Gate B

Items marked **human** need an explicit decision at Gate B. The rest are corrections this plan makes; they are recorded in `P4a-gate.md`.

1. **human. Exception nodes are neutral in the body.**
   - While the rule body is evaluated, an `exception(locator, unless)` node evaluates to TRUE, the identity of `all`, and records its `unless` value in the trace.
   - The effective value is `body AND NOT (unless₁ OR … OR unlessₙ)` over every exception node in the tree, in Kleene logic.
   - Spec §6 says only "the rule is `EXEMPT` when the body is TRUE and an exception's `unless` is TRUE"; this fixes the value of the node itself, which the AST needs.
2. **human. The deciding-path algorithm.**
   - A missing fact `f` is on the deciding path when some candidate value for `f`, with every other input unchanged, makes the effective value TRUE or FALSE.
   - The candidates come from the leaves that read `f`:
     - `fact.equals(f, v)`: `v` and a value different from `v`. For a Boolean that is `!v`; for a String, the sentinel `"\u0000other"`; for a number, `v + 1`.
     - `fact.in(f, vs)`: every member of `vs`, plus the String sentinel.
     - `fact.atLeast(f, m)`: `m` and `m − 1`.
     - `fact.exists(f)`: a known value and `ABSENT`.
   - The result is `REQUIRES_MORE_INFORMATION` when the value is UNKNOWN and every missing fact is on the deciding path. It is `POTENTIALLY_APPLICABLE` when the value is UNKNOWN and at least one missing fact is not.
   - Spec §6 delegated this to the plan.
3. **human. `FactValue` has three states.**
   - The states are `Known(value)`, `Unknown` (asserted unknown) and `Absent` (asserted not to exist). A fact that is not asserted at all is a fourth case: a missing map key.
   - `fact.equals`, `fact.in` and `fact.atLeast` on `Absent` give FALSE; `fact.exists` on `Absent` gives FALSE.
   - A fact that is `Unknown` or not asserted gives UNKNOWN for every fact node, and it is a missing fact.
4. **human. `ScanRequested v1.tenantRef` is the opaque tenant UUID.**
   - `TenantRefHasher` is an irreversible HMAC, so the worker could not set the tenant context from it.
   - The message carries ids only, the tenant UUID is already an opaque id, and logs keep the HMAC `tenant_ref`.
5. **human. Drain and replay authorization.**
   - No scheduler principal exists before the production verifier. Both endpoints therefore require a principal of the `comply.operator-tenant-id` tenant:
     - drain needs role `OUTBOX_RELAY`;
     - replay needs role `SCAN_OPERATOR`.
   - Anything else gives 403 `NOT_OPERATOR`. Tests use `TestTenantAuthenticator` tokens `test:<operator uuid>:<subject>:OUTBOX_RELAY`.
   - The production Scheduler OIDC token maps to that principal when the deployment phase writes the verifier (spec §11 item 3).
   - Replay acts inside the target tenant. `ScanOperatorAccess.asTenant` gets that principal from `security/OperatorTargetAuthenticator`, a `TenantAuthenticator` in `runtime.api.security` that accepts only `operator-target:<uuid>` and is not a Spring bean. This keeps `SEC01_INV07` unchanged, as decision 6 does for the worker.
6. **human. The worker binds the tenant through `adapters.identity.ScanCommandAuthenticator`.**
   - It implements `TenantAuthenticator`, so it is a sanctioned constructor under `SEC01_INV07`.
   - It accepts only `scan-command:<uuid>` and returns the principal `(tenant, "scan-worker", {})`.
   - The worker calls it only after `PushAuthenticator` has accepted the push and the message has decoded. The `ArchitectureTest` rule does not change.
7. **human. `SchemaIT:140` changes.**
   - Today it asserts exactly one policy per tenant table.
   - It becomes: every tenant table has exactly one `PUBLIC` policy, `tenant_isolation`, with the canonical expression. `outbox_event` additionally has exactly the two policies `relay_read` (`FOR SELECT TO outbox_relay USING (true)`) and `relay_publish` (`FOR UPDATE TO outbox_relay USING (true) WITH CHECK (true)`). No other table has a non-`PUBLIC` policy.
   - This is stricter about the role-scoped policies, but it is a changed assertion (PROC-04).
8. **human. The admission lock is an advisory lock.**
   - The spec says to lock the counter row `FOR UPDATE`, which needs an `UPDATE` grant that would let `api_rw` rewrite the counter.
   - Instead the acceptance transaction takes `pg_advisory_xact_lock(7400401)`. `api_rw` gets `SELECT` only on `scan_admission`, and only the `SECURITY DEFINER` trigger writes it.
   - The global limit is still serialized; the counter is tamper-proof from `api_rw`.
9. **human. Each assertion's fact must be one that a rule or a named use case needs (DATA-12).**
   - An assertion's `factId` + `factVersion` must exist in `fact_definition`; otherwise 422 `FACT_UNDEFINED`.
   - The `factId` must also be read by at least one `catalog_rule` of the current published ruleset, or be listed in `comply.context.named-use-cases` (default empty); otherwise 422 `FACT_NOT_REQUIRED`.
   - The value must match the definition's type and allowed values; otherwise 422 `FACT_VALUE_INVALID`.
10. **human. The end-to-end test lives in `comply-scan-worker`.**
    - `comply-api` gains a `test-jar` execution.
    - `comply-scan-worker` adds test-scoped dependencies on `comply-api` (the plain jar; the boot jar has classifier `exec`) and on `comply-api:test-jar`.
    - The test starts both applications on one PostgreSQL container. It loads the API's `application.yaml` from the `comply-api` jar through `spring.config.location`.
11. **human. Resuming after `FAILED_RETRYABLE`.**
    - `scan.resume_status` records the working state that failed.
    - The trigger allows `FAILED_RETRYABLE → resume_status`, and also `→ FAILED_PERMANENT` and `→ CANCEL_REQUESTED`.
    - `resume_status` is set on every move into `FAILED_RETRYABLE` and cleared on the way out.
12. **human. Plan depth.**
    - Full code is given for the core evaluation, the mapper, the state machine, the fingerprint and V9.
    - Adapters, controllers, Terraform and integration tests are given as exact contracts (names, signatures, SQL, status codes, test names and assertions), not full bodies. This keeps the deadline (2026-11-29).
13. **human. PROC-04 list.** These are the expected changed assertions; Task 10 records the final list.
    - `RegisterRulesTest:86`: `rank("P3b") < rank("P4")` becomes `< rank("P4a")`. The new `DECP4SPLIT_PROC02_...` test asserts that `rank("P4")` throws.
    - `CoreRecordsPresenceTest:21`: `Scan` moves from `"P4"` to `"P4a"`.
    - `SchemaIT`:
      - `:27`: `SHARED_TABLES` gains `scan_admission` and `evidence_bundle`;
      - `:29`: `GROUP_ROLES` gains `outbox_relay`;
      - `:79`: migrations `"1".."9"`;
      - `:140`: decision 7.
    - `PostgresTestDatabase.GROUP_ROLES` gains `outbox_relay`.
    - `ApiInfoIT:54` and `ApiRuntimeIT:119`: `schemaVersion` `"9"`.
    - `PurposeRegisterIT:239`: four more log keys.
    - `InfraPolicyTest.connectionBudget`: adds `apiInstances × relayPoolSize()`. The sum grows, so the check is stricter.
14. Correction: the connection budget with the relay pool stays at or under 50 in both environments.

    | Term | Prod | Dev |
    |---|---|---|
    | API pool (instances × 5) | 3 × 5 = 15 | 5 |
    | Publisher pool (instances × 2) | 3 × 2 = 6 | 2 |
    | Relay pool (instances × 2) | 3 × 2 = 6 | 2 |
    | Worker pool (instances × 5) | 2 × 5 = 10 | 5 |
    | Ingestion | 1 × 2 = 2 | 2 |
    | Flyway (instances × 2) | 3 × 2 = 6 | 2 |
    | Reserved | 3 | 3 |
    | **Total** | **48** | **21** |
15. Correction: per-tenant active scans (OBS-10) without a tenant tag.
    - A tenant tag would break OBS-03 and the tag guard. Instead, `comply.scan.tenant_active` records the tenant's active count at each admission.
    - The admission log line carries `tenant_ref`, `active_tenant` and `active_global`.
16. Correction: the `evidence_bundle` `DerivedCopy`.
    - `invalidate(catalogVersionId)` and `rebuild(fromVersion)` are implemented and tested, but nothing calls `invalidate` in P4a: there is no withdrawal flow.
    - `purge(TenantId)` deletes nothing, because a bundle holds no tenant data, and the test proves that.
17. Correction: explanation is off in P4a, so the worker goes `RETRIEVING_EVIDENCE → PERSISTING`. `prompt_version`, `model_version` and `classifier_version` are stored as SQL NULL, and the trigger allows the skip.
18. Correction: `CUR02_onlyTheFetcherPackageUsesOkHttp` already allows anything in `adapters.fetch`, so `PubSubRestPublisher` needs no ArchUnit change.
19. Correction: a global lazy-expiry sweep needs a cross-tenant role. It is deferred to P5 together with the stale-scan alert (spec §12). Expiry runs per tenant at acceptance and in the worker.
20. Correction: the `outbox_event` publish guard. A `BEFORE UPDATE` trigger refuses any change except `published_at` going from NULL to a timestamp. The relay role, `api_rw` and `worker_rw` therefore cannot unpublish, republish or alter a payload.
21. Correction: `FAILED_RETRYABLE → EXPIRED` is allowed. Without it, a retryable scan whose message is dead-lettered holds an admission slot forever. The umbrella §6.3 table lists expiry from `ACCEPTED` and `QUEUED` only; this adds the third source.
22. Correction: one assertion per fact per context version (`UNIQUE (tenant_id, context_version_id, fact_id)`). Two values for one fact in one version would make evaluation order-dependent.
23. Correction: TEST-08 lists "model invalid JSON". The P4a scan path calls no model (decision 17), so that case stays covered by the P3b agent tests (`VertexModelGatewayTest`, `ProposalAgentTest`) and is noted in `P4a-gate.md`. P4a covers the database, timeout, 429/5xx and missing-version cases.

## File Structure

**Traceability, docs (Task 1)**
- Modify `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`:
  - relabel the 98 `P4` rows to P4a/P4b;
  - split the phase map;
  - add 3 decision-log rows and 3 register rows;
  - add a §6.4 DEC-SCOPE-SEL note.
- Modify `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`.
- Modify tests: `RegisterRulesTest.java`, `CoreRecordsPresenceTest.java` (both under `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/`).

**comply-core** (`platform/comply-core/src/main/java/io/github/mjh5153/comply/`)
- Create `rules/domain/`: `FactValue`, `Kleene`, `TraceNode`, `Evaluation`, `ScopeSelection`, `PredicateEvaluator`, `ApplicabilityStatus`, `ReviewStatus`, `PublishedRule`, `RuleOutcome`, `ApplicabilityMapper`.
- Create `scan/domain/` (`TransientFailure` is created in Task 6):
  - `FactAssertion`, `AssertionSource`, `AssertionMethod`, `VerificationStatus`, `OperatingContextVersion`;
  - `ScopeKind`, `ScopeItem`, `AssessmentScopeVersion`;
  - `ScanState`, `Scan`, `ScanFingerprint`, `ScanOptions`, `PinnedVersions`, `ScanError`, `ScanException`, `ScanRequested`;
  - `PublishedPointer`, `ScanResult`, `EvidenceBundle`, `TransientFailure`.
- Create `scan/application/`: `ContextService`, `ScopeService`, `ScanAcceptance`, `ScanReads`, `OutboxRelay`, `ScanExecution`, `DeliveryOutcome`, `EvidenceAssembler`, `ScanSettings`.
- Create `scan/application/port/`:
  - `ContextRepository`, `ScopeRepository`, `ScanRepository`, `PublishedRulesetReader`, `ScanResultRepository`;
  - `EvidenceBundleStore`, `OutboxRelayRepository`, `ScanTelemetry`, `ScanMessageCodec`, `CommandPublisher` (exists).

**comply-adapters**
- Create `src/main/resources/db/migration/V9__scan_path.sql`.
- Create `adapters/jdbc/`: `JdbcContextRepository`, `JdbcScopeRepository`, `JdbcScanRepository`, `JdbcPublishedRulesetReader`, `JdbcScanResultRepository`, `JdbcEvidenceBundleStore`, `JdbcOutboxRelayRepository`, `RelayPool`, `ScanAdapters`, `JdbcFailures`.
- Create `adapters/json/ScanRequestedV1Codec.java`.
- Create `adapters/fetch/PubSubRestPublisher.java`, `adapters/fetch/MetadataServerToken.java` and `adapters/pubsub/UnconfiguredCommandPublisher.java`.
- Create `adapters/identity/ScanCommandAuthenticator.java`.
- Modify `platform/data-dictionary/purpose-register.yaml`.
- Tests:
  - modify `SchemaIT`, `PostgresTestDatabase`, `PurposeRegisterIT`;
  - create `ScanTablesIT`, `OutboxRelayRoleIT`, `JdbcEvidenceBundleStoreIT`, `ScanRequestedCompatibilityTest`, `PubSubRestPublisherTest`;
  - add fixtures `src/test/resources/scan-requested/v0.json`, `v1.json`, `v1-next-minor.json`, `v2-major.json`;
  - create the test helper `adapters/jdbc/testing/ScanSeeds.java`.

**comply-api**
- Create `web/`: `ContextController`, `ScopeController`, `ScanController`, `AdminScanController`, `OutboxDrainController`, `ScanProblems`.
- Create `dto/`: `ContextRequest`, `ContextResponse`, `ScopeRequest`, `ScopeResponse`, `ScanRequest`, `ScanAccepted`, `ScanStatusResponse`, `ScanResultResponse`, `DrainResponse`.
- Create `security/ScanOperatorAccess.java`, `security/OperatorTargetAuthenticator.java`, `config/ScanConfiguration.java`, `observability/MicrometerScanTelemetry.java`.
- Create `src/main/resources/openapi/scan.yaml`.
- Modify `src/main/resources/application.yaml` (relay pool, relay DB, Pub/Sub, scan keys) and `pom.xml` (`test-jar`).
- Tests:
  - create `ContextScopeApiIT`, `ScanApiIT`, `ScanAdmissionIT`, `OutboxDrainIT`, `ScanReplayIT`, `ScanCrossTenantIT`, `ScanObservabilityIT`, `testing/RecordingCommandPublisher`;
  - modify `ApiInfoIT` and `ApiRuntimeIT`.

**comply-scan-worker**
- Create `runtime/worker/`: `PushController`, `WorkerConfiguration`, `MicrometerWorkerTelemetry`.
- Create `runtime/worker/security/`: `PushAuthenticator`, `DenyAllPushAuthenticator`.
- Modify `application.yaml` and `pom.xml` (test dependencies on `comply-api`).
- Tests: create `TestPushAuthenticator`, `WorkerTestSupport`, `PushControllerIT`, `ScanWorkerIdempotencyIT`, `ScanWorkerFailureIT`, `ScanEndToEndIT`.

**Infrastructure**
- Create `infra/terraform/modules/pubsub/main.tf`, `variables.tf` and `outputs.tf`.
- Modify `infra/terraform/modules/comply-stack/main.tf` (pubsub module, relay secret and env, drain scheduler job, run.invoker bindings, alert policies) and `infra/terraform/modules/project-services/main.tf` (`pubsub.googleapis.com`, `cloudscheduler.googleapis.com`). Resource-level Pub/Sub IAM lives in `modules/pubsub`; `modules/iam/main.tf` is not changed.
- Modify `InfraPolicyTest`.

**Architecture**
- Modify `ArchitectureTest`: Task 3 adds the rules-never-scan rule, Task 8 adds `NG10_NG03`, Task 9 adds `SEC05`.

**Task order.** Task 7 (evidence bundles) comes before Task 8 (worker execution), because the worker assembles a bundle.

**Evidence (Task 10)**
- Create `docs/superpowers/evidence/P4a-gate.md` and `docs/runbooks/scan-path.md`.
- Modify the umbrella register: the 84 P4a rows go to `IMPLEMENTED` at the gate.

## Requirement map

Tests are `Class#method`. Every row is `T` unless marked. Implements locations carry the ID in `@Implements` or the `-- implements:` / `# implements:` line.

| ID | Task | Implements location | Verifying test(s) |
|---|---|---|---|
| DEC-P4-SPLIT (P) | 1, 10 | `Phase` | `RegisterRulesTest#DECP4SPLIT_PROC02_phaseFourSlicesOrderBetweenP3bAndP5`; mentioned in `P4a-gate.md` |
| DEC-RELAY-ROLE | 2, 6 | V9, `RelayPool`, `JdbcOutboxRelayRepository` | `OutboxRelayRoleIT#DECRELAYROLE_SEC03_theRelayRoleReadsEveryTenantsOutboxAndCanOnlySetPublishedAt`, `OutboxDrainIT#DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly`, `OutboxRelayRoleIT#DECRELAYROLE_theApiCanPublishItsOwnRowOnceAndNeverAnotherTenants` |
| DEC-SCOPE-SEL | 3, 4 | `ScopeSelection`, `AssessmentScopeVersion` | `ScopeSelectionTest#DECSCOPESEL_aLocatorIsSelectedByAnIncludedPrefixAndNoExcludedPrefix`, `ApplicabilityMapperTest#DECSCOPESEL_INV09_anUnselectedRuleIsOutOfScope` |
| DOM-02 | 4 | `ContextService`, `ScopeService` | `ContextScopeApiIT#DOM02_FR08_aTenantSuppliesContextAndSelectsScope` |
| FR-08 | 4 | `ContextController`, `ScopeController` | `ContextScopeApiIT#DOM02_FR08_aTenantSuppliesContextAndSelectsScope` |
| NG-10 | 4, 8 | `AssertionSource`, `ContextService` | `ContextServiceTest#NG10_CTX01_noAssertionSourceOrMethodDerivesFromAuthorityDocuments`, `ArchitectureTest#NG10_NG03_scanHasNoPathToIngestionNormalizationOrFetching` |
| DATA-12 | 4 | `ContextService` | `ContextServiceTest#DATA12_onlyFactsARuleOrNamedUseCaseNeedsAreAccepted` |
| DATA-13 | 2, 4 | V9, `ContextController` | `ContextScopeApiIT#DATA13_aChangeIsANewVersionAndThereIsNoPutOrPatch`, `ScanTablesIT#DATA13_contextAndScopeRowsCannotBeUpdatedOrDeleted` |
| DATA-31 | 4 | `ContextService`, `ContextRequest` | `ContextScopeApiIT#DATA31_CTX06_bodiesAreTypedBoundedAndRejectUnknownMembers` |
| CTX-01 | 4 | `ContextService` | `ContextServiceTest#NG10_CTX01_noAssertionSourceOrMethodDerivesFromAuthorityDocuments` |
| CTX-02 | 4 | `ContextService` | `ContextServiceTest#CTX02_aJurisdictionFactIsAcceptedOnlyWhenARulePredicateReadsIt` |
| CTX-03 | 4 | `AssessmentScopeVersion`, V9 | `ContextScopeApiIT#CTX03_scopeItemsAreStoredPinnedAndReturnedWithReasons` |
| CTX-04 | 4 | `FactAssertion` | `ContextServiceTest#CTX04_everyAssertionNamesItsFactDefinitionAndVersion` |
| CTX-05 | 4 | `FactAssertion`, V9 | `ContextServiceTest#CTX05_anEvidenceReferenceIsAUriShapedIdNeverABody` |
| CTX-06 | 4 | `ContextRequest`, `openapi/scan.yaml` | `ContextScopeApiIT#DATA31_CTX06_bodiesAreTypedBoundedAndRejectUnknownMembers` |
| CTX-07 | 4 | `ContextController` | `ContextScopeApiIT#CTX07_clientLocationHeadersNeverBecomeFacts` |
| DOM-03 | 3 | `PredicateEvaluator`, `ApplicabilityMapper` | `ApplicabilityMapperTest#DOM03_AC09_theEngineJoinsContextScopeAndRules` |
| FR-11 | 3, 8 | `PredicateEvaluator`, `ScanExecution` | `PredicateEvaluatorTest#FR11_INV08_aTraceRecordsEveryNodeItsValueAndTheFactsItRead`, `ScanExecutionTest#FR11_SCAN19_resultsKeepMatchedMissingFactsEvidenceAndTraces` |
| INV-08 | 3 | `PredicateEvaluator` | `PredicateEvaluatorTest#FR11_INV08_aTraceRecordsEveryNodeItsValueAndTheFactsItRead` |
| INV-09 | 3 | `ApplicabilityMapper` | `ApplicabilityMapperTest#INV09_SCAN18_missingFactsGiveRequiresMoreInformationOrPotentiallyApplicable` |
| SCAN-18 | 3 | `ApplicabilityStatus` | `ApplicabilityMapperTest#INV09_SCAN18_missingFactsGiveRequiresMoreInformationOrPotentiallyApplicable`, `ApplicabilityMapperTest#SCAN18_theSixResultValuesAreTheOnlyValues` |
| SCAN-19 | 3, 8 | `RuleOutcome` | `ApplicabilityMapperTest#SCAN19_matchedAndUnmatchedPredicatesAreListedByNodePath`, `ScanExecutionTest#FR11_SCAN19_resultsKeepMatchedMissingFactsEvidenceAndTraces` |
| SCAN-20 | 3 | `RuleOutcome` | `ApplicabilityMapperTest#SCAN20_everyOutcomeCarriesEvaluatedAtAndEngineVersion` |
| SCAN-21 | 3 | `ReviewStatus`, `ApplicabilityMapper` | `ApplicabilityMapperTest#SCAN21_uncertainOrProvisionalResultsNeedHumanReview` |
| TEST-03 | 3, 5 | `PredicateEvaluator`, `ScanFingerprint` | `PredicateEvaluatorPropertyTest#TEST03_evaluationIsDeterministicAndKleeneLawsHold`, `PredicateEvaluatorPropertyTest#TEST03_assertingAMissingFactNeverFlipsAKnownRoot`, `ScanFingerprintTest#TEST03_ING21_theFingerprintIsStableUnderReordering` |
| AC-09 | 3 | `ApplicabilityMapper` | `ApplicabilityMapperTest#DOM03_AC09_theEngineJoinsContextScopeAndRules` |
| DEC-AST | 3 | `PredicateEvaluator` | `PredicateEvaluatorTest#DECAST_everyNodeFollowsTheKleeneTable` |
| FR-09 | 5 | `ScanAcceptance`, `ScanController` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| FR-10 | 5 | `PinnedVersions`, V9 | `ScanApiIT#FR10_INV04_aScanPinsEveryVersion` |
| NFR-05 | 5 | `ScanAcceptance` | `ScanApiIT#NFR05_ARCH19_aFailingPublisherStillLeavesTheScanAndOutboxRowCommitted` |
| NFR-06 | 10 | `ScanExecution` | `ScanEndToEndIT#TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` |
| ARCH-19 | 5 | `ScanAcceptance` | `ScanApiIT#NFR05_ARCH19_aFailingPublisherStillLeavesTheScanAndOutboxRowCommitted` |
| INV-02 | 5 | `JdbcPublishedRulesetReader`, V9 | `ScanApiIT#INV02_SCAN10_aScanPinsTheCurrentPublishedVersionsOrIsRefused`, `ScanTablesIT#INV02_aScanCannotReferenceAnUnpublishedRuleset` |
| INV-04 | 5 | `PinnedVersions` | `ScanApiIT#FR10_INV04_aScanPinsEveryVersion` |
| ING-21 | 5 | `ScanFingerprint` | `ScanFingerprintTest#TEST03_ING21_theFingerprintIsStableUnderReordering`, `ScanFingerprintTest#ING21_ING22_everyInputChangesTheFingerprint` |
| ING-22 | 5 | `ScanFingerprint`, `ScanAcceptance` | `ScanFingerprintTest#ING21_ING22_everyInputChangesTheFingerprint`, `ScanApiIT#AC08_ING22_aMatchingRequestIsDeduplicatedAndAnyChangedInputIsNot` |
| SCAN-01 | 5 | `ScanController`, `ScanAcceptance` | `ScanApiIT#SCAN01_SCAN12_idempotencyKeyIsRequiredAndReplaysOrRefuses` |
| SCAN-02 | 5 | `ScanController` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| SCAN-03 | 5 | `ScanAccepted` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| SCAN-04 | 5 | `ScanController`, `ScanReads` | `ScanApiIT#SCAN04_SCAN05_statusAndResultReadsFollowTheAcknowledgmentContract` |
| SCAN-05 | 5 | `ScanController`, `ScanReads` | `ScanApiIT#SCAN04_SCAN05_statusAndResultReadsFollowTheAcknowledgmentContract` |
| SCAN-08 | 5 | `ScanController` | `ScanApiIT#SCAN08_aTenantIdInTheBodyIsRefusedAndTheTenantComesFromThePrincipal` |
| SCAN-09 | 5 | `ScanAcceptance` | `ScanApiIT#SCAN09_contextAndScopeMustBelongToTheTenantAndToEachOther` |
| SCAN-10 | 5 | `ScanAcceptance` | `ScanApiIT#INV02_SCAN10_aScanPinsTheCurrentPublishedVersionsOrIsRefused` |
| SCAN-11 | 5 | `ScanFingerprint` | `ScanFingerprintTest#SCAN11_theFingerprintIsSha256OverTheCanonicalInputs` |
| SCAN-12 | 5 | `ScanAcceptance` | `ScanApiIT#SCAN01_SCAN12_idempotencyKeyIsRequiredAndReplaysOrRefuses`, `ScanAdmissionIT#REL11_SCAN12_admissionStopsAtTwoPerTenantAndTwentyFiveGlobally` |
| SCAN-13 | 5 | `ScanAcceptance`, `JdbcScanRepository` | `ScanApiIT#SCAN13_theScanAndItsOutboxEventAreInsertedInOneTransaction` |
| REL-11 | 2, 5 | V9, `ScanAcceptance` | `ScanAdmissionIT#REL11_SCAN12_admissionStopsAtTwoPerTenantAndTwentyFiveGlobally`, `ScanTablesIT#REL11_theAdmissionCounterFollowsScanStatusAndApiCannotWriteIt` |
| AC-07 | 5 | `ScanAcceptance` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| AC-08 | 5 | `ScanAcceptance` | `ScanApiIT#AC08_ING22_aMatchingRequestIsDeduplicatedAndAnyChangedInputIsNot` |
| AC-11 | 10 | `ScanExecution` | `ScanEndToEndIT#TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` |
| NFR-04 | 6, 8 | `OutboxRelay`, `ScanExecution` | `OutboxDrainIT#NFR04_INV16_aRowPublishedTwiceIsHarmless` |
| DATA-37 | 5, 6 | `ScanAcceptance`, `OutboxRelay` | `OutboxDrainIT#DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly` |
| DEC-RELAY | 5, 6 | `ScanAcceptance` (fast path), `OutboxRelay`, `OutboxDrainController` | `OutboxRelayTest#DECRELAY_SCAN14_theFastPathPublishesAndMarksTheRow`, `OutboxDrainIT#DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly` |
| DATA-38 | 5, 6 | `ScanRequestedV1Codec` | `ScanRequestedCompatibilityTest#DATA38_TEST12_consumersReadPreviousAndNextMinorVersionsAndRefuseAnUnknownMajor` |
| GCP-03 (C) | 9 | `infra/terraform/modules/pubsub/main.tf` | `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` |
| GCP-04 (C) | 9 | `infra/terraform/modules/pubsub/main.tf` | `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` |
| SCAN-14 | 5, 6 | `OutboxRelay`, `PubSubRestPublisher` | `PubSubRestPublisherTest#SCAN14_publishPostsTheBase64MessageWithABearerToLocalhostOnly`, `OutboxRelayTest#DECRELAY_SCAN14_theFastPathPublishesAndMarksTheRow` |
| REL-06 | 6, 8, 9 | `PushController`, `AdminScanController`, `modules/pubsub` | `PushControllerIT#REL06_aPoisonMessageIsRefusedWith400AndNeverActedOn`, `ScanReplayIT#REL06_SCAN23_replayWritesAFreshOutboxRowForANonTerminalScanAndIsAudited`, `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` |
| TEST-12 | 5, 6 | `ScanRequestedV1Codec` | `ScanRequestedCompatibilityTest#DATA38_TEST12_consumersReadPreviousAndNextMinorVersionsAndRefuseAnUnknownMajor`, `ScanRequestedCompatibilityTest#TEST12_mixedVersionProducerAndConsumerRoundTrip` |
| SCAN-06 | 5, 8 | `ScanController`, `ScanExecution` | `ScanApiIT#SCAN06_cancelMovesANonTerminalScanToCancelRequested`, `ScanWorkerIdempotencyIT#SCAN06_SCAN16_aCancelRequestedMidScanEndsCancelled` |
| SCAN-15 | 2, 5 | `ScanState`, `Scan`, V9 | `ScanStateTest#SCAN15_SCAN17_everyLegalMoveIsAllowedAndEveryOtherThrows`, `ScanTablesIT#SCAN15_theDatabaseRefusesIllegalMovesAndStaleVersions` |
| SCAN-16 | 8 | `ScanExecution` | `ScanWorkerIdempotencyIT#SCAN06_SCAN16_aCancelRequestedMidScanEndsCancelled`, `ScanExecutionTest#SCAN16_aRedeliveryObservesTheCurrentStateAndResumesOrExits` |
| SCAN-17 | 5 | `ScanState` | `ScanStateTest#SCAN15_SCAN17_everyLegalMoveIsAllowedAndEveryOtherThrows` |
| REL-10 | 8 | `PushController`, worker `application.yaml` | `PushControllerIT#REL10_TF09_oneScanPerRequestAndGracefulShutdownIsConfigured` |
| INV-16 | 6, 8 | `OutboxRelay`, `ScanExecution` | `OutboxDrainIT#NFR04_INV16_aRowPublishedTwiceIsHarmless` |
| NG-03 | 8 | `ScanExecution` | `ArchitectureTest#NG10_NG03_scanHasNoPathToIngestionNormalizationOrFetching` |
| TF-09 | 8 | worker `application.yaml`, `PushController` | `PushControllerIT#REL10_TF09_oneScanPerRequestAndGracefulShutdownIsConfigured` |
| TEST-07 | 6, 8 | `ScanExecution`, `OutboxRelay`, `ScanAcceptance` | `ScanWorkerIdempotencyIT#NFR04_TEST07_INV16_duplicateAndOutOfOrderDeliveriesAreSafe`, `OutboxDrainIT#TEST07_repeatedDrainsPublishEachRowOnce` |
| TEST-08 | 6, 8 | `ScanExecution`, `PubSubRestPublisher` | `ScanWorkerFailureIT#TEST08_databaseInterruptionIsTransientAndResumes`, `ScanWorkerFailureIT#TEST08_aMissingPinnedVersionIsPermanent`, `PubSubRestPublisherTest#TEST08_timeouts429And5xxFailWithoutRetryInTheAdapter` |
| ING-20 | 7 | `EvidenceAssembler`, `JdbcEvidenceBundleStore` | `EvidenceAssemblerTest#ING20_DECLOCALE_aBundleIsReusedForTheSameCatalogVersionAndRuleSet` |
| DATA-22 | 7 | `EvidenceAssembler` | `EvidenceAssemblerTest#DATA22_theResultKeepsLocatorsAndABundleHashThatARebuildReproduces` |
| NFR-07 | 2, 7 | V9, `JdbcEvidenceBundleStore` | `JdbcEvidenceBundleStoreIT#NFR07_ARCH20_bundlesHoldNoTenantDataAndPurgeDeletesNothing`, `ScanTablesIT#NFR07_ARCH20_theEvidenceBundleTableHasNoTenantColumn` |
| ARCH-20 | 2, 7 | V9, `EvidenceBundle` | `JdbcEvidenceBundleStoreIT#NFR07_ARCH20_bundlesHoldNoTenantDataAndPurgeDeletesNothing`, `ScanTablesIT#NFR07_ARCH20_theEvidenceBundleTableHasNoTenantColumn` |
| DEC-LOCALE | 7 | `EvidenceBundle` | `EvidenceAssemblerTest#ING20_DECLOCALE_aBundleIsReusedForTheSameCatalogVersionAndRuleSet` |
| SEC-05 | 9 | `modules/comply-stack/main.tf` (no tenant bucket or grant) | `ArchitectureTest#SEC05_scanContextAndScopeNeverReachTheObjectStore`, `InfraPolicyTest#SEC05_noTenantBucketOrTenantPrefixGrantExists` |
| OBS-09 | 9 | `MicrometerScanTelemetry` | `ScanObservabilityIT#OBS09_OBS10_acceptRejectDedupAndActiveCountsAreRecorded` |
| OBS-10 | 9 | `MicrometerScanTelemetry` | `ScanObservabilityIT#OBS09_OBS10_acceptRejectDedupAndActiveCountsAreRecorded` |
| OBS-11 | 9 | `MicrometerWorkerTelemetry` | `ScanObservabilityIT#OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` |
| OBS-12 (C) | 9 | `MicrometerScanTelemetry`, `modules/comply-stack/main.tf` | `InfraPolicyTest#OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox` |
| OBS-13 | 9 | `MicrometerWorkerTelemetry` | `ScanObservabilityIT#OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` |
| OBS-19 (C) | 9 | `modules/comply-stack/main.tf` | `InfraPolicyTest#OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox` |
| AC-15 | 2, 10 | V9, `ScanController` | `ScanCrossTenantIT#AC15_SEC08_everyScanTableAndEndpointIsTenantIsolated`, `ScanTablesIT#AC15_SEC08_otherTenantsRowsAreInvisibleInEveryNewTable` |
| TEST-09 | 10 | `ScanEndToEndIT` | `ScanEndToEndIT#TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` |

SEC-08 and SCAN-23 are earlier rows. The tests above add tags for them, which strengthens their verification and is allowed: SEC-08 is P1, and SCAN-23 is P3a.

---

## Task 1: Split Phase 4 into P4a and P4b (DEC-P4-SPLIT)

Precedent: c5a7512 (DEC-P3-SPLIT). The relabel, the `Phase` order and the tests go in one commit, so the traceability check is never run against a register that names a phase it does not know.

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`
- Modify tests:
  - `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java`
  - `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CoreRecordsPresenceTest.java`

**Interfaces:**
- Produces: phase labels `P4a` and `P4b`. `Phase.rank("P4")` throws from this task on. `CoreRecordsPresenceTest` expects `io.github.mjh5153.comply.scan.domain.Scan` at P4a (Task 5 creates it).

- [ ] **Step 1: Write the failing test**

Append to `RegisterRulesTest`, and change line 86 from `rank("P4")` to `rank("P4a")` (PROC-04 entry):

```java
    @Test
    @Tag("DEC-P4-SPLIT")
    @Tag("PROC-02")
    @Implements({"DEC-P4-SPLIT", "PROC-02"})
    void DECP4SPLIT_PROC02_phaseFourSlicesOrderBetweenP3bAndP5() {
        assertThat(Phase.rank("P3b")).isLessThan(Phase.rank("P4a"));
        assertThat(Phase.rank("P4a")).isLessThan(Phase.rank("P4b"));
        assertThat(Phase.rank("P4b")).isLessThan(Phase.rank("P5"));
        assertThat(Phase.isDue("P4a", "P4a")).isTrue();
        assertThat(Phase.isDue("P4b", "P4a")).isFalse();
        assertThat(Phase.isDue("P4a", "P4b")).isTrue();
        assertThat(Phase.isDue("P3b", "P4a")).isTrue();
        assertThatThrownBy(() -> Phase.rank("P4")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P4c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P4a+")).isInstanceOf(IllegalArgumentException.class);
    }
```

In `CoreRecordsPresenceTest:21`, change `"Scan", new String[] {"P4", ...}` to `{"P4a", ...}` (PROC-04 entry).

- [ ] **Step 2: Run it and see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='RegisterRulesTest,CoreRecordsPresenceTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. `rank("P4a")` throws "invalid phase: P4a".

- [ ] **Step 3: Change `Phase`**

```java
    /**
     * Delivery order; P1+ ranks as P1, Phase 2 is split into P2a then P2b (DEC-P2-SPLIT), Phase 3 into P3a then P3b
     * (DEC-P3-SPLIT), Phase 4 into P4a then P4b (DEC-P4-SPLIT).
     */
    private static final List<String> ORDER = List.of("P0", "P1", "P2a", "P2b", "P3a", "P3b", "P4a", "P4b", "P5");
```

Add `"DEC-P4-SPLIT"` to the class's `@Implements` if it has one; otherwise add `@Implements({"DEC-P4-SPLIT"})` to the class.

- [ ] **Step 4: Relabel the register**

Write `relabel_p4.py` to the session scratchpad and run it with `python3 -I <script> docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`:

```python
import re, sys
path = sys.argv[1]
p4b = set("AGT-19 AGT-20 SCAN-22 INV-10 AC-10 SEC-06 DATA-14 DATA-15 DATA-25 DATA-26 DATA-28 DATA-29 INV-13 INV-14 TEST-13 TEST-14 AC-12".split())
out, a, b = [], 0, 0
for line in open(path, encoding="utf-8"):
    m = re.match(r"^\| ([A-Z][A-Z0-9-]*) \| P4 \|", line)
    if m:
        label = "P4b" if m.group(1) in p4b else "P4a"
        line = line.replace("| P4 |", "| " + label + " |", 1)
        if label == "P4a": a += 1
        else: b += 1
    out.append(line)
open(path, "w", encoding="utf-8").write("".join(out))
print("P4a", a, "P4b", b)
```

Expected output: `P4a 81 P4b 17`. Any other count: stop and report.

Then edit the umbrella by hand:
- **Phase map (line ~821):** replace the single Phase 4 entry with two entries:
  - "P4a — scan path: context, scope, evaluator, acceptance, outbox, worker, evidence (81 rows)";
  - "P4b — explanations, disposition and retention (17 rows)".
- **Decision log:** add three rows after DEC-AST:
  - `| DEC-P4-SPLIT | 2026-11-28 | Phase 4 is delivered as P4a (scan path, 81 rows) then P4b (explanations, disposition, 17 rows); P4 is no longer a valid phase label. | 15.6, 16 |`
  - `| DEC-RELAY-ROLE | 2026-11-28 | A dedicated NOLOGIN outbox_relay role with role-scoped SELECT and UPDATE(published_at) policies on outbox_event drains every tenant's outbox; it can read and write nothing else. | 11.4 |`
  - `| DEC-SCOPE-SEL | 2026-11-28 | scope.includes(L) is TRUE when L is under an included regulation prefix and under no excluded prefix (boundary characters : . / - ( or a prefix ending in one); scope items (entities, systems, datasets, processes, locations) are recorded and pinned but do not change applicability in P4a. | 6.4 |`
- **Register:** add three rows next to the other DEC rows (~1511-1523):
  - `| DEC-P4-SPLIT | P4a | (session decision) | 15.6, 16 | P | PLANNED |`
  - `| DEC-RELAY-ROLE | P4a | (session decision) | 11.4 | T | PLANNED |`
  - `| DEC-SCOPE-SEL | P4a | (session decision) | 6.4 | T | PLANNED |`
- **§6.4:** under `scope.includes(kind, ref)`, add: "Amended by DEC-SCOPE-SEL: the node takes one regulation locator and tests it against the scope's regulation prefixes."

Recount with the scratch `p4_check.py`, then check that no `| P4 |` row remains: `grep -c '| P4 |' docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` must print `0`.

- [ ] **Step 5: Run the tests**

Run the Step 2 command. Expected: PASS. `REC01_coreRecordsDueInTheCurrentPhaseExist` passes at `-Dcomply.phase=P3b` because `Scan` is not yet due.

- [ ] **Step 6: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS. Then run the phase check (P4a). Expected: it reports the open P4a rows and does not fail.

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CoreRecordsPresenceTest.java
git commit -m "Split Phase 4 into P4a and P4b and record the scan path decisions"
```

---

## Task 2: V9 — the scan path schema, the relay role and the database guards

Creates every P4a table, trigger, grant and policy, so later tasks only add code.

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V9__scan_path.sql`
- Modify: `platform/data-dictionary/purpose-register.yaml`
- Modify tests (PROC-04 entries):
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java` (lines 27, 29, 79, 140);
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/PostgresTestDatabase.java` (`GROUP_ROLES`);
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java` (log allow-list, line ~239);
  - `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:54`;
  - `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java:119`.
- Create tests (in `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/`):
  - `ScanTablesIT.java`;
  - `OutboxRelayRoleIT.java`;
  - `testing/ScanSeeds.java`.

**Interfaces:**
- Produces: the tables, columns, triggers, grants and policies below, with these exact names (Tasks 4-10 rely on them). Also:
  - `ScanSeeds.publishedRuleset(JdbcClient owner, List<String> predicatesJson, List<String> unitLocators)`, which returns the `catalog_version_id` and `ruleset_version_id` it published;
  - `ScanSeeds.context(...)`, `ScanSeeds.scope(...)` and `ScanSeeds.scan(...)`, the insert helpers used by `ScanTablesIT` and later ITs.
  - The helpers insert as the database owner and reuse the existing `ReviewSeeds` chain (source → run → units → draft → catalog version → ruleset → `current_published`). For the rules, they insert `rule_proposal` rows in `ACCEPTED` state and then `catalog_rule` rows, in one transaction, the way `JdbcPublicationTx` does.

- [ ] **Step 1: Write V9**

```sql
-- implements: DEC-RELAY-ROLE, DATA-13, CTX-03, CTX-05, FR-10, INV-02, SCAN-15, REL-11, NFR-07, ARCH-20, AC-15
-- Phase 4a scan path (P4a spec §7). Tenant tables: tenant_id leads every key, RLS ENABLE + FORCE, one canonical
-- tenant_isolation policy. Context, scope and result rows are insert-only.

-- DEC-RELAY-ROLE: reads every tenant's outbox and may only set published_at. Same attribute checks as V1.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'outbox_relay') THEN
        CREATE ROLE outbox_relay NOLOGIN;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'outbox_relay'
               AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolreplication
                    OR EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member = pg_roles.oid))) THEN
        RAISE EXCEPTION 'comply: role outbox_relay has unexpected attributes';
    END IF;
END
$$;

GRANT USAGE ON SCHEMA comply TO outbox_relay;
GRANT EXECUTE ON FUNCTION comply.current_tenant_id() TO outbox_relay;
GRANT SELECT, UPDATE (published_at) ON comply.outbox_event TO outbox_relay;
CREATE POLICY relay_read ON comply.outbox_event FOR SELECT TO outbox_relay USING (true);
CREATE POLICY relay_publish ON comply.outbox_event FOR UPDATE TO outbox_relay USING (true) WITH CHECK (true);
-- The acceptance fast path marks its own row published (P4a spec §5.1 step 9).
GRANT UPDATE (published_at) ON comply.outbox_event TO api_rw;

-- Decision 20: published_at goes from NULL to a timestamp once; nothing else in a row ever changes.
CREATE FUNCTION comply.check_outbox_publish() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.published_at IS NOT NULL OR NEW.published_at IS NULL
       OR (NEW.tenant_id, NEW.event_id, NEW.event_type, NEW.schema_version, NEW.payload, NEW.created_at)
          IS DISTINCT FROM (OLD.tenant_id, OLD.event_id, OLD.event_type, OLD.schema_version, OLD.payload, OLD.created_at)
    THEN
        RAISE EXCEPTION 'outbox_event may only be published once' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_outbox_publish() FROM PUBLIC;
CREATE TRIGGER outbox_event_publish_once BEFORE UPDATE ON comply.outbox_event
    FOR EACH ROW EXECUTE FUNCTION comply.check_outbox_publish();

-- DATA-13: a change is a new version; rows are never updated or deleted, not even by the owner.
CREATE FUNCTION comply.reject_record_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'comply: % on %.% rejected: the record is immutable', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END
$$;
REVOKE EXECUTE ON FUNCTION comply.reject_record_change() FROM PUBLIC;

CREATE TABLE comply.operating_context_version (
    tenant_id          uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    context_version_id uuid                NOT NULL,
    supersedes         uuid,
    content_hash       comply.content_hash NOT NULL,
    created_at         timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, context_version_id),
    FOREIGN KEY (tenant_id, supersedes) REFERENCES comply.operating_context_version (tenant_id, context_version_id)
);

CREATE TABLE comply.fact_assertion (
    tenant_id          uuid        NOT NULL,
    context_version_id uuid        NOT NULL,
    ordinal            integer     NOT NULL CHECK (ordinal BETWEEN 0 AND 199),
    fact_id            text        NOT NULL,
    fact_version       integer     NOT NULL,
    subject            text        NOT NULL CHECK (subject ~ '^[a-z][a-z0-9_.:-]{0,127}$'),
    value_state        text        NOT NULL CHECK (value_state IN ('KNOWN', 'UNKNOWN', 'ABSENT')),
    value              jsonb       CHECK (jsonb_typeof(value) IN ('boolean', 'string', 'number')
                                          AND octet_length(value::text) <= 1100),
    source             text        NOT NULL CHECK (source IN ('ORGANIZATION', 'THIRD_PARTY_ATTESTATION')),
    method             text        NOT NULL
                                   CHECK (method IN ('DECLARED', 'DOCUMENT_REVIEW', 'SYSTEM_INVENTORY', 'ATTESTATION')),
    observed_at        timestamptz NOT NULL,
    received_at        timestamptz NOT NULL,
    verification       text        NOT NULL CHECK (verification IN ('UNVERIFIED', 'SELF_ATTESTED', 'VERIFIED')),
    verifier_ref       text        CHECK (length(verifier_ref) BETWEEN 1 AND 128),
    evidence_ref       text        CHECK (evidence_ref ~ '^[a-z][a-z0-9+.-]*:[^[:space:]]{1,500}$'),
    late               boolean     NOT NULL,
    PRIMARY KEY (tenant_id, context_version_id, ordinal),
    UNIQUE (tenant_id, context_version_id, fact_id),
    FOREIGN KEY (tenant_id, context_version_id)
        REFERENCES comply.operating_context_version (tenant_id, context_version_id),
    FOREIGN KEY (fact_id, fact_version) REFERENCES comply.fact_definition (fact_id, version),
    CONSTRAINT fact_assertion_value_iff_known CHECK ((value_state = 'KNOWN') = (value IS NOT NULL))
);

CREATE TABLE comply.assessment_scope_version (
    tenant_id          uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    scope_version_id   uuid                NOT NULL,
    context_version_id uuid                NOT NULL,
    supersedes         uuid,
    content_hash       comply.content_hash NOT NULL,
    created_at         timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, scope_version_id),
    FOREIGN KEY (tenant_id, context_version_id)
        REFERENCES comply.operating_context_version (tenant_id, context_version_id),
    FOREIGN KEY (tenant_id, supersedes) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id)
);

CREATE TABLE comply.scope_regulation (
    tenant_id        uuid    NOT NULL,
    scope_version_id uuid    NOT NULL,
    prefix           text    NOT NULL CHECK (prefix ~ '^[a-z0-9][a-z0-9:._()-]{0,199}$'),
    included         boolean NOT NULL,
    PRIMARY KEY (tenant_id, scope_version_id, prefix),
    FOREIGN KEY (tenant_id, scope_version_id) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id)
);

CREATE TABLE comply.scope_item (
    tenant_id        uuid    NOT NULL,
    scope_version_id uuid    NOT NULL,
    ordinal          integer NOT NULL CHECK (ordinal BETWEEN 0 AND 199),
    kind             text    NOT NULL CHECK (kind IN ('ENTITY', 'SYSTEM', 'DATASET', 'PROCESS', 'LOCATION')),
    ref              text    NOT NULL CHECK (ref ~ '^[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}$'),
    included         boolean NOT NULL,
    reason           text    NOT NULL CHECK (length(reason) BETWEEN 1 AND 500),
    PRIMARY KEY (tenant_id, scope_version_id, ordinal),
    UNIQUE (tenant_id, scope_version_id, kind, ref),
    FOREIGN KEY (tenant_id, scope_version_id) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id)
);

CREATE TABLE comply.scan (
    tenant_id          uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    scan_id            uuid                NOT NULL,
    status             text                NOT NULL CHECK (status IN ('ACCEPTED', 'QUEUED', 'EVALUATING',
                           'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING', 'COMPLETED', 'CANCEL_REQUESTED',
                           'CANCELLED', 'FAILED_RETRYABLE', 'FAILED_PERMANENT', 'EXPIRED')),
    version            bigint              NOT NULL CHECK (version >= 0),
    resume_status      text                CHECK (resume_status IN ('ACCEPTED', 'QUEUED', 'EVALUATING',
                           'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING')),
    context_version_id uuid                NOT NULL,
    scope_version_id   uuid                NOT NULL,
    catalog_version_id text                NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    ruleset_version_id text                NOT NULL REFERENCES comply.ruleset_version (ruleset_version_id),
    engine_version     text                NOT NULL CHECK (engine_version ~ '^engine/[1-9][0-9]*$'),
    classifier_version text                CHECK (length(classifier_version) BETWEEN 1 AND 64),
    prompt_version     text                CHECK (length(prompt_version) BETWEEN 1 AND 64),
    model_version      text                CHECK (length(model_version) BETWEEN 1 AND 128),
    fingerprint        comply.content_hash NOT NULL,
    options_hash       comply.content_hash NOT NULL,
    accepted_at        timestamptz         NOT NULL,
    status_changed_at  timestamptz         NOT NULL,
    completed_at       timestamptz,
    failure_code       text                CHECK (failure_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    PRIMARY KEY (tenant_id, scan_id),
    FOREIGN KEY (tenant_id, context_version_id)
        REFERENCES comply.operating_context_version (tenant_id, context_version_id),
    FOREIGN KEY (tenant_id, scope_version_id) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id),
    CONSTRAINT scan_ruleset_bound CHECK (substr(ruleset_version_id, 9) = substr(catalog_version_id, 9)),
    CONSTRAINT scan_resume_iff_retryable CHECK ((status = 'FAILED_RETRYABLE') = (resume_status IS NOT NULL)),
    CONSTRAINT scan_completed_iff_completed_at CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL))
);
CREATE INDEX scan_by_fingerprint ON comply.scan (tenant_id, fingerprint);
CREATE INDEX scan_by_status ON comply.scan (tenant_id, status);

-- SCAN-15: only the umbrella §6.3 moves (decisions 11, 17, 21), a same-status lease takeover in a working state,
-- version + 1 on every update, and pinned columns never change.
CREATE FUNCTION comply.check_scan_update() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    terminal constant text[] := ARRAY['COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED'];
    working  constant text[] := ARRAY['EVALUATING', 'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING'];
    allowed  boolean;
BEGIN
    IF (NEW.tenant_id, NEW.scan_id, NEW.context_version_id, NEW.scope_version_id, NEW.catalog_version_id,
        NEW.ruleset_version_id, NEW.engine_version, NEW.classifier_version, NEW.prompt_version, NEW.model_version,
        NEW.fingerprint, NEW.options_hash, NEW.accepted_at)
       IS DISTINCT FROM
       (OLD.tenant_id, OLD.scan_id, OLD.context_version_id, OLD.scope_version_id, OLD.catalog_version_id,
        OLD.ruleset_version_id, OLD.engine_version, OLD.classifier_version, OLD.prompt_version, OLD.model_version,
        OLD.fingerprint, OLD.options_hash, OLD.accepted_at) THEN
        RAISE EXCEPTION 'scan pinned columns are immutable' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'scan version must increase by one' USING ERRCODE = 'serialization_failure';
    END IF;
    IF OLD.status = ANY (terminal) THEN
        RAISE EXCEPTION 'scan is terminal' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.status = OLD.status THEN
        allowed := OLD.status = ANY (working);
    ELSE
        allowed := (OLD.status, NEW.status) IN (
                       ('ACCEPTED', 'QUEUED'), ('QUEUED', 'EVALUATING'), ('EVALUATING', 'RETRIEVING_EVIDENCE'),
                       ('RETRIEVING_EVIDENCE', 'EXPLAINING'), ('RETRIEVING_EVIDENCE', 'PERSISTING'),
                       ('EXPLAINING', 'PERSISTING'), ('PERSISTING', 'COMPLETED'), ('CANCEL_REQUESTED', 'CANCELLED'),
                       ('ACCEPTED', 'EXPIRED'), ('QUEUED', 'EXPIRED'), ('FAILED_RETRYABLE', 'EXPIRED'))
                   OR (OLD.status <> 'CANCEL_REQUESTED'
                       AND NEW.status IN ('FAILED_RETRYABLE', 'FAILED_PERMANENT', 'CANCEL_REQUESTED'))
                   OR (OLD.status = 'FAILED_RETRYABLE' AND NEW.status = OLD.resume_status);
        IF NEW.status = 'FAILED_RETRYABLE' AND NEW.resume_status IS DISTINCT FROM OLD.status THEN
            allowed := false;
        END IF;
    END IF;
    IF NOT allowed THEN
        RAISE EXCEPTION 'scan transition not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_scan_update() FROM PUBLIC;
CREATE TRIGGER scan_transition BEFORE UPDATE ON comply.scan
    FOR EACH ROW EXECUTE FUNCTION comply.check_scan_update();

-- REL-11 (decision 8): the global active count. Shared, no tenant data; only this trigger writes it.
CREATE TABLE comply.scan_admission (
    singleton    boolean PRIMARY KEY CHECK (singleton),
    active_count integer NOT NULL CHECK (active_count >= 0)
);
INSERT INTO comply.scan_admission (singleton, active_count) VALUES (true, 0);

CREATE FUNCTION comply.track_scan_admission() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, comply
AS $$
DECLARE
    terminal constant text[] := ARRAY['COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED'];
    delta    integer := 0;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT NEW.status = ANY (terminal) THEN
            delta := 1;
        END IF;
    ELSIF NOT OLD.status = ANY (terminal) AND NEW.status = ANY (terminal) THEN
        delta := -1;
    END IF;
    IF delta <> 0 THEN
        UPDATE comply.scan_admission SET active_count = active_count + delta WHERE singleton;
    END IF;
    RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.track_scan_admission() FROM PUBLIC;
CREATE TRIGGER scan_admission_track AFTER INSERT OR UPDATE OF status ON comply.scan
    FOR EACH ROW EXECUTE FUNCTION comply.track_scan_admission();

CREATE TABLE comply.scan_idempotency_key (
    tenant_id       uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    idempotency_key text                NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9._:-]{8,128}$'),
    request_hash    comply.content_hash NOT NULL,
    scan_id         uuid                NOT NULL,
    created_at      timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id)
);

CREATE TABLE comply.scan_result (
    tenant_id                       uuid                NOT NULL,
    scan_id                         uuid                NOT NULL,
    rule_count                      integer             NOT NULL CHECK (rule_count >= 0),
    applicable_count                integer             NOT NULL CHECK (applicable_count >= 0),
    not_applicable_count            integer             NOT NULL CHECK (not_applicable_count >= 0),
    exempt_count                    integer             NOT NULL CHECK (exempt_count >= 0),
    out_of_scope_count              integer             NOT NULL CHECK (out_of_scope_count >= 0),
    requires_more_information_count integer             NOT NULL CHECK (requires_more_information_count >= 0),
    potentially_applicable_count    integer             NOT NULL CHECK (potentially_applicable_count >= 0),
    content_hash                    comply.content_hash NOT NULL,
    evidence_bundle_hash            comply.content_hash NOT NULL,
    engine_version                  text                NOT NULL,
    evaluated_at                    timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, scan_id),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id),
    CONSTRAINT scan_result_counts_sum CHECK (applicable_count + not_applicable_count + exempt_count
        + out_of_scope_count + requires_more_information_count + potentially_applicable_count = rule_count)
);

CREATE TABLE comply.applicability_result (
    tenant_id      uuid                NOT NULL,
    scan_id        uuid                NOT NULL,
    rule_id        uuid                NOT NULL REFERENCES comply.catalog_rule (rule_id),
    predicate_hash comply.content_hash NOT NULL,
    result         text                NOT NULL CHECK (result IN ('APPLICABLE', 'NOT_APPLICABLE', 'EXEMPT',
                       'OUT_OF_SCOPE', 'REQUIRES_MORE_INFORMATION', 'POTENTIALLY_APPLICABLE')),
    value          text                NOT NULL CHECK (value IN ('TRUE', 'FALSE', 'UNKNOWN')),
    review_status  text                NOT NULL CHECK (review_status IN ('NOT_REQUIRED', 'HUMAN_REVIEW')),
    trace          jsonb               NOT NULL CHECK (jsonb_typeof(trace) = 'object'
                                                       AND octet_length(trace::text) <= 65536),
    matched        text[]              NOT NULL,
    unmatched      text[]              NOT NULL,
    facts_used     text[]              NOT NULL,
    missing_facts  text[]              NOT NULL,
    locators       text[]              NOT NULL CHECK (cardinality(locators) >= 1),
    engine_version text                NOT NULL,
    evaluated_at   timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, scan_id, rule_id),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id)
);

-- NFR-07, ARCH-20, DEC-LOCALE: shared derived copy keyed by catalog version + hash of the ordered rule ids. Holds
-- catalog clause bodies only; no tenant column, context, scope or result ever enters it.
CREATE TABLE comply.evidence_bundle (
    catalog_version_id text                NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    rule_set_hash      comply.content_hash NOT NULL,
    bundle_hash        comply.content_hash NOT NULL,
    body               jsonb               NOT NULL CHECK (jsonb_typeof(body) = 'object'),
    created_at         timestamptz         NOT NULL,
    PRIMARY KEY (catalog_version_id, rule_set_hash)
);

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['operating_context_version', 'fact_assertion', 'assessment_scope_version',
                             'scope_regulation', 'scope_item', 'scan', 'scan_idempotency_key', 'scan_result',
                             'applicability_result'] LOOP
        EXECUTE format('ALTER TABLE comply.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE comply.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON comply.%I USING (tenant_id = comply.current_tenant_id()) '
                       'WITH CHECK (tenant_id = comply.current_tenant_id())', t);
    END LOOP;
    FOREACH t IN ARRAY ARRAY['operating_context_version', 'fact_assertion', 'assessment_scope_version',
                             'scope_regulation', 'scope_item'] LOOP
        EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE OR DELETE ON comply.%I '
                       'FOR EACH ROW EXECUTE FUNCTION comply.reject_record_change()', t || '_immutable', t);
    END LOOP;
END
$$;

-- API pool: tenant writes, cancel, lazy expiry and the fast path.
GRANT SELECT, INSERT ON comply.operating_context_version, comply.fact_assertion, comply.assessment_scope_version,
    comply.scope_regulation, comply.scope_item, comply.scan, comply.scan_idempotency_key TO api_rw;
GRANT UPDATE (status, version, resume_status, status_changed_at, completed_at, failure_code) ON comply.scan
    TO api_rw, worker_rw;
GRANT SELECT ON comply.scan_admission TO api_rw, worker_rw;
GRANT SELECT ON comply.scan_result, comply.applicability_result, comply.evidence_bundle TO api_rw;
-- Worker pool: reads the pinned inputs and the published catalog, writes results and the shared bundle.
GRANT SELECT ON comply.operating_context_version, comply.fact_assertion, comply.assessment_scope_version,
    comply.scope_regulation, comply.scope_item, comply.scan TO worker_rw;
GRANT SELECT, INSERT ON comply.scan_result, comply.applicability_result TO worker_rw;
GRANT SELECT, INSERT, DELETE ON comply.evidence_bundle TO worker_rw;
GRANT SELECT ON comply.catalog_version, comply.ruleset_version, comply.current_published, comply.catalog_rule,
    comply.fact_definition, comply.catalog_version_member, comply.normalized_unit TO worker_rw;
```

Check before running: the row comparison `(a, b) IN ((...), ...)` and the `IS DISTINCT FROM` row form are valid PostgreSQL. `UNIQUE (tenant_id, context_version_id, fact_id)` enforces decision 22.

- [ ] **Step 2: Purpose register**

Add one class per new table to `platform/data-dictionary/purpose-register.yaml`. Copy the shape of `tenant_audit_event`. Every column gets `{purpose, missing, unknown, notApplicable, stale}`.

| Class | scope | classification | sensitivity | `dispositionPolicyId` |
|---|---|---|---|---|
| `operating_context_version` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `fact_assertion` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `assessment_scope_version` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `scope_regulation` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `scope_item` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `scan` | TENANT | operational | internal | `POL-TENANT-RESULT` |
| `scan_result` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `applicability_result` | TENANT | tenant-business | confidential | `POL-TENANT-RESULT` |
| `scan_idempotency_key` | TENANT | operational | internal | `POL-OPS-ATTEMPT` |
| `scan_admission` | SHARED | operational | internal | `POL-OPS-ATTEMPT` |
| `evidence_bundle` | SHARED | regulatory | public | `POL-REG-EVIDENCE` |

- Use the classification and sensitivity vocabularies already present in the file. If a value above is not in the vocabulary, use the nearest existing value and note it in the task report.
- The `unknown` behaviour of `fact_assertion.value` is "state UNKNOWN; value is SQL NULL". Its `missing` behaviour is "reject unless state is UNKNOWN or ABSENT".
- Add `rule_count`, `active_tenant`, `active_global` and `published_count` to the register's `logAttributes`.

- [ ] **Step 3: Update the exact-list tests (PROC-04)**

- `SchemaIT`:
  - `SHARED_TABLES` gains `scan_admission` and `evidence_bundle`.
  - `GROUP_ROLES` gains `outbox_relay`.
  - The migration list becomes `"1".."9"`.
  - Line 140, decision 7: replace "exactly one policy per tenant table" with two assertions. First, every tenant table has exactly one policy whose roles are `{public}`, named `tenant_isolation`, with the canonical `USING` and `WITH CHECK`. Second, the set of policies with roles other than `{public}` is exactly `{outbox_event.relay_read (SELECT, {outbox_relay}, true), outbox_event.relay_publish (UPDATE, {outbox_relay}, true, true)}`.
- `PostgresTestDatabase.GROUP_ROLES` gains `outbox_relay`.
- `PurposeRegisterIT` log allow-list: add `rule_count`, `active_tenant`, `active_global`, `published_count`.
- `ApiInfoIT:54` and `ApiRuntimeIT:119`: `"8"` becomes `"9"`.

- [ ] **Step 4: Write the database guard ITs**

`ScanTablesIT` (each test runs as the named role through `PostgresTestDatabase`; tenants A and B are seeded):

| Test | Tags | Asserts |
|---|---|---|
| `DATA13_contextAndScopeRowsCannotBeUpdatedOrDeleted` | DATA-13 | As `api_rw`, `UPDATE` and `DELETE` on each of the 5 context and scope tables fail with SQLSTATE `42501`. As the owner, the same statements fail with the trigger message "the record is immutable". |
| `SCAN15_theDatabaseRefusesIllegalMovesAndStaleVersions` | SCAN-15 | As `worker_rw`, every move `ScanState.allowed` permits (umbrella §6.3 plus decisions 11, 17 and 21) succeeds with `version + 1`. `QUEUED → COMPLETED`, `COMPLETED → QUEUED`, `CANCEL_REQUESTED → FAILED_RETRYABLE` and `FAILED_RETRYABLE → EVALUATING` (when `resume_status` is `PERSISTING`) each fail with `42501`. A version + 2 fails with `40001`. Changing `fingerprint` fails. A same-status bump in `EVALUATING` succeeds; one in `QUEUED` fails. |
| `REL11_theAdmissionCounterFollowsScanStatusAndApiCannotWriteIt` | REL-11 | Insert 3 scans: count 3. Move one to `COMPLETED` through the legal chain: 2. Move one to `FAILED_RETRYABLE`: still 2. `UPDATE comply.scan_admission` as `api_rw` fails with `42501`. |
| `INV02_aScanCannotReferenceAnUnpublishedRuleset` | INV-02 | Inserting a scan with `ruleset_version_id` `ruleset_2099_01_01_1` fails with a foreign-key violation (`23503`). Inserting with a mismatched catalog/ruleset pair fails with `23514`. |
| `AC15_SEC08_otherTenantsRowsAreInvisibleInEveryNewTable` | AC-15, SEC-08 | For each of the 9 tenant tables: a row inserted for A is invisible under B's context (count 0), and inserting a row for A under B's context fails with `42501` (WITH CHECK). |
| `NFR07_ARCH20_theEvidenceBundleTableHasNoTenantColumn` | NFR-07, ARCH-20 | `information_schema.columns` for `evidence_bundle` is exactly `{catalog_version_id, rule_set_hash, bundle_hash, body, created_at}`. `evidence_bundle` and `scan_admission` have no RLS and no policy. |

`OutboxRelayRoleIT`:

| Test | Tags | Asserts |
|---|---|---|
| `DECRELAYROLE_SEC03_theRelayRoleReadsEveryTenantsOutboxAndCanOnlySetPublishedAt` | DEC-RELAY-ROLE, SEC-03 | As `outbox_relay` with no tenant set: sees A's and B's unpublished rows. Sets `published_at` on one. A second `UPDATE` of `published_at` fails with "published once". `UPDATE payload` fails with `42501`. `INSERT` and `DELETE` fail with `42501`. `SELECT` on `scan`, `tenant`, `fact_assertion`, `tenant_audit_event` and `catalog_rule` each fail with `42501`. `pg_roles` shows `outbox_relay` with `rolcanlogin`, `rolsuper` and `rolbypassrls` all false. |
| `DECRELAYROLE_theApiCanPublishItsOwnRowOnceAndNeverAnotherTenants` | DEC-RELAY-ROLE | As `api_rw` under A: sets `published_at` on A's row; B's row is not updated (0 rows); a second update of A's row fails. |

- [ ] **Step 5: Run the ITs**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='ScanTablesIT,OutboxRelayRoleIT,SchemaIT,PurposeRegisterIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 6: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS.

```bash
git add platform/comply-adapters/src/main/resources/db/migration/V9__scan_path.sql platform/data-dictionary/purpose-register.yaml platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java
git commit -m "Add the V9 scan path schema, the outbox relay role and the scan database guards"
```

Before committing, run `git status --short` and stage only the paths listed. The lock files and `.claude/settings.json` must not appear in the staged set.

---

## Task 3: The evaluator (DEC-AST, DEC-SCOPE-SEL)

Pure `rules.domain` code. No I/O, no clock, no randomness.

**Files** (under `platform/comply-core/src/main/java/io/github/mjh5153/comply/rules/domain/`):
- Create: `FactValue.java`, `Kleene.java`, `TraceNode.java`, `Evaluation.java`, `ScopeSelection.java`, `PredicateEvaluator.java`, `ApplicabilityStatus.java`, `ReviewStatus.java`, `PublishedRule.java`, `RuleOutcome.java`, `ApplicabilityMapper.java`
- Create tests (under `platform/comply-core/src/test/java/io/github/mjh5153/comply/rules/domain/`): `PredicateEvaluatorTest.java`, `PredicateEvaluatorPropertyTest.java`, `ScopeSelectionTest.java`, `ApplicabilityMapperTest.java`

**Interfaces:**
- Consumes: `Predicate` (sealed, P3b), `ContentHash`.
- Produces:
  - `FactValue.known(Object)`, `FactValue.UNKNOWN`, `FactValue.ABSENT`;
  - `Kleene {TRUE, FALSE, UNKNOWN}` with `and`, `or`, `not`;
  - `TraceNode(String path, String op, Kleene value, List<String> factsRead, List<TraceNode> children)`;
  - `Evaluation(Kleene body, Kleene unless, Kleene effective, TraceNode trace, List<String> factsUsed, List<String> missingFacts, List<String> matched, List<String> unmatched)`;
  - `ScopeSelection(List<String> included, List<String> excluded)` with `selects(String)`;
  - `PredicateEvaluator.ENGINE_VERSION`, `PredicateEvaluator.evaluate(Predicate, Map<String, FactValue>, ScopeSelection)`;
  - `ApplicabilityStatus` (6 values), `ReviewStatus {NOT_REQUIRED, HUMAN_REVIEW}`;
  - `PublishedRule(UUID ruleId, String unitLocator, Predicate predicate, ContentHash predicateHash, List<String> supportingLocators)`;
  - `RuleOutcome`, shown below;
  - `ApplicabilityMapper.map(PublishedRule, Map<String, FactValue>, ScopeSelection, Set<String> provisionalFacts, Instant evaluatedAt)` and `ApplicabilityMapper.onDecidingPath(Predicate, Map<String, FactValue>, ScopeSelection, String fact)`.

- [ ] **Step 1: Write the failing tests**

```java
// PredicateEvaluatorTest.java
class PredicateEvaluatorTest {
    private static final ScopeSelection HIPAA = new ScopeSelection(List.of("hipaa"), List.of());

    private static Predicate eq(String fact, Object v) { return new Predicate.FactEquals(fact, v); }

    private static Kleene run(Predicate p, Map<String, FactValue> facts) {
        return PredicateEvaluator.evaluate(p, facts, HIPAA).effective();
    }

    @Test
    @Tag("DEC-AST")
    void DECAST_everyNodeFollowsTheKleeneTable() {
        Map<String, FactValue> f = Map.of("a.t", FactValue.known(true), "a.f", FactValue.known(false),
                "a.u", FactValue.UNKNOWN);
        Predicate t = eq("a.t", true), fa = eq("a.f", true), u = eq("a.u", true), missing = eq("a.none", true);
        Kleene[][] and = {
                {run(new Predicate.All(List.of(t, t)), f), Kleene.TRUE},
                {run(new Predicate.All(List.of(t, fa)), f), Kleene.FALSE},
                {run(new Predicate.All(List.of(t, u)), f), Kleene.UNKNOWN},
                {run(new Predicate.All(List.of(fa, u)), f), Kleene.FALSE},
                {run(new Predicate.Any(List.of(fa, fa)), f), Kleene.FALSE},
                {run(new Predicate.Any(List.of(t, u)), f), Kleene.TRUE},
                {run(new Predicate.Any(List.of(fa, u)), f), Kleene.UNKNOWN},
                {run(new Predicate.Not(u), f), Kleene.UNKNOWN},
                {run(new Predicate.Not(t), f), Kleene.FALSE},
                {run(missing, f), Kleene.UNKNOWN}};
        for (Kleene[] row : and) {
            assertThat(row[0]).isEqualTo(row[1]);
        }
        assertThat(run(new Predicate.FactExists("a.t"), f)).isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.FactExists("a.x"), Map.of("a.x", FactValue.ABSENT))).isEqualTo(Kleene.FALSE);
        assertThat(run(new Predicate.FactExists("a.none"), f)).isEqualTo(Kleene.UNKNOWN);
        assertThat(run(new Predicate.FactExists("a.u"), f)).isEqualTo(Kleene.UNKNOWN);
        assertThat(run(eq("a.x", true), Map.of("a.x", FactValue.ABSENT))).isEqualTo(Kleene.FALSE);
        assertThat(run(new Predicate.FactIn("a.s", List.of("X", "Y")), Map.of("a.s", FactValue.known("Y"))))
                .isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.FactIn("a.s", List.of("X")), Map.of("a.s", FactValue.known("Y"))))
                .isEqualTo(Kleene.FALSE);
        assertThat(run(new Predicate.FactAtLeast("a.n", new BigDecimal("50")),
                Map.of("a.n", FactValue.known(new BigDecimal("50.0"))))).isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.FactAtLeast("a.n", new BigDecimal("50")),
                Map.of("a.n", FactValue.known(new BigDecimal("49"))))).isEqualTo(Kleene.FALSE);
        assertThat(run(eq("a.n", new BigDecimal("2.0")), Map.of("a.n", FactValue.known(new BigDecimal("2")))))
                .isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.ScopeIncludes("hipaa:164.502"), f)).isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.ScopeIncludes("nist:ac-2"), f)).isEqualTo(Kleene.FALSE);
        // Decision 1: an exception is neutral in the body; a TRUE unless makes the effective value FALSE.
        Evaluation ex = PredicateEvaluator.evaluate(
                new Predicate.All(List.of(t, new Predicate.ExceptionClause("hipaa:164.502(b)", t))), f, HIPAA);
        assertThat(ex.body()).isEqualTo(Kleene.TRUE);
        assertThat(ex.unless()).isEqualTo(Kleene.TRUE);
        assertThat(ex.effective()).isEqualTo(Kleene.FALSE);
        Evaluation exUnknown = PredicateEvaluator.evaluate(
                new Predicate.All(List.of(t, new Predicate.ExceptionClause("hipaa:x", u))), f, HIPAA);
        assertThat(exUnknown.effective()).isEqualTo(Kleene.UNKNOWN);
    }

    @Test
    @Tag("FR-11")
    @Tag("INV-08")
    void FR11_INV08_aTraceRecordsEveryNodeItsValueAndTheFactsItRead() {
        Predicate p = new Predicate.All(List.of(eq("hipaa.covered_entity", true),
                new Predicate.Not(new Predicate.FactExists("hipaa.workforce_size"))));
        Evaluation e = PredicateEvaluator.evaluate(p, Map.of("hipaa.covered_entity", FactValue.known(true)), HIPAA);
        assertThat(e.trace().path()).isEqualTo("$");
        assertThat(e.trace().op()).isEqualTo("all");
        assertThat(e.trace().children()).extracting(TraceNode::path).containsExactly("$.of[0]", "$.of[1]");
        assertThat(e.trace().children().get(0).factsRead()).containsExactly("hipaa.covered_entity");
        assertThat(e.trace().children().get(1).children().get(0).path()).isEqualTo("$.of[1].of");
        assertThat(e.trace().children().get(1).children().get(0).value()).isEqualTo(Kleene.UNKNOWN);
        assertThat(e.factsUsed()).containsExactly("hipaa.covered_entity", "hipaa.workforce_size");
        assertThat(e.missingFacts()).containsExactly("hipaa.workforce_size");
        assertThat(e.matched()).containsExactly("$.of[0]");
        assertThat(e.unmatched()).isEmpty();
        assertThat(PredicateEvaluator.evaluate(p, Map.of("hipaa.covered_entity", FactValue.known(true)), HIPAA))
                .isEqualTo(e);
    }
}
```

```java
// ScopeSelectionTest.java
class ScopeSelectionTest {
    @Test
    @Tag("DEC-SCOPE-SEL")
    void DECSCOPESEL_aLocatorIsSelectedByAnIncludedPrefixAndNoExcludedPrefix() {
        ScopeSelection s = new ScopeSelection(List.of("hipaa", "nist-800-53r5:ac-"),
                List.of("hipaa:164.502(b)"));
        assertThat(s.selects("hipaa")).isTrue();
        assertThat(s.selects("hipaa:164.502")).isTrue();
        assertThat(s.selects("hipaa.privacy")).isTrue();
        assertThat(s.selects("hipaa/164")).isTrue();
        assertThat(s.selects("hipaa-2013")).isTrue();
        assertThat(s.selects("hipaa(a)")).isTrue();
        assertThat(s.selects("hipaax:1")).isFalse();
        assertThat(s.selects("nist-800-53r5:ac-2")).isTrue();
        assertThat(s.selects("nist-800-53r5:au-2")).isFalse();
        assertThat(s.selects("hipaa:164.502(b)")).isFalse();
        assertThat(s.selects("hipaa:164.502(b)(1)")).isFalse();
        assertThat(s.selects("hipaa:164.502(a)")).isTrue();
        assertThat(new ScopeSelection(List.of(), List.of()).selects("hipaa")).isFalse();
    }
}
```

```java
// ApplicabilityMapperTest.java
class ApplicabilityMapperTest {
    private static final Instant AT = Instant.parse("2026-11-28T12:00:00Z");
    private static final ScopeSelection HIPAA = new ScopeSelection(List.of("hipaa"), List.of());
    private static final ContentHash H = ContentHash.of("p".getBytes(StandardCharsets.UTF_8));

    private static PublishedRule rule(String locator, Predicate p) {
        return new PublishedRule(UUID.fromString("00000000-0000-0000-0000-000000000001"), locator, p, H,
                List.of(locator));
    }

    private static Predicate eq(String fact, Object v) { return new Predicate.FactEquals(fact, v); }

    private static ApplicabilityStatus status(Predicate p, Map<String, FactValue> facts) {
        return ApplicabilityMapper.map(rule("hipaa:164.502", p), facts, HIPAA, Set.of(), AT).status();
    }

    @Test
    @Tag("DOM-03")
    @Tag("AC-09")
    void DOM03_AC09_theEngineJoinsContextScopeAndRules() {
        Predicate p = new Predicate.All(List.of(eq("hipaa.covered_entity", true),
                new Predicate.ScopeIncludes("hipaa:164.502")));
        assertThat(status(p, Map.of("hipaa.covered_entity", FactValue.known(true))))
                .isEqualTo(ApplicabilityStatus.APPLICABLE);
        assertThat(status(p, Map.of("hipaa.covered_entity", FactValue.known(false))))
                .isEqualTo(ApplicabilityStatus.NOT_APPLICABLE);
        assertThat(status(new Predicate.All(List.of(eq("hipaa.covered_entity", true),
                new Predicate.ExceptionClause("hipaa:164.502(b)", eq("hipaa.business_associate", true)))),
                Map.of("hipaa.covered_entity", FactValue.known(true),
                        "hipaa.business_associate", FactValue.known(true))))
                .isEqualTo(ApplicabilityStatus.EXEMPT);
    }

    @Test
    @Tag("DEC-SCOPE-SEL")
    @Tag("INV-09")
    void DECSCOPESEL_INV09_anUnselectedRuleIsOutOfScope() {
        RuleOutcome o = ApplicabilityMapper.map(rule("nist-800-53r5:ac-2", eq("nist.system_in_scope", true)),
                Map.of(), HIPAA, Set.of(), AT);
        assertThat(o.status()).isEqualTo(ApplicabilityStatus.OUT_OF_SCOPE);
        assertThat(o.reviewStatus()).isEqualTo(ReviewStatus.NOT_REQUIRED);
    }

    @Test
    @Tag("INV-09")
    @Tag("SCAN-18")
    void INV09_SCAN18_missingFactsGiveRequiresMoreInformationOrPotentiallyApplicable() {
        // Each missing fact alone can decide: all(f1, f2) with both missing.
        Predicate both = new Predicate.All(List.of(eq("a.f1", true), eq("a.f2", true)));
        assertThat(status(both, Map.of())).isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        // f1 alone cannot decide any(all(f1, f2), f3).
        Predicate nested = new Predicate.Any(List.of(both, eq("a.f3", true)));
        assertThat(ApplicabilityMapper.onDecidingPath(nested, Map.of(), HIPAA, "a.f1")).isFalse();
        assertThat(status(nested, Map.of())).isEqualTo(ApplicabilityStatus.POTENTIALLY_APPLICABLE);
        // An asserted-UNKNOWN fact is missing exactly like an unasserted one.
        assertThat(status(eq("a.f1", true), Map.of("a.f1", FactValue.UNKNOWN)))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        // A missing fact never yields APPLICABLE or NOT_APPLICABLE when it is on the deciding path.
        assertThat(status(new Predicate.FactIn("a.s", List.of("X")), Map.of()))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        assertThat(status(new Predicate.FactAtLeast("a.n", BigDecimal.TEN), Map.of()))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        assertThat(status(new Predicate.FactExists("a.x"), Map.of()))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
    }

    @Test
    @Tag("SCAN-18")
    void SCAN18_theSixResultValuesAreTheOnlyValues() {
        assertThat(ApplicabilityStatus.values()).extracting(Enum::name).containsExactly("APPLICABLE",
                "NOT_APPLICABLE", "EXEMPT", "OUT_OF_SCOPE", "REQUIRES_MORE_INFORMATION", "POTENTIALLY_APPLICABLE");
    }

    @Test
    @Tag("SCAN-19")
    void SCAN19_matchedAndUnmatchedPredicatesAreListedByNodePath() {
        RuleOutcome o = ApplicabilityMapper.map(rule("hipaa:1", new Predicate.Any(List.of(eq("a.t", true),
                eq("a.f", true), eq("a.m", true)))), Map.of("a.t", FactValue.known(true),
                "a.f", FactValue.known(false)), HIPAA, Set.of(), AT);
        assertThat(o.matched()).containsExactly("$.of[0]");
        assertThat(o.unmatched()).containsExactly("$.of[1]");
        assertThat(o.missingFacts()).containsExactly("a.m");
        assertThat(o.factsUsed()).containsExactly("a.f", "a.m", "a.t");
        assertThat(o.locators()).containsExactly("hipaa:1");
    }

    @Test
    @Tag("SCAN-20")
    void SCAN20_everyOutcomeCarriesEvaluatedAtAndEngineVersion() {
        RuleOutcome o = ApplicabilityMapper.map(rule("hipaa:1", eq("a.t", true)), Map.of(), HIPAA, Set.of(), AT);
        assertThat(o.evaluatedAt()).isEqualTo(AT);
        assertThat(o.engineVersion()).isEqualTo("engine/1").isEqualTo(PredicateEvaluator.ENGINE_VERSION);
        assertThat(o.predicateHash()).isEqualTo(H);
    }

    @Test
    @Tag("SCAN-21")
    void SCAN21_uncertainOrProvisionalResultsNeedHumanReview() {
        Map<String, FactValue> known = Map.of("hipaa.covered_entity", FactValue.known(true));
        Predicate p = eq("hipaa.covered_entity", true);
        assertThat(ApplicabilityMapper.map(rule("hipaa:1", p), known, HIPAA, Set.of(), AT).reviewStatus())
                .isEqualTo(ReviewStatus.NOT_REQUIRED);
        assertThat(ApplicabilityMapper.map(rule("hipaa:1", p), known, HIPAA, Set.of("hipaa.covered_entity"), AT)
                .reviewStatus()).isEqualTo(ReviewStatus.HUMAN_REVIEW);
        assertThat(ApplicabilityMapper.map(rule("hipaa:1", p), Map.of(), HIPAA, Set.of(), AT).reviewStatus())
                .isEqualTo(ReviewStatus.HUMAN_REVIEW);
    }
}
```

`PredicateEvaluatorPropertyTest`: a seeded generator, with no jqwik. Seeds are `0..499`, each a `new Random(seed)`. `gen(random, depth)` builds a predicate up to depth 4 over these facts:
- `p.b0`, `p.b1`, `p.b2` (Boolean);
- `p.s` (String in {"X", "Y", "Z"});
- `p.n` (BigDecimal 0..20).

`facts(random)` assigns each fact one of: not asserted, `UNKNOWN`, `ABSENT`, or a random known value of its type. `scope.includes` uses `hipaa:1` (selected) or `nist:1` (not selected).

```java
    @Test
    @Tag("TEST-03")
    void TEST03_evaluationIsDeterministicAndKleeneLawsHold() {
        for (int seed = 0; seed < 500; seed++) {
            Random r = new Random(seed);
            Predicate a = gen(r, 4, false), b = gen(r, 4, false);
            Map<String, FactValue> f = facts(r);
            Evaluation once = PredicateEvaluator.evaluate(a, f, SCOPE);
            assertThat(PredicateEvaluator.evaluate(a, new TreeMap<>(f), SCOPE)).isEqualTo(once);
            Kleene va = body(a, f), vb = body(b, f);
            assertThat(body(new Predicate.All(List.of(a, b)), f)).isEqualTo(va.and(vb))
                    .isEqualTo(body(new Predicate.All(List.of(b, a)), f));
            assertThat(body(new Predicate.Any(List.of(a, b)), f)).isEqualTo(va.or(vb));
            assertThat(body(new Predicate.Not(new Predicate.Not(a)), f)).isEqualTo(va);
            assertThat(body(new Predicate.Not(new Predicate.All(List.of(a, b))), f))
                    .isEqualTo(body(new Predicate.Any(List.of(new Predicate.Not(a), new Predicate.Not(b))), f));
        }
    }

    @Test
    @Tag("TEST-03")
    void TEST03_assertingAMissingFactNeverFlipsAKnownRoot() {
        for (int seed = 0; seed < 500; seed++) {
            Random r = new Random(seed);
            Predicate p = gen(r, 4, true);
            Map<String, FactValue> f = facts(r);
            Evaluation e = PredicateEvaluator.evaluate(p, f, SCOPE);
            if (e.effective() == Kleene.UNKNOWN) {
                continue;
            }
            for (String missing : e.missingFacts()) {
                for (FactValue candidate : List.of(FactValue.ABSENT, FactValue.known(true), FactValue.known(false),
                        FactValue.known("X"), FactValue.known("Q"), FactValue.known(BigDecimal.ZERO),
                        FactValue.known(new BigDecimal("20")))) {
                    Map<String, FactValue> more = new HashMap<>(f);
                    more.put(missing, candidate);
                    assertThat(PredicateEvaluator.evaluate(p, more, SCOPE).effective()).isEqualTo(e.effective());
                }
            }
        }
    }
```

`body(p, f)` is `PredicateEvaluator.evaluate(p, f, SCOPE).body()`. The generator never emits `exception` inside the laws test, because an exception is neutral in the body. The generator for the second test does emit it, so that monotonicity is also checked through `unless`. `gen(r, depth, withExceptions)` takes the flag.

- [ ] **Step 2: Run them and see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='PredicateEvaluatorTest,PredicateEvaluatorPropertyTest,ScopeSelectionTest,ApplicabilityMapperTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (the types do not exist).

- [ ] **Step 3: Implement**

```java
// FactValue.java
/** A context assertion's value: known, asserted unknown, or asserted absent. A fact with no assertion is a missing key. */
@Implements({"DEC-AST", "INV-09"})
public sealed interface FactValue permits FactValue.Known, FactValue.Unknown, FactValue.Absent {
    FactValue UNKNOWN = new Unknown();
    FactValue ABSENT = new Absent();

    static FactValue known(Object value) {
        return new Known(value);
    }

    /** value is a Boolean, a String or a BigDecimal, as in {@link Predicate.FactEquals}. */
    record Known(Object value) implements FactValue {
        public Known {
            if (!(value instanceof Boolean || value instanceof String || value instanceof BigDecimal)) {
                throw new IllegalArgumentException("value must be a boolean, string or number");
            }
        }
    }

    record Unknown() implements FactValue {
    }

    record Absent() implements FactValue {
    }
}

// Kleene.java
/** Strong Kleene three-valued logic (DEC-AST). */
@Implements({"DEC-AST"})
public enum Kleene {
    TRUE, FALSE, UNKNOWN;

    public static Kleene of(boolean value) {
        return value ? TRUE : FALSE;
    }

    public Kleene and(Kleene other) {
        if (this == FALSE || other == FALSE) {
            return FALSE;
        }
        return this == TRUE && other == TRUE ? TRUE : UNKNOWN;
    }

    public Kleene or(Kleene other) {
        if (this == TRUE || other == TRUE) {
            return TRUE;
        }
        return this == FALSE && other == FALSE ? FALSE : UNKNOWN;
    }

    public Kleene not() {
        return this == UNKNOWN ? UNKNOWN : (this == TRUE ? FALSE : TRUE);
    }
}

// TraceNode.java
/** One evaluated node: JSON-path-like position, op name, value, facts the node itself read, children in order. */
@Implements({"INV-08", "FR-11"})
public record TraceNode(String path, String op, Kleene value, List<String> factsRead, List<TraceNode> children) {
    public TraceNode {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(value, "value");
        factsRead = List.copyOf(factsRead);
        children = List.copyOf(children);
    }
}

// Evaluation.java
/**
 * body: the tree with exception nodes neutral (TRUE); unless: OR of every exception's unless (FALSE when none);
 * effective: body AND NOT unless (decision 1). Lists are sorted (facts) or in tree order (paths).
 */
@Implements({"INV-08", "DEC-AST"})
public record Evaluation(Kleene body, Kleene unless, Kleene effective, TraceNode trace, List<String> factsUsed,
                         List<String> missingFacts, List<String> matched, List<String> unmatched) {
    public Evaluation {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(unless, "unless");
        Objects.requireNonNull(effective, "effective");
        Objects.requireNonNull(trace, "trace");
        factsUsed = List.copyOf(factsUsed);
        missingFacts = List.copyOf(missingFacts);
        matched = List.copyOf(matched);
        unmatched = List.copyOf(unmatched);
    }
}

// ScopeSelection.java
/** DEC-SCOPE-SEL: regulation-prefix selection. Never UNKNOWN. */
@Implements({"DEC-SCOPE-SEL", "CTX-03"})
public record ScopeSelection(List<String> included, List<String> excluded) {
    private static final String BOUNDARY = ":./-(";

    public ScopeSelection {
        included = List.copyOf(included);
        excluded = List.copyOf(excluded);
    }

    public boolean selects(String locator) {
        return included.stream().anyMatch(p -> under(locator, p)) && excluded.stream().noneMatch(p -> under(locator, p));
    }

    static boolean under(String locator, String prefix) {
        if (locator.equals(prefix)) {
            return true;
        }
        if (!locator.startsWith(prefix) || prefix.isEmpty()) {
            return false;
        }
        return BOUNDARY.indexOf(prefix.charAt(prefix.length() - 1)) >= 0
                || BOUNDARY.indexOf(locator.charAt(prefix.length())) >= 0;
    }
}

// PredicateEvaluator.java
/** Pure, deterministic evaluation of predicate/1 (DEC-AST). Every child is evaluated; there is no short-circuit. */
@Implements({"DEC-AST", "FR-11", "INV-08", "DOM-03", "TEST-03"})
public final class PredicateEvaluator {
    public static final String ENGINE_VERSION = "engine/1";

    private PredicateEvaluator() {
    }

    public static Evaluation evaluate(Predicate root, Map<String, FactValue> facts, ScopeSelection scope) {
        Walk walk = new Walk(facts, scope);
        TraceNode trace = walk.node(root, "$");
        Kleene unless = Kleene.FALSE;
        for (Kleene u : walk.unless) {
            unless = unless.or(u);
        }
        return new Evaluation(trace.value(), unless, trace.value().and(unless.not()), trace,
                List.copyOf(walk.used), List.copyOf(walk.missing), walk.matched, walk.unmatched);
    }

    private static final class Walk {
        private final Map<String, FactValue> facts;
        private final ScopeSelection scope;
        private final List<Kleene> unless = new ArrayList<>();
        private final TreeSet<String> used = new TreeSet<>();
        private final TreeSet<String> missing = new TreeSet<>();
        private final List<String> matched = new ArrayList<>();
        private final List<String> unmatched = new ArrayList<>();

        Walk(Map<String, FactValue> facts, ScopeSelection scope) {
            this.facts = facts;
            this.scope = scope;
        }

        TraceNode node(Predicate p, String path) {
            if (p instanceof Predicate.All all) {
                List<TraceNode> kids = children(all.of(), path);
                Kleene v = Kleene.TRUE;
                for (TraceNode k : kids) {
                    v = v.and(k.value());
                }
                return new TraceNode(path, "all", v, List.of(), kids);
            }
            if (p instanceof Predicate.Any any) {
                List<TraceNode> kids = children(any.of(), path);
                Kleene v = Kleene.FALSE;
                for (TraceNode k : kids) {
                    v = v.or(k.value());
                }
                return new TraceNode(path, "any", v, List.of(), kids);
            }
            if (p instanceof Predicate.Not not) {
                TraceNode kid = node(not.of(), path + ".of");
                return new TraceNode(path, "not", kid.value().not(), List.of(), List.of(kid));
            }
            if (p instanceof Predicate.ExceptionClause ex) {
                TraceNode kid = node(ex.unless(), path + ".unless");
                unless.add(kid.value());
                return new TraceNode(path, "exception", Kleene.TRUE, List.of(), List.of(kid));
            }
            if (p instanceof Predicate.ScopeIncludes s) {
                return leaf(path, "scope.includes", Kleene.of(scope.selects(s.locator())), List.of());
            }
            if (p instanceof Predicate.FactEquals e) {
                FactValue v = read(e.fact());
                return leaf(path, "fact.equals", compare(v, k -> same(k, e.value())), List.of(e.fact()));
            }
            if (p instanceof Predicate.FactIn in) {
                FactValue v = read(in.fact());
                return leaf(path, "fact.in", compare(v, k -> k instanceof String s && in.values().contains(s)),
                        List.of(in.fact()));
            }
            if (p instanceof Predicate.FactAtLeast at) {
                FactValue v = read(at.fact());
                return leaf(path, "fact.atLeast",
                        compare(v, k -> k instanceof BigDecimal d && d.compareTo(at.min()) >= 0), List.of(at.fact()));
            }
            if (p instanceof Predicate.FactExists ex) {
                FactValue v = read(ex.fact());
                return leaf(path, "fact.exists", compare(v, k -> true), List.of(ex.fact()));
            }
            throw new IllegalArgumentException("unknown predicate node " + p.getClass().getSimpleName());
        }

        private List<TraceNode> children(List<Predicate> of, String path) {
            List<TraceNode> kids = new ArrayList<>(of.size());
            for (int i = 0; i < of.size(); i++) {
                kids.add(node(of.get(i), path + ".of[" + i + "]"));
            }
            return kids;
        }

        private TraceNode leaf(String path, String op, Kleene v, List<String> read) {
            if (v == Kleene.TRUE) {
                matched.add(path);
            } else if (v == Kleene.FALSE) {
                unmatched.add(path);
            }
            return new TraceNode(path, op, v, read, List.of());
        }

        private FactValue read(String fact) {
            used.add(fact);
            FactValue v = facts.get(fact);
            if (v == null || v instanceof FactValue.Unknown) {
                missing.add(fact);
                return FactValue.UNKNOWN;
            }
            return v;
        }

        private static Kleene compare(FactValue v, java.util.function.Predicate<Object> test) {
            if (v instanceof FactValue.Known k) {
                return Kleene.of(test.test(k.value()));
            }
            return v instanceof FactValue.Absent ? Kleene.FALSE : Kleene.UNKNOWN;
        }

        private static boolean same(Object known, Object expected) {
            if (known instanceof BigDecimal a && expected instanceof BigDecimal b) {
                return a.compareTo(b) == 0;
            }
            return known.equals(expected);
        }
    }
}

// ApplicabilityStatus.java
@Implements({"SCAN-18", "INV-09"})
public enum ApplicabilityStatus {
    APPLICABLE, NOT_APPLICABLE, EXEMPT, OUT_OF_SCOPE, REQUIRES_MORE_INFORMATION, POTENTIALLY_APPLICABLE
}

// ReviewStatus.java
@Implements({"SCAN-21"})
public enum ReviewStatus { NOT_REQUIRED, HUMAN_REVIEW }

// PublishedRule.java
/** A catalog_rule of a published ruleset, as the engine reads it. */
@Implements({"DOM-03"})
public record PublishedRule(UUID ruleId, String unitLocator, Predicate predicate, ContentHash predicateHash,
                            List<String> supportingLocators) {
    public PublishedRule {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicate, "predicate");
        Objects.requireNonNull(predicateHash, "predicateHash");
        supportingLocators = List.copyOf(supportingLocators);
    }
}

// RuleOutcome.java
/** The per-rule record of spec §6 (SCAN-19, SCAN-20). locators: the unit locator, then supporting locators. */
@Implements({"SCAN-19", "SCAN-20", "FR-11"})
public record RuleOutcome(UUID ruleId, ContentHash predicateHash, ApplicabilityStatus status, Kleene value,
                          ReviewStatus reviewStatus, TraceNode trace, List<String> matched, List<String> unmatched,
                          List<String> factsUsed, List<String> missingFacts, List<String> locators,
                          Instant evaluatedAt, String engineVersion) {
    public RuleOutcome {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(predicateHash, "predicateHash");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(reviewStatus, "reviewStatus");
        Objects.requireNonNull(trace, "trace");
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        Objects.requireNonNull(engineVersion, "engineVersion");
        matched = List.copyOf(matched);
        unmatched = List.copyOf(unmatched);
        factsUsed = List.copyOf(factsUsed);
        missingFacts = List.copyOf(missingFacts);
        locators = List.copyOf(locators);
    }
}

// ApplicabilityMapper.java
/** Spec §6 result mapping and the deciding-path algorithm (decision 2). */
@Implements({"DOM-03", "AC-09", "INV-09", "SCAN-18", "SCAN-21", "DEC-SCOPE-SEL"})
public final class ApplicabilityMapper {
    /** A String no fact.in or fact.equals can name: a fact's value "other than every listed one". */
    static final String OTHER = "\u0000other";

    private ApplicabilityMapper() {
    }

    public static RuleOutcome map(PublishedRule rule, Map<String, FactValue> facts, ScopeSelection scope,
                                  Set<String> provisionalFacts, Instant evaluatedAt) {
        Evaluation e = PredicateEvaluator.evaluate(rule.predicate(), facts, scope);
        ApplicabilityStatus status = status(rule, e, facts, scope);
        boolean provisional = e.factsUsed().stream().anyMatch(provisionalFacts::contains);
        ReviewStatus review = status == ApplicabilityStatus.REQUIRES_MORE_INFORMATION
                || status == ApplicabilityStatus.POTENTIALLY_APPLICABLE
                || (status != ApplicabilityStatus.OUT_OF_SCOPE && provisional)
                ? ReviewStatus.HUMAN_REVIEW : ReviewStatus.NOT_REQUIRED;
        List<String> locators = new ArrayList<>();
        locators.add(rule.unitLocator());
        for (String l : rule.supportingLocators()) {
            if (!locators.contains(l)) {
                locators.add(l);
            }
        }
        return new RuleOutcome(rule.ruleId(), rule.predicateHash(), status, e.effective(), review, e.trace(),
                e.matched(), e.unmatched(), e.factsUsed(), e.missingFacts(), locators, evaluatedAt,
                PredicateEvaluator.ENGINE_VERSION);
    }

    private static ApplicabilityStatus status(PublishedRule rule, Evaluation e, Map<String, FactValue> facts,
                                              ScopeSelection scope) {
        if (!scope.selects(rule.unitLocator())) {
            return ApplicabilityStatus.OUT_OF_SCOPE;
        }
        if (e.body() == Kleene.TRUE && e.unless() == Kleene.TRUE) {
            return ApplicabilityStatus.EXEMPT;
        }
        if (e.effective() == Kleene.TRUE) {
            return ApplicabilityStatus.APPLICABLE;
        }
        if (e.effective() == Kleene.FALSE) {
            return ApplicabilityStatus.NOT_APPLICABLE;
        }
        for (String missing : e.missingFacts()) {
            if (!onDecidingPath(rule.predicate(), facts, scope, missing)) {
                return ApplicabilityStatus.POTENTIALLY_APPLICABLE;
            }
        }
        return ApplicabilityStatus.REQUIRES_MORE_INFORMATION;
    }

    /** True when some candidate value for fact, all else unchanged, makes the effective value TRUE or FALSE. */
    public static boolean onDecidingPath(Predicate root, Map<String, FactValue> facts, ScopeSelection scope,
                                         String fact) {
        for (FactValue candidate : candidates(root, fact)) {
            Map<String, FactValue> assigned = new HashMap<>(facts);
            assigned.put(fact, candidate);
            if (PredicateEvaluator.evaluate(root, assigned, scope).effective() != Kleene.UNKNOWN) {
                return true;
            }
        }
        return false;
    }

    static Set<FactValue> candidates(Predicate root, String fact) {
        Set<FactValue> out = new LinkedHashSet<>();
        out.add(FactValue.ABSENT);
        collect(root, fact, out);
        return out;
    }

    private static void collect(Predicate p, String fact, Set<FactValue> out) {
        if (p instanceof Predicate.All all) {
            all.of().forEach(c -> collect(c, fact, out));
        } else if (p instanceof Predicate.Any any) {
            any.of().forEach(c -> collect(c, fact, out));
        } else if (p instanceof Predicate.Not not) {
            collect(not.of(), fact, out);
        } else if (p instanceof Predicate.ExceptionClause ex) {
            collect(ex.unless(), fact, out);
        } else if (p instanceof Predicate.FactEquals e && e.fact().equals(fact)) {
            out.add(FactValue.known(e.value()));
            if (e.value() instanceof Boolean b) {
                out.add(FactValue.known(!b));
            } else if (e.value() instanceof BigDecimal d) {
                out.add(FactValue.known(d.add(BigDecimal.ONE)));
            } else {
                out.add(FactValue.known(OTHER));
            }
        } else if (p instanceof Predicate.FactIn in && in.fact().equals(fact)) {
            in.values().forEach(v -> out.add(FactValue.known(v)));
            out.add(FactValue.known(OTHER));
        } else if (p instanceof Predicate.FactAtLeast at && at.fact().equals(fact)) {
            out.add(FactValue.known(at.min()));
            out.add(FactValue.known(at.min().subtract(BigDecimal.ONE)));
        } else if (p instanceof Predicate.FactExists ex && ex.fact().equals(fact)) {
            out.add(FactValue.known(Boolean.TRUE));
        }
    }
}
```

- [ ] **Step 4: Run the tests**

Run the Step 2 command. Expected: PASS. If a property test fails, print the seed and the generated predicate in the assertion description (`.as("seed %d", seed)`). Fix the evaluator, never the property.

- [ ] **Step 5: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS. `ArchitectureTest` passes: `rules.domain` uses only `java.*` and `shared`.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/rules/domain platform/comply-core/src/test/java/io/github/mjh5153/comply/rules/domain
git commit -m "Add the Kleene predicate evaluator, regulation-prefix scope selection and result mapping"
```

---

## Task 4: Operating context and assessment scope

**Files:**
- Create (core `scan/domain/`): `FactAssertion`, `AssertionSource`, `AssertionMethod`, `VerificationStatus`, `OperatingContextVersion`, `ScopeKind`, `ScopeItem`, `AssessmentScopeVersion`, `ScanError`, `ScanException`
- Create (core `scan/application/`): `ContextService`, `ScopeService`, `ScanSettings`
- Create (core `scan/application/port/`): `ContextRepository`, `ScopeRepository`, `PublishedRulesetReader`
- Create (adapters `adapters/jdbc/`): `JdbcContextRepository`, `JdbcScopeRepository`, `JdbcPublishedRulesetReader`, `ScanAdapters`
- Create (api): `web/ContextController`, `web/ScopeController`, `web/ScanProblems`, `dto/ContextRequest`, `dto/ContextResponse`, `dto/ScopeRequest`, `dto/ScopeResponse`, `config/ScanConfiguration`
- Create: `platform/comply-api/src/main/resources/openapi/scan.yaml` (context and scope paths now; Task 5 adds scan paths)
- Modify: `platform/comply-api/src/main/resources/application.yaml` (`comply.context.*`)
- Create tests:
  - `comply-core/.../scan/application/ContextServiceTest.java`, `ScanFakes.java` (in-memory ports);
  - `comply-api/.../ContextScopeApiIT.java`.

**Interfaces:**
- Consumes: `FactValue`, `ScopeSelection`, `PredicateTypeCheck.factsOf(Predicate)`, `FactDefinition`, `TenantContext.requireCurrent()`, `JacksonStageCodec.decodePredicate(String)`.
- Produces:
  - `FactAssertion(String factId, int factVersion, String subject, FactValue value, AssertionSource source, AssertionMethod method, Instant observedAt, Instant receivedAt, VerificationStatus verification, String verifierRef, String evidenceRef, boolean late)`. `verifierRef` and `evidenceRef` may be null; the constructor enforces the Global Constraints limits, including the subject and `evidenceRef` patterns.
  - `OperatingContextVersion(TenantId tenantId, UUID contextVersionId, UUID supersedes, List<FactAssertion> assertions, ContentHash contentHash, Instant createdAt)`. `static ContentHash hashOf(List<FactAssertion>)` sorts by `factId`, then writes one canonical line per assertion. The line holds `factId|factVersion|subject|state|value|source|method|observedAt|verification|verifierRef|evidenceRef`. It never includes `receivedAt` or `late`, so a resubmission hashes the same. The method returns the SHA-256 of the UTF-8 text.
  - `Map<String, FactValue> facts()` on `OperatingContextVersion`.
  - `ScopeItem(ScopeKind kind, String ref, boolean included, String reason)`.
  - `AssessmentScopeVersion(TenantId tenantId, UUID scopeVersionId, UUID contextVersionId, UUID supersedes, List<String> includedPrefixes, List<String> excludedPrefixes, List<ScopeItem> items, ContentHash contentHash, Instant createdAt)`, with `ScopeSelection selection()` and `static ContentHash hashOf(List<String> included, List<String> excluded, List<ScopeItem> items)`. The hash covers the prefixes and items only, not the context or `supersedes` ids, so the scan fingerprint (Task 5) compares content. It sorts prefixes; it sorts items by `(kind, ref)`. Each line is `include|p`, `exclude|p` or `item|kind|ref|included|reason`.
  - `ScanError` enum, one value per error code in the Global Constraints, each carrying `int status` and `String code`. `ScanException(ScanError)` carries no message text beyond the code.
  - `ContextService.submit(ContextDraft)` returns `OperatingContextVersion`. `ContextDraft(UUID supersedes, List<AssertionDraft> assertions)`; `AssertionDraft` is `FactAssertion` without `receivedAt` and `late`. Both are records in `scan.application`.
  - `ContextService.get(UUID)` returns `Optional<OperatingContextVersion>`.
  - `ScopeService.submit(ScopeDraft)` and `ScopeService.get(UUID)`.
  - Port `ContextRepository`: `insert(OperatingContextVersion)`, `find(UUID)`.
  - Port `ScopeRepository`: `insert(AssessmentScopeVersion)`, `find(UUID)`.
  - Port `PublishedRulesetReader`:
    - `Optional<PublishedPointer> current()`, where `PublishedPointer(CatalogVersionId catalog, RulesetVersionId ruleset)` is a scan.domain record;
    - `List<PublishedRule> rules(RulesetVersionId)`, ordered by `rule_id`;
    - `Map<String, FactDefinition> facts()`;
    - `Set<String> provisionalFacts()`;
    - `Map<String, String> unitBodies(CatalogVersionId, Collection<String> locators)`, the locator mapped to its canonical JSON body;
    - `boolean catalogExists(CatalogVersionId)`.
  - `ScanSettings(Duration expiry, Duration stageLease, int estimatedCompletionSeconds, Duration lateThreshold, Set<String> namedUseCases, int relayBatch, Duration drainAge)`.

- [ ] **Step 1: Write the failing core test**

Build `ScanFakes` with: `InMemoryContextRepository`, `InMemoryScopeRepository`, and a `FakeRulesetReader`. The reader is seeded with the six V8 fact definitions, all provisional, and one published rule reading `hipaa.covered_entity` and `hipaa.entity_type`. It also has a fixed `Clock`.

`ContextServiceTest`. Each test runs inside `TenantContext.runAs(new AuthenticatedPrincipal(TENANT_A, "tester", Set.of()), () -> ...)`, with `TENANT_A = TenantId.of("00000000-0000-0000-0000-0000000000a1")`:

| Test | Tags | Asserts |
|---|---|---|
| `DATA12_onlyFactsARuleOrNamedUseCaseNeedsAreAccepted` | DATA-12 | `hipaa.covered_entity` is accepted. `hipaa.workforce_size` (defined, no rule reads it) gives `ScanException` with `FACT_NOT_REQUIRED`. With `namedUseCases = {hipaa.workforce_size}` it is accepted. `unknown.fact` gives `FACT_UNDEFINED`. `hipaa.covered_entity` version 2 gives `FACT_UNDEFINED`. |
| `NG10_CTX01_noAssertionSourceOrMethodDerivesFromAuthorityDocuments` | NG-10, CTX-01 | `AssertionSource.values()` is exactly `{ORGANIZATION, THIRD_PARTY_ATTESTATION}`. `AssertionMethod.values()` is exactly `{DECLARED, DOCUMENT_REVIEW, SYSTEM_INVENTORY, ATTESTATION}`. Neither enum has a constant containing `AUTHORITY`, `REGULATION`, `CRAWL` or `SOURCE_DOCUMENT`. |
| `CTX02_aJurisdictionFactIsAcceptedOnlyWhenARulePredicateReadsIt` | CTX-02 | The fake ruleset gains a rule `fact.in("hipaa.entity_type", [...])`, and an ENUM value `HEALTH_PLAN` is accepted. `PREPAID_PLAN` gives `FACT_VALUE_INVALID`. A STRING value for a BOOLEAN fact gives `FACT_VALUE_INVALID`. |
| `CTX04_everyAssertionNamesItsFactDefinitionAndVersion` | CTX-04 | The stored assertion carries `factId` and `factVersion` equal to the definition's. The `FactAssertion` constructor rejects a blank `factId` and a `factVersion` of 0. |
| `CTX05_anEvidenceReferenceIsAUriShapedIdNeverABody` | CTX-05 | `"doc:policies/hipaa-2026.pdf"` is accepted. Each of these is rejected by the constructor with `IllegalArgumentException`: a 600-character reference, `"has space"`, `"{\"body\":1}"`, a reference containing a newline. |

The service is tested to compute `late`: `observedAt` 8 days before the clock gives `true`; 6 days gives `false`.

- [ ] **Step 2: Run it and see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ContextServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Implement the domain and services**

`ContextService.submit(draft)`, in order:
1. Read the tenant with `TenantContext.requireCurrent()`.
2. Reject more than 200 assertions, or a duplicate `factId`, with `INVALID_REQUEST`.
3. Load the definitions with `reader.facts()`. The map is keyed by `factId`; the reader returns each fact's current version. Check each assertion's `factId` and `factVersion`; a mismatch gives `FACT_UNDEFINED`.
4. Build the required set: the union of `PredicateTypeCheck.factsOf(rule.predicate())` over `reader.rules(current.ruleset())`, plus `namedUseCases`. When no ruleset is published, the required set is `namedUseCases` alone. A fact outside the set gives `FACT_NOT_REQUIRED`.
5. Type-check each `Known` value:
   - BOOLEAN takes a Boolean;
   - NUMBER takes a BigDecimal;
   - STRING takes a String of at most 256 characters;
   - ENUM takes a String in `allowedValues`.
   Anything else gives `FACT_VALUE_INVALID`.
6. Check `supersedes`: when present, it must exist for the tenant; otherwise `CONTEXT_NOT_FOUND`.
7. Compute `late` and `receivedAt = clock.instant()`. Build the version with `UUID.randomUUID()`, insert it, and return it.

`ScopeService.submit(draft)`:
1. Require that the context exists for the tenant; otherwise `CONTEXT_NOT_FOUND`.
2. Check the prefixes: 1 to 50 included, at most 50 excluded, no prefix in both lists, each matching the pattern.
3. Check the items: at most 200, unique `(kind, ref)`, `reason` of 1 to 500 characters.
4. Check `supersedes` as for contexts.
5. Insert.

`@Implements`:
- `ContextService`: DOM-02, DATA-12, NG-10, CTX-01, CTX-02, DATA-31.
- `ScopeService`: DOM-02, CTX-03.
- `FactAssertion`: CTX-04, CTX-05.
- `AssessmentScopeVersion`: CTX-03, DEC-SCOPE-SEL.
- `AssertionSource`: NG-10, CTX-01.

- [ ] **Step 4: Implement the JDBC adapters**

- `JdbcContextRepository` and `JdbcScopeRepository` (API pool) run every statement inside `TenantScopedJdbc.inCurrentTenant(...)`. Inserts go one row per table row, in ordinal order. `find` reads the header row and then the child rows ordered by `ordinal`.
- `fact_assertion.value` is written as JSON: Boolean becomes `true`/`false`; BigDecimal becomes `toPlainString()` as a number; String is JSON-quoted. The adapter uses the Boot `ObjectMapper` and reads values back to `Boolean`, `BigDecimal` or `String`.
- `JdbcPublishedRulesetReader`:
  - `current()` reads `select catalog_version_id, ruleset_version_id from comply.current_published where singleton`.
  - `rules(ruleset)` reads `select rule_id, unit_locator, predicate::text, predicate_hash, supporting_locators from comply.catalog_rule where ruleset_version_id = :id order by rule_id` and decodes each predicate with `JacksonStageCodec.decodePredicate`. A decode failure throws `ScanException(SCAN_RULE_INVALID)`. Add `SCAN_RULE_INVALID` to `ScanError` as status 500. It is a worker failure code, never sent to a tenant.
  - `facts()` uses `JdbcFactCatalog.load(jdbc).facts()`.
  - `provisionalFacts()` reads `select fact_id from comply.fact_definition where status = 'PROVISIONAL'`.
  - `unitBodies(catalog, locators)` reads `select u.locator, u.body::text from comply.normalized_unit u join comply.catalog_version_member m on m.run_id = u.run_id where m.catalog_version_id = :c and u.locator = any(:l) order by u.locator`.
  - `ScanAdapters` provides two instances, one on the API pool and one on the worker pool.
- `ScanConfiguration` (api) wires `ContextService`, `ScopeService` and `ScanSettings` from `comply.scan.*`, `comply.context.*` and `comply.relay.*`.

- [ ] **Step 5: Write the controllers, DTOs and OpenAPI paths**

- `POST /v1/operating-contexts`:
  - Body `ContextRequest`: `{"supersedes": uuid?, "assertions": [{"factId","factVersion","subject","value":{"state","value"?},"source","method","observedAt","verification","verifierRef"?,"evidenceRef"?}]}`.
  - Annotate with `@JsonIgnoreProperties(ignoreUnknown = false)`, so an unknown member gives 400 `INVALID_REQUEST` through `ScanProblems`.
  - Returns 201, `Location: /v1/operating-contexts/{id}`, and `ContextResponse`. The response echoes the stored assertions, `receivedAt`, `late`, `contentHash` and `createdAt`.
- `GET /v1/operating-contexts/{id}` returns 200, or 404 `CONTEXT_NOT_FOUND`.
- `POST /v1/assessment-scopes`:
  - Body `{"contextVersionId","supersedes"?,"regulations":{"include":[...],"exclude":[...]},"items":[{"kind","ref","included","reason"}]}`.
  - Returns 201 and `Location`.
- `GET /v1/assessment-scopes/{id}`.
- `ScanProblems`: an `@RestControllerAdvice` limited to the scan controllers. It maps `ScanException` to `Problems.body(status, "https://comply.example/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-'), title)` plus a `code` member. JSON parse and binding errors map to 400 `INVALID_REQUEST`. It never echoes input. Follow `AdminProblems` for the exact shape.
- CTX-07: neither controller reads `X-Forwarded-For`, `Forwarded`, `CF-IPCountry`, `X-Client-Geo` or `Accept-Language`. No fact is derived from the request; the body is the only input.
- `openapi/scan.yaml` (OpenAPI 3.1, first line `# implements: CTX-06, DATA-31, SCAN-02`) describes these four operations with `additionalProperties: false` on every request object. The patterns and `maxItems` come from the Global Constraints.

- [ ] **Step 6: Write the API IT**

`ContextScopeApiIT`. This is a `@SpringBootTest` on a random port with Testcontainers PostgreSQL, the same base setup as `ApiRuntimeIT`, using `TestTenantAuthenticator` tokens. Seed one published ruleset whose rules read `hipaa.covered_entity` and `hipaa.entity_type`, using `ScanSeeds`.

| Test | Tags | Asserts |
|---|---|---|
| `DOM02_FR08_aTenantSuppliesContextAndSelectsScope` | DOM-02, FR-08 | POST context gives 201 and a `Location`. GET it gives 200 with the same assertions and a `contentHash`. POST scope with `include ["hipaa"]` gives 201. GET scope gives 200. |
| `DATA13_aChangeIsANewVersionAndThereIsNoPutOrPatch` | DATA-13 | `PUT` and `PATCH` on `/v1/operating-contexts/{id}` and `/v1/assessment-scopes/{id}` give 405. POST with `supersedes` gives a new id, and GET on the old id still returns the old assertions unchanged. |
| `DATA31_CTX06_bodiesAreTypedBoundedAndRejectUnknownMembers` | DATA-31, CTX-06 | Each of these gives 400 `INVALID_REQUEST`: 201 assertions, an unknown member, a 257-character string value, a `subject` with spaces, an `evidenceRef` of 600 characters, a `method` of `CRAWLED`, a `tenantId` member (400 `TENANT_ID_NOT_ALLOWED`). Every 201 response validates against `openapi/scan.yaml`, using `OfflineJsonSchemas` the way `AdminCatalogContractIT` does. |
| `CTX03_scopeItemsAreStoredPinnedAndReturnedWithReasons` | CTX-03 | A scope with 5 items (one of each kind, one excluded) round-trips kinds, refs, `included` flags and reasons in order. A scope whose context belongs to tenant B gives 404 `CONTEXT_NOT_FOUND`. |
| `CTX07_clientLocationHeadersNeverBecomeFacts` | CTX-07 | A POST with `X-Forwarded-For`, `Forwarded`, `CF-IPCountry` and `Accept-Language: de-DE` stores exactly the body's assertions. The response has no member derived from those headers; it is compared against an identical request sent without them, with only ids and times differing. |

- [ ] **Step 7: Run the tests**

Run the core test, then the IT: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=ContextScopeApiIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 8: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/scan platform/comply-core/src/test/java/io/github/mjh5153/comply/scan platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api platform/comply-api/src/main/resources/openapi/scan.yaml platform/comply-api/src/main/resources/application.yaml platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ContextScopeApiIT.java
git commit -m "Add operating context and assessment scope versions with their API"
```

## Task 5: Scan acceptance, reads and the fast-path relay

**Files:**
- Create (core `scan/domain/`): `ScanState`, `Scan`, `PinnedVersions`, `ScanOptions`, `ScanFingerprint`, `ScanRequested`, `ScanResult`
- Create (core `scan/application/`): `ScanAcceptance`, `AcceptRequest`, `ScanReads`, `OutboxRelay`
- Create (core `scan/application/port/`): `ScanRepository`, `ScanResultRepository`, `OutboxRelayRepository`, `ScanTelemetry`, `ScanMessageCodec`
- Create (adapters): `adapters/jdbc/JdbcScanRepository`, `adapters/jdbc/JdbcScanResultRepository`, `adapters/jdbc/JdbcOutboxRelayRepository`, `adapters/json/ScanRequestedV1Codec`, `adapters/pubsub/UnconfiguredCommandPublisher`
- Modify (adapters): `adapters/jdbc/ScanAdapters` (scan, result and relay repositories on the API pool and the worker pool)
- Create (api): `web/ScanController`, `dto/ScanRequest`, `dto/ScanAccepted`, `dto/ScanStatusResponse`, `dto/ScanResultResponse`
- Modify (api): `web/ScanProblems` (`Retry-After: 30` on `ADMISSION_LIMIT`), `config/ScanConfiguration`, `src/main/resources/openapi/scan.yaml` (scan paths), `src/main/resources/application.yaml` (`comply.scan.*`, `comply.pubsub.*`)
- Create tests:
  - core `scan/domain/ScanStateTest.java`, `scan/domain/ScanFingerprintTest.java`, `scan/application/OutboxRelayTest.java`;
  - modify core `scan/application/ScanFakes.java` (in-memory scan, result and relay repositories; `RecordingPublisher`);
  - api `ScanApiIT.java`, `ScanAdmissionIT.java`, `testing/RecordingCommandPublisher.java`;
  - modify adapters `adapters/jdbc/testing/ScanSeeds.java`: add `completedResult(JdbcClient owner, TenantId tenant, UUID scanId, int ruleCount)`. As the superuser it moves the scan to `COMPLETED` through the legal path (`QUEUED`, `EVALUATING`, `RETRIEVING_EVIDENCE`, `PERSISTING`, `COMPLETED`, one version step each) and inserts a `scan_result` row with `ruleCount` `APPLICABLE` counts and `ruleCount` `applicability_result` rows with a one-node trace and one locator.

**Interfaces:**
- Consumes: `OperatingContextVersion`, `AssessmentScopeVersion` (Task 4) and their `contentHash()`; `ContextRepository`, `ScopeRepository`, `PublishedRulesetReader`, `PublishedPointer`, `ScanSettings`, `ScanError`, `ScanException` (Task 4); `RuleOutcome`, `ApplicabilityStatus`, `TraceNode`, `PredicateEvaluator.ENGINE_VERSION` (Task 3); `CommandPublisher.publish(String topic, String messageJson, Map<String, String> attributes)`; `OutboxEvent(TenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson, Instant createdAt)`; `ScanSeeds` (Task 2).
- Produces:
  - `ScanState` (below), with `terminal()`, `working()`, `active()` and `static boolean allowed(ScanState from, ScanState to, ScanState resume)`.
  - `Scan` (below), with `moveTo`, `failRetryable`, `failPermanent`, `takeOver`, `leaseExpired`, `expiredAt`.
  - `PinnedVersions(CatalogVersionId catalog, RulesetVersionId ruleset, String engineVersion, String classifierVersion, String promptVersion, String modelVersion)`; the last three may be null (decision 17).
  - `ScanOptions` with `static ScanOptions none()`, `String canonical()` (`options/1{}`) and `ContentHash hash()`.
  - `ScanFingerprint.of(TenantId, ContentHash contextHash, ContentHash scopeHash, ScanOptions, PinnedVersions)` and `ScanFingerprint.requestHash(UUID contextVersionId, UUID scopeVersionId, ScanOptions)`.
  - `ScanRequested(int schemaVersion, UUID scanId, TenantId tenant, ContentHash fingerprint)`, with `EVENT_TYPE = "scan.requested"` and `SCHEMA_VERSION = 1`.
  - `ScanResult(TenantId tenantId, UUID scanId, List<RuleOutcome> outcomes, ContentHash contentHash, ContentHash evidenceBundleHash, String engineVersion, Instant evaluatedAt)`, with `Map<ApplicabilityStatus, Integer> counts()` and `static ContentHash contentHashOf(List<RuleOutcome>)`.
  - Port `ScanRepository`:
    - `AcceptOutcome accept(AcceptCommand)`;
    - `Optional<Scan> find(UUID scanId)`;
    - `boolean update(Scan next, long expectedVersion)`, a compare-and-set that is false when the stored version is not `expectedVersion`;
    - nested `record AcceptCommand(Scan scan, String idempotencyKey, ContentHash requestHash, OutboxEvent event, Duration expiry, Instant now)`;
    - nested `record AcceptOutcome(Kind kind, Scan scan, int tenantActive, int globalActive)` and `enum Kind { ACCEPTED, REPLAYED, DEDUPLICATED, KEY_REUSED, ADMISSION_LIMIT }`. For `KEY_REUSED` and `ADMISSION_LIMIT`, `scan` is null.
  - Port `ScanResultRepository`: `void insert(ScanResult)` (idempotent) and `Optional<ScanResult> find(UUID scanId)`.
  - Port `OutboxRelayRepository`: `void markPublished(UUID eventId, Instant at)`, a no-op when the row is already published. Task 6 adds the drain methods.
  - Port `ScanMessageCodec`: `String encode(ScanRequested)`, `ScanRequested decode(String json)`, and nested `final class Rejected extends RuntimeException` with `Reason reason()`, where `enum Reason { MALFORMED, UNKNOWN_MAJOR, MISSING_MEMBER }`. `Rejected` carries the reason only, never the input.
  - Port `ScanTelemetry`, every method a default no-op: `request(String outcome, String reason)`, `admitted(int tenantActive, int globalActive)`, `published(String kind, boolean ok)`, `oldestUnpublished(Duration age)`, `delivery(String outcome)`, `stage(String stage, Duration took)`, `results(ScanResult)`. Task 9 implements it.
  - `ScanAcceptance.accept(AcceptRequest)` returns `ScanRepository.AcceptOutcome`; `AcceptRequest(String idempotencyKey, UUID contextVersionId, UUID scopeVersionId, ScanOptions options)`.
  - `ScanReads.status(UUID)` returns `Scan`; `ScanReads.result(UUID)` returns `ScanResult`; `ScanReads.cancel(UUID)` returns `Scan`.
  - `OutboxRelay(CommandPublisher publisher, OutboxRelayRepository outbox, ScanRepository scans, ScanTelemetry telemetry, ScanSettings settings, String topic, Clock clock)` with `void fastPath(OutboxEvent event, Scan scan)`.
  - `ScanRequestedV1Codec implements ScanMessageCodec`.

- [ ] **Step 1: Write the failing core tests**

`ScanStateTest`:

| Test | Tags | Asserts |
|---|---|---|
| `SCAN15_SCAN17_everyLegalMoveIsAllowedAndEveryOtherThrows` | SCAN-15, SCAN-17 | For every `(from, to)` pair of the 12 states, and for `resume` ∈ {null, every working state}, `ScanState.allowed` equals an expected-table function written out in the test from the umbrella §6.3 table plus decisions 11, 17 and 21. The test lists the 11 forward pairs literally. `Scan.moveTo` throws `IllegalStateException` for every disallowed pair and returns `version + 1` for every allowed one. `moveTo(COMPLETED)` sets `completedAt`; every other move leaves it null. `failRetryable` sets `resumeStatus` to the old status, and leaving `FAILED_RETRYABLE` clears it. Every terminal state allows nothing, not even itself. |

`ScanFingerprintTest`:

| Test | Tags | Asserts |
|---|---|---|
| `TEST03_ING21_theFingerprintIsStableUnderReordering` | TEST-03, ING-21 | Two contexts with the same three assertions in different orders, and two scopes with the same prefixes and items in different orders, give equal `contentHash` values and an equal fingerprint. 200 random permutations from a seeded `Random(7)` give one fingerprint. |
| `ING21_ING22_everyInputChangesTheFingerprint` | ING-21, ING-22 | Changing exactly one of tenant, context hash, scope hash, catalog, ruleset, engine, classifier (null to `"c1"`), prompt or model changes the fingerprint. Eleven inputs give eleven distinct values. |
| `SCAN11_theFingerprintIsSha256OverTheCanonicalInputs` | SCAN-11 | For fixed inputs, the fingerprint equals `ContentHash.of(text.getBytes(UTF_8))`, where the test writes out the expected eleven-line text literally (the format in Step 3). The value matches `^sha256:[0-9a-f]{64}$`. |

`OutboxRelayTest` (core, fakes):

| Test | Tags | Asserts |
|---|---|---|
| `DECRELAY_SCAN14_theFastPathPublishesAndMarksTheRow` | DEC-RELAY, SCAN-14 | `fastPath` publishes once to topic `comply-scan-commands` with the payload and attributes `{eventType=scan.requested, schemaVersion=1}`, marks the event published at the clock's instant, and moves the scan `ACCEPTED → QUEUED`. When the publisher throws, the row stays unpublished, the scan stays `ACCEPTED`, `fastPath` returns normally, and the fake telemetry records `published("fast_path", false)`. When the scan has already moved (version changed), the compare-and-set fails silently and the row is still marked. |

- [ ] **Step 2: Run them and see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='ScanStateTest,ScanFingerprintTest,OutboxRelayTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Implement the state machine, the scan and the fingerprint**

```java
// ScanState.java
/** The umbrella §6.3 state machine, mirrored by the V9 trigger (SCAN-15, SCAN-17; decisions 11, 17, 21). */
@Implements({"SCAN-15", "SCAN-17"})
public enum ScanState {
    ACCEPTED, QUEUED, EVALUATING, RETRIEVING_EVIDENCE, EXPLAINING, PERSISTING, COMPLETED,
    CANCEL_REQUESTED, CANCELLED, FAILED_RETRYABLE, FAILED_PERMANENT, EXPIRED;

    private static final Map<ScanState, Set<ScanState>> FORWARD = forward();

    private static Map<ScanState, Set<ScanState>> forward() {
        Map<ScanState, Set<ScanState>> m = new EnumMap<>(ScanState.class);
        m.put(ACCEPTED, EnumSet.of(QUEUED, EXPIRED));
        m.put(QUEUED, EnumSet.of(EVALUATING, EXPIRED));
        m.put(EVALUATING, EnumSet.of(RETRIEVING_EVIDENCE));
        m.put(RETRIEVING_EVIDENCE, EnumSet.of(EXPLAINING, PERSISTING));
        m.put(EXPLAINING, EnumSet.of(PERSISTING));
        m.put(PERSISTING, EnumSet.of(COMPLETED));
        m.put(CANCEL_REQUESTED, EnumSet.of(CANCELLED));
        m.put(FAILED_RETRYABLE, EnumSet.of(EXPIRED));
        return m;
    }

    public boolean terminal() {
        return this == COMPLETED || this == CANCELLED || this == FAILED_PERMANENT || this == EXPIRED;
    }

    public boolean working() {
        return this == EVALUATING || this == RETRIEVING_EVIDENCE || this == EXPLAINING || this == PERSISTING;
    }

    /** Counts toward admission (Global Constraints): every non-terminal state. */
    public boolean active() {
        return !terminal();
    }

    public static boolean allowed(ScanState from, ScanState to, ScanState resume) {
        if (from.terminal()) {
            return false;
        }
        if (from == to) {
            return from.working();
        }
        if (FORWARD.getOrDefault(from, Set.of()).contains(to)) {
            return true;
        }
        if (from != CANCEL_REQUESTED && (to == FAILED_RETRYABLE || to == FAILED_PERMANENT || to == CANCEL_REQUESTED)) {
            return true;
        }
        return from == FAILED_RETRYABLE && to == resume;
    }
}
```

```java
// Scan.java
/** One scan row. Every change returns a copy with version + 1; the database enforces the same rules (SCAN-15). */
@Implements({"SCAN-15", "FR-10"})
public record Scan(TenantId tenantId, UUID scanId, ScanState status, long version, ScanState resumeStatus,
                   UUID contextVersionId, UUID scopeVersionId, PinnedVersions pinned, ContentHash fingerprint,
                   ContentHash optionsHash, Instant acceptedAt, Instant statusChangedAt, Instant completedAt,
                   String failureCode) {
    private static final Pattern FAILURE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}$");

    public Scan {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(contextVersionId, "contextVersionId");
        Objects.requireNonNull(scopeVersionId, "scopeVersionId");
        Objects.requireNonNull(pinned, "pinned");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(optionsHash, "optionsHash");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
        Objects.requireNonNull(statusChangedAt, "statusChangedAt");
        if ((status == ScanState.FAILED_RETRYABLE) != (resumeStatus != null)) {
            throw new IllegalArgumentException("resumeStatus is set exactly when FAILED_RETRYABLE");
        }
        if ((status == ScanState.COMPLETED) != (completedAt != null)) {
            throw new IllegalArgumentException("completedAt is set exactly when COMPLETED");
        }
        if (failureCode != null && !FAILURE_CODE.matcher(failureCode).matches()) {
            throw new IllegalArgumentException("failureCode must be an upper-case code");
        }
    }

    public static Scan accepted(TenantId tenantId, UUID scanId, UUID contextVersionId, UUID scopeVersionId,
                                PinnedVersions pinned, ContentHash fingerprint, ContentHash optionsHash, Instant at) {
        return new Scan(tenantId, scanId, ScanState.ACCEPTED, 0, null, contextVersionId, scopeVersionId, pinned,
                fingerprint, optionsHash, at, at, null, null);
    }

    public Scan moveTo(ScanState to, Instant at) {
        return change(to, null, failureCode, at);
    }

    public Scan failRetryable(String code, Instant at) {
        return change(ScanState.FAILED_RETRYABLE, status, code, at);
    }

    public Scan failPermanent(String code, Instant at) {
        return change(ScanState.FAILED_PERMANENT, null, code, at);
    }

    /** A same-status update that renews the stage lease (working states only). */
    public Scan takeOver(Instant at) {
        return change(status, null, failureCode, at);
    }

    public boolean leaseExpired(Instant now, Duration lease) {
        return !statusChangedAt.plus(lease).isAfter(now);
    }

    /** Lazy expiry (decision 19, 21): only scans that no worker holds expire. */
    public boolean expiredAt(Instant now, Duration expiry) {
        return (status == ScanState.ACCEPTED || status == ScanState.QUEUED || status == ScanState.FAILED_RETRYABLE)
                && !acceptedAt.plus(expiry).isAfter(now);
    }

    private Scan change(ScanState to, ScanState resume, String code, Instant at) {
        if (!ScanState.allowed(status, to, resumeStatus)) {
            throw new IllegalStateException("scan move not allowed: " + status + " -> " + to);
        }
        return new Scan(tenantId, scanId, to, version + 1, resume, contextVersionId, scopeVersionId, pinned,
                fingerprint, optionsHash, acceptedAt, at, to == ScanState.COMPLETED ? at : null, code);
    }

    /** Ids and state only (OBS-03). */
    @Override
    public String toString() {
        return "Scan[scanId=" + scanId + ", status=" + status + ", version=" + version + "]";
    }
}
```

```java
// PinnedVersions.java
/** Every version a scan pins (FR-10, INV-04). Classifier, prompt and model are null in P4a (decision 17). */
@Implements({"FR-10", "INV-04"})
public record PinnedVersions(CatalogVersionId catalog, RulesetVersionId ruleset, String engineVersion,
                             String classifierVersion, String promptVersion, String modelVersion) {
    public PinnedVersions {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(ruleset, "ruleset");
        if (engineVersion == null || !engineVersion.matches("^engine/[1-9][0-9]*$")) {
            throw new IllegalArgumentException("engineVersion must be engine/<n>");
        }
        if (!ruleset.equals(RulesetVersionId.boundTo(catalog))) {
            throw new IllegalArgumentException("ruleset must be bound to the catalog version");
        }
    }
}
```

```java
// ScanOptions.java
/** P4a has no scan options; the canonical form is versioned so later options change the fingerprint. */
public record ScanOptions() {
    private static final ScanOptions NONE = new ScanOptions();

    public static ScanOptions none() {
        return NONE;
    }

    public String canonical() {
        return "options/1{}";
    }

    public ContentHash hash() {
        return ContentHash.of(canonical().getBytes(StandardCharsets.UTF_8));
    }
}
```

```java
// ScanFingerprint.java
/** SHA-256 over canonical inputs (SCAN-11, ING-21, ING-22). Content hashes make it order-independent (TEST-03). */
@Implements({"SCAN-11", "ING-21", "ING-22", "TEST-03"})
public final class ScanFingerprint {
    private ScanFingerprint() {
    }

    public static ContentHash of(TenantId tenant, ContentHash contextHash, ContentHash scopeHash, ScanOptions options,
                                 PinnedVersions pinned) {
        String text = String.join("\n",
                "scan-fingerprint/1",
                "tenant|" + tenant.value(),
                "context|" + contextHash.value(),
                "scope|" + scopeHash.value(),
                "options|" + options.hash().value(),
                "catalog|" + pinned.catalog().value(),
                "ruleset|" + pinned.ruleset().value(),
                "engine|" + pinned.engineVersion(),
                "classifier|" + orDash(pinned.classifierVersion()),
                "prompt|" + orDash(pinned.promptVersion()),
                "model|" + orDash(pinned.modelVersion()));
        return ContentHash.of(text.getBytes(StandardCharsets.UTF_8));
    }

    /** What an Idempotency-Key is bound to: the request as sent, by version id. */
    public static ContentHash requestHash(UUID contextVersionId, UUID scopeVersionId, ScanOptions options) {
        String text = String.join("\n", "scan-request/1", "context|" + contextVersionId, "scope|" + scopeVersionId,
                "options|" + options.canonical());
        return ContentHash.of(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String orDash(String v) {
        return v == null ? "-" : v;
    }
}
```

`CatalogVersionId.value()` and `RulesetVersionId.value()` are the existing record accessors.

```java
// ScanRequested.java
/** The scan.requested v1 message: ids and a hash only (DATA-19, decision 4). */
public record ScanRequested(int schemaVersion, UUID scanId, TenantId tenant, ContentHash fingerprint) {
    public static final String EVENT_TYPE = "scan.requested";
    public static final int SCHEMA_VERSION = 1;

    public ScanRequested {
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    @Override
    public String toString() {
        return "ScanRequested[scanId=" + scanId + "]";
    }
}
```

`ScanResult`:
- The constructor copies `outcomes` and requires every non-collection component.
- `counts()` returns an `EnumMap` with all six `ApplicabilityStatus` keys, zero-filled.
- `contentHashOf(outcomes)`:
  - sort the outcomes by `ruleId`;
  - write one line per outcome: `ruleId|predicateHash|status|value|reviewStatus|matched|unmatched|factsUsed|missingFacts|locators|engineVersion|trace`;
  - join each list with `,`;
  - write the trace recursively as `path:op:value[factsRead](child;child)`;
  - prefix the text with `scan-result/1\n`;
  - return the SHA-256 of the UTF-8 text.
- `evaluatedAt` is excluded, so a rerun over the same pinned inputs reproduces the hash (AC-11, NFR-06).

- [ ] **Step 4: Implement acceptance, reads and the fast path**

`ScanAcceptance(ContextRepository contexts, ScopeRepository scopes, PublishedRulesetReader reader, ScanRepository scans, ScanMessageCodec codec, OutboxRelay relay, ScanTelemetry telemetry, ScanSettings settings, Clock clock)`. `accept(request)`, in order:
1. Read the tenant with `TenantContext.requireCurrent()`.
2. A null key, or one that does not match `^[A-Za-z0-9._:-]{8,128}$`, gives `IDEMPOTENCY_KEY_REQUIRED`.
3. Find the context, or `CONTEXT_NOT_FOUND`. Find the scope, or `SCOPE_NOT_FOUND`. A scope whose `contextVersionId` differs from the request's gives `SCOPE_CONTEXT_MISMATCH`.
4. `reader.current()`, or `NO_PUBLISHED_RULESET`.
5. Pin `new PinnedVersions(pointer.catalog(), pointer.ruleset(), PredicateEvaluator.ENGINE_VERSION, null, null, null)`.
6. Compute the fingerprint from the two content hashes, and the request hash.
7. Build `Scan.accepted(tenant, UUID.randomUUID(), ...)` at `clock.instant()`, and the outbox event: `new OutboxEvent(tenant, UUID.randomUUID(), "scan.requested", 1, codec.encode(new ScanRequested(1, scanId, tenant, fingerprint)), now)`.
8. `scans.accept(new AcceptCommand(scan, key, requestHash, event, settings.expiry(), now))`.
9. By kind:
   - `KEY_REUSED`: `telemetry.request("rejected", "idempotency_key_reused")`, then throw `IDEMPOTENCY_KEY_REUSED`.
   - `ADMISSION_LIMIT`: `telemetry.request("rejected", "admission_limit")`, log `scan.admission.refused` with `tenant_ref`, `active_tenant` and `active_global`, then throw `ADMISSION_LIMIT`.
   - `ACCEPTED`: `telemetry.request("accepted", "none")`, `telemetry.admitted(...)`, then `relay.fastPath(event, outcome.scan())`. The fast path runs after `accept` has committed, so a publisher failure cannot roll the scan back (NFR-05, ARCH-19, SCAN-13).
   - `REPLAYED` and `DEDUPLICATED`: `telemetry.request("deduplicated", "none")`.
10. Return the outcome.

Every other `ScanException` thrown in steps 2–4 records `telemetry.request("rejected", code.toLowerCase(Locale.ROOT))` before it propagates.

`@Implements` on `ScanAcceptance`: FR-09, NFR-05, ARCH-19, SCAN-01, SCAN-09, SCAN-10, SCAN-12, SCAN-13, REL-11, AC-07, AC-08, ING-22, DATA-37, DEC-RELAY.

`ScanReads(ScanRepository scans, ScanResultRepository results, ScanSettings settings, Clock clock)`:
- `status(id)`: find the scan or throw `SCAN_NOT_FOUND`. When `expiredAt(now, expiry)` holds, compare-and-set it to `EXPIRED` and return the re-read row.
- `result(id)`: `SCAN_NOT_FOUND`, then `RESULT_NOT_READY` unless `COMPLETED`, then `results.find(id)`. A completed scan without a result row is an `IllegalStateException`.
- `cancel(id)`: `SCAN_NOT_FOUND`. A terminal or `CANCEL_REQUESTED` scan is returned unchanged. Otherwise compare-and-set `moveTo(CANCEL_REQUESTED)`; on a lost race, re-read and repeat at most 3 times, then return the re-read row.

`@Implements` on `ScanReads`: SCAN-04, SCAN-05, SCAN-06.

`OutboxRelay.fastPath(event, scan)`:
1. `publisher.publish(topic, event.payloadJson(), Map.of("eventType", event.eventType(), "schemaVersion", Integer.toString(event.schemaVersion())))`.
2. `outbox.markPublished(event.eventId(), clock.instant())`.
3. `scans.update(scan.moveTo(QUEUED, now), scan.version())`; the boolean is ignored, because the worker also accepts `ACCEPTED`.
4. `telemetry.published("fast_path", true)`.

Any `RuntimeException` from steps 1–3 is caught, logged as `outbox.fast_path.failed` with `event_id` and `error` = the simple class name, and recorded as `published("fast_path", false)`. The drain (Task 6) publishes the row later. Steps 2 and 3 are separate statements: each is idempotent, and a crash between them leaves a published row with an `ACCEPTED` scan, which the worker accepts.

`@Implements` on `OutboxRelay`: DEC-RELAY, SCAN-14, DATA-37.

- [ ] **Step 5: Implement the adapters**

`JdbcScanRepository(DataSource pool, Clock clock)`. Every statement runs inside `TenantScopedJdbc.inCurrentTenant(...)`.

`accept(cmd)` runs in one transaction (`TransactionTemplate` on the pool):
1. `select pg_advisory_xact_lock(7400401)` (decision 8).
2. Lazy expiry for the tenant:
   ```sql
   update comply.scan set status = 'EXPIRED', version = version + 1, resume_status = null, status_changed_at = :now
    where status in ('ACCEPTED', 'QUEUED', 'FAILED_RETRYABLE') and accepted_at <= :cutoff
   ```
   with `cutoff = now - expiry`.
3. `select request_hash, scan_id from comply.scan_idempotency_key where idempotency_key = :k`. A row with the same hash gives `REPLAYED` with that scan. A different hash gives `KEY_REUSED`.
4. Deduplicate:
   ```sql
   select * from comply.scan where fingerprint = :f
      and status not in ('CANCELLED', 'FAILED_PERMANENT', 'EXPIRED')
    order by accepted_at limit 1
   ```
   A row means: insert the key row pointing at it and return `DEDUPLICATED`.
5. Admission. Count the tenant's active scans with `select count(*) from comply.scan where status not in ('COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED')`, and read `select active_count from comply.scan_admission where singleton`. A tenant count of 2 or more, or a global count of 25 or more, gives `ADMISSION_LIMIT`. Nothing is inserted, but the expiry updates commit.
6. Insert the scan row (`classifier_version`, `prompt_version` and `model_version` as SQL NULL), the key row and the `outbox_event` row. Return `ACCEPTED` with `tenantActive + 1` and `globalActive + 1`.

`find(id)` maps every column. `update(next, expected)`:

```sql
update comply.scan set status = :status, version = :version, resume_status = :resume,
       status_changed_at = :changed, completed_at = :completed, failure_code = :code
 where scan_id = :id and version = :expected
```

It returns `rows == 1`.

`JdbcScanResultRepository(DataSource pool)`:
- `insert` runs in one transaction. It inserts the `scan_result` row with `on conflict (tenant_id, scan_id) do nothing`. Only when that inserted a row does it insert the `applicability_result` rows. `trace` is written as a JSON object `{"path","op","value","factsRead":[...],"children":[...]}` through the Boot `ObjectMapper`.
- `find` reads the header row, then the result rows ordered by `rule_id`, and decodes `trace` back to `TraceNode`.

`JdbcOutboxRelayRepository(DataSource apiPool, Clock clock)`, Task 5 part: `markPublished(eventId, at)` runs `update comply.outbox_event set published_at = :at where event_id = :id and published_at is null` inside `inCurrentTenant`. Zero rows is not an error.

`ScanRequestedV1Codec(ObjectMapper mapper)`:
- `encode` writes exactly `{"schemaVersion":1,"scanId":"…","tenantRef":"…","fingerprint":"sha256:…"}`, members in that order.
- `decode`:
  - unparseable JSON or a non-object gives `MALFORMED`;
  - a missing or non-integer `schemaVersion` gives `MISSING_MEMBER`;
  - a `schemaVersion` other than 1 gives `UNKNOWN_MAJOR`;
  - a missing `scanId`, `tenantRef` or `fingerprint` gives `MISSING_MEMBER`;
  - a value that does not parse as a UUID or `ContentHash` gives `MALFORMED`;
  - unknown members are ignored (DATA-38).
- `@Implements({"DATA-38", "TEST-12"})`.

`UnconfiguredCommandPublisher` throws `IllegalStateException("pubsub not configured")` from `publish`. `ScanConfiguration` uses it when `comply.pubsub.project` is blank.

`ScanAdapters` gains `scanRepository(DataSource)`, `scanResultRepository(DataSource)` and `outboxRelayRepository(DataSource)` factory methods.

- [ ] **Step 6: Write the controller, DTOs and OpenAPI paths**

`ScanController` (`@Implements` FR-09, SCAN-01, SCAN-02, SCAN-04, SCAN-05, SCAN-06, SCAN-08):
- `POST /v1/scans`:
  - Header `Idempotency-Key`. A missing header reaches the service as null.
  - Body `ScanRequest {"contextVersionId","scopeVersionId","options"?}`. `options` must be absent or `{}`; anything else gives `INVALID_REQUEST`. A `tenantId` member anywhere gives 400 `TENANT_ID_NOT_ALLOWED`, using the same body pre-check as `ContextController`.
  - `ACCEPTED` gives 202, `Location: /v1/scans/{scanId}`, and `ScanAccepted`.
  - `REPLAYED` and `DEDUPLICATED` give 200 with the same body plus `"deduplicated": true`.
- `GET /v1/scans/{scanId}` gives 200 with `ScanStatusResponse {"scanId","status","catalogVersion","rulesetVersion","engineVersion","acceptedAt","statusChangedAt","completedAt"?,"failureCode"?,"acknowledgment"}`. `acknowledgment` is `RESULT_PERSISTED` when `COMPLETED`, else `DURABLY_ACCEPTED`.
- `GET /v1/scans/{scanId}/result` gives 200 with `ScanResultResponse {"scanId","counts":{six lower-camel members},"contentHash","evidenceBundleHash","engineVersion","evaluatedAt","results":[{"ruleId","predicateHash","result","value","reviewStatus","matched","unmatched","factsUsed","missingFacts","locators","trace","evaluatedAt","engineVersion"}]}`.
- `POST /v1/scans/{scanId}/cancel` gives 202 with `ScanStatusResponse`.
- `ScanAccepted {"scanId","status","catalogVersion","rulesetVersion","estimatedCompletionSeconds","acknowledgment":"DURABLY_ACCEPTED","deduplicated"?}`. `@Implements({"SCAN-03"})`.
- `ScanProblems` adds the header `Retry-After: 30` on `ADMISSION_LIMIT`.
- `openapi/scan.yaml` gains the four scan operations with `additionalProperties: false` on `ScanRequest`, the 202 and 200 bodies, and every error code.
- `application.yaml` gains the `comply.scan.*` and `comply.pubsub.*` keys from the Global Constraints.

- [ ] **Step 7: Write the API ITs**

`RecordingCommandPublisher` (test, `@Primary` through a `@TestConfiguration`) records `(topic, messageJson, attributes)` and has `failNext(int n)`. Both ITs use it.

`ScanApiIT`: same base as `ContextScopeApiIT`. Each test seeds one published ruleset with `ScanSeeds.publishedRuleset`, and a context and scope through the API.

| Test | Tags | Asserts |
|---|---|---|
| `FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` | FR-09, SCAN-02, SCAN-03, AC-07 | POST gives 202, `Location: /v1/scans/{uuid}`, and a body with exactly the six members and `acknowledgment = DURABLY_ACCEPTED`. The scan row exists before the response returns. The status is `QUEUED` (fast path succeeded). The 202 body validates against `openapi/scan.yaml` with `OfflineJsonSchemas`, as do the status and 409 bodies of the other tests. |
| `FR10_INV04_aScanPinsEveryVersion` | FR-10, INV-04 | The scan row's `catalog_version_id` and `ruleset_version_id` equal `current_published`. `engine_version = 'engine/1'`; classifier, prompt and model are NULL. A later `ScanSeeds.publishedRuleset` changes `current_published` but not the scan row or its `GET` body. |
| `NFR05_ARCH19_aFailingPublisherStillLeavesTheScanAndOutboxRowCommitted` | NFR-05, ARCH-19 | With `failNext(1)`, POST still gives 202. The scan is `ACCEPTED`, and its `outbox_event` row exists with `published_at` NULL. |
| `INV02_SCAN10_aScanPinsTheCurrentPublishedVersionsOrIsRefused` | INV-02, SCAN-10 | With no published ruleset, POST gives 409 `NO_PUBLISHED_RULESET` and inserts no scan, key or outbox row. |
| `AC08_ING22_aMatchingRequestIsDeduplicatedAndAnyChangedInputIsNot` | AC-08, ING-22 | A second POST with a new key and the same context and scope gives 200, the same `scanId`, and `deduplicated: true`. A context resubmitted with the same assertions (new version id, same hash) also deduplicates. A context with one changed value gives a new `scanId`. |
| `SCAN01_SCAN12_idempotencyKeyIsRequiredAndReplaysOrRefuses` | SCAN-01, SCAN-12 | No header, and a 7-character key, give 400 `IDEMPOTENCY_KEY_REQUIRED`. The same key and body give 200 with the same `scanId`. The same key with another scope gives 422 `IDEMPOTENCY_KEY_REUSED`. |
| `SCAN04_SCAN05_statusAndResultReadsFollowTheAcknowledgmentContract` | SCAN-04, SCAN-05 | `GET` of a queued scan gives `DURABLY_ACCEPTED`. Its `/result` gives 409 `RESULT_NOT_READY`. After a test-only move to `COMPLETED` with a seeded result (`ScanSeeds.completedResult`), `GET` gives `RESULT_PERSISTED` and `/result` gives 200 with the counts. An unknown id gives 404 `SCAN_NOT_FOUND`. |
| `SCAN06_cancelMovesANonTerminalScanToCancelRequested` | SCAN-06 | Cancel gives 202 and `CANCEL_REQUESTED`. A second cancel gives 202, unchanged. Cancel of a `COMPLETED` scan gives 202, still `COMPLETED`. |
| `SCAN08_aTenantIdInTheBodyIsRefusedAndTheTenantComesFromThePrincipal` | SCAN-08 | A body with `tenantId` gives 400 `TENANT_ID_NOT_ALLOWED`. The scan row's `tenant_id` is the principal's tenant. |
| `SCAN09_contextAndScopeMustBelongToTheTenantAndToEachOther` | SCAN-09 | Tenant B's context gives 404 `CONTEXT_NOT_FOUND`. B's scope gives 404 `SCOPE_NOT_FOUND`. A scope for another of A's contexts gives 422 `SCOPE_CONTEXT_MISMATCH`. |
| `SCAN13_theScanAndItsOutboxEventAreInsertedInOneTransaction` | SCAN-13 | After an accept, exactly one `outbox_event` row has `event_type = 'scan.requested'` and a payload naming the scan. A trigger installed by the test (as the superuser) that fails the outbox insert makes POST give 500 and leaves no scan row and no key row. The test drops the trigger in `finally`. |

`ScanAdmissionIT`:

| Test | Tags | Asserts |
|---|---|---|
| `REL11_SCAN12_admissionStopsAtTwoPerTenantAndTwentyFiveGlobally` | REL-11, SCAN-12 | Two accepts for tenant A succeed. The third gives 429 `ADMISSION_LIMIT` with `Retry-After: 30`. Cancelling one and completing it through `ScanSeeds` frees a slot. 25 active scans across 13 seeded tenants make a 26th tenant's first scan give 429. Expiry: a scan with `accepted_at` moved back beyond `PT1H` (as the superuser, with the trigger disabled for that statement only) is `EXPIRED` after the next accept and no longer counts. 10 concurrent accepts from 10 fresh tenants with the global count at 20 admit exactly 5. |

- [ ] **Step 8: Run the tests**

Run the core tests, then: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='ScanApiIT,ScanAdmissionIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 9: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/scan platform/comply-core/src/test/java/io/github/mjh5153/comply/scan platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/json/ScanRequestedV1Codec.java platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/pubsub platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/ScanSeeds.java platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api platform/comply-api/src/main/resources/openapi/scan.yaml platform/comply-api/src/main/resources/application.yaml platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ScanApiIT.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ScanAdmissionIT.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/testing/RecordingCommandPublisher.java
git commit -m "Accept scans with idempotency, deduplication, admission and a fast-path relay"
```

## Task 6: Outbox drain, Pub/Sub publisher, replay and message compatibility

**Files:**
- Create (core `scan/application/`): `DrainReport`; modify `OutboxRelay` (`drain()`)
- Modify (core `scan/application/port/`): `OutboxRelayRepository` (`publishOldest`, `oldestUnpublishedAge`, nested `PendingEvent`), `ScanRepository` (`insertOutbox`)
- Create (core `scan/domain/`): `TransientFailure`
- Create (adapters): `adapters/jdbc/RelayPool`, `adapters/fetch/PubSubRestPublisher`, `adapters/fetch/MetadataServerToken`
- Modify (adapters): `adapters/jdbc/JdbcOutboxRelayRepository` (relay-pool methods), `adapters/jdbc/JdbcScanRepository` (`insertOutbox`)
- Create (api): `web/OutboxDrainController`, `web/AdminScanController`, `dto/DrainResponse`, `security/ScanOperatorAccess`, `security/OperatorTargetAuthenticator`
- Modify (api): `config/ScanConfiguration` (relay pool, publisher), `application.yaml` (`comply.relay.*`, `comply.relay-db.*`, `comply.relay-pool-size`), `openapi/scan.yaml` (replay)
- Create tests:
  - adapters `adapters/json/ScanRequestedCompatibilityTest.java`, `adapters/fetch/PubSubRestPublisherTest.java`;
  - fixtures `src/test/resources/scan-requested/v0.json`, `v1.json`, `v1-next-minor.json`, `v2-major.json`;
  - api `OutboxDrainIT.java`, `ScanReplayIT.java`.

**Interfaces:**
- Consumes: `OutboxRelay`, `ScanRepository`, `ScanMessageCodec`, `ScanRequestedV1Codec`, `ScanTelemetry`, `RecordingCommandPublisher` (Task 5); `AuditLog`/`JdbcAuditLog`, `AdminProblems`, `comply.operator-tenant-id` (earlier phases); `PostgresTestDatabase.loginAs("outbox_relay")` (Task 2).
- Produces:
  - `TransientFailure extends RuntimeException`: `TransientFailure(String code)`, `String code()`. The message is the code only.
  - `OutboxRelayRepository`:
    - `Optional<PendingEvent> publishOldest(Duration minAge, Instant now, Consumer<PendingEvent> publish)`: one transaction that locks the oldest unpublished row older than `minAge`, calls `publish`, and sets `published_at = now`. If `publish` throws, the transaction rolls back and the exception propagates.
    - `Optional<Duration> oldestUnpublishedAge(Instant now)`.
    - `record PendingEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson)`.
  - `DrainReport(int published, int failed)`.
  - `OutboxRelay.drain()` returns `DrainReport`; `OutboxRelay.replay(UUID scanId)` returns `OutboxEvent`.
  - `PubSubRestPublisher(OkHttpClient client, String endpoint, String project, Supplier<String> token) implements CommandPublisher`.
  - `MetadataServerToken implements Supplier<String>`.
  - `RelayPool.dataSource()` returns `Optional<DataSource>`, empty when `comply.relay-db.url` is blank.
  - `ScanRepository.insertOutbox(OutboxEvent)`: a plain insert in the current tenant.
  - `ScanOperatorAccess(String operatorTenantId)` with `void require(String role)` and `<T> T asTenant(String targetTenant, Callable<T> body)`.
  - `OperatorTargetAuthenticator implements TenantAuthenticator` (`runtime.api.security`): accepts only `operator-target:<uuid>` and returns `new AuthenticatedPrincipal(TenantId.of(uuid), "scan-operator", Set.of())`. It is not a Spring bean, so the bearer filter never sees it.

- [ ] **Step 1: Write the fixtures and the failing adapter tests**

Fixtures (UTF-8, one JSON object each):
- `v0.json`: `{"schemaVersion":0,"scanId":"…","tenantRef":"…","fingerprint":"sha256:…"}`;
- `v1.json`: the golden v1 payload, exactly what `encode` writes for fixed ids;
- `v1-next-minor.json`: `v1.json` plus `"priority":"low"` and `"trace":{"x":1}`;
- `v2-major.json`: `v1.json` with `"schemaVersion":2`.

`ScanRequestedCompatibilityTest`:

| Test | Tags | Asserts |
|---|---|---|
| `DATA38_TEST12_consumersReadPreviousAndNextMinorVersionsAndRefuseAnUnknownMajor` | DATA-38, TEST-12 | `v1.json` decodes to the fixed record. `v1-next-minor.json` decodes to the same record. `v2-major.json` and `v0.json` throw `Rejected` with `UNKNOWN_MAJOR`. Removing `scanId` gives `MISSING_MEMBER`, and `"not json"` gives `MALFORMED`. No `Rejected` message contains any input text. |
| `TEST12_mixedVersionProducerAndConsumerRoundTrip` | TEST-12 | `encode` of the fixed record equals `v1.json` byte for byte. `decode(encode(r))` equals `r` for 100 random records. A producer that adds unknown members (simulated by merging extra members into the encoded JSON) still decodes. |

`PubSubRestPublisherTest` (WireMock on `localhost` with a dynamic port; no other host):

| Test | Tags | Asserts |
|---|---|---|
| `SCAN14_publishPostsTheBase64MessageWithABearerToLocalhostOnly` | SCAN-14 | `publish("comply-scan-commands", json, attrs)` sends one `POST /v1/projects/p1/topics/comply-scan-commands:publish` with `Authorization: Bearer tok`, `Content-Type: application/json` and body `{"messages":[{"data":base64(json),"attributes":{"eventType":"scan.requested","schemaVersion":"1"}}]}`. A 200 `{"messageIds":["1"]}` returns normally. The constructor refuses an `http://` endpoint unless the host is `localhost` or `127.0.0.1`. |
| `TEST08_timeouts429And5xxFailWithoutRetryInTheAdapter` | TEST-08 | 429, 500 and 503 each throw `TransientFailure` with code `PUBSUB_UNAVAILABLE` after exactly one request. A response delayed beyond a 200 ms client timeout throws `TransientFailure("PUBSUB_TIMEOUT")`. 400 and 403 throw `IllegalStateException("pubsub rejected: <status>")`. No exception message contains the payload or the token. |

- [ ] **Step 2: Run them and see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='ScanRequestedCompatibilityTest,PubSubRestPublisherTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the compatibility test passes (the codec exists from Task 5); the publisher test fails to compile.

- [ ] **Step 3: Implement the publisher and the token source**

`PubSubRestPublisher` (`@Implements({"SCAN-14", "TEST-08"})`):
- Lives in `adapters.fetch`, the only package allowed to use OkHttp (`CUR02_onlyTheFetcherPackageUsesOkHttp`, decision 18).
- The endpoint must be `https://`, or `http://localhost` / `http://127.0.0.1` for tests.
- Builds the URL `{endpoint}/v1/projects/{project}/topics/{topic}:publish`. Base64-encodes the UTF-8 message (standard alphabet, with padding).
- The client is built by `ScanConfiguration` with `callTimeout = comply.pubsub.timeout` and `retryOnConnectionFailure(false)`.
- Responses: 2xx returns. 429 or 5xx throws `TransientFailure("PUBSUB_UNAVAILABLE")`. An `InterruptedIOException` throws `TransientFailure("PUBSUB_TIMEOUT")`; any other `IOException` throws `TransientFailure("PUBSUB_UNAVAILABLE")`. Anything else throws `IllegalStateException("pubsub rejected: " + status)`.
- No retry loop: the relay and Pub/Sub own retries.

`MetadataServerToken` (`adapters.fetch`):
- GET `http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token` with `Metadata-Flavor: Google`.
- Caches the token until 60 s before `expires_in`.
- Is used only in production. No test constructs it against a real host. `toString` never prints the token.

- [ ] **Step 4: Implement the drain and replay**

`OutboxRelay.drain()`:
- Loop at most `settings.relayBatch()` times. Each iteration calls `outbox.publishOldest(settings.drainAge(), clock.instant(), e -> publisher.publish(topic, e.payloadJson(), attrs(e)))`.
- Empty means stop. A thrown `RuntimeException` counts one failure, is logged as `outbox.drain.failed` with `error` = the simple class name, and stops the loop.
- After the loop, it records `telemetry.oldestUnpublished(outbox.oldestUnpublishedAge(now).orElse(Duration.ZERO))` and `published("drain", ok)` per event. It logs `outbox.drain` with `published_count`.
- Returns `new DrainReport(published, failed)`.
- The drain never touches `scan` rows (the relay role cannot). The worker accepts `ACCEPTED`.

`OutboxRelay.replay(scanId)`:
- It runs inside the target tenant, bound by `ScanOperatorAccess.asTenant` (below).
- Find the scan or `SCAN_NOT_FOUND`. A terminal scan gives `SCAN_TERMINAL`.
- Insert a fresh outbox row with a new `eventId` and the same `ScanRequested` payload, through `ScanRepository.insertOutbox(OutboxEvent)`.
- Then `fastPath` it. Return the event.

`JdbcOutboxRelayRepository(DataSource apiPool, Optional<DataSource> relayPool, Clock clock)`:
- `publishOldest` on the relay pool, in one `TransactionTemplate` transaction:
  ```sql
  select tenant_id, event_id, event_type, schema_version, payload::text from comply.outbox_event
   where published_at is null and created_at < :cutoff
   order by created_at, event_id limit 1 for update skip locked
  ```
  then call `publish`, then `update comply.outbox_event set published_at = :now where tenant_id = :t and event_id = :e`.
- `oldestUnpublishedAge`: `select min(created_at) from comply.outbox_event where published_at is null` on the relay pool.
- With no relay pool, both throw `IllegalStateException("relay pool not configured")`.
- `@Implements({"DEC-RELAY-ROLE", "DATA-37"})`.

`RelayPool` (`@Implements({"DEC-RELAY-ROLE"})`): a separate `HikariDataSource` with `maximumPoolSize = comply.relay-pool-size` (2) and the `comply.relay-db.*` URL, user and password. It is not a Spring `DataSource` bean, so Boot's primary pool, Flyway and JPA never see it. It is closed on context shutdown.

`OutboxDrainController`:
- `POST /internal/outbox/drain` requires `ScanOperatorAccess.require("OUTBOX_RELAY")`.
- Returns 200 `DrainResponse {"published","failed"}`.
- With no relay pool it returns 503 `RELAY_NOT_CONFIGURED`.
- `@Implements({"DEC-RELAY", "DATA-37"})`.

`AdminScanController`:
- `POST /v1/admin/scans/{scanId}/replay?tenant={tenantUuid}` requires `SCAN_OPERATOR`.
- Calls `scanOperatorAccess.require("SCAN_OPERATOR")`, then `scanOperatorAccess.asTenant(tenantParam, () -> relay.replay(scanId))`. The query parameter stays a `String`: `SEC01_INV07` forbids `TenantId` parameters and `TenantId.of` in `runtime.api` outside `security`, and forbids constructing a principal outside a `TenantAuthenticator` in `runtime.api.security` or `adapters.identity`. A malformed `tenant` gives 400 `INVALID_REQUEST`.
- Writes audit action `scan.replay` with outcome `SUCCEEDED` or `REJECTED` under the target tenant.
- Returns 202 `{"scanId","eventId"}`; 409 `SCAN_TERMINAL`; 404 `SCAN_NOT_FOUND`.
- `@Implements({"REL-06", "SCAN-23"})`.

`ScanOperatorAccess` (`runtime.api.security`; `@Implements({"SCAN-23"})`), built like the existing `OperatorAccess` from `comply.operator-tenant-id`:
- `require(role)`: unset or malformed configuration, a principal of another tenant, or a missing role gives 403 `NOT_OPERATOR` (as a `ScanException`).
- `asTenant(targetTenant, body)`: parses the UUID (400 `INVALID_REQUEST` on failure), gets the principal from `new OperatorTargetAuthenticator().authenticate("operator-target:" + uuid)`, and runs `TenantContext.callAs(principal, body)`.

`application.yaml` gains:
- `comply.relay.batch: 100`;
- `comply.relay.drain-age: PT30S`;
- `comply.relay-pool-size: 2`;
- `comply.relay-db.url: ${COMPLY_RELAY_DB_URL:}`, with `username` and `password` the same way.

- [ ] **Step 5: Write the API ITs**

`OutboxDrainIT`. It sets `comply.relay-db.*` from `PostgresTestDatabase.loginAs("outbox_relay")` and `comply.relay.drain-age=PT0S`. The operator token is `test:<operator uuid>:ops:OUTBOX_RELAY`.

| Test | Tags | Asserts |
|---|---|---|
| `DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly` | DEC-RELAY, DEC-RELAY-ROLE, DATA-37 | With `failNext(2)`, two scans from tenants A and B are accepted and left unpublished. A drain gives `{"published":2,"failed":0}`, the publisher saw both payloads, and both rows have `published_at`. While a test publisher blocks on a latch mid-drain, `pg_stat_activity` (read as the superuser) shows an `idle in transaction` session whose `usename` is the relay login; no `api_rw` session holds a transaction open. A tenant token gives 403 `NOT_OPERATOR`. With `drain-age=PT30S` and a fresh row, the drain publishes 0. |
| `NFR04_INV16_aRowPublishedTwiceIsHarmless` | NFR-04, INV-16 | The fast path publishes, then a test marks the row unpublished as the superuser (trigger disabled for that statement only), and a drain republishes. The publisher saw the same payload twice. The scan row is unchanged by the drain. A second `markPublished` on the published row is a no-op, not an error. |
| `TEST07_repeatedDrainsPublishEachRowOnce` | TEST-07 | Five unpublished rows; three concurrent drain calls, then two more sequential ones. The publisher saw each `eventId` exactly once (`skip locked`). The fifth drain gives `published: 0`. With `failNext(1)` during a drain of three rows, the report is `{"published":0,"failed":1}` and the next drain publishes all three. |

`ScanReplayIT`:

| Test | Tags | Asserts |
|---|---|---|
| `REL06_SCAN23_replayWritesAFreshOutboxRowForANonTerminalScanAndIsAudited` | REL-06, SCAN-23 | Replay of a `QUEUED` scan gives 202 with a new `eventId`. A second outbox row exists with the same payload, and the publisher saw it. The audit log has `scan.replay` / `SUCCEEDED` under the scan's tenant. Replay of a `COMPLETED` scan gives 409 `SCAN_TERMINAL` and is audited `REJECTED`. A token with role `OUTBOX_RELAY` gives 403 `NOT_OPERATOR`. An unknown scan gives 404. |

- [ ] **Step 6: Run the tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='OutboxDrainIT,ScanReplayIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 7: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/scan platform/comply-core/src/test/java/io/github/mjh5153/comply/scan platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/PubSubRestPublisher.java platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/MetadataServerToken.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/json/ScanRequestedCompatibilityTest.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/PubSubRestPublisherTest.java platform/comply-adapters/src/test/resources/scan-requested platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api platform/comply-api/src/main/resources/application.yaml platform/comply-api/src/main/resources/openapi/scan.yaml platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/OutboxDrainIT.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ScanReplayIT.java
git commit -m "Drain the outbox on a relay pool, publish to Pub/Sub over REST and replay scans"
```

## Task 7: Evidence bundles

**Files:**
- Create (core `scan/domain/`): `EvidenceBundle`
- Create (core `scan/application/`): `EvidenceAssembler`
- Create (core `scan/application/port/`): `EvidenceBundleStore`
- Create (adapters): `adapters/jdbc/JdbcEvidenceBundleStore`
- Create tests: core `scan/application/EvidenceAssemblerTest.java`; adapters `adapters/jdbc/JdbcEvidenceBundleStoreIT.java`.

**Interfaces:**
- Consumes: `PublishedRule`, `PublishedRulesetReader.unitBodies(CatalogVersionId, Collection<String>)` (Task 4); `DerivedCopy` (`name()`, `rebuild(String fromVersion)`, `invalidate(String key)`, `purge(TenantId)`) and `DerivedCopyRegistry.register(DerivedCopy)`.
- Produces:
  - `EvidenceBundle(CatalogVersionId catalog, ContentHash ruleSetHash, ContentHash bundleHash, SortedMap<String, String> bodies, Instant createdAt)`:
    - `static ContentHash ruleSetHashOf(List<UUID> ruleIds)`: `rule-set/1` then one sorted rule id per line;
    - `static ContentHash bundleHashOf(CatalogVersionId, SortedMap<String, String>)`: `evidence-bundle/1`, then `catalog|<id>`, then one `locator|<sha256 of body>` line per locator in order.
    - The key has no locale (DEC-LOCALE).
  - Port `EvidenceBundleStore`: `Optional<EvidenceBundle> find(CatalogVersionId, ContentHash ruleSetHash)` and `void put(EvidenceBundle)` (insert, `on conflict do nothing`).
  - `EvidenceAssembler(PublishedRulesetReader reader, EvidenceBundleStore store, Clock clock)` with `EvidenceBundle assemble(CatalogVersionId catalog, List<PublishedRule> rules)`.
  - `JdbcEvidenceBundleStore(DataSource workerPool, PublishedRulesetReader reader, Clock clock) implements EvidenceBundleStore, DerivedCopy`, with `name() = "evidence_bundle"`.

- [ ] **Step 1: Write the failing core test**

`EvidenceAssemblerTest` (fakes: an in-memory store and `FakeRulesetReader` with unit bodies):

| Test | Tags | Asserts |
|---|---|---|
| `ING20_DECLOCALE_aBundleIsReusedForTheSameCatalogVersionAndRuleSet` | ING-20, DEC-LOCALE | The first `assemble` reads `unitBodies` once and stores one bundle. A second call with the same rules in another order reads nothing and returns an equal bundle. One more rule gives a new `ruleSetHash` and a new bundle. The bundle's members are exactly the five record components, none named `locale`, and `ruleSetHashOf` takes rule ids only. |
| `DATA22_theResultKeepsLocatorsAndABundleHashThatARebuildReproduces` | DATA-22 | The bodies cover every rule's unit and supporting locators. Deleting the stored bundle and assembling again gives the same `bundleHash`. A body changed in the fake reader gives a different `bundleHash` on rebuild. A locator missing from `unitBodies` throws `ScanException(PINNED_VERSION_MISSING)` (a Global Constraints worker failure code). The cache is never the evidence: the bundle stores bodies, and the result keeps the locators plus `bundleHash` (asserted in Task 8). |

- [ ] **Step 2: Run it and see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=EvidenceAssemblerTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Implement**

`EvidenceAssembler.assemble(catalog, rules)`:
1. `ruleSetHash = EvidenceBundle.ruleSetHashOf(rule ids)`.
2. `store.find(catalog, ruleSetHash)`: if present, return it.
3. Otherwise collect each rule's `unitLocator` and `supportingLocators` into a `TreeSet`, read `reader.unitBodies(catalog, locators)`, and require every locator to be present (`PINNED_VERSION_MISSING`).
4. Build the bundle, `store.put` it, and return `store.find(...)`, so a concurrent writer's row wins.

`@Implements`:
- `EvidenceAssembler`: ING-20, DATA-22.
- `EvidenceBundle`: DEC-LOCALE, ARCH-20.
- `JdbcEvidenceBundleStore`: NFR-07, ARCH-20, ING-20.

`JdbcEvidenceBundleStore`, on the worker pool with no tenant binding (a shared table):
- `find`: `select bundle_hash, body::text, created_at from comply.evidence_bundle where catalog_version_id = :c and rule_set_hash = :h`. `body` is `{"bodies":{"<locator>": <unit body JSON>, …}}`.
- `put`: `insert … on conflict (catalog_version_id, rule_set_hash) do nothing`.
- `invalidate(catalogVersionId)`: `delete from comply.evidence_bundle where catalog_version_id = :c`.
- `rebuild(fromVersion)`: for each stored bundle of that catalog version, re-read the bodies, recompute `bundleHash`, and delete the row when it differs. The next scan rebuilds it.
- `purge(tenantId)`: deletes nothing and returns, because a bundle holds no tenant data (decision 16).
- `ScanAdapters` registers it with the `DerivedCopyRegistry` bean when one exists.

- [ ] **Step 4: Write the IT**

`JdbcEvidenceBundleStoreIT` (adapters; `PostgresTestDatabase`, `worker_rw` login):

| Test | Tags | Asserts |
|---|---|---|
| `NFR07_ARCH20_bundlesHoldNoTenantDataAndPurgeDeletesNothing` | NFR-07, ARCH-20 | After a put, the row's columns are the five from V9, and `body` contains only locators and unit bodies: a recursive scan of the JSON finds no key in {`tenantId`, `tenant_id`, `tenantRef`, `subject`, `factId`, `scope`, `context`, `prompt`, `result`}. Tenant A's and B's context values, seeded as distinct sentinel strings, appear nowhere in `body::text`. `purge(A)` leaves the row count unchanged. `invalidate(c)` removes the catalog's rows. `put` twice keeps one row. As `api_rw`, inserting into `evidence_bundle` fails with 42501. |

- [ ] **Step 5: Run the tests**

Run the core test, then: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=JdbcEvidenceBundleStoreIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 6: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/scan platform/comply-core/src/test/java/io/github/mjh5153/comply/scan platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcEvidenceBundleStoreIT.java
git commit -m "Assemble shared evidence bundles keyed by catalog version and rule set"
```

## Task 8: Worker execution

**Files:**
- Create (core `scan/application/`): `ScanExecution`, `DeliveryOutcome`
- Create (adapters): `adapters/identity/ScanCommandAuthenticator`, `adapters/jdbc/JdbcFailures`
- Create (worker `runtime/worker/`): `PushController`, `WorkerConfiguration`; `security/PushAuthenticator`, `security/DenyAllPushAuthenticator`
- Modify (worker): `src/main/resources/application.yaml` (`comply.scan.*`), `pom.xml` (test dependencies)
- Modify (api): `pom.xml` (`maven-jar-plugin` `test-jar` execution, decision 10)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java` (the NG-10/NG-03 rule)
- Create tests:
  - core `scan/application/ScanExecutionTest.java`;
  - worker `TestPushAuthenticator.java`, `WorkerTestSupport.java`, `PushControllerIT.java`, `ScanWorkerIdempotencyIT.java`, `ScanWorkerFailureIT.java`.

**Interfaces:**
- Consumes: `Scan`, `ScanState`, `ScanRepository`, `ScanResultRepository`, `ScanResult`, `ScanRequested`, `ScanMessageCodec`, `ScanTelemetry` (Task 5); `TransientFailure` (Task 6); `EvidenceAssembler` (Task 7); `ApplicabilityMapper.map(PublishedRule, Map<String, FactValue>, ScopeSelection, Set<String> provisionalFacts, Instant evaluatedAt)` (Task 3); `ContextRepository`, `ScopeRepository`, `PublishedRulesetReader`, `ScanSettings` (Task 4); `TenantAuthenticator.authenticate(String)`; `TenantContext.callAs`.
- Produces:
  - `enum DeliveryOutcome { PROCESSED(204, "processed"), DUPLICATE(204, "duplicate"), LEASE_HELD(503, "duplicate"), STALE(204, "stale"), POISON(400, "poison"), TRANSIENT(503, "transient"), PERMANENT(204, "permanent"), CANCELLED(204, "cancelled"), EXPIRED(204, "expired") }` with `int status()` and `String metricTag()`.
  - `ScanExecution(ScanRepository scans, ScanResultRepository results, ContextRepository contexts, ScopeRepository scopes, PublishedRulesetReader reader, EvidenceAssembler evidence, ScanTelemetry telemetry, ScanSettings settings, Clock clock)` with `DeliveryOutcome handle(ScanRequested message)`. It must run inside the message's tenant.
  - `ScanCommandAuthenticator implements TenantAuthenticator`: accepts only `scan-command:<uuid>` and returns `new AuthenticatedPrincipal(TenantId.of(uuid), "scan-worker", Set.of())`.
  - `PushAuthenticator`: `boolean accept(String authorizationHeader)`.
  - `JdbcFailures.translate(RuntimeException)` returns a `TransientFailure("DB_UNAVAILABLE")` for `TransientDataAccessException`, `RecoverableDataAccessException`, `DataAccessResourceFailureException` and `CannotGetJdbcConnectionException`, and returns the input otherwise.

- [ ] **Step 1: Write the failing core test**

`ScanExecutionTest` (fakes from `ScanFakes`, plus an in-memory `EvidenceBundleStore`; fixed clock):

| Test | Tags | Asserts |
|---|---|---|
| `FR11_SCAN19_resultsKeepMatchedMissingFactsEvidenceAndTraces` | FR-11, SCAN-19 | A `QUEUED` scan over three rules (one APPLICABLE, one REQUIRES_MORE_INFORMATION, one OUT_OF_SCOPE) gives `PROCESSED` and a stored result with three outcomes. Each outcome has a non-empty trace, `matched`/`unmatched` by node path, `factsUsed`, `missingFacts` (non-empty only for the second), and `locators` beginning with the unit locator. `counts()` sums to 3. `evidenceBundleHash` equals the assembler's bundle hash. `contentHash` equals `ScanResult.contentHashOf(outcomes)`. The scan is `COMPLETED`, having moved through `EVALUATING`, `RETRIEVING_EVIDENCE` and `PERSISTING`; the fake records each version. |
| `SCAN16_aRedeliveryObservesTheCurrentStateAndResumesOrExits` | SCAN-16 | A table over starting states: absent gives `STALE`; a fingerprint mismatch gives `POISON`; `COMPLETED`, `CANCELLED`, `FAILED_PERMANENT` and `EXPIRED` give `DUPLICATE` with no write; `CANCEL_REQUESTED` gives `CANCELLED`; `ACCEPTED`, `QUEUED` and `FAILED_RETRYABLE` (resume `RETRIEVING_EVIDENCE`) give `PROCESSED`; `EVALUATING` with a fresh lease gives `LEASE_HELD` with no write; `EVALUATING` with an expired lease gives `PROCESSED` after one takeover; an `ACCEPTED` scan past `PT1H` gives `EXPIRED`. A fake that flips the scan to `CANCEL_REQUESTED` between `EVALUATING` and `RETRIEVING_EVIDENCE` gives `CANCELLED` and no result. A fake reader that throws `TransientFailure` gives `TRANSIENT` and `FAILED_RETRYABLE` with `resumeStatus = EVALUATING` and code `DB_UNAVAILABLE`. `catalogExists = false` gives `PERMANENT` and `FAILED_PERMANENT` / `PINNED_VERSION_MISSING`. |

- [ ] **Step 2: Run it and see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ScanExecutionTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure.

- [ ] **Step 3: Implement `ScanExecution`**

`handle(message)` (`@Implements` FR-11, SCAN-06, SCAN-16, SCAN-19, NFR-04, INV-16, TEST-07, TEST-08, REL-06, NG-03), in order:
1. `scans.find(message.scanId())`. Absent gives `STALE`. A fingerprint not equal to `message.fingerprint()` gives `POISON`.
2. When `scan.expiredAt(now, expiry)` holds, compare-and-set it to `EXPIRED` and give `EXPIRED`.
3. A terminal status gives `DUPLICATE`.
4. `CANCEL_REQUESTED`: compare-and-set to `CANCELLED`, give `CANCELLED`.
5. Enter work:
   - `ACCEPTED` moves to `QUEUED`, then to `EVALUATING`;
   - `QUEUED` moves to `EVALUATING`;
   - `FAILED_RETRYABLE` moves to its `resumeStatus`;
   - a working state with `!leaseExpired(now, stageLease)` gives `LEASE_HELD`;
   - a working state with an expired lease gets `takeOver(now)`.
   Each step is one compare-and-set. A lost compare-and-set goes to step 8.
6. Run the stages from the current state, each followed by one compare-and-set move:
   - `EVALUATING`:
     - if `!reader.catalogExists(pinned.catalog())`, throw `ScanException(PINNED_VERSION_MISSING)`;
     - load `reader.rules(pinned.ruleset())`, the context's `facts()`, the scope's `selection()` and `reader.provisionalFacts()`;
     - map every rule with `ApplicabilityMapper.map(..., now)`;
     - keep the outcomes in memory and move to `RETRIEVING_EVIDENCE`.
   - `RETRIEVING_EVIDENCE`: `evidence.assemble(pinned.catalog(), rules)`, then move to `PERSISTING`. `EXPLAINING` is skipped (decision 17).
   - `PERSISTING`: `results.insert(new ScanResult(..., ScanResult.contentHashOf(outcomes), bundle.bundleHash(), ENGINE_VERSION, now))`, then move to `COMPLETED`.
   - A stage entered by resume or takeover without in-memory outcomes recomputes them. Evaluation is deterministic (TEST-03), so the stored result is identical.
   - Record `telemetry.stage(stage, took)` for each stage, and `telemetry.results(result)` once.
7. Give `PROCESSED`.
8. A lost compare-and-set re-reads the scan. `CANCEL_REQUESTED` is moved to `CANCELLED` and gives `CANCELLED`; anything else gives `DUPLICATE`.
9. Failures:
   - `TransientFailure`: best-effort `failRetryable(code)` (a lost compare-and-set is ignored), give `TRANSIENT`;
   - `ScanException` with `SCAN_RULE_INVALID` or `PINNED_VERSION_MISSING`: `failPermanent(code)`, give `PERMANENT`;
   - any other `RuntimeException`: `failRetryable("INTERNAL")`, give `TRANSIENT`.
   - Log `scan.failed` with `scan_id`, `failure_code` and `error` = the simple class name.

The JDBC adapters used by the worker wrap each call with `JdbcFailures.translate`, so a dropped connection reaches `ScanExecution` as `TransientFailure`.

- [ ] **Step 4: Implement the worker web layer**

`PushController` (`POST /internal/pubsub/scan-commands`; `@Implements` REL-06, REL-10, TF-09):
1. `pushAuthenticator.accept(Authorization)` false gives 403 and nothing else.
2. Parse the envelope `{"message":{"data","attributes","messageId","publishTime"},"subscription"}`. Malformed JSON, missing `data`, invalid base64, or attributes other than `eventType = scan.requested` and `schemaVersion = 1` give 400 (`POISON`).
3. `codec.decode(...)`; `Rejected` gives 400.
4. `scanCommandAuthenticator.authenticate("scan-command:" + message.tenant().value())`, then `TenantContext.callAs(principal, () -> execution.handle(message))`.
5. Respond with `outcome.status()` and no body. Record `telemetry.delivery(outcome.metricTag())`. Log `scan.delivery` with `scan_id`, `outcome` and the Pub/Sub `message_id`.
6. One message per request; the handler never fans out (REL-10).

`DenyAllPushAuthenticator` is the default `@Bean` (`@ConditionalOnMissingBean(PushAuthenticator.class)`). The production verifier of the Pub/Sub OIDC token is written in the deployment phase (spec §11 item 3).

`WorkerConfiguration` wires, on the worker pool:
- `JdbcScanRepository`, `JdbcScanResultRepository`, `JdbcContextRepository`, `JdbcScopeRepository`, `JdbcPublishedRulesetReader`;
- `JdbcEvidenceBundleStore`, `EvidenceAssembler`, `ScanRequestedV1Codec`, `ScanCommandAuthenticator`, `ScanExecution`;
- `ScanSettings` from `comply.scan.*`.

Worker `application.yaml` gains `comply.scan.expiry: PT1H`, `comply.scan.stage-lease: PT5M` and `comply.scan.estimated-completion-seconds: 60`. Add `REL-10` and `TF-09` to its first-line `# implements:` comment. `server.shutdown: graceful` and the thread bounds already exist. Add `spring.lifecycle.timeout-per-shutdown-phase: 25s`, below Cloud Run's 30 s.

Worker `pom.xml` gains test-scoped `comply-api` (plain jar), `comply-api` `test-jar`, `org.awaitility:awaitility` and `org.testcontainers:postgresql`.

`ArchitectureTest`:

```java
@Test
@Tag("NG-10")
@Tag("NG-03")
void NG10_NG03_scanHasNoPathToIngestionNormalizationOrFetching() {
    noClasses().that().resideInAnyPackage(ROOT + ".scan..", ROOT + ".rules..", ROOT + ".runtime.worker..")
            .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".ingestion..", ROOT + ".normalization..",
                    ROOT + ".adapters.fetch..", ROOT + ".adapters.normalize..", "okhttp3..")
            .check(classes);
}
```

- [ ] **Step 5: Write the worker ITs**

`WorkerTestSupport`:
- starts the worker on a random port against `PostgresTestDatabase` (`worker_rw` login), with `TestPushAuthenticator` (`@Primary`, accepts `Bearer test-push`);
- seeds a published ruleset, a context, a scope and a `QUEUED` scan with `ScanSeeds`;
- `push(ScanRequested)` posts the envelope and returns the status.

`PushControllerIT`:

| Test | Tags | Asserts |
|---|---|---|
| `REL06_aPoisonMessageIsRefusedWith400AndNeverActedOn` | REL-06 | Each gives 400 and leaves every scan row's `version` unchanged: invalid base64; `data` that is not JSON; `schemaVersion: 2`; attributes `eventType = other.event`; a valid message whose fingerprint differs from the scan's. A push without the bearer gives 403. No log line contains the decoded payload. |
| `REL10_TF09_oneScanPerRequestAndGracefulShutdownIsConfigured` | REL-10, TF-09 | One push processes exactly one scan, and a second seeded scan stays `QUEUED`. The live environment has `server.shutdown = graceful`, `spring.lifecycle.timeout-per-shutdown-phase = 25s` and `server.tomcat.threads.max = 8`. A redelivery of the processed message gives 204 and changes nothing. |

`ScanWorkerIdempotencyIT`:

| Test | Tags | Asserts |
|---|---|---|
| `SCAN06_SCAN16_aCancelRequestedMidScanEndsCancelled` | SCAN-06, SCAN-16 | A `@Primary` decorated `PublishedRulesetReader` blocks `rules()` on a latch. The push is sent on another thread. While it is blocked, the test moves the scan to `CANCEL_REQUESTED` as `api_rw` under the tenant. After the latch is released, the push gives 204, the scan is `CANCELLED`, and no `scan_result` row exists. |
| `NFR04_TEST07_INV16_duplicateAndOutOfOrderDeliveriesAreSafe` | NFR-04, TEST-07, INV-16 | The same message pushed twice gives 204 both times, one `scan_result` row and one set of `applicability_result` rows. A message for a scan still `ACCEPTED` (the fast path never ran) is processed. A replayed message with a fresh event id after completion gives 204 with no change. Two concurrent pushes of one message give exactly one result row, with the other push answered 204 or 503. |

`ScanWorkerFailureIT`:

| Test | Tags | Asserts |
|---|---|---|
| `TEST08_databaseInterruptionIsTransientAndResumes` | TEST-08 | A test `BeanPostProcessor` wraps the worker `DataSource` in a `FlakyDataSource` that, when armed, throws `SQLTransientConnectionException` from the next `getConnection()` after the scan has entered `EVALUATING`. The push gives 503. The scan is `FAILED_RETRYABLE` with `resume_status = 'EVALUATING'` and `failure_code = 'DB_UNAVAILABLE'`. A re-push gives 204, and the scan is `COMPLETED` with one result. |
| `TEST08_aMissingPinnedVersionIsPermanent` | TEST-08 | A `@Primary` decorated `PublishedRulesetReader` reports `catalogExists = false`. The push gives 204. The scan is `FAILED_PERMANENT` with `failure_code = 'PINNED_VERSION_MISSING'`, and a re-push gives 204 with no change. |

- [ ] **Step 6: Run the tests**

Run the core test, then: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am verify -Dit.test='PushControllerIT,ScanWorkerIdempotencyIT,ScanWorkerFailureIT,ScanWorkerIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS, including the existing `ScanWorkerIT`.

- [ ] **Step 7: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS, including `ArchitectureTest`.

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/scan platform/comply-core/src/test/java/io/github/mjh5153/comply/scan platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-scan-worker/pom.xml platform/comply-scan-worker/src platform/comply-api/pom.xml platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java
git commit -m "Execute scans in the worker with leases, cancellation and transient and permanent failures"
```

## Task 9: Observability, Pub/Sub infrastructure and boundaries

**Files:**
- Create (api): `observability/MicrometerScanTelemetry`
- Create (worker): `runtime/worker/MicrometerWorkerTelemetry`
- Create: `infra/terraform/modules/pubsub/main.tf`, `variables.tf`, `outputs.tf`
- Modify: `infra/terraform/modules/comply-stack/main.tf`, `infra/terraform/modules/project-services/main.tf` (`pubsub.googleapis.com`)
- Modify tests: `InfraPolicyTest.java` (three tests, relay pool in the budget), `ArchitectureTest.java` (SEC-05 rule)
- Create tests: api `ScanObservabilityIT.java`

**Interfaces:**
- Consumes: `ScanTelemetry` (Task 5); `ComplyMeterTagGuard`; `TenantRefHasher`; `module.iam.emails[...]`, `module.api.uri`, `module.scan_worker.uri`, `module.secrets` (`accessors`, `ids`), `data "google_project"`.
- Produces: the meters of the Global Constraints table; module `pubsub` outputs `topic_id`, `subscription_id`, `dlq_topic_id`, `dlq_subscription_id`.

- [ ] **Step 1: Write the failing tests**

`ScanObservabilityIT` (API context with the worker's `MicrometerWorkerTelemetry` registered on the same `SimpleMeterRegistry`, so one registry shows both sides):

| Test | Tags | Asserts |
|---|---|---|
| `OBS09_OBS10_acceptRejectDedupAndActiveCountsAreRecorded` | OBS-09, OBS-10 | After one accept, one dedup, one 409 and one 429: `comply.scan.requests` has `{outcome=accepted,reason=none}` 1, `{outcome=deduplicated,reason=none}` 1, `{outcome=rejected,reason=no_published_ruleset}` 1 and `{outcome=rejected,reason=admission_limit}` 1. `comply.scan.active` equals `scan_admission.active_count`. `comply.scan.tenant_active` has count 2. No meter has a tag key outside `ComplyMeterTagGuard.APPROVED_TAG_KEYS`, and no tag value equals a tenant UUID. |
| `OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` | OBS-11, OBS-13 | Calling `MicrometerWorkerTelemetry.stage` for each stage and `results(...)` with a three-outcome result gives `comply.scan.duration` timers for `evaluating`, `retrieving_evidence`, `persisting` and `end_to_end`, with 0.5/0.95/0.99 percentiles. `comply.scan.results` has one count per status present. `comply.scan.rule_count` records 3. `comply.scan.missing_fact_rate` records the ratio of outcomes with missing facts. `comply.scan.deliveries{outcome=processed}` counts deliveries. `comply.outbox.oldest_unpublished_age` reads the last drain's value in seconds. |

`InfraPolicyTest` (text parsing of the `.tf` files, as the existing tests do):

| Test | Tags | Asserts |
|---|---|---|
| `GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` | GCP-03, GCP-04, REL-06 | `modules/pubsub/main.tf` declares the topic `comply-scan-commands`. The push subscription `comply-scan-commands-worker` has `ack_deadline_seconds = 60`, `minimum_backoff = "10s"`, `maximum_backoff = "600s"`, `max_delivery_attempts = 5`, a `push_endpoint` ending in `/internal/pubsub/scan-commands`, and `oidc_token` with the scan service account. The DLQ topic `comply-scan-commands-dlq` and pull subscription `comply-scan-commands-dlq-ops` exist. The Pub/Sub service agent has `roles/pubsub.publisher` on the DLQ topic and `roles/pubsub.subscriber` on the main subscription. `comply-stack` instantiates the module, and `project-services` enables `pubsub.googleapis.com`. |
| `OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox` | OBS-12, OBS-19 | `comply-stack/main.tf` has `google_monitoring_alert_policy` resources whose `display_name` values are `comply: scan command dead letters`, `comply: scan command oldest unacked age` and `comply: outbox oldest unpublished age`. Their filters reference `subscription/dead_letter_message_count`, `subscription/oldest_unacked_message_age` and `comply.outbox.oldest_unpublished_age`. |
| `SEC05_noTenantBucketOrTenantPrefixGrantExists` | SEC-05 | No `google_storage_bucket` name contains `tenant`, `scan` or `context`. No `google_storage_bucket_iam_*` grants a scan-worker or API identity on a bucket other than the existing ones. No IAM condition uses a tenant prefix. Scan data lives only in Cloud SQL under RLS. |

`InfraPolicyTest.connectionBudget` gains `apiInstances × relayPoolSize()`, where `relayPoolSize()` reads `comply.relay-pool-size` from the API `application.yaml`. The assertion `<= 50` is unchanged (decision 14).

`ArchitectureTest`:

```java
@Test
@Tag("SEC-05")
void SEC05_scanContextAndScopeNeverReachTheObjectStore() {
    noClasses().that().resideInAnyPackage(ROOT + ".scan..", ROOT + ".rules..", ROOT + ".runtime.worker..")
            .should().dependOnClassesThat().resideInAnyPackage(ROOT + ".adapters.store..", "com.google.cloud.storage..")
            .check(classes);
}
```

- [ ] **Step 2: Run them and see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='InfraPolicyTest,ArchitectureTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the three new `InfraPolicyTest` tests fail; `SEC05` passes, because the boundary already holds and the rule only guards it.

- [ ] **Step 3: Implement the telemetry**

`MicrometerScanTelemetry(MeterRegistry, JdbcClient apiPool)` (`@Implements({"OBS-09", "OBS-10", "OBS-12"})`):
- `request` increments `comply.scan.requests`.
- `admitted` records `comply.scan.tenant_active`.
- `comply.scan.active` is a gauge reading `select active_count from comply.scan_admission where singleton`, cached for 10 s.
- `published` increments `comply.outbox.publish`.
- `oldestUnpublished` sets an `AtomicLong` behind the `comply.outbox.oldest_unpublished_age` gauge.

`MicrometerWorkerTelemetry(MeterRegistry)` (`@Implements({"OBS-11", "OBS-13"})`):
- `stage` records `comply.scan.duration` with tag `stage`, and percentiles 0.5/0.95/0.99.
- `results` increments `comply.scan.results` per status by count, records `comply.scan.rule_count`, and records `comply.scan.missing_fact_rate` as `outcomes with missingFacts / ruleCount` (0 when there are no rules).
- `delivery` increments `comply.scan.deliveries`.

`ScanConfiguration` and `WorkerConfiguration` use these beans in place of the no-op defaults.

- [ ] **Step 4: Write the Terraform**

`modules/pubsub/main.tf` (first line `# implements: GCP-03, GCP-04, REL-06`). Variables: `project_id`, `push_endpoint`, `push_service_account_email`, `publisher_service_account_email`.
- `google_pubsub_topic.commands`, name `comply-scan-commands`.
- `google_pubsub_topic.dlq`, name `comply-scan-commands-dlq`.
- `google_pubsub_subscription.worker`, name `comply-scan-commands-worker`:
  - `ack_deadline_seconds = 60`;
  - `retry_policy { minimum_backoff = "10s" maximum_backoff = "600s" }`;
  - `dead_letter_policy { dead_letter_topic = google_pubsub_topic.dlq.id max_delivery_attempts = 5 }`;
  - `push_config { push_endpoint = var.push_endpoint oidc_token { service_account_email = var.push_service_account_email } }`.
- `google_pubsub_subscription.dlq_ops`, name `comply-scan-commands-dlq-ops`, pull, `message_retention_duration = "604800s"`.
- `data "google_project" "this"`, and the service agent `service-${data.google_project.this.number}@gcp-sa-pubsub.iam.gserviceaccount.com`:
  - `google_pubsub_topic_iam_member` publisher on the DLQ topic for the agent;
  - `google_pubsub_subscription_iam_member` subscriber on the worker subscription for the agent;
  - `google_pubsub_topic_iam_member` publisher on the commands topic for `var.publisher_service_account_email`.

`comply-stack/main.tf`:
- `module "pubsub"` with `push_endpoint = "${module.scan_worker.uri}/internal/pubsub/scan-commands"`, `push_service_account_email = module.iam.emails["scan"]` and `publisher_service_account_email = module.iam.emails["api"]`.
- `google_cloud_run_v2_service_iam_member` `roles/run.invoker` on the worker for the scan service account (the push identity).
- `module.secrets` `accessors` gains `"comply-db-relay-credential" = ["api"]`.
- The API `env` gains `COMPLY_RELAY_DB_URL` (same host as `COMPLY_DB_URL`), `COMPLY_RELAY_DB_USERNAME = "comply_relay"` and `COMPLY_PUBSUB_PROJECT = var.project_id`. `env_from_sm` gains `COMPLY_RELAY_DB_PASSWORD = module.secrets.ids["comply-db-relay-credential"]`.
- `google_cloud_scheduler_job.outbox_drain`, name `comply-outbox-drain`, `schedule = "* * * * *"`, `http_target { http_method = "POST" uri = "${module.api.uri}/internal/outbox/drain" oidc_token { service_account_email = module.iam.emails["scheduler"] audience = module.api.uri } }`.
- `google_cloud_run_v2_service_iam_member` `roles/run.invoker` on the API for the scheduler service account.
- Three `google_monitoring_alert_policy` resources with the display names above, each on `threshold_value` from new variables with defaults: DLQ messages > 0 for 5 min; oldest unacked age > 600 s; oldest unpublished age > 120 s.

`modules/project-services/main.tf` adds `pubsub.googleapis.com` and `cloudscheduler.googleapis.com` if absent.

Do not run `terraform plan`, `apply` or `validate` against any backend. `terraform fmt -check` on the changed files is allowed; it is local.

- [ ] **Step 5: Run the tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='InfraPolicyTest,ArchitectureTest' -Dsurefire.failIfNoSpecifiedTests=false`, then the IT: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=ScanObservabilityIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 6: Full build and commit**

Run the Normal build (P3b). Expected: BUILD SUCCESS.

```bash
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ScanObservabilityIT.java platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java infra/terraform/modules/pubsub infra/terraform/modules/comply-stack/main.tf infra/terraform/modules/project-services/main.tf
git commit -m "Add scan metrics, the Pub/Sub topology, the drain scheduler and scan alerts"
```

## Task 10: End-to-end, cross-tenant, runbook and the P4a gate

**Files:**
- Create tests: worker `ScanEndToEndIT.java`; api `ScanCrossTenantIT.java`
- Create: `docs/superpowers/evidence/P4a-gate.md`, `docs/runbooks/scan-path.md`
- Modify: the umbrella spec register (84 rows to `IMPLEMENTED`)

**Interfaces:**
- Consumes: everything above. `RecordingCommandPublisher` and `TestTenantAuthenticator` from the `comply-api` test-jar (decision 10).
- Produces: the gate evidence.

- [ ] **Step 1: Write the end-to-end test**

`ScanEndToEndIT` (in `comply-scan-worker`):
- Starts the API with `SpringApplicationBuilder(ComplyApiApplication.class)`, `spring.config.location=classpath:/application.yaml` from the `comply-api` jar, a random port, the `api_rw` login, the relay login and `RecordingCommandPublisher`.
- Starts the worker as in `WorkerTestSupport`.
- Both use one `PostgresTestDatabase`. A bridge in the test forwards each recorded publish to the worker's push endpoint as a Pub/Sub envelope.

| Test | Tags | Asserts |
|---|---|---|
| `TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` | TEST-09, AC-11, NFR-06 | Seed a published ruleset with three rules (`ScanSeeds.publishedRuleset`), then POST a context and a scope, then POST a scan (202). Awaitility, at most 30 s: `GET` shows `COMPLETED` / `RESULT_PERSISTED`. `/result` has three results with traces and locators, counts summing to 3, and `evidenceBundleHash` equal to the `evidence_bundle` row. A second POST with a new key gives 200, `deduplicated: true`, the same id, and no new publish. Reproduce: publish a newer ruleset; recompute the result from the scan's pinned versions with `ScanExecution`'s pure path (rules → `ApplicabilityMapper` → `ScanResult.contentHashOf`) and get the stored `contentHash`; a new scan pins the newer ruleset and gets a different id. Bridge the same message again: 204, nothing changes. |

- [ ] **Step 2: Write the cross-tenant test**

`ScanCrossTenantIT` (api):

| Test | Tags | Asserts |
|---|---|---|
| `AC15_SEC08_everyScanTableAndEndpointIsTenantIsolated` | AC-15, SEC-08 | Tenant A creates a context, a scope and a scan, and completes it through `ScanSeeds.completedResult`. As tenant B, each of these gives 404 with the matching code: `GET` context, `GET` scope, `GET` scan, `GET` result, cancel, and POST scan with A's context. As `api_rw` bound to B, `count(*)` is 0 on all nine new tenant tables (`operating_context_version`, `fact_assertion`, `assessment_scope_version`, `scope_regulation`, `scope_item`, `scan`, `scan_idempotency_key`, `scan_result`, `applicability_result`). A's rows are unchanged after B's cancel attempt. |

- [ ] **Step 3: Run them**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker,comply-api -am verify -Dit.test='ScanEndToEndIT,ScanCrossTenantIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 4: Write the runbook**

`docs/runbooks/scan-path.md`:
- **Message flow:** API accept → outbox → fast path → Pub/Sub → push to worker → result. The drain runs every minute.
- **Reading the meters:** the Global Constraints metric table, and what each alert means.
- **Dead letters:** pull from `comply-scan-commands-dlq-ops`, find the `scanId` in the message, check the scan's status, and replay with `POST /v1/admin/scans/{id}/replay?tenant=…` (`SCAN_OPERATOR`). Acknowledge the DLQ message only after the replay succeeds.
- **A stuck `CANCEL_REQUESTED` scan:** its message was dead-lettered; replay it and the worker cancels it.
- **Expiry:** expiry is lazy (decision 19). A global sweep and the stale-scan alert come in P5.
- **Relay credential:** `comply-db-relay-credential` and the `comply_relay` login, a member of `outbox_relay`, are created by the operator before first deploy. Never write credential values in the runbook; refer to the secret by name.
- **DEC-CRED:** two leaked DB passwords remain in git history and must be rotated before the first deployment.

- [ ] **Step 5: Write the gate evidence**

`docs/superpowers/evidence/P4a-gate.md`, in the structure of `P3b-gate.md`:
- the build commands and their results;
- the 84 IDs with their tests (from the requirement map);
- **PROC-04:** every changed assertion with file:line, before, after and reason. Start from decision 13 and add any the implementers reported.
- **TEST-08 note** (decision 23).
- Decisions 1–23 and their Gate B rulings.
- DEC-P4-SPLIT: the 17 P4b rows that remain `PLANNED`.
- Carry-overs:
  - the thinking-token budget;
  - the P3b decision 21 residual;
  - the six PROVISIONAL facts;
  - Vertex IAM/Terraform;
  - SEC-19 not run;
  - the P3b-gate §5.1 minors;
  - DEC-CRED.
- Parked minors from the ledger.

- [ ] **Step 6: Mark the register and run the gate**

Set the 84 P4a rows (81 relabelled rows and the three DEC rows) to `IMPLEMENTED` in the umbrella register. Do not touch P4b rows.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P4a -Dcomply.gate=true`
Expected: BUILD SUCCESS. `TraceabilityIT` reports 0 open P4a rows.

If the gate fails on a row, fix the tag, test or implements marker. Never weaken a rule or an assertion.

- [ ] **Step 7: Commit and stop for PROC-08**

```bash
git add platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/ScanEndToEndIT.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ScanCrossTenantIT.java docs/runbooks/scan-path.md docs/superpowers/evidence/P4a-gate.md docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Prove the P4a scan path end to end and record the gate evidence"
```

Stop. Present the PROC-08 gate to the human with the evidence file, the PROC-04 list and DEC-CRED. Silence is not approval.
