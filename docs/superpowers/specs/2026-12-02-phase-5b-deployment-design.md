# Phase 5b — Dev Deployment and Deployed Acceptance: Design Specification

- Date: 2026-12-02
- Status: Approved at Gate A (human, 2026-12-02, "Apprve gate A", on 780875a). The human approved the design in
  conversation on 2026-12-02, section by section ("Yes", "Yes", "Looks right").
- Amendment 1 (2026-12-02, approved by the human, "Approve", on d1935d5): decision 8 (the catalog on dev), gaps 5 to 7, the publisher login,
  the bootstrap `tenants` step, and the deploy order in §6. Found while writing the plan.
- Governing documents:
  - `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (the umbrella spec: §13, §14,
    DEC-P5-SPLIT and the P5b rows);
  - `docs/superpowers/specs/2026-12-01-phase-5a-service-identity-design.md` and its evidence §7 (the deferred checks);
  - `docs/superpowers/specs/2026-12-02-phase-5b-tenant-sign-in-design.md` and its evidence §8 (the dev confirmations).

  This spec narrows the umbrella spec and does not override it.
- Branch: `worktree-comply-crawler-normalizer-scan`.

## 1. Human decisions (2026-12-02)

1. **Deploy approved.** The human approved deploying to GCP for P5b. The target is **dev**, in the new GCP project.
   Each `terraform apply` is still shown as a `terraform plan` first and runs only after the human approves that plan.
   Any deletion needs its own yes.
2. **Images are built and pushed locally (option A).** Maven builds the three images on the human's machine and pushes
   them to the dev Artifact Registry with the human's `gcloud` login. Nothing is pushed to GitHub. Image signing
   (SEC-22) is therefore **not proven on dev**, and the evidence says so.
3. **The load test runs on dev as sized (option A).** On dev, at most 8 scans run at once: one worker instance × 8 per
   instance. Admission still accepts 25. If the latency target is missed, the result is recorded as "dev too small",
   and the test is rerun at prod size before any conclusion is drawn.
4. **NFR-01 is measured over 24 hours (option A).** It uses an uptime check every minute. The evidence reports the
   measured percentage over that window and does not claim 99.9%.
5. **AC-14 uses a real rollout across a migration (option A).** The old build is f215df3 (schema 11), and the new build
   is this slice's head (schema 12). See §5.4 for how the versions are split.
6. **DATA-43 restores into a temporary clone (option A).** A point-in-time clone is compared with the live database and
   then deleted, after the human says yes. The live dev database is never restored over.
7. **The anonymous sign-in guard is built (option A).** The API refuses any Identity Platform token whose
   `firebase.sign_in_provider` is `anonymous`.
8. **Dev gets its catalog from one real ingestion run (option A, amendment 1).** A scan needs a published catalog. The
   `comply-ingestion` job is run once by hand on dev. It downloads the enabled sources and writes a draft, as the
   deployed system is designed to do. This is a deployment run, not a test, so the rule against live crawling in tests
   still holds. The ingestion schedule (`0 */8 * * *`) is paused for the P5b window, so the sources are fetched once.
   Then two operator test users publish the draft through the real API: a reviewer validates and approves it, and a
   different publisher publishes it.

## 2. Requirements

No new requirement rows.

| ID | What this spec adds |
|---|---|
| NFR-01 | Availability measured on the deployed API over a 24-hour window. |
| AC-16 | The end-to-end test and the 25-concurrent-scan load test, run on dev. |
| DATA-43 | A point-in-time restore drill (RPO ≤ 5 min, RTO ≤ 4 h) and a dead-letter replay, run on dev. |
| AC-14 | A mixed-version rollout across V12, worker version compatibility, and a rollback, run on dev. |
| SEC-01, SEC-04, DEC-IDP | The anonymous guard, and a tenant token refused on the scheduler routes. |
| REL-06, SCAN-23 | The P5a service-identity checks, repeated on the deployed stack. |
| GCP-12 | The joined API-to-worker trace, seen in Cloud Trace. |

## 3. Gaps in the current setup

1. **No state bucket.** `infra/terraform/env/dev/main.tf` declares `backend "gcs" {}`, but no bucket exists.
2. **Secrets have no values.** The `secrets` module creates the Secret Manager secrets but no secret versions.
3. **No database logins.** The `cloudsql` module creates no users (see its header note). The instance has no public IP
   (`ipv4_enabled = false`), so the human's machine cannot reach it.
4. **`COMPLY_OPERATOR_TENANT_ID` is not set anywhere** (deferred from P5a; see `docs/runbooks/review-publish.md:16`).
5. **The publisher login is not wired** (amendment 1). Publishing needs `COMPLY_PUBLISHER_DB_URL`, `_USER` and
   `_PASSWORD` on the API (`docs/runbooks/review-publish.md`). Terraform sets none of them, and there is no secret for
   them.
6. **Comply tenant rows have no creation path** (amendment 1). The runbook's step 4 requires a row in `comply.tenant`,
   but no API or script creates one. `comply.tenant` has forced row-level security, so even the table owner must set
   `app.tenant_id` to insert a row.
7. **The registry is part of the stack** (amendment 1). The images can only be pushed after the registry exists, and the
   services can only be created after the images exist. So the first apply is a targeted apply of the foundation
   modules (§6).

## 4. Components

| Unit | Where | Responsibility |
|---|---|---|
| Anonymous guard | `IdentityPlatformVerifier` (`comply-adapters`) | Refuse a token whose `firebase.sign_in_provider` is `anonymous`, with the new reason `anonymous`. |
| Scheduler-route IT | `comply-api` tests | A mapped tenant token on each of the three scheduler routes is refused. |
| Operator tenant variable | `comply-stack`, `env/dev` | A variable `operator_tenant_id` (default `""`) that sets `COMPLY_OPERATOR_TENANT_ID` on the API. |
| `comply-db-bootstrap` job | `comply-stack` (new Cloud Run job) | Run the database login SQL and the tenant rows inside the VPC, with passwords taken from Secret Manager. |
| Publisher wiring | `comply-stack` | The secret `comply-db-publisher-credential` and the API env `COMPLY_PUBLISHER_DB_URL`, `COMPLY_PUBLISHER_DB_USER = "comply_publisher"` and `COMPLY_PUBLISHER_DB_PASSWORD` (a secret reference). |
| P5b scripts | `ops/p5b/` | The end-to-end run, load test, identity checks, DLQ replay, restore drill and uptime report. |
| Docs | `docs/runbooks/operations.md` | A first-deploy section, and corrections found while running the Identity Platform steps. |

### 4.1 Anonymous guard

- `IdentityPlatformVerifier` reads `firebase.sign_in_provider`. If it equals `anonymous`, it refuses the token and logs
  `tenant_token_refused` with reason `anonymous`.
- A missing or other provider is unchanged.
- Tests:
  - a unit test in `IdentityPlatformVerifierTest`;
  - a case in `TenantSignInIT`, where a mapped tenant's anonymous token gets 401.

### 4.2 Scheduler-route IT

For each of the three scheduler routes:
- a valid, mapped tenant token is refused;
- this holds even when the token carries the route's role;
- a scheduler token is still accepted.

The test lives beside the existing P5a route tests and carries SEC-01, SEC-04 and DEC-IDP.

### 4.3 Operator tenant variable

- `comply-stack` gains `variable "operator_tenant_id"` (string, default `""`), and the API env gains
  `COMPLY_OPERATOR_TENANT_ID = var.operator_tenant_id`.
- `env/dev` passes it through from a variable of the same name.
- The first apply leaves it empty. The second apply sets it once the operator tenant exists (§6, step 8).
- `InfraPolicyTest` gains an assertion for the wiring.

### 4.4 `comply-db-bootstrap` job

- **What it is:** a Cloud Run job on the stack's subnetwork, using a pinned `postgres` image by digest. The plan
  confirms that digest.
- **What it runs:** `psql` with a script chosen by an argument:
  - `pre-v1`, as the Cloud SQL `postgres` user: create `comply_migrator LOGIN CREATEROLE`;
  - `post-v1`, as `comply_migrator`: create the six runtime logins and grant each its group role:
    - `comply_api` → `api_rw`;
    - `comply_worker` → `worker_rw`;
    - `comply_ingestion` → `ingestion_rw`;
    - `comply_relay` → `outbox_relay`;
    - `comply_disposer` → `data_disposer`;
    - `comply_publisher` → `publisher`.

    It runs as `comply_migrator` because, in PostgreSQL 16, only a role with ADMIN on a group role may grant it, and
    the migrator created the group roles;
  - `tenants`, as `comply_migrator`: insert the `comply.tenant` rows (ACTIVE) and, when given, the `comply.idp_tenant`
    rows, from the env `COMPLY_BOOTSTRAP_TENANTS` set at execution. Each row sets `app.tenant_id` first, because of
    the forced row-level security.
- **Identity:** it runs as a new `bootstrap` service account. The `postgres` password lives in a new secret,
  `comply-db-admin-credential`. Only the `bootstrap` account can read that secret. It can also read the migrator
  secret and the six login secrets.
- **Passwords:** they reach the job only as Secret Manager env references. The script passes each one to `psql` as a
  variable (`-v`) and sets it with `ALTER ROLE ... PASSWORD :'pw'`, so no password appears in the script, its arguments
  or its output. `psql` runs with `-q` and with `ECHO` off.
- **Idempotent:** each statement checks `pg_roles` first, so a rerun changes nothing.
- **Tests:** `InfraPolicyTest` assertions that:
  - the job has no plain password env;
  - its secrets are references;
  - its image is pinned by digest.

### 4.5 P5b scripts (`ops/p5b/`)

- **Language:** small Python 3 scripts, standard library only, run with `python3 -I`.
- **What they read:**
  - endpoints come from `terraform output`;
  - tokens come from the Identity Platform REST sign-in for the test users;
  - test passwords come from a local file under the scratchpad with mode 0600.
- **What they never do:** print a token, password or secret. Output is limited to claim names, status codes, timings
  and counts.
- **They are not part of the Maven build or CI.** The normal build stays offline. Each script writes its raw results
  to a JSON file. The evidence quotes those results.

## 5. Checks and pass criteria

### 5.1 P5a service-identity checks

| Check | How | Pass |
|---|---|---|
| Signed header forwarded; scheduler token carries `email` and `email_verified` | Force-run each of the three scheduler jobs once | Each returns 200, and the API logs the scheduler principal. The API verifies the audience and email itself. |
| Custom audiences accepted | The scheduler-to-API and Pub/Sub-to-worker calls above, plus one token minted with a wrong audience | The right audience gets 200; the wrong one is refused before the application |
| `COMPLY_OPERATOR_TENANT_ID` set | Call the derived-state check as the operator, and as an ordinary tenant | 200 for the operator; 403 `NOT_OPERATOR` for the ordinary tenant |

### 5.2 Tenant sign-in on dev

| Check | Pass |
|---|---|
| Token shape | A real token carries `firebase.tenant`, a top-level `roles` array and `firebase.sign_in_provider`, and its `kid` is in the securetoken X.509 map. Only the claim names are recorded. |
| Runbook REST steps | Each runbook call succeeds as written, including `multiTenant.allowTenants` and `client.permissions.disabledUserSignup`. Any wrong name is fixed in the runbook, and the evidence says so. |
| Anonymous guard | Anonymous sign-up is refused while it is off. Then, on a throwaway **unmapped** tenant, anonymous sign-in is turned on briefly: its token is refused with reason `anonymous`, and anonymous sign-in is turned off again. |
| Key cache | No `signature` refusals over the 24-hour window. The one-hour cache is recorded as watched, not proven. |

### 5.3 AC-16

- **End-to-end:**
  - a mapped tenant user signs in;
  - it creates an operating context and assessment scope;
  - it creates a scan and polls it to COMPLETED;
  - it reads the result.

  One end-to-end scan runs with explanations on, which costs a few cents of Vertex AI usage.
- **Load test:**
  - 25 scans are started together across **13 mapped test tenants**, because admission allows 2 per tenant;
  - explanations are off.
- **Pass:**
  - all 25 complete, with none lost;
  - the median is under 10 s and the 95th percentile is under 30 s, measured from accept to COMPLETED.

  A miss is handled as in decision 3.

### 5.4 AC-14

1. **Deploy the old build.** Deploy f215df3 images for all three services (schema 11).
2. **Upgrade the API.** Move the API to the new build at 100%. Its startup applies V12.
3. **Split the worker.** Split the worker 50/50 between the old and new revisions, then run the end-to-end test several
   times so that both revisions process commands from the new API on schema 12. Pass: every scan completes.
4. **Check the old API on the new schema.** Start an old API revision with a tag and 0% traffic against schema 12, and
   call its `/readyz` and a scheduler route through the tag URL. Pass: it starts (Flyway's default ignores future
   migrations), and both calls return 200.
5. **Roll back and forward.** Move API traffic to the old revision, check `/readyz`, then return to the new revision.

A refusal to start in step 4 is a real finding. It is recorded, and it is fixed before launch.

### 5.5 DATA-43

- **Restore drill:**
  1. Note a target time T after a known write.
  2. Clone the instance to T.
  3. Compare the clone with the source as of T: row counts per table in `comply`, and a checksum of `scan`, `finding`
     and `catalog_version`. The plan confirms the table list.
  4. Measure the results:
     - RTO is the time from the clone request until the clone is ready;
     - RPO is the time from T back to the last write the clone holds.
  5. Ask the human, then delete the clone.

  Pass: RPO ≤ 5 min, RTO ≤ 4 h.
- **Dead-letter replay:**
  1. Force one scan command into the dead-letter topic.
  2. Replay it through the outbox replay in `docs/runbooks/operations.md`.

  Pass: the scan completes exactly once, and there is no duplicate result.

### 5.6 NFR-01

- **How:** a Cloud Monitoring uptime check on the API's `/readyz`, every minute, for 24 hours. It is created by the
  human or by `gcloud`, not by Terraform, because it is measurement scaffolding.
- **Pass:** the measured ratio and the count of failed checks are reported. The row is marked IMPLEMENTED as "measured
  over a 24-hour window", not as "99.9% achieved".

### 5.7 Also recorded

- **GCP-12:** one scan's joined API-to-worker trace in Cloud Trace, recorded by trace ID and span names.
- **SEC-22:** not proven on dev (decision 2).

## 6. Deploy order

Each step is run with the human, and stops on failure:

1. **State bucket:** the human runs `gcloud` to create a versioned bucket for dev state.
2. **Foundation apply:** `terraform init` against that bucket, then a plan and apply **targeted** at the foundation:
   the project services, IAM, registry, secrets, network, Cloud SQL and the bootstrap job. The human approves the plan.
3. **Secret values:** generate them with `openssl rand` and pipe them straight into `gcloud secrets versions add`. They
   are never printed or written to a file. The `postgres` user's password is set from `comply-db-admin-credential` the
   same way, with `gcloud sql users set-password` reading it from the secret.
4. **Bootstrap, `pre-v1`:** run the bootstrap job.
5. **Old images:** build the three images of the **old** build (f215df3) locally from a detached worktree, push them,
   and record their digests. AC-14 needs the old build first.
6. **Full apply (old build):** plan, approve and apply with the old digests and an empty `operator_tenant_id`. The API's
   startup applies V1 to V11. Its readiness probe has no database check, so it is expected to start before the runtime
   logins exist. If it does not, the apply reports the failed revision, the next two steps run, and the plan is rerun.
7. **Bootstrap, `post-v1`:** run the bootstrap job.
8. **Tenants:** run the bootstrap job's `tenants` step for the operator tenant and the 13 load tenants (no mappings yet).
   Then plan, approve and apply with `operator_tenant_id` set.
9. **Identity Platform:** set it up by the runbook steps 1 to 3, and create the test tenants and users. The mapping rows
   and the runbook's `GET /v1/me` check wait until after the upgrade, because `comply.idp_tenant` arrives with V12 and
   the old build has no tenant sign-in.
10. **Ingestion:** pause the ingestion schedule, then run the ingestion job once (decision 8). The draft waits for the
    new build.
11. **AC-14 upgrade:** the §5.4 rollout moves the stack to the new build. Its startup applies V12.
12. **Mappings and catalog:** run the `tenants` step with the mappings, check `GET /v1/me`, then validate, approve and
    publish the draft as the reviewer and publisher test users.
13. **Checks on the new build:** run §5.1 and §5.2, start the 24-hour window (§5.6), then run §5.3 and §5.5.

## 7. Safety and cost

- **No apply without approval:** no apply runs without a plan the human has approved. No deletion runs without its own
  yes.
- **Credentials:** never printed, logged, written to a file or committed. The evidence names them by secret ID only.
  Test-user passwords live only in the scratchpad file.
- **Test data:**
  - tenants are named `p5b-load-01` to `p5b-load-13`, plus `p5b-operator`;
  - test users use `example.com` addresses.
- **Tests:** the normal build and CI stay offline. Only `ops/p5b/` scripts call dev.
- **Failure:** stop and report. Do not retry deploy steps blindly. A partly failed apply is rerun only through a fresh
  plan.
- **Cost:**
  - dev's fixed cost is mainly `db-custom-1-3840`, roughly $2 a day;
  - Cloud Run scales to zero;
  - the clone exists for about an hour;
  - explanations cost cents.

  At the close, the human decides whether dev is kept or torn down.

## 8. Testing (local, before any deploy)

- **Tests:** the unit test and IT for the anonymous guard (§4.1), the scheduler-route IT (§4.2), and `InfraPolicyTest`
  for §4.3 and §4.4.
- **Local build:** the full gate build with `-Dcomply.phase=P5a -Dcomply.gate=true`.
- **P5b phase build:** at the end, if the P5b rows reach IMPLEMENTED, a gate build with `-Dcomply.phase=P5b` as well.
- **PROC-04:** no existing assertion is removed or loosened, and any changed assertion is listed in the evidence.

## 9. Evidence

`docs/superpowers/evidence/P5b-deployment-gate.md` records:
- the commits and the PROC-04 list;
- the local gate build;
- the deployed image digests;
- for each check in §5: the command, the time, the raw numbers or status, and pass or fail.

Rows move to IMPLEMENTED only when their check passes, and any miss is recorded as a miss. `Phase.ORDER`, the register
and the README follow the result. PROC-08 approval is recorded separately.

## 10. Risks, provisional facts and open items

- **Provisional:**
  - the Identity Platform REST field names, and the token claims;
  - the `postgres` image digest;
  - the exact login list for the bootstrap.

  Dev or the plan confirms each of them.
- **Flyway and future migrations:** the old build is expected to start against schema 12 (§5.4, step 4). If it does not,
  that is a finding for launch.
- **Dev is smaller than prod:** a latency miss on dev is not a verdict on prod (decision 3).
- **Short availability window:** 24 hours cannot prove a monthly 99.9% (decision 4).
- **The published ruleset is empty** (amendment 1). Publication creates an empty ruleset version, and rules enter only
  through accepted AI proposals, which are off. So dev scans evaluate no rules: they complete with no rule results, the
  latency excludes rule evaluation, and the explanation scan may have nothing to explain. The evidence states this.
  Adding rules through the proposal workflow is out of scope.
- **Open items carried forward:**
  - the `idp_tenant` register values (`SHARED_CATALOG`, `POL-TENANT-RESULT`), which stay provisional;
  - SEC-22 on dev;
  - whether dev is kept or torn down.
- **Out of scope:**
  - prod deployment;
  - CI-built images;
  - splitting migration out of the API (the TRACK note in `comply-stack`);
  - launch approval (PROC-09).
