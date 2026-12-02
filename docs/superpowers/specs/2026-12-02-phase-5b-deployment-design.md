# Phase 5b — Dev Deployment and Deployed Acceptance: Design Specification

- Date: 2026-12-02
- Status: Approved at Gate A (human, 2026-12-02, "Apprve gate A", on 780875a). The human approved the design in
  conversation on 2026-12-02, section by section ("Yes", "Yes", "Looks right").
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

## 4. Components

| Unit | Where | Responsibility |
|---|---|---|
| Anonymous guard | `IdentityPlatformVerifier` (`comply-adapters`) | Refuse a token whose `firebase.sign_in_provider` is `anonymous`, with the new reason `anonymous`. |
| Scheduler-route IT | `comply-api` tests | A mapped tenant token on each of the three scheduler routes is refused. |
| Operator tenant variable | `comply-stack`, `env/dev` | A variable `operator_tenant_id` (default `""`) that sets `COMPLY_OPERATOR_TENANT_ID` on the API. |
| `comply-db-bootstrap` job | `comply-stack` (new Cloud Run job) | Run the database login SQL inside the VPC, with passwords taken from Secret Manager. |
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
- **What it runs:** `psql` with a script chosen by an argument, `pre-v1` or `post-v1`:
  - `pre-v1` creates `comply_migrator LOGIN CREATEROLE`;
  - `post-v1` creates the runtime logins and grants them their group roles, as listed in the `cloudsql` header note.

  It also creates the relay, disposer and publisher logins that the API env and P5a expect. The plan confirms the full
  list from the migrations and the env.
- **Identity:** it runs as a new `bootstrap` service account. It connects as the Cloud SQL `postgres` user, whose
  password lives in a new secret, `comply-db-admin-credential`. Only the `bootstrap` account can read that secret, and
  it can also read the login secrets.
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
2. **First apply:** `terraform init` against that bucket, then `terraform plan`, which the human approves, then
   `terraform apply`. `operator_tenant_id` is empty.
3. **Secret values:** generate them with `openssl rand` and pipe them straight into `gcloud secrets versions add`. They
   are never printed or written to a file. The `postgres` user's password is set from `comply-db-admin-credential` the
   same way, with `gcloud sql users set-password` reading it from the secret.
4. **Images:** build the three images locally, push them, and record their digests. The second apply pins the images by
   digest.
5. **Bootstrap, `pre-v1`:** run the bootstrap job.
6. **First API start:** Flyway applies V1 to V12.
7. **Bootstrap, `post-v1`:** run the bootstrap job again.
8. **Operator tenant and second apply:** create the operator tenant, then plan, approve and apply with
   `operator_tenant_id` set.
9. **Identity Platform:** set it up by the runbook, and create the test tenants and users. The mapping rows and the
   runbook's `GET /v1/me` check wait until after the upgrade, because `comply.idp_tenant` arrives with V12 and the old
   build has no tenant sign-in.
10. **AC-14 upgrade:** steps 4 to 9 deploy the **old** build (f215df3), because AC-14 needs it first. The §5.4 rollout
    then moves the stack to the new build.
11. **Checks on the new build:** run §5.1 and §5.2, start the 24-hour window (§5.6), then run §5.3 and §5.5.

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
- **Open items carried forward:**
  - the `idp_tenant` register values (`SHARED_CATALOG`, `POL-TENANT-RESULT`), which stay provisional;
  - SEC-22 on dev;
  - whether dev is kept or torn down.
- **Out of scope:**
  - prod deployment;
  - CI-built images;
  - splitting migration out of the API (the TRACK note in `comply-stack`);
  - launch approval (PROC-09).
