# Phase 5a — Operational Readiness (local evidence): Design Specification

- Date: 2026-11-29
- Status: Approved at Gate A (human, 2026-11-29, "Approve gate A", on d3b565b). The human approved the design on 2026-11-29 ("Approve, write spec").
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec, §13, §14, §15). This spec narrows it for slice P5a and does not
  override it. Where the two disagree, the umbrella spec governs and this spec is corrected,
  except for the decisions in §1, which amend the umbrella spec through decision-log rows.
- P4b was approved by the human on 2026-11-29 (PROC-08). This is P5a.
- Branch: `worktree-comply-crawler-normalizer-scan`, on top of the approved P4b work.

## 1. Human decisions (2026-11-29)

1. **DEC-P5-SPLIT: Phase 5 is split into P5a and P5b.**
   - **P5a** holds the 20 rows that can be built and proven on one machine, with no cloud
     access. It is delivered today.
   - **P5b** holds the four rows that need a deployed stack: NFR-01, AC-16, DATA-43 and
     AC-14. It runs after the DEC-CRED rotation and a deployment the human approves.
   - P5a has its own PROC-08 gate. Launch approval (PROC-09) follows P5b only. `P5` is no
     longer a valid phase label.
2. **DEC-LOAD-HARNESS: a Java load harness replaces k6.** The load tests (TEST-10) are a
   JUnit suite tagged `LOAD`, run with `-Dgroups=LOAD` and kept out of the PR gate. It runs
   against the Testcontainers stack the ITs already use: real PostgreSQL 16, the API and the
   worker in-process, and a stubbed `ModelGateway`. This amends umbrella §15.2, which named
   k6.

These decisions follow the same commit order as DEC-P4-SPLIT:
- The first plan task makes one commit. It adds DEC-P5-SPLIT, DEC-LOAD-HARNESS and
  DEC-LOG-METRICS (§5.3) to umbrella §16 and to the register. It moves the 24 `P5` rows to
  `P5a` or `P5b`, splits the phase-map line, and adds `P5a` and `P5b` to `Phase.ORDER` in
  place of `P5`.
- This Gate A commit changes only this file.

## 2. Goal and scope

The goal is that an operator can see from data whether the system meets its targets: how
long a scan takes, whether it fails, what it costs, whether derived state is fresh, and
when to be paged. Every claim the README makes is labelled with how it is known.

In scope:
- the per-scan measurements and estimated cost;
- the five alert policies and one dashboard, written in Terraform and never planned or
  applied;
- trace correlation across the API and the worker;
- the local load harness and its report;
- the derived-state check endpoint and its daily scheduler job;
- the purpose audit test;
- image signing in CI;
- the migration-rollback and DLQ-replay rehearsals;
- the P5a runbook;
- the README truth labels.

Out of scope, and moved to P5b:
- availability measurement (NFR-01);
- the envelope on deployed infrastructure (AC-16);
- point-in-time restore against RPO ≤ 5 min and RTO ≤ 4 h (DATA-43);
- mixed-version rollout and restore or replay on a deployed stack (AC-14).

## 3. Requirements in this slice

The 20 `P5a` rows, plus the three decision rows:

| Area | IDs |
|---|---|
| Measurement and cost | FR-14, OBS-16 |
| Alerts and dashboard | OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, AC-17 |
| Correlation | GCP-12 |
| Load and capacity | TEST-10, NFR-02, NFR-03, NFR-09, REL-13 |
| Derived state | DATA-42 |
| Purpose audit | AC-03 |
| Supply chain | SEC-22 |
| Truth labels | AC-18, PROC-09 |
| Decisions | DEC-P5-SPLIT, DEC-LOAD-HARNESS, DEC-LOG-METRICS |

The `P5b` rows are NFR-01, AC-16, DATA-43 and AC-14. They stay `PLANNED`, and the README
labels them Planned.

## 4. Components

`comply-core`:
- `scan.domain.ScanMeasurement`. It is a value built when a scan reaches a terminal state,
  and it holds:
  - the accept-to-terminal duration, from the scan's `accepted_at` to its terminal
    timestamp;
  - the outcome;
  - the delivery attempts, as retries;
  - the catalog age at scan time;
  - the billable model tokens;
  - the estimated cost in micros.
- `shared.domain.CostModel` is made the single source of the cost rates. This fixes the
  duplicated defaults that P4b deferred.
- `scan.application.DerivedStateCheck`. It runs `PublishedPointerReconciler` and computes
  the catalog freshness. It returns a report and never writes.

`comply-scan-worker`:
- `MicrometerWorkerTelemetry` records `ScanMeasurement`.
- The worker writes one `scan_completed` JSON log event per terminal scan.

`comply-api`:
- `DerivedStateController`, at `POST /internal/derived-state/check`. It uses the scheduler
  principal and is built like the disposition run.
- A `PoolUsageReporter` logs one `db_pool_usage` event per pool every 60 s.

`comply-observability`:
- Approved meter and log keys for the new events.

`infra/terraform/modules/monitoring`:
- log-based metrics for the events above;
- the five alert policies (§5.3);
- one dashboard.

`infra/terraform/modules/comply-stack`:
- the daily scheduler job for the derived-state check.

Load harness:
- A new test-only module, `comply-load-test`, depends on the API and worker test fixtures.

## 5. Design

### 5.1 Per-scan measurement (FR-14, OBS-16)

On every terminal transition (`COMPLETED`, `FAILED`, `CANCELLED`, `EXPIRED`), the worker
builds a `ScanMeasurement`.

It records these meters:
- `comply.scan.accept_to_terminal{outcome}`, a timer;
- `comply.scan.retries{outcome}`, a distribution summary;
- `comply.scan.catalog_age_seconds`, a distribution summary;
- `comply.scan.cost_micros`, a distribution summary.

There is no tenant tag.

It also logs `event=scan_completed` with these fields:
- `scan_id`, `tenant_ref`, `trace_id`;
- `outcome`, `invalid_input` (a boolean);
- `duration_ms`, `retries`, `catalog_age_s`;
- `billable_tokens`, `cost_micros`, `over_budget`.

Estimated cost:
- The formula is `runtime_seconds × runtime_rate + billable_tokens × token_rate`. Billable
  tokens are output plus thinking (DEC-THINKING-TOKENS).
- Scans make no model call, so their token term is 0 today. Explanations already record
  their own cost (P4b).
- Both rates and the per-scan budget `comply.cost.scan-budget-micros` are configuration,
  with documented defaults.
- These are estimates. The README says so.

This settles P4a-gate §5.1 item 7. `end_to_end` keeps its current meaning, the worker's
handling time. The new `accept_to_terminal` timer is the SLO measure.

### 5.2 Correlation (GCP-12)

The API's request span `trace_id` is stored on the outbox row and carried as a Pub/Sub
attribute (`traceparent`). The worker continues that trace.

An IT runs one scan end to end through the in-process relay. It asserts that the API's
`scan_accepted` log line, the worker's `scan_completed` log line and the outbox row carry
the same `trace_id`. It also asserts that the worker's span has the API span as its parent.

If propagation is missing today, this slice adds it. Seeing traces in Cloud Trace is P5b.

### 5.3 Alerts and dashboard (OBS-20 to OBS-24, AC-17), with DEC-LOG-METRICS

**DEC-LOG-METRICS.** There is still no OTLP metrics pipeline (P4a-gate §5.1 item 6), so
alerts are built on log-based metrics from structured events. Logs on stdout already reach
Cloud Logging. Micrometer meters stay for local and future export.

| Row | Source | Condition |
|---|---|---|
| OBS-20 | `scan_completed.duration_ms`, a distribution log metric, filtered to `outcome=COMPLETED` | p95 > 30 000 ms, sustained 15 min |
| OBS-21 | `scan_completed` count by `outcome`, with `invalid_input=false` | failed ÷ all > 1 %, over 15 min |
| OBS-22 | `db_pool_usage.active ÷ max`, per pool | > 0.80, sustained 5 min |
| OBS-23 | `model_throttled` events (a model 429 or `RESOURCE_EXHAUSTED`) | present in every minute for 5 min |
| OBS-24 | `scan_completed` with `over_budget=true` | any, over 1 h |

Every policy carries the runbook link in its documentation block.

One `google_monitoring_dashboard` shows:
- scan p50 and p95;
- failure rate;
- pool usage;
- throttling;
- cost per scan;
- catalog age;
- outbox age.

`InfraPolicyTest` pins each filter, threshold, window and duration exactly.

### 5.4 Load harness (TEST-10, NFR-02, NFR-03, NFR-09, REL-13)

The matrix is concurrency 1, 10 and 25, crossed with context sizes small, normal and large:
- small is 1 regulation prefix;
- normal is the fixture scope used by the P4a ITs;
- large is the full NIST and HIPAA fixture catalog.

Each cell runs a fixed number of scans, at least 20, plus a cached-retrieval pass. The
cached pass repeats `GET` of a completed scan's result 200 times.

Admission allows 2 scans per tenant, so the load spreads over ⌈concurrency ÷ 2⌉ tenants.

The harness measures accept-to-`COMPLETED` on the client side: it submits, then polls with
backoff. That is the same definition as §5.1. It reports p50, p95, the error rate and the
mean estimated cost per cell.

The harness writes the report to `docs/superpowers/evidence/P5a-load.md`. The report records
the machine, CPU count and JDK. Its header reads "local, single machine, model stubbed, not
a production measurement".

The harness asserts the envelope locally:
- p50 < 10 s and p95 < 30 s at every cell (NFR-02);
- cached p95 < 1 s (NFR-03);
- no admission error beyond the designed per-tenant refusals (NFR-09, at 25 concurrent).

REL-13 is met by the README labelling these figures Measured (locally), never guaranteed.

The suite is excluded from `verify`. The gate runs it once and commits its report.

### 5.5 Derived-state check (DATA-42)

`POST /internal/derived-state/check` is triggered daily by a new Cloud Scheduler job with
the outbox-drain OIDC pattern and `retry_count = 0`. It returns:
- `pointer`: in agreement, or drifted, with the reconciler's reason;
- `catalogAgeSeconds` per source;
- `checkedAt`.

It also logs `event=derived_state_checked` and sets the gauge
`comply.derived_state.drift{copy}`, which is 0 or 1. It never writes.

This closes the P4b carry-over that the reconciler had no runtime trigger.

### 5.6 Purpose audit (AC-03)

An IT reads `information_schema.columns` for schema `comply` after all migrations. It
asserts that every table and every column has an entry in
`platform/data-dictionary/purpose-register.yaml` with a purpose, a consumer, an owner and a
retention policy id. It also asserts the reverse: no register entry names a column that does
not exist.

The audit runs in the normal PR gate. Gaps it finds are fixed in the register, never by
loosening the test.

### 5.7 Supply chain (SEC-22)

The CycloneDX SBOM step already exists. `ci.yml` is append-only, so a new job is appended.
It:
- builds the platform images;
- tags them with the git SHA only, never `latest`;
- signs them keylessly with cosign through the existing GitHub OIDC;
- attaches the SBOM as an attestation;
- pushes them only on `main`, through the existing WIF provider.

Artifact Registry already sets `immutable_tags = true`.

A policy test asserts:
- the appended job's steps;
- that no `latest` tag appears;
- that the registry has immutable tags.

Nothing is run or pushed locally.

### 5.8 Rehearsals (AC-17)

- **Migration rollback.** Each migration since V6 gets a rollback script under
  `platform/comply-adapters/src/main/resources/db/rollback/`. These are not Flyway
  migrations. An IT migrates a scratch database to V10, seeds rows, applies the V10 rollback
  and then the V9 rollback, and checks that the database matches V8. It then migrates
  forward to V10 again and checks it matches a fresh V10. This meets umbrella §15.4,
  "each with a rehearsed rollback script", for the migrations this branch added.
- **DLQ replay.** An IT dead-letters a scan command after the delivery limit is reached,
  then replays it through `POST /v1/admin/scans/{scanId}/replay`, which writes through the
  outbox. It asserts the scan completes exactly once and the replay is audited.
- **Runbook.** `docs/runbooks/operations.md` covers:
  - each alert: what it means, the first checks and the dashboards;
  - reading cost per scan and the budget;
  - the rollback scripts and their rehearsal;
  - DLQ inspection and replay;
  - the derived-state check;
  - what P5b still owes.

### 5.9 README truth labels (AC-18, PROC-09)

`platform/README.md` gets a capability table with one row per capability area. Each row is
labelled:
- **Implemented**: all its register rows are `IMPLEMENTED`;
- **Measured (locally)**: it is backed by the P5a load report;
- **Planned**: it has `PLANNED` rows, including all of P5b;
- **Excluded**: it is a non-goal.

It also has a "Not production-ready" statement. That statement stays until launch approval
is recorded.

A test parses the table. It asserts that each label agrees with the register statuses it
cites, and that the README contains no phrase claiming production readiness, such as
"production-ready" or "production ready" without "not".

The root `Readme.md` is not edited. It holds a DEC-CRED line.

## 6. Data

There is no new table.

The rollback scripts are new SQL files. They start with `-- implements:` and are not on the
Flyway path.

The register gains:
- entries for the new log events and their attributes;
- any column the purpose audit finds missing.

## 7. Errors and authorization

`/internal/derived-state/check` uses the same scheduler-principal check as
`/internal/disposition/run`:
- 401 without a token;
- 403 for any other principal.

It answers 200 even when drift is found, because drift is data and not an error. It answers
500 `DERIVED_STATE_CHECK_FAILED` only when the check itself throws, and logs `error_type`.

It is documented in `openapi/lifecycle.yaml`.

## 8. Testing

- **Unit:**
  - `ScanMeasurement` and the cost arithmetic, including a zero-token scan and an
    over-budget scan;
  - the derived-state report;
  - the README label parser.
- **Integration (Testcontainers):**
  - the measurement event and meters per outcome;
  - trace correlation end to end;
  - the derived-state endpoint (agree, drift, unauthorized);
  - the purpose audit;
  - the rollback rehearsal;
  - the DLQ replay rehearsal.
- **Policy:** `InfraPolicyTest` for the alerts, the dashboard, the scheduler job and the
  connection budget (unchanged), plus a CI policy test for SEC-22.
- **Load:** the `LOAD` suite (§5.4), run once for the gate.
- **Naming and tags:** every test is named and tagged by requirement ID, and code carries
  `@Implements`.
- **PROC-04:** these entries are known in advance:
  - `ArchitectureTest` may need the new controller in an existing allow-list, which needs a
    human ruling;
  - `Phase.ORDER` changes from `P5` to `P5a` and `P5b` (DEC-P5-SPLIT);
  - the traceability tests that list phases;
  - adding meter and log keys to the guard lists.

## 9. Carry-overs and open items

1. **Settled here:**
   - the `end_to_end` definition (§5.1);
   - the metrics export, by DEC-LOG-METRICS for alerting; the OTLP pipeline itself stays
     open;
   - the reconciler trigger (§5.5).
2. **Still open:**
   - P4a items 8 to 11: the cancel race, lazy expiry, the ack deadline and the retry window.
     They are listed in the P5a gate and are not fixed here unless load testing shows them.
   - the six `PROVISIONAL` facts;
   - Vertex IAM;
   - the parked minors.
3. **P5b:** NFR-01, AC-16, DATA-43, AC-14 and the Cloud view of GCP-12.
4. **Before the first deployment:**
   - DEC-CRED: two leaked DB passwords remain in git history, at
     `.github/copilot-instructions.md:524` and `Readme.md:213`. The human will rotate them.
   - The operator creates the `comply_disposer` login and the disposer secret version.

## 10. Risks

- Local load numbers do not predict Cloud Run behaviour, because there are no cold starts
  and no network. The report and the README say so, and P5b re-measures.
- Log-based alert conditions are written and tested as text but never evaluated against
  Cloud Monitoring until P5b. A wrong filter is caught then, not now.
- The rollback scripts are proven only against the seeded rehearsal data, not against
  production volumes.
- The deadline (2026-11-29) is tight. The plan keeps the tasks few. Anything not met is
  reported at the gate, not marked done.
