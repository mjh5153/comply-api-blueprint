<!-- implements: AC-17, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24 -->
# Operations runbook

Written for the operator on call. The five alert policies of the `operations-monitoring` Terraform module link to the
headings under "Alerts" below. Commands shown with `gcloud` are text for the operator to run in the deployed
environment; nothing here is run by a build or a test. No credential, project id or service account appears in this
file: take them from the deployment's own configuration.

The log queries use Cloud Logging syntax on `resource.type="cloud_run_revision"`. Every `scan_completed` line carries
`scan_id`, `tenant_ref` (a keyed hash, never the tenant id), `trace_id`, `outcome`, `duration_ms`, `retries`,
`billable_tokens`, `cost_micros` and `over_budget`, and `catalog_age_s` when it is known. Logs, spans and metrics carry
no tenant id and no content.

## Alerts

### OBS-20 scan latency

**Signal.** The p95 of `duration_ms` over scans that ended `COMPLETED` has been above 30 seconds for 15 minutes. The
metric behind it is `comply_scan_duration_ms`, built from `scan_completed` lines.

**First three checks.**
1. Is it one slow stage or all of them? Query `jsonPayload.event="scan_completed" AND jsonPayload.outcome="COMPLETED"`
   and sort by `jsonPayload.duration_ms`; compare `retries` and `catalog_age_s` on the slowest lines.
2. Is the worker starved? Look at Cloud Run instance count and CPU for the scan worker. Worker connection pools are
   not watched: only the API logs `db_pool_usage` (`PoolUsageReporter`), so the "DB pool usage" tile has no data for
   a worker pool.
3. Is the queue backing up? The "Outbox age" tile (`comply.outbox.oldest_unpublished_age`) and the worker
   subscription's oldest unacked message age show whether commands wait before the worker sees them.

**Where to look.** Dashboard tile "Scan latency p50 and p95"; the worker's meters `comply.scan.accept_to_terminal`
and `comply.scan.retries`; the trace for a slow `trace_id` in Cloud Trace.

**First action.** If one scan dominates, leave it: the scan expiry ends it. If latency is
broad, raise the worker's maximum instance count within the connection budget (see OBS-22) rather than its pool size.

### OBS-21 scan failures

**Signal.** More than 1% of scans that reached a terminal state over 15 minutes ended `FAILED_PERMANENT` or
`EXPIRED`. `CANCELLED` is a caller's choice and does not count. The metric is `comply_scans_terminal`, labelled by
`outcome`.

**First three checks.**
1. Which outcome? Query `jsonPayload.event="scan_completed" AND jsonPayload.outcome=("FAILED_PERMANENT" OR "EXPIRED")`.
2. One tenant or many? Group the lines by `jsonPayload.tenant_ref`. One reference means a tenant-specific input; many
   means the platform.
3. What did the worker log just before? Look for `scan.measurement.failed` (measuring a terminal scan failed; the scan
   itself is unaffected), for `scan.failed` (fields `scan_id`, `failure_reason`, `error_type`), for database errors, and for the `failure_code`
on the scan row of the affected `scan_id`.

**Where to look.** Dashboard tile "Scan failure rate"; the worker's `comply.scan.accept_to_terminal{outcome}`; the
dead-letter alert if commands are also being dead-lettered (see "Dead letters and replay").

**First action.** `EXPIRED` and `FAILED_PERMANENT` are terminal, and replay refuses a terminal scan with
`SCAN_TERMINAL` (409), so neither can be replayed. For `EXPIRED`, find why the command was never processed in time
(the "Outbox age" tile, the worker subscription, worker availability); once that is fixed the tenant submits a new scan
with `POST /v1/scans`. For `FAILED_PERMANENT`, fix the cause and the tenant likewise starts a new scan. Replay is only
for a scan that is still non-terminal, such as `ACCEPTED` or `QUEUED` with a lost command (see "Dead letters and
replay").

### OBS-22 pool saturation

**Signal.** A database connection pool has been above 80% for 5 minutes. The API logs `db_pool_usage` for each pool
every 60 seconds with `pool` (`main`, `publisher`, `relay`, `disposer`), `active`, `max` and `usage_pct`
(`active * 100 / max`, an integer). The metric is `comply_db_pool_usage_pct`, labelled by `pool`.

**First three checks.**
1. Which pool? Query `jsonPayload.event="db_pool_usage" AND jsonPayload.usage_pct>=80` and read `jsonPayload.pool`.
2. Is it load or a leak? Compare `active` with the request rate and with `comply.scan.*` and HTTP meters. A pool that
   stays at `max` while traffic is low points to a connection held by a stuck call.
3. How many connections does the whole fleet hold? The connection budget (REL-09) is: maximum instances of each
   service times that service's `maximum-pool-size`, summed over services, and it must stay below the Cloud SQL
   connection limit. `InfraPolicyTest` checks it against the Terraform values.

**Where to look.** Dashboard tile "DB pool usage"; the Hikari meters on the affected service; Cloud SQL connection
count.

**First action.** Do not raise a pool size on its own: that spends the connection budget. Either lower the service's
maximum instance count, or raise the pool size and the Cloud SQL limit together through Terraform after checking the
budget arithmetic.

### OBS-23 model throttling

**Signal.** `model_throttled` has appeared in every minute for 5 minutes. The API logs it when the model refuses a
call for rate (a Vertex 429, including `RESOURCE_EXHAUSTED`), with `model_kind` naming the kind; the gateway then
rethrows. The metric is `comply_model_throttled`.

**First three checks.**
1. Is it one caller? The line has no tenant; count explanation requests by `tenant_ref` in the request logs for the
   same minutes.
2. What is the current quota? Open the Vertex AI quota page for the model's region and compare requests and tokens
   per minute with usage.
3. Are calls recovering? Nothing retries a throttled call. The scan worker makes no model calls, so scans are not
   slowed by throttling. The model is called only from the API (explanations and AI rule proposals). The gateway logs
   `model_throttled` and rethrows: an explanation request is recorded as failed and answers `MODEL_UNAVAILABLE`, and a
   proposal run fails closed. Watch the explanation status counts for `model_unavailable`; the caller must try again.

**Where to look.** Dashboard tile "Model throttling"; the Vertex AI quota page; `comply.explanation.*` meters.

**First action.** Request a quota increase for the affected model and region. Until it lands, lower
`COMPLY_EXPLANATIONS_MAX_IN_FLIGHT` so the platform asks for less than the quota allows.

### OBS-24 over budget

**Signal.** A scan's `cost_micros` went above `comply.cost.scan-budget-micros` in the last hour: its
`scan_completed` line has `over_budget=true`. The metric is `comply_scans_over_budget`.

**First three checks.**
1. Which scan? Query `jsonPayload.event="scan_completed" AND jsonPayload.over_budget=true` and note `scan_id`,
   `cost_micros`, `billable_tokens` and `duration_ms`.
2. Is the cost tokens or time? With `billable_tokens=0` the cost is runtime only; a long `duration_ms` then explains
   it (see OBS-20). Otherwise the model calls dominate.
3. Is it a pattern? The "Cost per scan" tile and the `comply.scan.cost_micros` distribution show whether this is one
   outlier or a shift after a deployment.

**Where to look.** Dashboard tile "Cost per scan"; the worker's `comply.scan.cost_micros` summary.

**First action.** Compare `cost_micros` with `comply.cost.scan-budget-micros` (default 5000). One outlier needs no
action. A shift needs the rates checked (see "Cost per scan") and the change that caused it found; raising the budget
is a configuration change that needs a decision, not a reflex.

## Cost per scan

`cost_micros` is computed by one cost model shared by the API and the worker, in millionths of the billing unit:

`cost_micros = input_tokens / 1000 * input-micros-per-1k + output_tokens / 1000 * output-micros-per-1k + runtime_seconds * runtime-micros-per-second`

The rates are configuration: `comply.ai.cost.input-micros-per-1k` (default 300), `comply.ai.cost.output-micros-per-1k`
(default 2500) and `comply.cost.runtime-micros-per-second` (default 30). The budget is
`comply.cost.scan-budget-micros` on the worker (default 5000, environment variable `COMPLY_SCAN_BUDGET_MICROS`).
`over_budget` is true when `cost_micros` exceeds it. A scan that never calls the model has `billable_tokens=0` and costs
its runtime only.

The "Cost per scan" tile plots the distribution of `cost_micros` from `comply_scan_cost_micros`. Read the upper
percentiles against the budget line; a rising median means the rates or the work per scan changed, a lone spike means
one expensive scan.

## Rolling back a migration

Each migration since V6 has a rollback script in `platform/comply-adapters/src/main/resources/db/rollback/`, named
`R<n>__<description>.sql` after its migration; the newest is `db/rollback/R11__operational_readiness.sql`. They are
not Flyway migrations and Flyway never runs them.

1. Take a backup first (Cloud SQL on-demand backup) and stop the services that write the schema.
2. Run the scripts newest first, down to the version wanted, each as the migrator login in one transaction. Each script
   ends by deleting its own row from `comply.flyway_schema_history`, so Flyway sees the older version afterwards.
3. Deploy the application version that matches the schema.

`MigrationRollbackIT` rehearses this in every build: from V11 it rolls back one version at a time to V5, compares the
schema (columns, constraints, indexes, triggers, functions, policies, grants and the history table) with a database
migrated fresh to that version, then migrates forward again and compares with a fresh V11. The scripts run against a
database that holds data.

Cluster roles (`outbox_relay`, `data_disposer` and the others) are never dropped or altered by a script: only their
grants inside the database are revoked. Nothing outside schema `comply` changes.

The deployed restore drill (restoring a Cloud SQL backup into a fresh instance and checking the data) needs a deployed
stack and is owed by P5b (DATA-43).

## Dead letters and replay

A `scan.requested` command that fails its delivery limit (five attempts) is moved to the dead-letter topic, where the
operator subscription holds it for a week. The "dead-lettered scan commands" alert fires when one arrives.

To list them, pull from the dead-letter operator subscription without acknowledging, for example
`gcloud pubsub subscriptions pull <dlq-operator-subscription> --limit=20` (the subscription name is the
`dlq_subscription_id` output of the Pub/Sub module). Each message's data holds the `scanId` and the raw tenant id (`ScanRequested.tenant()`), which replay needs as `?tenant=`.

Replay with `POST /v1/admin/scans/{scanId}/replay?tenant=<tenantId>` as an operator-tenant caller with the
`SCAN_OPERATOR` role, not by re-publishing the dead letter. The endpoint writes a fresh outbox row with a new event
id, publishes it through the relay, and records a `scan.replay` audit event under the tenant, so the replay is both
delivered through the normal path and on the record. A terminal scan is refused with `SCAN_TERMINAL`; an unknown scan
or a scan of another tenant is `SCAN_NOT_FOUND`.

A dead-lettered original that is pushed again later, for instance when someone drains the dead-letter subscription into
the worker, is harmless: the worker's state machine and idempotency mean a scan that is already `COMPLETED` is left as
it is and the push is acknowledged. After replaying, acknowledge the dead letters you have handled.

`DeadLetterReplayIT` rehearses it end to end against a real database: a scan whose message was never delivered is
replayed, the replayed message completes the scan once, the original pushed at the delivery limit changes nothing, the
outbox holds exactly the original and the replay row, and the replay is audited once.

## Derived-state check

The scheduler job `comply-derived-state-check` runs daily and calls `POST /internal/derived-state/check` as the
operator tenant with the `DERIVED_STATE_CHECK` role. A caller without the role gets 403 `NOT_OPERATOR`; no token gets
401; a failure of the check itself is 500 `DERIVED_STATE_CHECK_FAILED`, logged as the event `derived_state_check_failed`
with `error_type` (the exception's simple class name only). The check writes nothing.

The 200 body reports `pointer.status` (`AGREE` or `DRIFT`, with a `reason` on drift), `catalogAgeSeconds` per source
(seconds since that source's last successful check, null when it never succeeded) and `checkedAt`. Each run logs
`derived_state_checked` with `drift` (true or false), `sources` (the number of sources checked), `reason` (only on
drift) and `stalest_age_seconds` (only when some source has succeeded), and sets the gauge
`comply.derived_state.drift{copy="published_pointer"}` (`copy` is the gauge's tag, not a log field) to 1 on drift and 0
otherwise. The "Catalog age" tile plots the
stalest source.

On `DRIFT`: read `reason` first; the P4b reconciler states which of the published pointer and
the publication ledger disagrees and why. Do not edit `current_published` by hand without the publication record that
justifies the change: the pointer moves forward one version at a time through the publisher role, and the ledger is the
authority. If the reason is not clear, stop and escalate rather than repair.

## Mapping a tenant to Identity Platform

The API signs in a tenant user only when all three of these hold:
1. `COMPLY_IDP_PROJECT_ID` is set. Terraform sets it to the project.
2. The user's ID token comes from an Identity Platform tenant in that project.
3. That tenant has a row in `comply.idp_tenant`.

Otherwise the call gets 401, and the API logs `tenant_token_refused` with a `reason`: `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `subject`, `tenant`, `anonymous`, `unconfigured` or `unmapped`. A failed mapping read logs `idp_tenant_lookup_failed`.

**Provisional:** the Identity Platform steps below follow Google's documentation. The P5b dev deployment confirms them.

1. **Enable multi-tenancy** (once per project). Tenants can be created only after this. In the console, go to Identity Platform → Settings → Tenants (enable Identity Platform once first if the console asks). Or use the REST API: `PATCH https://identitytoolkit.googleapis.com/admin/v2/projects/<project>/config?updateMask=multiTenant.allowTenants` with `{"multiTenant": {"allowTenants": true}}`. Provisional: confirm the field name on dev.
2. **Disable client-side sign-up** (once per project), before any tenant is mapped. By default anyone with the public web API key and a tenant ID can call `accounts:signUp` and get a valid token for that tenant, with an unverified email. Any user who can obtain a token in a mapped IdP tenant is a member of that Comply tenant, so only the operator may create users. In the console, turn off "Enable create (sign-up)" under Settings → User actions. Or use the REST API: `PATCH https://identitytoolkit.googleapis.com/admin/v2/projects/<project>/config?updateMask=client.permissions.disabledUserSignup` with `{"client": {"permissions": {"disabledUserSignup": true}}}`. Provisional: confirm the field name on dev. Keep anonymous sign-in off for each tenant (`enableAnonymousUser` false, the default). The API also refuses any token whose `firebase.sign_in_provider` is `anonymous` (reason `anonymous`). Users are then created only admin-side, by the operator, with the tenant ID.
3. **Create the Identity Platform tenant** (once per tenant). In the console, go to Identity Platform → Tenants → Add tenant. Or use the REST API: `POST https://identitytoolkit.googleapis.com/v2/projects/<project>/tenants` with `{"displayName": "<name>", "allowPasswordSignup": true, "enableAnonymousUser": false}`. The response `name` ends in `/tenants/<idp-tenant-id>`.
4. **Check that the Comply tenant exists.** It must already have a row in `comply.tenant` and be ACTIVE.
5. **Add the mapping** as the migrator login (the table owner; the API can only read it):
   ```sql
   INSERT INTO comply.idp_tenant (idp_tenant_id, comply_tenant_id) VALUES ('<idp-tenant-id>', '<comply-tenant-uuid>');
   ```
   One IdP tenant maps to one Comply tenant, and the reverse.
6. **Give a user roles** (optional). Set the user's custom attributes to `{"roles": ["SCAN_OPERATOR"]}` (REST: `POST https://identitytoolkit.googleapis.com/v1/projects/<project>/accounts:update` with `localId`, `tenantId` and `customAttributes`). Only these names count: `CATALOG_REVIEWER`, `CATALOG_PUBLISHER`, `SCAN_OPERATOR`, `OUTBOX_RELAY`, `DATA_DISPOSER`, `DERIVED_STATE_CHECK`. Others are dropped. The operator roles also need the operator tenant.
7. **Check it.** Call `GET /v1/me` with the user's ID token. Expect 200 with the Comply tenant ID. If the Comply tenant is not ACTIVE, it answers 403 "Tenant is not active".

**If sign-in fails.** `idp_tenant_lookup_failed` followed by `tenant_token_refused` with reason `unmapped` means the database lookup failed, not that the mapping is missing. A burst of reason `signature` may be a key-fetch outage. Public keys are cached for one hour, and an unknown key ID is not re-fetched until the cache entry expires (provisional: watch this on dev).

**To remove a mapping**, run `DELETE FROM comply.idp_tenant WHERE idp_tenant_id = '<idp-tenant-id>';` as the migrator. The mapping is not cached, so that tenant's tokens get 401 from the next request. After a tenant's deletion completes, delete its `idp_tenant` row as the migrator the same way.

Never paste a password, an ID token or an API key into a ticket, a log or a commit. Use placeholders.

## What P5b still owes

These need a deployed stack, so P5a could only prepare them:

- NFR-01, the availability and latency objective: it is measured over real traffic on the deployed services.
- AC-16, the deployed acceptance run: it needs the full stack with real Pub/Sub, Cloud SQL and Vertex AI.
- DATA-43, the restore drill: it needs a Cloud SQL backup restored into a fresh instance.
- AC-14, the production-like acceptance check: it needs the deployed identity, network and secrets.
- The Cloud Trace view of GCP-12: trace context is propagated through the outbox row and the Pub/Sub attribute
  `traceparent`, and tests prove the propagation, but the joined API-to-worker trace can only be seen in Cloud Trace
  on a deployment.
