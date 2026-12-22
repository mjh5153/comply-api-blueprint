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

## Platform deploy branch

The platform never merges into `main`. `main` feeds Render (`render.yaml` deploys `branch: main`, and the root
`Dockerfile` builds only the prototype). The platform lives on its own branch, `platform` (ADR-014).

- Work happens on other branches and merges into `platform` through pull requests. A pull request into `platform`
  runs every CI job except `images`.
- A push to `platform` runs the full CI, then the `images` job. It builds `comply-api`, `comply-scan-worker` and
  `comply-ingestion`, tags them with the commit, pushes them to `COMPLY_REGISTRY`, signs them keylessly and attests
  the SBOM. The `images` job itself does not deploy.
- GCP accepts CI sign-ins only from `refs/heads/platform` (`infra/terraform/modules/wif-github`).
- Prod uses the same `wif-github` module, so it trusts only `refs/heads/platform` from its first apply. As of
  2026-12-16 prod has never been created: no project, state bucket or tfvars. Prod is never deployed by CI.
- A green push to `platform` now deploys dev (ADR-015). The `deploy-dev` job (environment `dev`) points `comply-api`,
  then `comply-scan-worker`, then the `comply-ingestion` job at the digests `images` just pushed, and stops at the
  first failure. Prod stays a manual, approved Terraform apply. `comply-web` and the bootstrap image stay manual.
- The branch name matches the `platform/` directory. In git commands, name the branch as `refs/heads/platform`, or put
  `--` before any path.

**Seeing a deploy.** GitHub, Environments, `dev`, or the Cloud Run revisions list for each workload.

**Rolling back dev.** With approval, redeploy the previous digest:
`gcloud run services update <service> --image=<registry>/<service>@<previous digest> --region=<region> --project=<project>`,
and `gcloud run jobs update comply-ingestion --image=<registry>/comply-ingestion@<previous digest> ...` for ingestion.
Do not pin traffic to an old revision. If traffic was ever pinned with `update-traffic`, run
`gcloud run services update-traffic <service> --to-latest --region=<region> --project=<project>` afterwards, or later
deploys get 0% traffic. A rollback does not undo migrations the newer API already ran; the older code must tolerate
the newer schema. Only the newest push to `platform` deploys: an older or re-run workflow skips its deploy. Or push a
fix.

**Before any dev Terraform plan.** Run `python3 -I ops/dev/live_images.py --project <project> --region <region>` and
paste its three lines into the dev tfvars. A plan that changes these three images means this step was missed. After a
`gcloud` deploy the plan may also show `client` and `client_version` changes on the services; those are expected,
image changes are not.

**Docker Hub images.** CI pulls them through `mirror.gcr.io`: the Testcontainers prefix, `web/Dockerfile`, and the pinned
buildpack builder and run image. To bump the builder, update both digests in `ci.yml` and in `CiWorkflowTest`.

First rollout, each step approved on its own:

1. Create the GitHub environment `dev` with the variables `COMPLY_PROJECT` and `COMPLY_REGION`. The repository
   variables `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY` are already set.
2. Push `platform`.
3. Watch `deploy-dev`.

## First deployment

This is the order used for the P5b dev deployment (spec `2026-12-02-phase-5b-deployment-design.md`, §6). Run each step
with a second person or the agent watching, and stop on any failure. Every `terraform apply` uses a saved plan that a
human has read and approved. Any deletion needs its own yes.

Set these in your terminal first. None is a secret.

```sh
PROJECT=<dev project id>
REGION=us-central1
REGISTRY=$REGION-docker.pkg.dev/$PROJECT/comply
VARS=~/.config/comply/dev/dev.tfvars    # mode 0600, outside the repo: project_id, github_repository, image digests, bootstrap_image, operator_tenant_id
```

**Secrets never pass through a file, an argument or the terminal.** Each one is generated and piped straight into
Secret Manager. The test-user passwords and the web API key live only in the P5b config file
(`~/.config/comply/dev/p5b-config.json`, mode 0600, outside the repo).

**Bootstrap job rules.** Run the bootstrap job without env overrides, except `COMPLY_BOOTSTRAP_TENANTS` on the
`tenants` step (and the restore drill's overrides below). Anyone holding `run.jobs.runWithOverrides` could redirect
`COMPLY_DB_HOST` or `PGSSLMODE` and send the admin and migrator passwords elsewhere. Keep that permission to the
deploying human.

1. **State bucket.**
   `gcloud storage buckets create gs://$PROJECT-tfstate --project=$PROJECT --location=$REGION --uniform-bucket-level-access --public-access-prevention`
   then `gcloud storage buckets update gs://$PROJECT-tfstate --versioning`.
2. **Foundation apply.**
   - `terraform -chdir=infra/terraform/env/dev init -backend-config="bucket=$PROJECT-tfstate" -backend-config="prefix=comply/dev"`
   - In `$VARS`, set the three service images to a placeholder digest (`<registry>/x@sha256:` followed by 64 zeros);
     they are not deployed by this targeted apply. Set `bootstrap_image` to `docker.io/library/postgres@sha256:<digest>`,
     from `docker buildx imagetools inspect postgres:16-alpine` (the index digest).
   - `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=foundation.tfplan -target=module.stack.module.services -target=module.stack.module.iam -target=module.stack.module.registry -target=module.stack.module.secrets -target=module.stack.module.network -target=module.stack.module.cloudsql`
   - Read the plan. After approval: `terraform -chdir=infra/terraform/env/dev apply foundation.tfplan`.
3. **Secret values.** For each of `comply-db-admin-credential`, `comply-db-migrator-credential`,
   `comply-db-api-credential`, `comply-db-worker-credential`, `comply-db-ingestion-credential`,
   `comply-db-relay-credential`, `comply-db-disposer-credential`, `comply-db-publisher-credential` and
   `comply-tenant-ref-key`:
   `openssl rand -hex 32 | tr -d '\n' | gcloud secrets versions add <secret> --project=$PROJECT --data-file=-`
   Then set the `postgres` user's password from its secret through the Cloud SQL Admin API, which keeps the password
   out of argv and the terminal:
   `gcloud secrets versions access latest --secret=comply-db-admin-credential --project=$PROJECT | python3 -I -c 'import json,sys; sys.stdout.write(json.dumps({"password": sys.stdin.read()}))' | curl -sS -X PUT --data-binary @- -H "Authorization: Bearer $(gcloud auth print-access-token)" -H 'Content-Type: application/json' "https://sqladmin.googleapis.com/v1/projects/$PROJECT/instances/comply-pg/users?name=postgres"`
   The response is an operation; it never contains the password. Never pass the password with `--password`.
   Before the first bootstrap run, confirm that the Cloud SQL `log_statement` flag is unset, `none` or `mod`, and that
   pgaudit is not logging ROLE. Otherwise a successful `ALTER ROLE ... PASSWORD` would put the password in the server
   log. Check with:
   `gcloud sql instances describe comply-pg --project=$PROJECT --format='value(settings.databaseFlags)'`

3b. **Bootstrap job.** The job reads each secret's `latest` version and needs its accessor grants, so it is created only
   after both exist.
   `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=bootstrap.tfplan -target=module.stack.module.bootstrap_job`,
   read, approve, then `terraform -chdir=infra/terraform/env/dev apply bootstrap.tfplan`.
4. **Bootstrap `pre-v1`.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=pre-v1 --wait`
5. **Old images** (f215df3, schema 11). From a detached worktree in the scratchpad
   (`git worktree add --detach <scratchpad>/comply-old f215df3`), for each module in `comply-api`,
   `comply-scan-worker`, `comply-ingestion`:
   - `./platform/mvnw -B -f <scratchpad>/comply-old/platform/pom.xml -pl <module> -am -DskipTests install`
   - `./platform/mvnw -B -f <scratchpad>/comply-old/platform/pom.xml -pl <module> -DskipTests spring-boot:build-image -Dspring-boot.build-image.classifier=exec -Dspring-boot.build-image.imageName=$REGISTRY/<module>:f215df3`
   - `docker push $REGISTRY/<module>:f215df3`, then `docker inspect --format='{{index .RepoDigests 0}}' $REGISTRY/<module>:f215df3`
   Once: `gcloud auth configure-docker $REGION-docker.pkg.dev`. Record the three digests.
6. **Full apply (old build).** Put the old digests in `$VARS`, `operator_tenant_id = ""`.
   `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=full.tfplan`, read, approve, apply. Run the
   apply well clear of 00:00, 08:00 and 16:00 UTC (ingestion runs `0 */8 * * *`). Immediately after the apply, pause
   all four scheduler jobs, because the logins do not exist until step 7, and the job and scheduler retries could
   repeat a live crawl:
   - `gcloud scheduler jobs pause comply-ingestion-schedule --location=$REGION --project=$PROJECT`
   - `gcloud scheduler jobs pause comply-outbox-drain --location=$REGION --project=$PROJECT`
   - `gcloud scheduler jobs pause comply-disposition-run --location=$REGION --project=$PROJECT`
   - `gcloud scheduler jobs pause comply-derived-state-check --location=$REGION --project=$PROJECT`

   The API's startup applies V1 to V11. The API and worker may fail to become ready, because their logins
   (`comply_api`, `comply_worker`) do not exist until step 7. Before step 7, confirm from the API logs that Flyway
   reached V11. After steps 7 and 8, rerun the plan; if it shows a Cloud Run service being replaced (destroy and
   create), that needs its own yes.
7. **Bootstrap `post-v1`.** As step 4, with `--args=post-v1`. This step needs the database migrated through V10, not
   just V1, so it runs after the full apply has let the API migrate.
8. **Tenants.** Choose the operator tenant UUID and the 13 load tenant UUIDs (lowercase). Then:
   `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=tenants --update-env-vars=COMPLY_BOOTSTRAP_TENANTS="<uuid> <uuid> ..." --wait`
   A multi-entry run is not all-or-nothing: each tenant commits on its own. After a failure, fix the entry and rerun;
   earlier entries are kept.
   Set `operator_tenant_id` in `$VARS`, then plan, approve and apply.
9. **Identity Platform.** Follow "Mapping a tenant to Identity Platform", steps 1 to 3, for `p5b-operator` and
   `p5b-load-01` to `p5b-load-13`. Create a browser API key for the project (APIs & Services → Credentials), restricted
   to the Identity Toolkit API, and put it in the P5b config file. Create the users admin-side with `example.com`
   addresses and set roles (step 6). Mapping waits for step 12.
10. **Ingestion.** `gcloud run jobs execute comply-ingestion --region=$REGION --project=$PROJECT --wait`. Sources are
    fetched once. The scheduler jobs stay paused from step 6.
11. **Upgrade (AC-14).** Build and push the new images the same way from this worktree (tag `<head sha>`), and follow
    spec §5.4: API to the new build at 100% (V12 applies), worker 50/50
    (`gcloud run services update-traffic comply-scan-worker --to-revisions=<old>=50,<new>=50`), the old API revision
    tagged at 0% (`--set-tags=old=<old revision>`) and called through its tag URL, then rollback and forward with
    `update-traffic`. Afterwards, plan and apply with the new digests so Terraform matches.
12. **Mappings and catalog.** Run step 8 again with `<uuid>:<idp-tenant-id>` entries for every test tenant, check
    `GET /v1/me` with `ops/p5b/e2e.py` or `token_shape.py`, then find the draft (as in `review-publish.md`) and run
    `python3 -I ops/p5b/operator_checks.py <config> publish <draftId>`.
13. **Checks.** First resume the three API scheduler jobs. `comply-ingestion-schedule` stays paused until the human
    decides otherwise after PROC-08, because P5b allows exactly one live ingestion run.
    - `gcloud scheduler jobs resume comply-outbox-drain --location=$REGION --project=$PROJECT`
    - `gcloud scheduler jobs resume comply-disposition-run --location=$REGION --project=$PROJECT`
    - `gcloud scheduler jobs resume comply-derived-state-check --location=$REGION --project=$PROJECT`

    Then run the P5b checks in this order: §5.1 (`operator_checks.py derived-state`; force-run each of the three API
    scheduler jobs, `comply-outbox-drain`, `comply-disposition-run` and `comply-derived-state-check`, with
    `gcloud scheduler jobs run <job> --location=$REGION --project=$PROJECT`; the wrong-audience token: with a yes, grant
    the deploying human the token creator role on the scheduler identity,
    `gcloud iam service-accounts add-iam-policy-binding comply-scheduler@$PROJECT.iam.gserviceaccount.com --member=user:<deploying human> --role=roles/iam.serviceAccountTokenCreator --project=$PROJECT`,
    then
    `gcloud auth print-identity-token --impersonate-service-account=comply-scheduler@$PROJECT.iam.gserviceaccount.com --audiences=https://wrong.example --include-email | python3 -I ops/p5b/operator_checks.py <config> wrong-audience`,
    and right after the check remove the grant with `gcloud iam service-accounts remove-iam-policy-binding` and the
    same arguments),
    §5.2 (`token_shape.py`, the anonymous check on a throwaway unmapped tenant), start the 24-hour uptime check on
    `/readyz`, then §5.3 (`e2e.py --explain`, `load.py`) and §5.5 below.

**Restore drill (DATA-43).** Pause the four scheduler jobs (as in step 6). Run one scan, and note T, in UTC, a minute
after it completes. Run
`gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=counts --update-env-vars=COMPLY_BOOTSTRAP_TENANTS="<uuid> ..." --wait`
with the test tenants. Then
`gcloud sql instances clone comply-pg comply-pg-p5b-clone --point-in-time=<T> --project=$PROJECT`, timing it. When the
clone is ready, run the job again with `--args=counts` and
`--update-env-vars=COMPLY_DB_HOST=<clone private IP>,COMPLY_BOOTSTRAP_TENANTS="<uuid> ..."`. For each run, take the
execution name that `gcloud run jobs execute` prints and save that execution's output, one file per run:
`gcloud logging read 'resource.type="cloud_run_job" AND labels."run.googleapis.com/execution_name"="<execution>"' --project=$PROJECT --order=asc --format='value(textPayload)' > <scratchpad>/counts-<before|after>.txt`
Then run `restore_compare.py` on the two files. Ask before `gcloud sql instances delete comply-pg-p5b-clone`. Resume
the three API scheduler jobs only (as in step 13); `comply-ingestion-schedule` stays paused.

**Dead-letter replay (DATA-43).** With a yes, remove the worker invoker binding for the push identity
(`gcloud run services remove-iam-policy-binding comply-scan-worker --member=serviceAccount:comply-scan@$PROJECT.iam.gserviceaccount.com --role=roles/run.invoker --region=$REGION`),
start one scan, and wait until the dead-letter subscription (`terraform output dlq_subscription_id`) holds its message
(5 failed deliveries). Add the binding back with `add-iam-policy-binding` and the same arguments, then replay as in
"Dead letters" above. Pass: the scan completes once, and `scan_result` has one row for it.

**Residual risk.** If an `ALTER ROLE ... PASSWORD` in the bootstrap fails, the server may log the failing statement.
Check the Cloud SQL logs after each bootstrap run, and rotate any password that appears.

## RGW-5: comply-web and the dev AI run

This is the order for the RGW-5 dev steps (plan `2026-12-07-rgw-5-hosting-and-dev-journey.md`, Task 8). Each step
is its own human approval; stop on any failure. The shell settings, the bootstrap job rules and "secrets never pass
through a file" from "First deployment" apply. Prod is never planned or applied.

The comply-web origin is Cloud Run's deterministic URL, `https://comply-web-<project number>.us-central1.run.app`.
It is the only origin the API allows, and `terraform output web_uri` prints it. The service's older hashed URL also
serves the pages, but sign-in from it fails CORS: give operators only the `web_public_url` link (`terraform output web_public_url`).

1. **Images.** From this worktree at the commit under test (`<sha>`):
   - API: `./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -DskipTests install`, then
     `./platform/mvnw -B -f platform/pom.xml -pl comply-api -DskipTests spring-boot:build-image -Dspring-boot.build-image.classifier=exec -Dspring-boot.build-image.imageName=$REGISTRY/comply-api:<sha>`
   - Web: `docker build --platform=linux/amd64 -t $REGISTRY/comply-web:<sha> web`
   - `docker push` each, then `docker inspect --format='{{index .RepoDigests 0}}' <image>` for its digest. The
     scan worker and ingestion keep the digests already in `$VARS`.
2. **Apply 1: comply-web.** In `$VARS`, set `api_image` and `web_image` to the new digests and
   `operator_idp_tenant_id` to the operators' Identity Platform tenant ID. The browser API key is public in every
   page, but it stays out of files: `export TF_VAR_firebase_api_key="$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["webApiKey"])' <config>)"`.
   Leave `ai_proposals_enabled` false. Then
   `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=rgw5-web.tfplan`. Expect only: the
   `comply-web` service account and its `serviceAccountUser` grant to the deploy identity, the `aiplatform` service,
   the `comply-web` service, a new API revision (image, `COMPLY_WEB_ORIGINS`, the `COMPLY_AI_*` settings with the
   flag false) and the bootstrap job (its script and `COMPLY_ALLOW_SAMPLE_DRAFT=true`). Any destroy or replace needs
   its own yes. Read, approve, `terraform -chdir=infra/terraform/env/dev apply rgw5-web.tfplan`. The API applies the
   new migration at startup.
3. **Sample draft.** Pick a HIPAA locator whose subtree holds 1 to 4 `REQUIREMENT` or `APPLICABILITY` units, then
   `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args='sample-draft,<locator>' --wait`
   (quote the argument: HIPAA locators hold parentheses, such as `164.312(a)`, which zsh would read as a glob).
   The job's log line `sample|<draftId>|DRAFT_PARSED|<units>|<routed>` names the draft. The draft is permanent: it is
   a dev record with a synthetic content hash and no raw artifact of its own.
4. **Sign-in from comply-web.** In Identity Platform, add the comply-web host (`comply-web-<project number>.us-central1.run.app`)
   to the authorized domains. On the browser API key, allow the Token Service API beside the Identity Toolkit API
   (the SDK refreshes the ID token through `securetoken.googleapis.com`). Add `"web": "<web_uri>"` to the P5b
   config, then `python3 -I ops/rgw5/web_check.py <config>`. Sign in once as each operator. If sign-in needs
   reCAPTCHA (a CSP violation for `www.google.com` or `www.gstatic.com` in the browser console), stop: the CSP change
   needs its own decision.
5. **Apply 2: AI on.** Set `ai_proposals_enabled = true`, `ai_model_id` and the two rates (the human's choice, from
   the model's list price) in `$VARS`; plan to `rgw5-ai-on.tfplan`. Expect only the API's Vertex AI grant and a new
   API revision. Read, approve, apply.
6. **The AI run.** `python3 -I ops/rgw5/ai_run.py <config> <draftId>`, once. It waits up to 300 s. If it does not
   end `STAGED` with proposals, stop and ask; never run it again without a new approval.
7. **The review, through the UI.** At `web_uri`, `operator-reviewer` opens the draft, reads the source of each
   proposal, accepts or rejects every one, validates and approves the draft. `operator-publisher` then publishes it.
   Neither uses the API directly. Note each screen's result for the evidence.
8. **Usage and cost.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=ai-usage,<draftId> --wait`,
   take the execution name that `--wait` prints and save only that execution's output, as in the restore drill:
   `gcloud logging read 'resource.type="cloud_run_job" AND labels."run.googleapis.com/execution_name"="<execution>"' --project=$PROJECT --order=asc --format='value(textPayload)' > <scratchpad>/ai-usage.txt`
   (without the execution filter, lines from earlier runs of the job break the parse), then
   `python3 -I ops/rgw5/cost_table.py < <scratchpad>/ai-usage.txt`. Set the billing report's Vertex AI cost for the
   day beside it once it appears (it lags by up to a day).
9. **Apply 3: AI off.** Set `ai_proposals_enabled = false` and `ai_model_id = ""` in `$VARS`; plan to
   `rgw5-ai-off.tfplan`. Expect only the API's Vertex AI grant removed and a new API revision whose
   `COMPLY_AI_PROPOSALS_ENABLED` is false and `COMPLY_AI_VERTEX_MODEL_ID` is empty. Read, approve, apply.
10. **Read back.** Run `web_check.py` again. Then run `python3 -I ops/rgw5/ai_run.py <config> <draftId>` once more:
    with the flag off it calls no model, prints `status=404 ... pass=False` and exits 1, and its result file records
    `"code": "FEATURE_DISABLED"` (step 6's rule against a second run applies only while the flag is on). Do not make
    the call by hand: a token on a command line ends up in shell history. A plan with the same `$VARS` shows no
    changes. Then `unset TF_VAR_firebase_api_key`.

## Demo drafts

Dev only. The crawler makes a draft only when a watched document changes, so dev can have nothing to review. The
bootstrap job's `demo-draft` step makes a `DRAFT_PARSED` draft from one HIPAA unit and its descendants, on demand.
Every demo draft shares the request key `demo`, so publishing one replaces the previous demo run in the live catalog
(spec `docs/superpowers/specs/2026-12-22-demo-draft-design.md`). Both steps need `COMPLY_ALLOW_SAMPLE_DRAFT=true`,
which only dev sets. Each run needs the user's approval.

1. **Pick a locator.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT
   --args='demo-locators,ecfr:45/164/C' --wait`, then read the execution's log. Each line is
   `locator|<locator>|<units>|<routed>|<demo status>|<heading>`, and every locator listed holds 1 to 4 `REQUIREMENT`
   or `APPLICABILITY` units. Demo status `open` means a demo draft for it is waiting, `published` that the newest one
   was published, and `-` that none is open. The prefix is optional and defaults to `ecfr:45/164`. `-` also covers a
   demo draft that was rejected or withdrawn, so that locator can be used again. No lines means no crawler run holds a
   unit under the prefix, or no locator under it holds 1 to 4 such units.
2. **Make the draft.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT
   --args='demo-draft,<locator>' --wait`. Keep the single quotes: HIPAA locators hold parentheses, which zsh would read
   as a glob. The log line `demo|<draftId>|DRAFT_PARSED|<units>|<routed>|<locator>` names the draft. The step refuses
   a locator whose demo draft is still open.
3. **AI proposals (optional).** With AI on in dev, `python3 -I ops/rgw5/ai_run.py <config> <draftId>` stages
   proposals for review, as in "RGW-5: comply-web and the dev AI run". Without it, the draft goes straight to
   validate.
4. **Review and publish** as for any draft. Publish demo drafts in the order they were made: once a newer demo draft
   is published, an older one can no longer be published, though it can still be rejected.

Demo drafts stay in the database; they cannot be deleted.

## Custom domains

comply-web is served at `https://comply.joelhess.com` and comply-api at `https://api.comply.joelhess.com`, in
dev, through Cloud Run domain mappings (ADR-016). The `run.app` URLs keep working, and the API keeps allowing the
`run.app` web origin. DNS for `joelhess.com` is at NameBright and is edited by hand.

Terraform inputs (dev tfvars in `~/.config/comply/dev/`): `web_domain`, `api_domain` and `web_api_origin_use_custom`.
Outputs: `web_public_url` and `api_public_url`.

### First setup

Each GCP, DNS or Identity Platform step needs the user's approval first.

1. **Confirm ownership, then verify the domain.** `whois joelhess.com` must show you, or NameBright's privacy service,
   as registrant, not a reseller. Step-by-step help for this and the next step is in
   [custom-domain-dns-namebright.md](custom-domain-dns-namebright.md). In Google Search Console, add the domain property `joelhess.com` and add its TXT record
   at NameBright. The Google account that runs `terraform apply` must be a verified owner. Verifying the root covers
   both subdomains.
2. **DNS.** At NameBright, add two CNAME records: `comply` → `ghs.googlehosted.com.` and `api.comply` →
   `ghs.googlehosted.com.`
3. **Identity Platform.** Under Settings → Security → Authorized domains, add `comply.joelhess.com`.
4. **Ship comply-web.** From the merged `platform` head, build and push the comply-web image as in "RGW-5: comply-web
   and the dev AI run" (web image), and set its digest as `web_image` in dev tfvars. `live_images.py` does not print
   `web_image`.
5. **Apply A.** Refresh the live images first (`python3 -I ops/dev/live_images.py --project comply-dev-p5b --region
   us-central1`, pasted into dev tfvars). Set `web_domain = "comply.joelhess.com"` and
   `api_domain = "api.comply.joelhess.com"`, then plan and apply with these targets:
   `-target='module.stack.google_cloud_run_domain_mapping.web' -target='module.stack.google_cloud_run_domain_mapping.api'
   -target=module.stack.module.api -target=module.stack.module.web`. The plan must show two domain mappings created, the API's
   `COMPLY_WEB_ORIGINS` gaining `https://comply.joelhess.com`, and nothing else besides any web image change.
6. **Wait for the certificates.** Repeat until both report `Ready` and `CertificateProvisioned` as `True`:
   `gcloud beta run domain-mappings describe --domain <host> --region us-central1 --project comply-dev-p5b`.
   This usually takes 15 to 60 minutes and can take up to 24 hours.
7. **Apply B.** Set `web_api_origin_use_custom = true`, then plan and apply
   `-target=module.stack.module.web -target=module.stack.terraform_data.web_api_origin_check`. The second target
   keeps the check that refuses the switch without `api_domain` in the plan. The plan must change only comply-web's
   `COMPLY_API_ORIGIN`, apart from creating that check.
8. **Check.** Run all of these:
   - `curl -s -o /dev/null -w '%{http_code}\n' https://comply.joelhess.com/` prints `200`.
   - `curl -s -o /dev/null -w '%{http_code}\n' https://api.comply.joelhess.com/livez` prints `200`.
   - `web_check.py`, with a copy of its config whose `web` is `https://comply.joelhess.com` and whose `api` is
     `https://api.comply.joelhess.com`, prints `pass=True`.
   - Both operators sign in at `https://comply.joelhess.com/sign-in`.
   - LinkedIn Post Inspector shows the card for `https://comply.joelhess.com/`.

### A certificate that stays unprovisioned

Read the conditions from step 6. The usual causes are:
- A CNAME that is missing or misspelled. Check it with `dig +short CNAME comply.joelhess.com`.
- An old A or AAAA record on the same name.
- A domain that is not verified for the applying account.

Fix the cause and wait. The `run.app` URLs work throughout.

### Rollback

1. Set `web_api_origin_use_custom = false` and apply `-target=module.stack.module.web`.
2. Clear `web_domain` and `api_domain` and apply the Apply A targets (step 5). With the domains cleared, their count
   drops to 0, so this destroys the two mappings and removes the extra CORS origin.
3. Remove `comply.joelhess.com` from Identity Platform's authorized domains.
4. Delete the two CNAMEs at NameBright.

If domain mappings are retired or prove unreliable, put a global external load balancer in front of the services
(ADR-016) and repoint the CNAMEs. The public URLs do not change.

## What P5b still owes

These need a deployed stack, so P5a could only prepare them:

- NFR-01, the availability and latency objective: it is measured over real traffic on the deployed services.
- AC-16, the deployed acceptance run: it needs the full stack with real Pub/Sub, Cloud SQL and Vertex AI.
- DATA-43, the restore drill: it needs a Cloud SQL backup restored into a fresh instance.
- AC-14, the production-like acceptance check: it needs the deployed identity, network and secrets.
- The Cloud Trace view of GCP-12: trace context is propagated through the outbox row and the Pub/Sub attribute
  `traceparent`, and tests prove the propagation, but the joined API-to-worker trace can only be seen in Cloud Trace
  on a deployment.
