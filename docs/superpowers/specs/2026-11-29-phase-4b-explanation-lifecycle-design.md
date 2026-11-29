# Phase 4b — Explanation and Data Lifecycle: Design Specification

- Date: 2026-11-29
- Status: Approved at Gate A (human, 2026-11-29, "Approve gate A", on 0414e9d). Design approved
  by the human on 2026-11-29 ("Yes looks right").
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec, §7.2–7.4, §9.5, §11.3). This spec narrows it for slice P4b and does not
  override it. Where the two disagree, the umbrella spec governs and this spec is corrected,
  except for the decisions in §1, which amend the umbrella spec through decision-log rows.
- P4a was approved on 2026-11-29 (PROC-08 in `docs/superpowers/evidence/P4a-gate.md`,
  approved at 52ea508, recorded at b8671aa). This is P4b.
- Branch: `worktree-comply-crawler-normalizer-scan`, on top of the approved P4a work.

## 1. Human decisions (2026-11-29)

1. **DEC-EXPLAIN-ONDEMAND: explanation is a separate, on-demand call.** A tenant asks for an
   explanation of a `COMPLETED` scan through its own endpoint. The worker never explains; the
   `EXPLAINING` scan state stays defined but unused, and the scan's pinned `prompt_version` and
   `model_version` columns stay NULL. The explanation is stored apart from the result, keyed by
   `(resultHash, evidenceHash, promptVersion, modelId)` (umbrella §9.5). Amends umbrella §6.3,
   where `RETRIEVING_EVIDENCE → EXPLAINING` was the explanation path.
2. **DEC-THINKING-TOKENS: thinking tokens count as output.** `ModelResponse` gains a thinking
   token count. `VertexModelGateway` reads `usageMetadata.thoughtsTokenCount` (absent means 0).
   Every output-token budget and every cost calculation, for the P3b agents and for
   explanations, counts output plus thinking tokens. This answers the question carried over
   from P3b.
3. **DEC-DISPOSER-ROLE: a dedicated disposition role.** Retention runs, legal holds and tenant
   deletion run as a new NOLOGIN role `data_disposer` on its own pool (max 2) and its own secret
   (`COMPLY_DISPOSER_DB_*`), like `outbox_relay`. It works tenant by tenant under the existing
   `tenant_isolation` policies (`SET LOCAL app.tenant_id`); its only cross-tenant read is a
   role-scoped SELECT policy on `comply.tenant`. It may DELETE only the tables §5.4 and §5.6 name, and the
   append-only triggers make an exception for it on those tables only, never on the audit
   tables.
4. **Operators act through admin endpoints** (§5.5), built like the P4a replay endpoint, and a
   scheduled internal endpoint runs retention (§5.4), built like the outbox drain.
5. **Audit events survive tenant deletion.** They hold ids only, so they are retained under
   `POL-AUDIT` as proof. The deletion report lists them as retained, with that reason.

As with DEC-P4-SPLIT, the first plan task makes one commit that adds the three DEC rows above
to umbrella §16 and the register (phase `P4b`) and updates the phase map line to 20 rows. This
Gate A commit changes only this file.

## 2. Goal and scope

A tenant can ask for a plain-language explanation of a finished scan that cannot change the
result, within per-tenant limits. Operators can keep data only as long as configured policy
allows, put a tenant under legal hold, and delete a tenant with a report that accounts for
every place its data lives.

In scope:

- the explanation endpoints, input builder, prompt, safe-output gate and store;
- per-tenant explanation limits (SEC-06) and the thinking-token change;
- V10: the `data_disposer` role, the new tables and the append-only exceptions;
- the disposition policy configuration, the retention run, legal holds, tenant deletion,
  tombstones and the deletion report;
- the derived-copy inventory check and the rebuild and reconciliation tests;
- the Terraform for the disposer secret container and the retention scheduler job (written,
  never planned or applied).

Out of scope:

- The global lazy-expiry sweep, freshness checks and restore tests (P5).
- A production Identity Platform JWT verifier and a production Pub/Sub OIDC verifier; the new
  endpoints inherit the deny-all production defaults (P4a-gate §5.1 items 1 and 2).
- Vertex IAM and its Terraform (needs approval); any real GCP call, GCP authentication or
  `terraform plan`/`apply` (PRE-05). Tests use a fake `ModelGateway`.
- Export: no export feature exists. The deletion report says so explicitly (DATA-15).

## 3. Requirements in this slice

The 17 `P4b` rows plus the three decision rows:

| Area | IDs |
|---|---|
| Explanation | AGT-19, AGT-20, SCAN-22, AC-10, INV-10 |
| Limits | SEC-06 |
| Retention, hold, deletion | DATA-14, DATA-15, DATA-26, DATA-28, DATA-29, INV-14, TEST-13 |
| Derived copies | DATA-25, AC-12, INV-13, TEST-14 |
| Decisions | DEC-EXPLAIN-ONDEMAND, DEC-THINKING-TOKENS, DEC-DISPOSER-ROLE |

SEC-06 also names idempotency and concurrency limits; for scans those were built in P4a
(idempotency keys, fingerprint dedup, admission of 2 per tenant). The SEC-06 tests cite both
the P4a scan limits and the new explanation limits.

## 4. Components

`comply-core`:

- `explanation.domain`: `ExplanationKey`, `ExplanationInput` (built only from a `ScanResult`
  and its `EvidenceBundle`), `Explanation` (items of `ruleId`, `summary`, `citedLocators`),
  `ExplanationStatus` (`IN_PROGRESS`, `SUCCEEDED`, `REJECTED`, `FAILED`), `ExplanationLimits`.
- `explanation.application`: `ExplainScan` (the use case), `ExplanationGate` (the safe-output
  checks of §5.2), ports `ExplanationStore`, `TenantModelUsage`.
- `lifecycle.domain`: `DispositionPolicies` (policy id to optional duration, from
  configuration), `LegalHold`, `Tombstone`, `TenantDeletion` (state and report),
  `DisposalStep`.
- `lifecycle.application`: `RetentionRun`, `LegalHolds`, `TenantDeletionService`, the port
  `DisposalStore`, and the existing `DerivedCopyRegistry`, in which every derived store
  registers.

`comply-adapters`: JDBC adapters for the stores above on the right pool;
`JdbcExplanationCache` as a `DerivedCopy`; `JdbcScanIdempotencyIndex` as a `DerivedCopy`;
`VertexModelGateway` reads thinking tokens; the prompt template `explanation/1`.

`comply-api`: `ExplanationController` (tenant), `DispositionController` (internal run),
`TenantLifecycleController` (admin), the disposer pool, configuration and startup checks.

ArchUnit:

- `explanation..` must not depend on any write method of the scan result repository, nor on
  the scan state machine.
- `lifecycle..` reaches the database only through its ports.

## 5. Data flow

### 5.1 Explanation (`POST /v1/scans/{scanId}/explanation`, `GET` the same path)

1. If `comply.ai.explanations.enabled` is false, both answer 404 `NOT_FOUND` and touch nothing.
2. Authenticate; tenant from the token. The scan must belong to the tenant (404
   `SCAN_NOT_FOUND`) and be `COMPLETED` (409 `SCAN_NOT_COMPLETED`).
3. Key = `(scanId, resultHash, evidenceHash, promptVersion, modelId)`. A `SUCCEEDED` row with
   that key is returned with 200 and no model call. An `IN_PROGRESS` row whose lease has not
   lapsed gives 409 `EXPLANATION_IN_PROGRESS`.
4. Limits (§5.3) are checked under a row lock on the tenant's usage row; a refusal is 429 with
   `Retry-After`, and nothing is called.
5. An `IN_PROGRESS` row is inserted and committed. The model is called with the
   `explanation/1` prompt and the input of §5.2.
6. The gate checks the output. Pass: the row becomes `SUCCEEDED` with its body, 201. Fail: the
   row becomes `REJECTED` with a finding code and no body, 422 `EXPLANATION_REJECTED`. Model
   error or timeout: `FAILED`, 503 `MODEL_UNAVAILABLE`. In every case the tokens and cost spent
   are added to the tenant's usage in the same transaction.
7. `GET` returns the `SUCCEEDED` explanation for the current prompt version and model, or 404
   `EXPLANATION_NOT_FOUND`.

An `IN_PROGRESS` row older than twice the model timeout is treated as `FAILED` on the next
read or request (lazy, as for scans).

### 5.2 What the model sees and what the gate refuses

Input (AGT-19): for each rule of the stored result, its id, status, decision trace, matched
facts and missing facts, and the evidence bundle's excerpts and locators. Nothing else: no
context body, no scope items, no tenant or user id, no raw source.

Output `explanation/1`: `{"items": [{"ruleId", "summary", "citedLocators": []}]}`; no other
member at any level, so the model has nowhere to put a status, a finding or a fact value.

The gate (AGT-20, SCAN-22) refuses, with one finding code each:

- `SCHEMA`: not valid `explanation/1`, or a summary over 600 characters;
- `RULE_SET`: the item rule ids are not exactly the result's rule ids, each once;
- `CITATION`: a cited locator is not in that rule's evidence;
- `STATUS`: a summary names an applicability status (enum name, or its lowercase spaced form)
  other than that rule's own status;
- `MISSING_FACT`: a summary contains a missing fact's id in a sentence that does not also say
  "missing", "not provided" or "unknown";
- `AUTHORITY`: a summary calls a rule or proposal legally authoritative or binding (a fixed
  phrase list);
- `LEAK`: the existing leak scan (`LeakPatterns`) finds a secret or URL.

The stored result is never an input to a write. INV-10 and AC-10 are proven by reading the
`scan_result` and `applicability_result` rows and the result content hash before and after an
explanation (succeeded and rejected) and asserting they are identical.

### 5.3 Limits (SEC-06)

All values come from configuration under `comply.ai.explanations.limits.*`. If the flag is
on and any value is missing, the application refuses to start. No amount is coded.

| Limit | Check | Refusal |
|---|---|---|
| Idempotency | same key returns the stored success | 200, no call |
| Concurrency | `IN_PROGRESS` rows of the tenant < `max-in-flight` | 429 `EXPLANATION_CONCURRENCY_LIMITED` |
| Rate | attempts of the tenant in the last minute < `per-minute` | 429 `EXPLANATION_RATE_LIMITED` |
| Tokens per call | input tokens estimated ≤ `max-input-tokens`; request carries `max-output-tokens` | 422 `EXPLANATION_TOO_LARGE` |
| Monthly tokens | month's tokens + in-flight count × call maximum + this call's maximum ≤ `monthly-tokens` | 429 `EXPLANATION_BUDGET_EXCEEDED` |
| Monthly cost | the same, in micros, against `monthly-cost-micros` | 429 `EXPLANATION_BUDGET_EXCEEDED` |

The monthly checks reserve the worst case of every in-flight call, so a cap cannot be
exceeded. The month is the UTC calendar month; `Retry-After` for a budget refusal is the
start of the next month.

### 5.4 Retention run (`POST /internal/disposition/run`, scheduler principal)

The operator-tenant principal with the new permission `DATA_DISPOSER` (else 403
`NOT_OPERATOR`), on the disposer pool, like the drain. For each tenant (read through the
role-scoped policy on `tenant`), in its own transaction under `app.tenant_id`:

1. If the tenant has an active legal hold, record `BLOCKED_BY_HOLD` in the run summary and
   change nothing (INV-14).
2. Otherwise dispose of every record whose policy has a configured duration and whose clock
   has run out:
   - `POL-OPS-ATTEMPT` (DATA-14): `scan_idempotency_key` rows of terminal scans, clock from the
     scan's terminal time;
   - `POL-OUTBOX`: published `outbox_event` rows, clock from `published_at`;
   - `POL-TENANT-RESULT`: terminal scans with their results, explanations and idempotency
     keys, clock from the terminal time; context and scope versions that a newer version
     supersedes and that no remaining scan references, clock from the superseding version's
     creation (supersession).
3. Write one tombstone per disposed authoritative record: each scan, context version and
   scope version (§6). Derived and operational rows are counted in the run summary only.

Then, once for the shared catalog, `POL-OPS-ATTEMPT` on `inference_run` and
`agent_tool_invocation` of agent runs that are terminal, clock from the run's end (no table
references either one; the `agent_run` row stays and is counted only). Shared
public evidence (`POL-REG-EVIDENCE`) is never disposed by this run.

A policy with no configured duration disposes of nothing, and the run summary says so. The
run is idempotent and returns counts per policy and per outcome (`DISPOSED`,
`BLOCKED_BY_HOLD`, `NO_DURATION`).

### 5.5 Admin endpoints (`DATA_DISPOSER` permission, disposer pool)

| Endpoint | Effect |
|---|---|
| `POST /v1/admin/tenants/{tenantId}/holds` | Place a hold with a reason code; 201 with the hold id. |
| `POST /v1/admin/tenants/{tenantId}/holds/{holdId}/release` | Set `released_at`; the hold row stays. |
| `POST /v1/admin/tenants/{tenantId}/deletion` | 409 `LEGAL_HOLD` if a hold is active. Else tenant status becomes `DELETION_REQUESTED`, a `tenant_deletion` row is created (`REQUESTED`), 202. A repeat returns the same row, 200. |
| `GET /v1/admin/tenants/{tenantId}/deletion` | The deletion report. |

While a tenant is `DELETION_REQUESTED`, every tenant endpoint answers 403 `TENANT_NOT_ACTIVE`.

### 5.6 Tenant deletion (performed by the next retention run)

For a `REQUESTED` deletion with no active hold, in steps that each commit and are recorded, so
a failed run resumes at the next step:

| Step (report line) | Action |
|---|---|
| `results` | delete `applicability_result`, `scan_result` |
| `explanations` | delete `scan_explanation` |
| `scans` | delete `scan_idempotency_key`, `scan`, the tenant's `outbox_event` rows; V10 adds a DELETE branch to `track_scan_admission` that releases the slot of a deleted scan that held one |
| `context_and_scope` | delete `fact_assertion`, `operating_context_version`, `scope_item`, `scope_regulation`, `assessment_scope_version` |
| `usage` | delete `tenant_model_usage` |
| `caches` | `purge(tenant)` on every registered `DerivedCopy` |
| `exports` | none exist in this release; recorded as `NOT_APPLICABLE` |
| `shared_evidence` | not tenant data (DATA-29); recorded as `NOT_TENANT_DATA` |
| `audit` | `tenant_audit_event` retained under `POL-AUDIT`; recorded as `RETAINED` with the count |
| `backups` | `backupsExpireAt` = purge time + `comply.disposition.backup-retention` |

After the purge steps the deletion is `PURGED`. A later run moves it to `COMPLETE` once
`backupsExpireAt` has passed (DATA-26). If the backup retention is not configured the deletion
stays `PURGED` and the report says the backup expiry is unknown. A hold placed after the
request but before the purge blocks it (`BLOCKED_BY_HOLD`) until released. The `tenant` row,
its holds, its tombstones, its deletion row and its audit events are kept.

## 6. Data (V10)

- Role `data_disposer` (NOLOGIN); the operator creates a login in it and stores its password
  in the Secret Manager secret `comply-db-disposer-credential` (Terraform creates the container
  only). Grants: SELECT on the tenant tables it reads; DELETE on exactly the tables of §5.4 and
  §5.6; INSERT and UPDATE on `legal_hold`, `tenant_deletion`, `disposition_tombstone`; UPDATE
  (`status`) on `tenant`. A role-scoped SELECT policy `disposer_read` on `tenant`.
- The append-only triggers on `inference_run`, `agent_tool_invocation` and the scan result
  tables allow DELETE when the session role inherits the privileges of `data_disposer` and is not a superuser. The audit table
  triggers are unchanged.
- New tenant tables (tenant id leads every key; `tenant_isolation` policy):
  - `scan_explanation` (key columns of §5.1, status, finding code, body `jsonb`, input,
    output and thinking tokens, cost micros, latency, created and finished times); a partial
    unique index on the key for `IN_PROGRESS` and `SUCCEEDED`;
  - `tenant_model_usage` (tenant, month, tokens, cost micros);
  - `legal_hold` (hold id, reason code, placed and released times and actors);
  - `tenant_deletion` (state, requested, purged and completed times, `backupsExpireAt`, the
    step report as `jsonb`);
  - `disposition_tombstone` (data class, record ref, policy id, disposed at, actor): ids only,
    never content (DATA-28). Shared-catalog disposals are operational rows only, so they
    leave counts, not tombstones.
- Purpose register: every new table and column registered. `scan_explanation` is `derived`,
  `TENANT`, `POL-TENANT-RESULT`. `tenant_model_usage` is `operational`, `TENANT`,
  `POL-OPS-ATTEMPT`. `legal_hold`, `tenant_deletion` and `disposition_tombstone` are
  `operational`, `POL-AUDIT`.

## 7. Derived copies (DATA-25, AC-12, INV-13, TEST-14)

- Inventory: every purpose-register class with classification `derived` names its
  `derivedCopy`, and `DATA25_everyDerivedStoreIsRegistered` boots the application context and
  asserts the registry holds exactly those names. Registered: the evidence bundle cache, the
  explanation cache, the scan idempotency index. The normalization reuse key and the
  `current_published` pointer (inventory entry `current_published_pointer`) are recorded as shared and reconcilable, not tenant-purged.
  Logs, traces and metrics hold opaque references only and are covered by `POL-TELEMETRY` on
  the platform side; the inventory lists them as such.
- Rebuild and reconcile: the evidence bundle cache is deleted and rebuilt from the catalog
  version with identical hashes; `current_published` is reconciled from the latest
  publication audit event; a new prompt version invalidates the explanation cache (the old
  rows stop being returned and are disposed with their scan).

## 8. Errors and authorization

- New problem codes: `SCAN_NOT_COMPLETED`, `EXPLANATION_IN_PROGRESS`,
  `EXPLANATION_CONCURRENCY_LIMITED`, `EXPLANATION_RATE_LIMITED`, `EXPLANATION_TOO_LARGE`,
  `EXPLANATION_BUDGET_EXCEEDED`, `EXPLANATION_REJECTED`, `EXPLANATION_NOT_FOUND`,
  `MODEL_UNAVAILABLE`, `LEGAL_HOLD`, `TENANT_NOT_ACTIVE`, `DISPOSER_NOT_CONFIGURED` (503 when
  the disposer pool has no URL, like `RELAY_NOT_CONFIGURED`). Problem types follow the P4a URN
  form.
- Log keys: only registered keys; explanation logs carry ids, hashes, token counts and cost,
  never the summary text.

## 9. Observability and Terraform

- Meters: `comply.explanation.requests{outcome}`, `comply.explanation.tokens{kind}` (input,
  output, thinking), `comply.explanation.cost_micros`, `comply.disposition.records{policy,
  outcome}`. No tenant tag.
- Terraform (written, never planned or applied): the secret container
  `comply-db-disposer-credential` and a daily Cloud Scheduler job for
  `/internal/disposition/run` with the same OIDC pattern as the drain. `InfraPolicyTest`
  asserts both, and the connection budget gains the disposer pool and stays ≤ 50.

## 10. Testing

- Unit: the gate's seven refusal codes with adversarial fixtures (an extra `status` member, an
  item for an unknown rule, a changed status word, a filled missing fact, an authority claim,
  a leaked URL, a foreign citation); limits arithmetic; policy eligibility; deletion step
  resumption; thinking tokens in budgets and cost.
- Integration (Testcontainers): the explanation API (flag off, not completed, cached, rate,
  concurrency, budget, rejected, model failure) with a fake `ModelGateway`; INV-10 before and
  after; the retention run per policy, with no duration and under hold; tenant deletion end to
  end with the report, tombstones and backup expiry; a second tenant and every shared table
  unchanged by a deletion (DATA-29); the disposer role can delete nothing outside §5.4 and
  §5.6 and cannot touch the audit tables; the inventory and rebuild tests.
- Contract: `openapi/scan.yaml` gains the explanation endpoints; a new `openapi/lifecycle.yaml`
  covers the admin and internal endpoints; every response validates.
- Known PROC-04 entries, each listed in the gate record and each needing a human ruling at
  Gate B: `SchemaIT` `ARCH23_SEC03_INV05` (the exact set of non-`public` policies grows by
  `tenant.disposer_read`); `SchemaIT` role and table lists grow; `VertexModelGatewayTest` and
  `AgentWorkflow` budget tests if counting thinking tokens changes an expected number;
  `InfraPolicyTest.connectionBudget` gains a term.

## 11. Carry-overs and open items

1. Answered here: the thinking-token budget (DEC-THINKING-TOKENS).
2. Still open from P4a-gate §5.1: the production verifiers, the relay and disposer logins, the
   metrics export design, the `end_to_end` definition, the cancel race, the global sweep (P5).
3. Still open from earlier phases: the six `PROVISIONAL` facts, the decision 21 residual,
   Vertex IAM and Terraform, the parked minors of P3b and P4a.
4. Still required before merge or first deployment: the SEC-19 secret scan and DEC-CRED
   rotation (two leaked DB passwords remain in git history).

## 12. Risks

- The deadline (2026-11-29) is tight for P4b and P5 together; the plan keeps tasks few, and
  anything not met is reported at the gate rather than marked done.
- The disposer is the first role that deletes tenant data; tests prove its reach is exactly
  §5.4 and §5.6 and that audit tables are out of it.
- The gate's text checks are deterministic and conservative; they can refuse a good
  explanation, which costs a retry, never a wrong result.
- Backup expiry is computed from configuration, not read from Cloud SQL; the report says so.
