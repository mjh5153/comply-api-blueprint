<!-- implements: SCAN-22, SEC-06, DATA-14, DATA-15, DATA-25, DATA-26, INV-13, INV-14, AC-12, DEC-EXPLAIN-ONDEMAND, DEC-THINKING-TOKENS, DEC-DISPOSER-ROLE -->
# Explanations, retention and derived copies runbook

This runbook covers three things Phase 4b added to `comply-api`: on-demand scan explanations, the retention run with
legal holds and tenant deletion, and the inventory of derived copies. It names no credential value. Every secret is
referred to by its Secret Manager name.

## 1. Explanations

An explanation is a short, per-rule account of a completed scan. It is produced on demand (DEC-EXPLAIN-ONDEMAND), never
during the scan, from the stored result and evidence. A deterministic gate checks every model answer before anything is
stored. The model never changes a result.

### Turning it on

The feature is off by default. With the flag off, both endpoints answer 404 `NOT_FOUND`.

| Setting | Holds |
|---|---|
| `COMPLY_EXPLANATIONS_ENABLED=true` | The feature flag (`comply.ai.explanations.enabled`). |
| `COMPLY_EXPLANATIONS_MAX_IN_FLIGHT` | Calls a tenant may have running at once. |
| `COMPLY_EXPLANATIONS_PER_MINUTE` | Requests a tenant may start per minute. |
| `COMPLY_EXPLANATIONS_MAX_INPUT_TOKENS` | The largest estimated input of one call. |
| `COMPLY_EXPLANATIONS_MAX_OUTPUT_TOKENS` | The largest output of one call; at most `ModelRequest.MAX_OUTPUT_TOKENS`. |
| `COMPLY_EXPLANATIONS_MONTHLY_TOKENS` | A tenant's token allowance for a UTC month. |
| `COMPLY_EXPLANATIONS_MONTHLY_COST_MICROS` | A tenant's cost allowance for a UTC month, in micro-dollars. |
| `COMPLY_AI_VERTEX_MODEL_ID` | The model id; it must not be blank. |

No limit amount is coded. With the flag on, the application refuses to start when any of the six limits is unset or not a
positive integer, when the output limit is above `ModelRequest.MAX_OUTPUT_TOKENS`, or when the model id is blank. The error
names the setting and never a value. Set all of them before turning the flag on.

### Endpoints

| Endpoint | Response |
|---|---|
| `POST /v1/scans/{scanId}/explanation` | `201` when newly created, `200` when an earlier explanation is returned from the store. |
| `GET /v1/scans/{scanId}/explanation` | `200` with the stored explanation. |

Both need a tenant principal. Another tenant's scan answers 404 `SCAN_NOT_FOUND`. A repeat request with the same scan
result, evidence, prompt version and model returns the stored explanation and calls no model.

### Refusals and what to do

| Status and code | Meaning | What to do |
|---|---|---|
| 404 `NOT_FOUND` | The flag is off. | Enable it, or accept that the feature is off. |
| 409 `SCAN_NOT_COMPLETED` | The scan has no completed result. | Wait for the scan to finish, then ask again. |
| 409 `EXPLANATION_IN_PROGRESS` | Another request holds the lease for this key. | Retry later. A lapsed lease clears itself (below). |
| 429 `EXPLANATION_CONCURRENCY_LIMITED` | The tenant is at `MAX_IN_FLIGHT`. `Retry-After: 30`. | Retry after the header. Raise the limit only after a cost review. |
| 429 `EXPLANATION_RATE_LIMITED` | The tenant is at `PER_MINUTE`. `Retry-After: 60`. | Retry after the header. |
| 422 `EXPLANATION_TOO_LARGE` | The estimated input is above `MAX_INPUT_TOKENS`. | Nothing was sent to the model. Raise the limit only after a cost review. |
| 429 `EXPLANATION_BUDGET_EXCEEDED` | One more call at the call maximum would pass the monthly token or cost allowance. `Retry-After` is the seconds to the next UTC month start. | Wait for the month, or raise the allowance after approval. |
| 422 `EXPLANATION_REJECTED` | The gate refused the model answer. The body carries `finding`: `SCHEMA`, `RULE_SET`, `CITATION`, `STATUS`, `MISSING_FACT`, `AUTHORITY` or `LEAK`. | Nothing is stored for the tenant to read. A repeated finding points at the prompt or the model; investigate with the finding code, never with model output, which is not logged. |
| 404 `EXPLANATION_NOT_FOUND` | A `GET` found no succeeded explanation for the scan under the current prompt version and model. | Create one with the `POST`. A new prompt version or model never serves an older explanation (INV-13). |
| 503 `MODEL_UNAVAILABLE` | The model call failed or timed out. The row is stored `FAILED` with finding `MODEL_ERROR`. | Retry. Check Vertex configuration and quota. |
| 403 `TENANT_NOT_ACTIVE` | The tenant is not `ACTIVE` (deletion requested). | Expected during deletion. |

### Lapsed leases

A request reserves its key with an `IN_PROGRESS` row. A row older than twice `comply.ai.vertex.timeout` has lapsed (a
crash or a lost instance). The next time that tenant asks for an explanation, the row becomes `FAILED` with finding
`LEASE_LAPSED`, and the tenant is charged the call maximum, because the real spend is unknown. This is deliberate: a
crash can only ever over-count against the monthly allowance, never under-count.

### Token accounting (DEC-THINKING-TOKENS)

`inference_run.output_tokens` and the explanation output tokens record billable output, that is the visible output plus
the model's thinking tokens. The explanation table also keeps `thinking_tokens` as its own column. Before this change the
gateway counted only the candidate token count, so a model that spends thinking tokens was under-counted. Any cost or
token comparison that spans the change must allow for this: later figures are higher for the same work.

## 2. The disposer

The retention run does not use the API's own login. It uses a separate login, `comply_disposer`, a member of the
`data_disposer` database role (DEC-DISPOSER-ROLE). The role can delete from tenant tables only through the disposer
exceptions in the immutability triggers, can insert audit events and tombstones, and can update only `tenant.status`.

### Creating the login

Terraform creates the Secret Manager secret `comply-db-disposer-credential` (readable by the API identity only) and wires
it into `comply-api` as `COMPLY_DISPOSER_DB_PASSWORD`, with `COMPLY_DISPOSER_DB_URL` (the same database address as the
relay) and `COMPLY_DISPOSER_DB_USERNAME=comply_disposer`. Terraform does not create the database login. The operator does,
as for `comply_relay`:

1. Add a value to the secret `comply-db-disposer-credential` in Secret Manager. Generate it there; never type it into a
   shell history, a ticket or a chat.
2. As the migration owner, create the login `comply_disposer` with that value, and grant it membership of `data_disposer`.
3. Deploy a new API revision so the secret reference resolves.

Do steps 1 and 2 before the first apply that includes this change. Once the stack change is applied, the URL and
username are set and the API revision references the secret. If the secret has no version, the new revision does not
start. If the secret has a version but the `comply_disposer` login does not exist, the run fails with 500
`RETENTION_FAILED`.

### DISPOSER_NOT_CONFIGURED

The settings are `COMPLY_DISPOSER_DB_URL`, `COMPLY_DISPOSER_DB_USERNAME` and `COMPLY_DISPOSER_DB_PASSWORD`. When they are
empty, no disposer pool is created and `POST /internal/disposition/run` answers 503 `DISPOSER_NOT_CONFIGURED`. Nothing is
disposed. The admin endpoints for holds and deletions use the API login, not the disposer login.

### Pool budget

The disposer pool has one connection per API instance (`comply.disposer-pool-size: 1`), and the relay pool was lowered
from two to one to pay for it (decision 1). The Cloud SQL budget stays at 48 of 50 in prod (3 API instances) and 21 in dev.
`InfraPolicyTest` adds the disposer term to the budget, so raising either pool or the instance cap fails the build until
`max_connections` is raised with it.

## 3. Retention runs

Cloud Scheduler job `comply-disposition-run` calls `POST /internal/disposition/run` once a day at 03:17 UTC, with the
scheduler identity's OIDC token (the same identity as the outbox drain). A person may also call it, as an operator-tenant
principal with the role `DATA_DISPOSER`; any other caller gets 403 `NOT_OPERATOR`. The job does not retry; the next day's
run picks up anything left.

### Policies

The run disposes three policies. Each takes an ISO-8601 duration from the environment, and blank means that policy
disposes nothing.

| Policy | Setting | Disposes |
|---|---|---|
| `POL-OPS-ATTEMPT` | `COMPLY_RETENTION_OPS_ATTEMPT` | Scan idempotency keys and agent run records older than the duration. |
| `POL-OUTBOX` | `COMPLY_RETENTION_OUTBOX` | Outbox events older than the duration. |
| `POL-TENANT-RESULT` | `COMPLY_RETENTION_TENANT_RESULT` | Explanations, terminal scans and their results, and superseded context and scope versions. |

`POL-REG-EVIDENCE`, `POL-AUDIT` and `POL-TELEMETRY` are never disposed by the run. `COMPLY_BACKUP_RETENTION` is not a
policy duration; see section 4. A set value that does not parse as a duration stops the application at startup. The
owner supplies the durations; no duration is coded.

Disposing a scan or a version leaves a tombstone (data class `scan`, `operating_context_version` or
`assessment_scope_version`; reason `RETENTION`, `SUPERSEDED` or `TENANT_DELETION`) so a later reader finds that it existed
and was disposed, never a dangling reference.

### Reading a RunSummary

The response is counts only: `startedAt`, `tenantsVisited`, `tenantsHeld`, `deletionsAdvanced`, and `records`, a map from
policy id to a map from outcome to a count.

| Outcome | Meaning |
|---|---|
| `DISPOSED` | Records deleted under the policy. |
| `NO_DURATION` | The policy has no duration configured, so nothing was disposed. Counted once per tenant. Set the setting if this is not intended. |
| `BLOCKED_BY_HOLD` | The tenant has an active legal hold, so all three policies were skipped for it (INV-14). |
| `WAITING_FOR_ACTIVE_SCANS` | A requested deletion is waiting for the tenant's running scans to finish or expire. |

Each tenant is disposed in its own transaction, and a counted record is a committed one. A tenant that fails rolls back and
the run goes on with the others.

### A failed run

A run in which any tenant, the shared agent records, or any deletion step failed answers 500 `RETENTION_FAILED` after all
the other work is done. There is no failure metric. The failure shows only as the log line, `disposition failed for a
tenant` (or `... for shared agent records`), with `error_type` (the exception's simple class name) and, for a tenant, the
hashed `tenant_ref`. Alert on that log line. Messages, row contents and reason text are never logged. A failed run is safe
to repeat: nothing it committed is undone, and deletion steps resume (section 4).

The counters `comply.disposition.records` (tags `policy`, `outcome`) and the `record_count` log key report what was
disposed.

## 4. Holds and deletion

All four endpoints need an operator-tenant principal with the role `DATA_DISPOSER`, else 403 `NOT_OPERATOR`. A malformed
tenant id is 400 `INVALID_REQUEST`; an unknown tenant is 404 `TENANT_NOT_FOUND`.

| Endpoint | Response |
|---|---|
| `POST /v1/admin/tenants/{tenantId}/holds`, body `{"reasonCode":"<code>"}` | `201` with `{"holdId","tenantId","reasonCode","placedAt"}` and a `Location` header. |
| `POST /v1/admin/tenants/{tenantId}/holds/{holdId}/release` | `200` with the hold and `releasedAt`. A repeat returns the same body. An unknown hold is 404 `HOLD_NOT_FOUND`. |
| `POST /v1/admin/tenants/{tenantId}/deletion` | `202` with the report on the first request, `200` on a repeat, 409 `LEGAL_HOLD` while a hold is active, and 409 `OPERATOR_TENANT_NOT_DELETABLE` when the target is the operator tenant. |
| `GET /v1/admin/tenants/{tenantId}/deletion` | `200` with the report, or 404 `DELETION_NOT_FOUND`. |

Deleting the operator tenant is refused (resolved by human ruling 2026-11-29: refused with 409 `OPERATOR_TENANT_NOT_DELETABLE`). Nothing is written and the tenant stays `ACTIVE`.

Placing a hold, requesting a deletion and disposing a tenant all lock the tenant row first, with `SELECT ... FOR NO KEY
UPDATE`. That mode blocks the other lockers but not the inserts of the tenant's own child rows, so a running scan is not
stalled by it. A hold placed during a run therefore either blocks that tenant's disposal or waits for it, and no disposal
commits after a hold that committed earlier.

Each action writes an audit event (`legal_hold.placed`, `legal_hold.released`, `tenant.deletion_requested`,
`tenant.purged`, `tenant.deletion_completed`). A request moves the tenant to `DELETION_REQUESTED`, after which new scans
are refused with 403 `TENANT_NOT_ACTIVE`. The operator replay of a scan is refused the same way when the tenant it
names has requested deletion.

### The step report

A deletion is `REQUESTED`, then `PURGED`, then `COMPLETE`; it only moves forward. The report lists the steps in order, each
with an outcome (`DONE`, `NOT_APPLICABLE`, `NOT_TENANT_DATA` or `RETAINED`), a count and a note:

`results`, `explanations`, `scans`, `context_and_scope`, `usage`, `caches`, `exports`, `shared_evidence`, `audit`, `backups`.

`audit` is `RETAINED` under `POL-AUDIT`. `shared_evidence` is `NOT_TENANT_DATA`. `exports` is `NOT_APPLICABLE` because no
export feature exists. `caches` purges every derived copy registered in the API (section 5).

### WAITING_FOR_ACTIVE_SCANS

A requested deletion purges only when the tenant has no scan that is not in a terminal state. Otherwise the run records
`WAITING_FOR_ACTIVE_SCANS` and tries again tomorrow. New scans are already refused, and a running scan finishes or expires
within `comply.scan.expiry` (one hour). A deletion that waits for longer than that points at a stuck scan.

### Resuming a failed step

Each step commits in its own transaction and is recorded on success. A step that fails leaves the earlier steps committed,
and the next run resumes at the first step not recorded. Find the failing step from the report (the first one missing) and
from the log line with `error_type` and `step`. Fix the cause and run again; there is nothing to reset by hand. A legal hold
placed mid-deletion stops the advance until it is released.

### PURGED versus COMPLETE

`PURGED` means the tenant's data is gone from the live database. It is not the end: Cloud SQL backups still hold it until
they expire. `COMPLETE` is set by the first run after `backupsExpireAt`, which is the purge time plus
`COMPLY_BACKUP_RETENTION`. If `COMPLY_BACKUP_RETENTION` is not set, the `backups` step says the backup expiry is unknown,
`backupsExpireAt` stays empty, and the deletion stays `PURGED` for ever. Set it to the real backup retention, then the next
run after the purge date completes the deletion. Do not tell a tenant their data is deleted until the state is `COMPLETE`.

## 5. Derived copies

A derived copy is any store that can be rebuilt from an authoritative record and must be deletable per tenant (DATA-24,
DATA-25). The inventory is `derivedCopies` in `platform/data-dictionary/purpose-register.yaml`. Each entry names where it
is rebuilt from and how it is purged, and has a `registeredIn`:

| `registeredIn` | Meaning |
|---|---|
| `api` | A `DerivedCopy` registered in the API's `DerivedCopyRegistry`. Today: `scan_explanation`. |
| `worker` | Registered in the worker's registry. Today: `evidence_bundle`. |
| `ingestion` | Has no runtime registry yet: `normalization_run` and `normalized_unit`. Checked by inventory only. |
| `platform` | Not a store in a runtime: `current_published_pointer`, `telemetry` and `cloud_sql_backups`. Each names its `purgeBy`. |

Tests boot the API and the worker and assert that each registry holds exactly the entries with its `registeredIn`. A new
derived store needs an inventory entry and a registration in the same change.

`scan_explanation` is rebuilt on demand (an explanation is asked for again), and its purge, invalidate and rebuild are
no-ops in the registry: its rows are removed by the explanations step of a deletion and by `POL-TENANT-RESULT`.
`evidence_bundle` holds catalog text only, no tenant data, so its purge does nothing.

### Rebuilding the bundle cache

An evidence bundle is a cache of catalog clause bodies for one rule set. A scan result keeps its locators and its bundle
hash, and a rebuild from the catalog must reproduce that hash (AC-12, TEST-14).

- To drop a catalog version's bundles: `invalidate(<catalog version id>)` deletes them. The next scan of any rule set of
  that version rebuilds its bundle from the normalized units and stores it again with the same hashes.
- To check them in place: `rebuild(<catalog version id>)` re-reads every stored bundle of the version and deletes only
  one whose hash no longer reproduces. Run it after a catalog correction. Bundles that reproduce are kept.

These are library calls on the evidence bundle store. No runtime endpoint or job calls them yet; a follow-up task will add
one. Until then they are run only from tests or a one-off operator task. Only the worker's login may write the table, so
any such run uses the worker's pool.

### A current_published drift report

The inventory entry `current_published_pointer` is the `current_published` table. It is not a cache: it is the one row
the scan path pins from. `PublishedPointerReconciler` checks it against the publication record and reports drift. It never
writes (INV-13). The expected pointer is the newest `catalog_version_status` row with status `PUBLISHED` with its ruleset,
cross-checked against the target of the newest successful `catalog.publish` event in `catalog_audit_event`. A drift
carries one of two reasons. The reconciler is likewise a library call with no runtime endpoint or job yet; a follow-up task
will add one, and until then drift is found only by calling it from a test or a one-off operator task:

- `pointer differs from the latest PUBLISHED status`: the pointer row names an older (or different) version than the
  latest publication. Scans started now would pin the wrong ruleset.
- `latest PUBLISHED status differs from the latest catalog.publish audit event`: the status record and the audit trail
  disagree. The pointer matches the status, so scans are consistent, but the record of who published is not.

To correct a drift, a human publishes again through the normal review and publication path, which writes the status, the
audit event and the pointer in one transaction. Do not edit `current_published` by hand: its trigger only lets it advance by
one version, and a hand edit would also leave the audit trail wrong. Investigate how it drifted first; the publisher role is
the only login that may move the pointer.

## 6. DEC-CRED

Two leaked database passwords remain in git history and must be rotated before the first deployment. This is not done yet.
They are never reproduced here. Their locations, by path and line, are:

| Location | SHA-256 prefix | Length |
|---|---|---|
| `.github/copilot-instructions.md:524` | `42dd643193d2` | 13 |
| `Readme.md:213` | `4da337632304` | 13 |

Rotate both, and create `comply_disposer` and the other logins with fresh values, before anything is deployed.

## Notes for a developer database

Migration V10 was edited in place before any deployment. A local development database that already ran the earlier V10
fails its Flyway checksum; run a Flyway clean on it and migrate again. No deployed database is affected.
