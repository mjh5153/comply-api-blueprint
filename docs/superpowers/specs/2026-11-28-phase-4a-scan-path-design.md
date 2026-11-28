# Phase 4a — Scan Path: Design Specification

- Date: 2026-11-28
- Status: Approved at Gate A (human, 2026-11-28, "Approve gate A", on 65685ec). Design approved
  earlier the same day ("Yes approve").
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec, §6.3–6.5, §10–11, §13). This spec narrows it for slice P4a and does not
  override it. Where the two disagree, the umbrella spec governs and this spec is corrected,
  except for decisions 2 and 3 below, which amend the umbrella spec through decision-log rows.
- P3b was approved on 2026-11-28 (PROC-08 in `docs/superpowers/evidence/P3b-gate.md`,
  approved at 321d5bf, recorded at a92dae7). This is P4a.
- Branch: `worktree-comply-crawler-normalizer-scan`, on top of the approved P3b work.

## 1. Human decisions (2026-11-28)

1. **DEC-P4-SPLIT: split Phase 4.** P4a is the scan path (81 rows, §3). P4b is explanation,
   lifecycle and deletion (17 rows: AGT-19, AGT-20, SCAN-22, INV-10, AC-10, SEC-06, DATA-14,
   DATA-15, DATA-25, DATA-26, DATA-28, DATA-29, INV-13, INV-14, TEST-13, TEST-14, AC-12). SEC-06
   moves to P4b because its token and monthly cost limits exist only once explanation spends
   tokens. Phase order becomes P0 < P1 (P1+) < P2a < P2b < P3a < P3b < P4a < P4b < P5.
   As with DEC-P3-SPLIT (c5a7512), the first plan task makes one commit that relabels the
   umbrella register and phase map, adds the three decision rows below to §16 and the
   register, and updates `Phase.java` and its tests; "P4" then becomes an invalid phase.
   This Gate A commit changes only this file, because the checker rejects unknown phases.
2. **DEC-RELAY-ROLE: dedicated relay role.** The outbox drain runs as a new NOLOGIN role
   `outbox_relay` on its own pool (max 2) and its own secret (`COMPLY_RELAY_DB_*`), like the
   P3a publisher pool. Role-scoped row policies on `comply.outbox_event` only let it read every
   tenant's rows and set `published_at`; it has no other grant. Outbox payloads are ids only.
   Refines DEC-RELAY and closes the open note in `V4__outbox.sql`.
3. **DEC-SCOPE-SEL: regulation selection.** P3b published `scope.includes(locator)`, where the
   locator is a regulation clause, not the umbrella's `scope.includes(kind, ref)`. An
   assessment scope therefore carries included and excluded **regulation prefixes**.
   `scope.includes(L)` is TRUE when `L` falls under an included prefix and under no excluded
   prefix, otherwise FALSE; never UNKNOWN. A rule whose `unit_locator` is not selected is
   `OUT_OF_SCOPE`. Entities, systems, datasets, processes and locations are stored, pinned and
   returned with their reasons (CTX-03), but no `predicate/1` node reads them; that limit is
   recorded. Amends umbrella §6.4.

## 2. Goal and scope

A tenant submits verified operating-context facts and an assessment scope, starts an
asynchronous, idempotent scan, and later reads a reproducible, traced applicability result
for every rule in the published ruleset. Acceptance is durable before 202 (DEC-ACK); delivery
is at-least-once through a transactional outbox and Pub/Sub; the worker evaluates with a pure
deterministic engine.

In scope:

- context and scope APIs and tables;
- the `predicate/1` evaluator and result mapping;
- the scan API, acceptance transaction, idempotency, fingerprint and admission control;
- the outbox fast path, the drain under `outbox_relay`, the Pub/Sub publisher adapter;
- the push worker, the scan state machine and failure classification;
- evidence bundles and their cache;
- the operator replay command;
- scan observability, the Terraform for the Pub/Sub topology and alerts (written, never
  planned or applied), cross-tenant and failure-injection tests, one local end-to-end test.

Out of scope:

- Explanation (`EXPLAINING` is skipped while `comply.ai.explanations.enabled=false`), deletion
  orchestration, disposition, legal hold and rebuild tests (P4b).
- Dashboards, load tests, restore and DLQ rehearsals (P5).
- Any real GCP call, GCP authentication or `terraform plan`/`apply` (PRE-05).
- A production Identity Platform JWT verifier and a production Pub/Sub OIDC push verifier.
  Both sit behind ports with test implementations; production keeps deny-all defaults until
  the deployment phase writes them (§11, item 3).

## 3. Requirements in this slice

The 81 `P4a` rows:

| Area | IDs |
|---|---|
| Context and scope | DOM-02, FR-08, NG-10, DATA-12, DATA-13, DATA-31, CTX-01, CTX-02, CTX-03, CTX-04, CTX-05, CTX-06, CTX-07 |
| Engine | DOM-03, FR-11, INV-08, INV-09, SCAN-18, SCAN-19, SCAN-20, SCAN-21, TEST-03, AC-09, DEC-AST |
| Acceptance and scan API | FR-09, FR-10, NFR-05, NFR-06, ARCH-19, INV-02, INV-04, ING-21, ING-22, SCAN-01, SCAN-02, SCAN-03, SCAN-04, SCAN-05, SCAN-08, SCAN-09, SCAN-10, SCAN-11, SCAN-12, SCAN-13, REL-11, AC-07, AC-08, AC-11 |
| Outbox, relay, Pub/Sub | NFR-04, DATA-37, DATA-38, GCP-03, GCP-04, SCAN-14, REL-06, TEST-12, DEC-RELAY |
| Worker | SCAN-06, SCAN-15, SCAN-16, SCAN-17, REL-10, INV-16, NG-03, TF-09, TEST-07, TEST-08 |
| Evidence | ING-20, DATA-22, NFR-07, ARCH-20, DEC-LOCALE |
| Security, observability, end-to-end | SEC-05, OBS-09, OBS-10, OBS-11, OBS-12, OBS-13, OBS-19, AC-15, TEST-09 |

Plus DEC-P4-SPLIT, DEC-RELAY-ROLE and DEC-SCOPE-SEL (new decision rows, phase P4a).

SEC-05: P4a writes no tenant artifact to GCS; all tenant data is in Cloud SQL. The row is
verified by an ArchUnit rule (no scan, context or scope code depends on the object-store
port) and an `InfraPolicyTest` rule (no tenant bucket and no tenant prefix grant in Terraform).

Gate: `./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P4a -Dcomply.gate=true`
passes with every row up to and including P4a `verified`.

## 4. Components

| Unit | Module / package | Responsibility |
|---|---|---|
| `OperatingContextVersion`, `FactAssertion` | `comply-core` `scan.domain` | Immutable value types; an assertion has a fact id and version, subject, value or explicit `UNKNOWN`, source, method, `observedAt`, `receivedAt`, verification status, verifier, optional evidence reference (a URI-shaped id, never a body), `late`. |
| `AssessmentScopeVersion` | `scan.domain` | Context version id; included and excluded regulation prefixes; included and excluded entities, systems, datasets, processes and locations, each with a reason. |
| `ContextService`, `ScopeService` | `scan.application` | Validate against the fact catalogue (type, allowed values, `CONFIRMED` or `PROVISIONAL` status) and the size limits, then insert. |
| `PredicateEvaluator` | `comply-core` `rules.domain` | Pure Kleene evaluation of `predicate/1` against facts and a scope selection; returns the value and a trace tree; `ENGINE_VERSION` constant. |
| `ApplicabilityMapper` | `rules.domain` | Maps a rule, its evaluation and the scope to one result enum (§6). |
| `Scan`, `ScanState` | `scan.domain` | The umbrella §6.3 state machine; `canMoveTo`; illegal moves throw. |
| `ScanFingerprint` | `scan.domain` | SHA-256 over tenant, canonical context hash, scope hash, canonical options, catalog and ruleset ids. |
| `ScanAcceptance` | `scan.application` | The acceptance transaction (§5.1). |
| `ScanExecution` | `scan.application` | The worker's stage loop (§5.3). |
| `EvidenceAssembler` | `scan.application` | Builds the evidence bundle for a result from the pinned catalog version. |
| `OutboxRelay` | `scan.application` | Fast-path publish and drain; uses `CommandPublisher` (exists) and an `OutboxRelayRepository` port. |
| `ScanRequestedV1` codec | `comply-adapters` `json` | Versioned message `{scanId, tenantRef, fingerprint, schemaVersion}`; unknown fields ignored; unknown major version refused. |
| `PubSubRestPublisher` | `comply-adapters` `fetch` | REST `topics.publish` with `AdcBearer`; bean only when `comply.pubsub.*` is set, otherwise `UnconfiguredCommandPublisher` (throws, so rows stay unpublished). Tested against a local stub only. |
| JDBC adapters | `comply-adapters` `jdbc` | Context, scope, scan, result and evidence repositories on the API and worker pools; the relay repository on the relay pool. |
| `ScanController`, `ContextController`, `ScopeController` | `comply-api` `web` | Tenant endpoints (§5). |
| `OutboxDrainController`, `AdminScanController` | `comply-api` `web` | `POST /internal/outbox/drain` (scheduler principal); `POST /v1/admin/scans/{scanId}/replay` (operator). |
| `PushController` | `comply-scan-worker` | `POST /internal/pubsub/scan-commands`; verifies the push principal through a `PushAuthenticator` port. |
| V9 migration | `comply-adapters` resources | §7. |
| Terraform | `infra/terraform/modules/pubsub` + `comply-stack` | §9. |

`scan` may depend on `rules`, `shared` and `tenancy`; `rules` never depends on `scan`;
nothing in `scan` depends on `inference`, `review.application` or the object store. ArchUnit
enforces this.

## 5. Data flow

### 5.1 Acceptance (`POST /v1/scans`, `Idempotency-Key` required)

1. Authenticate; tenant from the principal only; any `tenantId` in the body ⇒ 400.
2. Check the tenant owns the context and scope versions (RLS plus an explicit filter) ⇒ 404
   `CONTEXT_NOT_FOUND` / `SCOPE_NOT_FOUND`; the scope must reference that context ⇒ 422.
3. Read `current_published`; none ⇒ 409 `NO_PUBLISHED_RULESET`.
4. Compute the fingerprint.
5. Idempotency (tenant-scoped key table): same key and same request hash ⇒ 200 with the
   original body; same key, different hash ⇒ 422 `IDEMPOTENCY_KEY_REUSED`; same fingerprint
   as a non-failed, non-expired, non-cancelled scan ⇒ 200 with that scan and
   `deduplicated: true`.
6. Expire this tenant's `ACCEPTED`/`QUEUED` scans older than `comply.scan.expiry` (lazy
   expiry, so a dead-lettered scan cannot hold a slot).
7. Admission: lock the global counter row `FOR UPDATE`; active scans for the tenant ≥ 2 or
   global ≥ 25 ⇒ 429 `ADMISSION_LIMIT` with `Retry-After`.
8. Insert `Scan(ACCEPTED)` with every pinned version (context, scope, catalog, ruleset,
   engine; prompt and model are null while explanation is off) and the `ScanRequested v1`
   outbox row; commit.
9. Fast path: publish, set `published_at`, move the scan `ACCEPTED -> QUEUED`. A failure is
   logged and counted; the response is unchanged.
10. 202, `Location: /v1/scans/{scanId}`, body `{scanId, status, catalogVersion,
    rulesetVersion, estimatedCompletionSeconds, acknowledgment: "DURABLY_ACCEPTED"}`.

### 5.2 Drain (`POST /internal/outbox/drain`, scheduler principal)

On the relay pool, as `outbox_relay`: select up to `comply.relay.batch` rows with
`published_at IS NULL AND created_at < now() - 30 s` `FOR UPDATE SKIP LOCKED`, publish each,
set `published_at`, commit per row. Returns counts only. The `ACCEPTED -> QUEUED` move for a
drained scan happens in the worker on first delivery (the relay role cannot touch scans).

### 5.3 Worker (`POST /internal/pubsub/scan-commands`)

1. Verify the push principal (failure ⇒ 401); decode the message. Unknown major version or
   malformed ⇒ 400 and the `POISON` counter (§5.4).
2. Set the tenant context from `tenantRef`; load the scan. Missing or terminal ⇒ 2xx. In a
   working state (`EVALUATING` to `PERSISTING`) with its last move newer than
   `comply.scan.stage-lease` (default 5 min) ⇒ 2xx, because another delivery owns it; older
   ⇒ this delivery takes it over by compare-and-set and resumes that stage.
3. `CANCEL_REQUESTED` ⇒ `CANCELLED`, 2xx. Older than the expiry policy and still
   `ACCEPTED`/`QUEUED` ⇒ `EXPIRED`, 2xx.
4. Otherwise compare-and-set through `(ACCEPTED ->) QUEUED -> EVALUATING -> RETRIEVING_EVIDENCE ->
   PERSISTING -> COMPLETED`, committing each move and checking for cancellation at every
   boundary. `EVALUATING` evaluates every rule of the pinned ruleset against the pinned
   context and scope. `RETRIEVING_EVIDENCE` assembles the bundle. `PERSISTING` writes the
   `scan_result` once with its content hash and the per-rule `applicability_result` rows.
5. A transient failure (database unavailable, serialization failure, timeout) ⇒
   `FAILED_RETRYABLE` and 503, so Pub/Sub redelivers and the next delivery resumes from the
   committed stage. A permanent failure (pinned version missing, rule body invalid) ⇒
   `FAILED_PERMANENT` and 2xx.

### 5.4 Poison messages and the DLQ

A message the worker cannot decode is answered with 400, not 2xx. Pub/Sub retries it, and
after 5 attempts it is dead-lettered to `comply-scan-commands-dlq` (REL-06). The worker never
acts on it. The admin replay command (operator, audited) writes a fresh outbox row for a
non-terminal scan; replaying a terminal scan ⇒ 409 `SCAN_TERMINAL`.

### 5.5 Reads and cancel

- `GET /v1/scans/{scanId}`: status, pinned versions, `currentPublishedRuleset` (derived on
  read), `acknowledgment` (`RESULT_PERSISTED` when `COMPLETED`).
- `GET /v1/scans/{scanId}/result`: 200 with the result when `COMPLETED`, else 409
  `RESULT_NOT_READY`.
- `POST /v1/scans/{scanId}/cancel`: 202; non-terminal ⇒ `CANCEL_REQUESTED`; terminal ⇒ 202
  with the unchanged status.
- Another tenant's scan id ⇒ 404 on every endpoint.

## 6. Evaluation (DEC-AST, as amended by DEC-SCOPE-SEL)

| Node | Value |
|---|---|
| `all` / `any` / `not` | Kleene strong AND / OR / NOT |
| `fact.equals`, `fact.in`, `fact.atLeast` | TRUE/FALSE when asserted with a value; UNKNOWN when not asserted or asserted `UNKNOWN` |
| `fact.exists` | TRUE when asserted with a value; FALSE when asserted absent; UNKNOWN when not asserted |
| `scope.includes(L)` | DEC-SCOPE-SEL; never UNKNOWN |
| `exception(locator, unless)` | Evaluates `unless`; the rule is `EXEMPT` when the body is TRUE and an exception's `unless` is TRUE |

Result mapping, in order: unit locator not selected ⇒ `OUT_OF_SCOPE`; TRUE with a TRUE
exception ⇒ `EXEMPT`; TRUE ⇒ `APPLICABLE`; FALSE ⇒ `NOT_APPLICABLE`; UNKNOWN and every
missing fact lies on the deciding path ⇒ `REQUIRES_MORE_INFORMATION`; UNKNOWN otherwise ⇒
`POTENTIALLY_APPLICABLE`. "Deciding path": a missing fact is on it when assigning it some
value would change the root value; the plan fixes the exact algorithm and its tests.

Every result records: rule id and predicate hash, ruleset version, engine version,
`evaluatedAt`, the value, the trace tree, matched and unmatched predicates (by node path),
facts used, missing facts, locators, and review status (`NOT_REQUIRED`, or `HUMAN_REVIEW`
when the result is `REQUIRES_MORE_INFORMATION` or `POTENTIALLY_APPLICABLE`, or a fact it used
is `PROVISIONAL`).

Property tests (TEST-03, jqwik or a seeded generator): evaluation is deterministic;
asserting a missing fact never changes a TRUE or FALSE root; Kleene laws hold; the
fingerprint is stable under reordering of assertions and scope items.

## 7. Data (V9)

All new tenant tables: `tenant_id` leads every key, RLS `ENABLE` + `FORCE`, the standard
`tenant_isolation` policy, insert-only unless stated.

- `operating_context_version`, `fact_assertion`: as §4; `fact_id` + `fact_version` reference
  `fact_definition`.
- `assessment_scope_version`, `scope_regulation` (prefix, included or excluded),
  `scope_item` (kind, ref, included or excluded, reason).
- `scan`: id, status, `version` (compare-and-set), every pinned version, fingerprint, options
  hash, timestamps, failure code. A `BEFORE UPDATE` trigger allows only the umbrella §6.3
  transitions, plus a same-status version bump for a lease takeover (§5.3 step 2), and
  requires `version` to increase by one.
- `scan_idempotency_key`: key, request hash, scan id, created; retained per
  `POL-OPS-ATTEMPT` (disposition is P4b).
- `scan_admission`: one global row with the active count, no tenant data; maintained by a
  trigger on `scan` status changes; readable and lockable by `api_rw` and `worker_rw`.
- `scan_result`: one per scan, content hash, evidence bundle hash, counts by result.
- `applicability_result`: per scan and rule, the §6 record (trace as bounded `jsonb`).
- `evidence_bundle`: shared, keyed by catalog version + hash of the ordered rule ids,
  holding the cited clause texts; contains no tenant data (NFR-07, ARCH-20); registered as a
  `DerivedCopy`.
- `outbox_relay` role (NOLOGIN, same attribute checks as V1); `SELECT` and
  `UPDATE (published_at)` on `outbox_event`; two role-scoped policies (`FOR SELECT` and
  `FOR UPDATE ... TO outbox_relay`) with `USING (true)`.
- Grants: `api_rw` inserts context, scope, scan, idempotency and outbox rows and may update
  `scan (status, version, ...)` for cancel, lazy expiry and the fast path, and
  `outbox_event (published_at)`; `worker_rw` reads context, scope, scan and the published
  catalog, updates scan status, inserts results and evidence bundles. No runtime role
  writes published catalog tables.
- Purpose register: one class per new table, with consumers, scope, classification and
  `dispositionPolicyId`; `DATA02_DATA03_everyMigratedColumnIsRegistered` stays green.

Evidence (DATA-22): the evidence of record for a result is its locators plus the pinned
catalog version, both immutable. The bundle is a derived convenience copy; the result stores
its hash, and a rebuilt bundle must reproduce that hash.

## 8. Errors and authorization

Same `Problems` format as P3a. Tenant endpoints need a tenant principal; `replay` needs the
operator; `drain` needs the scheduler principal; the push endpoint needs the push principal.
Responses and logs carry ids, codes and counts only — no fact values, scope items or clause
text in logs (OBS-03).

## 9. Observability and Terraform

- Metrics through the `comply-observability` tag guard: scans accepted, rejected (by code)
  and deduplicated (OBS-09); active scans per tenant and global (OBS-10); end-to-end and
  per-stage latency histograms with p50/p95/p99 (OBS-11); outbox oldest unpublished age,
  publish failures, deliveries, redeliveries and poison count (OBS-12); results by enum,
  rule count and missing-fact rate per scan (OBS-13). New log keys are added to the register
  allow-list.
- Terraform (written; checked by `InfraPolicyTest`; never planned or applied): topic
  `comply-scan-commands`; push subscription `comply-scan-commands-worker` (OIDC push SA, ack
  deadline 60 s, backoff 10–600 s, `maxDeliveryAttempts=5`); `comply-scan-commands-dlq` and
  pull subscription `comply-scan-commands-dlq-ops`; Scheduler job for the drain every minute
  with OIDC; alert policies for any DLQ message (OBS-19), oldest unacked age (OBS-12) and
  oldest unpublished outbox age > 2 min; the relay secret; the worker and API service
  accounts' publish/subscribe bindings.

## 10. Testing

- Unit: evaluator truth tables per node, result mapping per row, state machine (every legal
  and illegal transition), fingerprint, message codec, context and scope validation.
- Property: §6.
- Integration (Testcontainers): acceptance (each idempotency branch, admission at 2 and 25,
  lazy expiry), fast path with a failing publisher, drain under `outbox_relay` across two
  tenants, the relay role's lack of any other access, the worker on each delivery case,
  duplicate and out-of-order deliveries, cancellation mid-scan, database interruption
  (transient path), poison messages, replay.
- Cross-tenant (SEC-08 extended, AC-15): every new table under the other tenant's context
  returns zero rows; every new endpoint with another tenant's ids returns 404.
- Compatibility (TEST-12): producer N against consumer fixtures N-1 and N+1; an unknown major
  version is refused.
- Pub/Sub adapter: stub server for success, 4xx, 429, 5xx, timeout; no non-localhost call.
- Contract: a new `openapi/scan.yaml` covers the tenant and admin scan endpoints; every
  response validates against it.
- End-to-end (TEST-09): API and worker on one PostgreSQL container, a fake publisher that
  pushes to the worker over localhost; publish a ruleset (P3a/P3b fixtures) → context →
  scope → scan → result; the same request again is deduplicated; the result is reproduced
  bit-for-bit by re-evaluating from the pinned versions (AC-11, NFR-06).
- Tests are named and tagged with their row ids; no existing assertion is weakened (PROC-04).
  Known PROC-04 entries, both forced by "P4" leaving the phase order and both listed in the
  gate record: `RegisterRulesTest:86` `rank("P3b") < rank("P4")` becomes `< rank("P4a")`
  (the P2-split precedent), with a new DEC-P4-SPLIT ordering test that also asserts
  `rank("P4")` throws; `CoreRecordsPresenceTest:21` moves `Scan` from `"P4"` to `"P4a"`.

## 11. Carry-overs and open items

1. Open from P3b: the thinking-token budget question (must be settled before the AI flags
   are enabled), the decision 21 residual, the six `PROVISIONAL` facts (scan results that use
   them are marked `HUMAN_REVIEW`), Vertex IAM and Terraform.
2. Still required before merge or first deployment: the SEC-19 secret scan and DEC-CRED
   rotation (two leaked DB passwords remain in git history).
3. Pre-deployment: a production Identity Platform JWT verifier for `TenantAuthenticator`
   (production is deny-all today) and a production Pub/Sub OIDC verifier for
   `PushAuthenticator`; the relay and Pub/Sub settings (`comply.pubsub.*`,
   `COMPLY_RELAY_DB_*`); applying the §9 Terraform (PRE-05).
4. P3a and P3b parked minors stay parked; a task that touches the same code may fix one and
   must say so.

## 12. Risks

- The deadline (2026-11-29) is tight for 81 rows; the plan keeps tasks few and large, and
  anything not met is reported at the gate rather than marked done.
- The relay role's policies are the first all-tenant read in the schema; a test proves it can
  read nothing but `outbox_event` and update nothing but `published_at`.
- Regulation-prefix scope is coarser than entity-level scope; results say which prefixes
  selected each rule, and the limit is recorded under DEC-SCOPE-SEL.
- Lazy expiry depends on later traffic for the same tenant; a global sweep needs a
  cross-tenant role and is deferred to P5 with the stale-scan alert.
