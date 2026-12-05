# P5b — Dev deployment and deployed acceptance: evidence

- Spec: `docs/superpowers/specs/2026-12-02-phase-5b-deployment-design.md` (Gate A at b39b631; amendment 1 at 6721cbf)
- Plan: `docs/superpowers/plans/2026-12-02-phase-5b-deployment.md` (Gate B, recorded at 7219e61)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed to GitHub.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| Pre-flight | 679b2d4 | Keep the invoker setting's name out of the stack comment in the P5b plan |
| 1 | a4ee582 | Refuse anonymous Identity Platform sign-ins |
| 2 | bfe8a8e | Prove a tenant token is refused on the scheduler routes |
| 3 | 9c20886 | Add the database bootstrap script and prove it on PostgreSQL 16 |
| 4 | 981782f | Wire the bootstrap job, operator tenant, publisher login and API invoker setting |
| 5 | 58f125c | Add the P5b check scripts |
| 6 | 2e9c147 | Document the first dev deployment |
| 7 (gate build) | 33e8ad2 | Record the P5b deployment's local gate build |
| Final review | dec127c | Fix the first-deployment order and its missing commands |
| Final review | c76e811 | Keep the load and restore checks from losing or faking evidence |
| Final review | 7cfd341 | Format the operations dashboard Terraform |
| Final review | 3d153cc | Keep the ingestion schedule paused through the P5b checks |
| Re-review | cf514ce | Fail the token shape check unless /v1/me returns 200 |
| 8, fix A | 3e29168 | Ship snakeyaml in the API image so it can read its configuration |
| 8, fix B | aa61b13 | Give the outbox age alert the resource type Cloud Monitoring requires |
| 8, bucket | 4a9df20 | Let ingestion read back the raw artifacts it stores so normalization can parse them |
| 8, NIST | babaef2 | Emit a NIST family's own parts as child units so the PM overview passes the schema |
| 8, drafts | 34fa613 | Let the bootstrap job list open catalog drafts, read-only |
| 8, scripts | a9c7b6a | Give each P5b check scan its own scope and a context without facts |

Every Task 8 commit was approved by the human before it was made (§6 lists each decision).

## 2. PROC-04: changed assertions

Line numbers are as they stand as of 2e9c147.

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `IdentityPlatformVerifierTest#SEC04_aVerifierWithoutAProjectRefusesEverything` (a4ee582) | 148–149 | 9 reason codes, ending `"tenant", "unconfigured"` | 10, with `"anonymous"` after `"tenant"` | D3; still an exact `containsExactly` |
| `InfraPolicyTest#DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily` (981782f) | 137 | accessors `["api"]` | accessors `["api", "bootstrap"]` | D1; still an exact pattern |
| `InfraPolicyTest#DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily` (981782f) | 153 and 156 | comment "one accessor list (api)"; reference count `2` | comment reworded ("read by the api and the bootstrap job, ... referenced only in their env_from_sm"); reference count `3`; an exact assertion on the third reference was added at line 157 (the bootstrap job's `env_from_sm` sets `COMPLY_DISPOSER_DB_PASSWORD` to `module.secrets.ids["comply-db-disposer-credential"]`) | D1; still exact |

Task 8 changed two more assertions, both in 4a9df20. The human approved them on 2026-12-03 ("The read-permission fix and its test change: yes"). Line numbers are as they stand at a9c7b6a.

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `InfraPolicyTest#GCP06_theRawBucketIsPrivateCreateOnlyAndNeverDeletesEvidence` | 376–383 | the bucket module's role is `roles/storage.objectCreator`; `"one bucket grant"` `hasSize(2)` | the `writer` grant's role is `roles/storage.objectCreator`; a new `reader` grant is asserted with role `roles/storage.objectViewer` and member `serviceAccount:${var.writer_email}`; `"two bucket grants"` `hasSize(3)` | Ingestion could not read back the artifacts it stored (every normalization failed `ARTIFACT_UNREADABLE`). The count stays exact, and the writer still cannot overwrite or delete. |
| `InfraPolicyTest#SEC05_noTenantBucketOrTenantPrefixGrantExists` | 584–587 | `"one bucket grant"` `hasSize(2)` | `"two bucket grants"` `hasSize(3)`, plus a new check that every `member` in `gcs-raw` is `serviceAccount:${var.writer_email}` | Same fix. Still exact, and now also checks that no other identity gets a grant. |

Task 8 added these tests without changing an existing assertion:

- `ReactorStructureTest`: `ARCH03_GCP09_deployablesThatReadYamlConfigKeepSnakeyamlOutOfTestScope` (3e29168).
- `NistRecordBuilderTest`: `NORM05_NORM06_aGroupsPartsBecomeChildPartUnitsAndLeaveTheGroupBody` (babaef2).
- `NetworkntCanonicalValidatorTest`: `FR05_NORM05_theNistBuildersUnitsForAGroupWithAnOverviewPartPass`, plus the class's `@Implements` extended from `FR-05` to `FR-05, NORM-05` (babaef2). That is an annotation, not an assertion.
- `DatabaseBootstrapIT`: `GCP10_theDraftsStepListsOpenDraftsReadOnlyWithTheirSource` (34fa613).
- `ops/p5b/test_p5b.py`: `test_token_shape_fails_unless_v1_me_returns_200` (cf514ce) and `test_a_context_holds_no_facts_and_every_scope_is_distinct` (a9c7b6a), plus `test_http_returns_status_zero_when_the_host_is_unreachable`, `test_restore_compare_fails_on_a_negative_or_large_rpo` and `test_a_failing_load_worker_records_a_not_completed_entry` (c76e811).

To check: `git diff -U0 2e9c147..a9c7b6a -- '*Test.java' '*IT.java' ops/p5b/test_p5b.py | grep '^-[^-]'` shows only the GCP06 and SEC05 lines above and the `@Implements` line.

Note (not a changed assertion): `DatabaseBootstrapIT` is a new file in Task 3 (9c20886), so it changes no existing assertion. It departs from the plan's test text and is recorded for that reason. In `DECIDP_theBootstrapAddsActiveTenantsAndMappingsOnceAndRefusesConflicts`:

- The plan's malformed-tenant case `""` could never pass. `c + " " + ""` is the valid one-entry list `c`.
- It was replaced by an empty-list case and a blank-list case (`""` and `" \n\t"` as the whole list, lines 191–195). Both still assert exit code 2.
- A no-row assertion was added (lines 198–200): `comply.tenant` has no row for the refused entry, checked as `postgres`.

Other test files changed between 7219e61 and HEAD, all by adding only (checked with `git diff 7219e61..HEAD --stat -- '*Test.java' '*IT.java'`):

- `IdentityPlatformVerifierTest`: new method `SEC04_DECIDP_anAnonymousSignInIsRefused` (plus the changed line above).
- `TenantSignInIT`: new method `SEC04_DECIDP_anAnonymousTokenForAMappedTenantIsUnauthorized` and one import. Nothing existing changed.
- `InfraPolicyTest`: new methods `GCP08_GCP10_theBootstrapJobRunsTheLoginScriptWithSecretReferencesOnly`, `SEC01_DECIDP_onlyTheApiLetsTenantTokensPastCloudRunIamAndNothingIsPublic` and `SEC01_theOperatorTenantAndThePublisherLoginAreWiredToTheApi`, plus two imports (plus the changed lines above).
- `SchedulerRouteTenantTokenIT` and `DatabaseBootstrapIT`: new files.

No other existing test file changed.

## 3. Local gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
- Commit: 2e9c147
- Result: BUILD SUCCESS, finished 2026-12-02T18:53:38-05:00, total time 11:32 min.
- Tests: 825 run, 0 failures, 0 errors, 0 skipped. This counts the unit tests and the integration tests across all modules (the sum of the per-module "Results:" totals). The previous gate (P5b tenant sign-in) had 816.

- **After Task 8:** the same command at a9c7b6a, `-Dcomply.phase=P5a`, gave BUILD SUCCESS, finished 2026-12-03T17:42:31-05:00, total time 10:43 min. Tests: 829 run, 0 failures, 0 errors, 0 skipped. That is 825 plus the four Task 8 tests (`ARCH03_GCP09`, the two NIST tests and the `drafts` IT).
- **Final, with the register and README changes:** the same command (`-Dcomply.phase=P5a -Dcomply.gate=true`) on a9c7b6a plus the uncommitted register, README and evidence edits gave BUILD SUCCESS, finished 2026-12-04T19:15:03-05:00, total time 10:53 min, 829 tests, 0 failures, 0 errors, 0 skipped. The previous run (with the three rows still verification T) failed only traceability rule 6 for DATA-43, AC-14 and AC-16. No P5b-phase build was run because NFR-01 stays PLANNED.

## 4. Deployment

Project `comply-dev-p5b` (us-central1), created for P5b with the human's "create it". Terraform 1.16.3 in
`infra/terraform/env/dev`, state in `gs://comply-dev-p5b-tfstate` (versioned). The human approved every apply from a
saved plan, and every replacement or deletion separately. Times are UTC, 2026-12-03.

**Images.** Built with `spring-boot-maven-plugin:3.5.8:build-image` invoked from the command line. The repo's Boot 3.5.6
plugin talks Docker API 1.24, and Docker 29 needs at least 1.40. No repo file changed for this.

| Image | Old build (f215df3) | New build (babaef2) |
|---|---|---|
| comply-api | `sha256:16511caa2e34e7bff46d49a31ed9bfad8fdd50c2a5ca6a984d6dedfb3dd46cc9` (f215df3 with the snakeyaml scope fix applied as a file edit, tagged `f215df3-yamlfix`; the plain f215df3 image `sha256:f23e97cc…` cannot start) | `sha256:9fcfc43484f1c024ee09fdd8cc043eb9a4d6e60ea184d110bfd9816674d91c1c` |
| comply-scan-worker | `sha256:f0e7dc667cc4bd68e6f340585f7c2305ad2022abdfad1a97f9d658e635a7bc88` | `sha256:a345ec26aae59048738b0d149a69a676bef8257eb636fcb68e24c21de09dc1d4` |
| comply-ingestion | `sha256:264a9a7fd59e7f85ab02c0f6b85a5384cd01aa7c43e6ea6b9e2f50f27917f66a` | `sha256:8eeb2d719582092dec5a06d27593a2f0da8e317add1e96cd1ff5d23670a779d5` |
| bootstrap job | `docker.io/library/postgres@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d` | same |

All images are in `us-central1-docker.pkg.dev/comply-dev-p5b/comply/`.

**Applies.**

| Plan | Applied | Add / change / destroy | Notes |
|---|---|---|---|
| foundation | 01:33Z | 72 / 0 / 0 | Cloud SQL took 4m58s. |
| bootstrap (job) | after step 3 | 1 / 0 / 0 | |
| full | 02:20Z | 48 planned; 41 created, exit 1 | `comply-api` failed its startup probe: snakeyaml was test-scoped in `comply-api/pom.xml`, so `application.yaml` could not load. The outbox alert got 400 (missing `resource.type`). Fixed by 3e29168 and aa61b13 (human: "A-D"). |
| full2 | 02:53Z | 7 / 2 / 1 planned; exit 1 | The API replacement was refused by Cloud Run's default `deletion_protection`. The outbox alert got 404 because its metric is never exported. Human: "E-F" (untaint the API, leave the alert out as a gap). |
| full3 | 04:54Z | 4 / 1 / 0, exit 1 | Flyway applied V1–V11, then the API failed on its database connection, as runbook step 6 expects before step 7 creates the logins. |
| full4 | 11:12Z | 4 / 1 / 0, exit 1 | The API was ready (`comply-api-00003-vqm`). The three API scheduler jobs failed "inconsistent final plan" because the API URL was still unknown at plan time. |
| full5 | 11:37Z | 3 / 1 / 0, exit 0 | All four scheduler jobs created PAUSED. |
| bucket | after 4a9df20 | 1 / 0 / 0 | Reader grant (`objectViewer`) for the ingestion identity on the raw bucket. |
| drafts | after 34fa613 | 0 / 1 / 0 | Bootstrap job script only. |
| digests | ~17:40Z | 0 / 3 / 0 | API, worker and ingestion job set to the babaef2 digests already running. Only client metadata and an empty scaling block changed; traffic is not managed by Terraform. |

Terraform 1.16.3 has no `-exclude`, so full3 to full5 and the later plans used `-target`. Nothing in the stack was
destroyed or replaced.

**Database and identity.** Bootstrap executions: `pre-v1` 7zw28, `post-v1` bbz7c, `tenants` 85kv4 and 9pvwx (14
tenants, operator tenant `adf61430-d231-4db0-aea6-34a7b70316b6`), `drafts` 4l9s2 and jtr9g, `counts` 9hbd5, 42sd2 and
p5ggh. After each password-setting run, the Cloud SQL logs held 0 `PASSWORD` lines. Identity Platform: 14 tenants,
15 test users at example.com, and a browser key restricted to Identity Toolkit. The test config lives only in the
session scratchpad (mode 0600).

**Ingestion.** Three runs instead of one, each approved:

1. `comply-ingestion-rn5t6` (11:39–11:41Z): 4 artifacts stored. All 4 normalizations failed `ARTIFACT_UNREADABLE`
   because the ingestion identity could create objects but not read them (fixed in 4a9df20).
2. `comply-ingestion-5hv96` (13:39–13:41Z): HIPAA parts 160, 162 and 164 succeeded (645, 539 and 1313 units). NIST
   failed `UNIT_INVALID`: the PM family's overview part stayed in the group body (fixed in babaef2). The cause was
   found on the stored artifact, which was copied from the bucket, not downloaded again.
3. `comply-ingestion-lm5r5` (15:07–15:09Z), new image: NIST succeeded with 15552 units, and HIPAA was reused
   (0 new fetches).

The four drafts (NIST and HIPAA 160/162/164) were published through the API by two operator users (reviewer and
publisher) at about 17:29Z. The ingestion schedule stays PAUSED.

**Rollout (step 11, reordered with the human's "Approve").** The new API (`comply-api-00004-vf4`) took 100% and
applied Flyway V12. The new worker (`comply-scan-worker-00002-h68`) started at 0%, then ran 50/50 with the old one
(00001-bjb), then went to 100%. The ingestion job was moved to the new image. End state, approved by the human: new
revisions at 100%, and the `old` API tag removed.

## 5. Checks

Result files are in the session scratchpad under `p5b-results/` (not durable). Their names are given so the numbers
can be traced in this session. Times are UTC, 2026-12-03.

| Spec | Check | Time | Result | Pass |
|---|---|---|---|---|
| §5.1 | Operator route: `operator_checks.py derived-state` | 17:44:28Z | Operator 200; tenant user 403 `NOT_OPERATOR` (`operator-derived-state-20261203T174428Z.json`) | Pass |
| §5.1 | Scheduler OIDC on the three API routes (jobs resumed, then force-run) | 17:44:45–17:45:28Z | `/internal/outbox/drain` 200 (twice), `/internal/disposition/run` 200, `/internal/derived-state/check` 200, all from user agent Google-Cloud-Scheduler; the API logged a `tenant_ref` on each | Pass |
| §5.1 | Wrong audience (`https://wrong.example`) | 17:46:01Z | 401 from Cloud Run; the app logged no request (`operator-wrong-audience-20261203T174601Z.json`) | Pass |
| §5.1 | Pub/Sub push to the worker | 17:33Z, 17:47–17:48Z | In the 50/50 run all 8 pushes returned 204 (checked in the request log). Every e2e and load scan reached COMPLETED through a push. | Pass |
| §5.2 | Token shape | ~17:29Z | `firebase.tenant`, top-level `roles` array and `firebase.sign_in_provider` present; `kid` in the X.509 map; `/v1/me` 200, for operator-reviewer and load-01 | Pass |
| §5.2 | Runbook REST steps | step 9 | `initializeAuth`, `multiTenant.allowTenants` and `client.permissions.disabledUserSignup` each returned 200 as written; no name needed fixing | Pass |
| §5.2 | Anonymous guard | 17:46:53–17:47:00Z | Anonymous sign-up on a mapped tenant while off: 400 `ADMIN_ONLY_OPERATION`. Throwaway unmapped tenant `p5b-anon-uvdi0`: on 200, sign-up 200, `/v1/me` 401, API logged `tenant_token_refused` reason `anonymous` (17:46:58Z), off 200, retry 400 (`anon-check.json`) | Pass |
| §5.2 | Key cache | 2026-12-03T17:48Z to 2026-12-04T17:48Z | 0 `tenant_token_refused` lines of any reason in the API log over the window (searched 2026-12-04T23:31Z), so 0 `signature` refusals. Token traffic in the window included the load run, the restore-drill writes and the dead-letter replay. The one-hour cache refresh was watched, not proven. | Pass |
| §5.3 | End-to-end with explanation (`e2e.py --explain`, load-02) | 17:47:49–17:47:51Z | Scan `7a141916…` COMPLETED, result 200, catalog `catalog_2026_12_03_4`. Explanation GET and POST 404: the dev ruleset is empty (spec §10, amendment 1) (`e2e-20261203T174751Z.json`) | Pass |
| §5.3 | Load: 25 concurrent scans, 13 tenants (`load.py`) | 17:48Z | 25/25 COMPLETED, median 1.277 s, p95 1.716 s (`load-20261203T174811Z.json`) | Pass |
| §5.4 | Worker compatibility, 50/50 | 17:33Z | 8/8 scans COMPLETED, 4 on each worker revision, every push 204 (`e2e-20261203T173314Z.json`) | Pass |
| §5.4 | Old API on schema V12 | ~17:40Z | `comply-api-00003-vqm` (old build) on V12: `/readyz` 200, and the scheduler route (derived-state) 200 with a scheduler token | Pass |
| §5.4 | Rollback and forward | 17:35:53Z / 17:36:37Z | 100% to the old revision: `/readyz` 200; 100% back to the new one: `/readyz` 200 | Pass |
| §5.5 | Restore drill | T = 17:52:00Z | Clone requested 17:53:57Z, operation done 18:05:13.749Z: **RTO 676.7 s**. Last write in the clone 17:50:47.75Z: **RPO 72.2 s**. 302 rows compared (22 global, 14 tenants × 20), all equal; both counts files complete (`restore-compare-20261203T180802Z.json`). Clone deleted with the human's yes. | Pass |
| §5.5 | Dead-letter replay | 22:18–22:24Z | Worker invoker binding removed 22:18:38Z; scan `fe5827fe…` dead-lettered after 5 deliveries (22:22:06Z); binding restored 22:22:18Z; replay 202 at 22:22:26Z; `scan_completed` logged once (22:23:59Z); result 200; `scan_result` key `(tenant_id, scan_id)` allows one row; dead letter acknowledged (`dlq-replay.json`) | Pass |
| §5.6 | NFR-01: `/readyz` every minute (uptime check `p5b-api-readyz-FqSJf9kDE64`) | 2026-12-03T17:48Z to 2026-12-04T17:48Z | 51629 checks passed, 0 failed, ratio 1.0 (`uptime-20261204T233136Z.json`, run 2026-12-04T23:31Z). A 24-hour window cannot prove a monthly 99.9% (spec decision 4). | Pass |
| §5.7 | GCP-12: joined trace in Cloud Trace | 17:47Z | **Gap.** Cloud Trace holds no traces: nothing exports spans. The trace context does carry through: the API's `scan_accepted` and the worker's `scan_completed` share trace ID `85edd621142bbf2dbfcf305c1b4e31bf` in Cloud Logging. | Not met |
| §5.7 | SEC-22 | — | Not proven on dev (spec decision 2) | — |

## 6. Gaps and open items

- **Final review, decided:** the final review's nine fixes were approved by the human on 2026-12-02 ("Approve all nine"):
  1. Runbook step 2 no longer creates the bootstrap job; new step 3b creates it after the secrets have versions.
  2. Runbook step 6 runs clear of the ingestion schedule and pauses all four scheduler jobs; step 10 only runs ingestion; step 13 resumes the three API jobs first; the ingestion schedule stays paused after step 13.
  3. Runbook step 3 sets the `postgres` password through the Cloud SQL Admin API, with the instance named `comply-pg`.
  4. Runbook step 6 states the failure path: logins missing until step 7, Flyway V11 confirmed, plan rerun, a replacement needs its own yes.
  5. Runbook step 13 grants and then removes the token creator role for the wrong-audience check.
  6. The restore drill names `--args=counts` and reads each execution's log with one command; T is UTC.
  7. Runbook step 3 gives the command that shows the Cloud SQL database flags.
  8. `ops/p5b/README.md` documents the config file's shape with placeholders.
  9. The P5b scripts keep evidence: `http()` returns status 0 on a network error, a failing load worker records a not-completed entry, and the restore comparison requires `0 <= rpoSeconds <= 300`; the operations dashboard Terraform is formatted.
- **Re-review minor, decided:** the human approved one more fix on 2026-12-02 ("fix 1, then deploy"): `token_shape.py` passes only when `GET /v1/me` returns 200 (test `test_token_shape_fails_unless_v1_me_returns_200`). The other minor (a sign-in failure before `load.py` starts writes no result file) was left: the operator sees that failure directly.
- **Residual risk:** `roles/run.developer` includes `run.jobs.runWithOverrides`, so its holders could redirect the bootstrap job's `COMPLY_DB_HOST` or `PGSSLMODE`. The deploy service account is not used in Task 8, and the runbook forbids overrides other than the listed ones.
- **Cloud SQL, confirmed:** `postgres` can grant CREATEROLE on dev. The `pre-v1` step (execution 7zw28) created `comply_migrator` with LOGIN CREATEROLE.

### Task 8: deviations from the plan and runbook, each approved by the human

1. **Image build:** the Boot 3.5.8 plugin was invoked from the command line, because the repo's 3.5.6 plugin cannot
   talk to Docker 29. No repo change.
2. **Old API build:** `f215df3-yamlfix`, which is f215df3 with the snakeyaml scope fix applied as a file edit. Plain
   f215df3 cannot start ("A-D").
3. **`-target` instead of `-exclude`:** Terraform 1.16.3 has no `-exclude`. The outbox age alert was left out ("E-F").
4. **Ingestion ran three times, not once:** run 2 after the bucket fix ("1"), and run 3 after the NIST fix ("1").
   No source was downloaded outside these runs.
5. **Step 11 reordered** ("Approve"): the new API and worker were deployed by `gcloud` before the Terraform digest
   plan, so ingestion run 3 could use the new image and the 50/50 checks could run first.
6. **A `drafts` step was added** to the bootstrap job mid-deploy ("Do 2", 34fa613), so the published draft IDs could
   be read. It is read-only.
7. **The check scripts changed** (a9c7b6a, "Empty context"). The API refuses any fact while the ruleset is empty
   (422 `FACT_NOT_REQUIRED`), so the context now holds no facts. Each scan also gets its own scope, because identical
   scans deduplicate to one, even after completion.
8. **operator-reviewer roles:** `DERIVED_STATE_CHECK` was added for §5.1, and `SCAN_OPERATOR` for the dead-letter
   replay, through Identity Platform `accounts:update`. Its roles are now `CATALOG_REVIEWER`, `DERIVED_STATE_CHECK`
   and `SCAN_OPERATOR`.
9. **IAM outside Terraform:** a temporary `roles/iam.serviceAccountTokenCreator` grant for the human's account on
   `comply-scheduler`, for the old-API scheduler probe and the wrong-audience check ("Temp grant"). It was removed at
   17:46Z. The worker invoker binding was removed and restored for the dead-letter replay (22:18–22:22Z). Both
   bindings match Terraform again.
10. **Scheduler jobs:** the three API jobs were resumed at step 13. A paused job cannot be force-run
    (`FAILED_PRECONDITION`). They were paused again for the restore drill and resumed after it. The ingestion
    schedule stays PAUSED.
11. **The uptime check** `p5b-api-readyz-FqSJf9kDE64` was created with `gcloud`, as the spec says. It is measurement
    scaffolding and is deleted after the window, with a yes.

### Task 8: defects the deployment found

| Defect | Fix |
|---|---|
| snakeyaml was test-scoped in `comply-api`, so the image could not read `application.yaml` (the old build too) | 3e29168, guarded by `ReactorStructureTest#ARCH03_GCP09_…` |
| The outbox age alert's filter had no `resource.type` | aa61b13. The alert is still not deployed (see gaps). |
| The ingestion identity could not read the artifacts it stored | 4a9df20 (PROC-04 changes in §2) |
| A NIST group's own parts stayed in the group body and failed the unit schema | babaef2 |
| There was no way to read open draft IDs on dev | 34fa613 |
| The P5b scripts sent facts the API refuses, and later scans deduplicated to earlier ones | a9c7b6a |
| Cloud Logging can drop a job's last stdout lines at exit (`drafts` run 4l9s2 showed 2 of 4) | Not a code fix. The restore drill checked that both counts files were complete (302 lines each). |
| The P5a gate's "no OIDC verifier" note was stale: the old build accepts scheduler tokens on the scheduler routes | Evidence correction only |

### Task 8: gaps and open items

- **GCP-12 not met:** no span exporter is deployed, so Cloud Trace is empty. Only the log join is shown (§5). This
  needs a human decision: re-phase it, or add trace export.
- **Outbox age alert not deployed:** `COMPLY_METRICS_EXPORT` and the OTLP endpoint are not set in Terraform, so
  `comply.outbox.oldest_unpublished_age` is never exported and the alert's metric does not exist.
- **Runbook "Dead letters and replay":** it should name the message field `tenantRef`, which holds the raw tenant id
  that replay needs as `?tenant=`.
- **Leftovers on dev:** none. The throwaway tenant and the uptime check were deleted on 2026-12-04 (see the register result below).

### Register result (human decisions, 2026-12-04)

- **DATA-43, AC-14, AC-16:** PLANNED to IMPLEMENTED; their §5 checks passed. The README row for them is now Implemented.
  Their verification changed from T to P (human: "Change T to P"): they are proven by the recorded deployed run in this
  file, not by a tagged Java test, so traceability rule 6 checks that this evidence record cites them. The first gate
  build after marking them failed rule 6 for exactly these three rows.
- **NFR-01 stays PLANNED** (human: "Keep NFR-01 PLANNED"). The 24-hour dev measurement passed (§5), but the row's
  target is 99.9% after production readiness, which a dev window cannot show. This departs from spec §5.6, which said
  to mark the row as "measured over a 24-hour window". It also keeps `ReadmeTruthLabelsTest` unchanged: the README's
  Planned row now cites NFR-01 alone. Because a P5b row is still PLANNED, the gate build stays on `-Dcomply.phase=P5a`,
  and `Phase.ORDER` does not change.
- **GCP-12 stays IMPLEMENTED** from P5a (human: "Record as gap, fix later"). The dev miss is recorded in §5 and in the
  gaps above. Trace export and the outbox alert's metric export go to the next deployment work; both need the OTLP and
  metrics export settings in Terraform.
- **Dev stays up** (human: "Keep dev, delete leftovers"). The throwaway tenant `p5b-anon-uvdi0` and the uptime check are
  deleted: the uptime check at 2026-12-04T23:41:23Z, and the tenant (with its one anonymous user) at 23:41:34Z, confirmed by a 404 on read.

## 7. PROC-08

Approved by the human on 2026-12-04 ("Approve"), after the final gate build (829 tests, 0 failures) and the summary of
§5 results, the register result, and the carried-forward items: GCP-12 trace export, the outbox alert's metric export,
the runbook `tenantRef` wording, and dev kept running. NFR-01 stays PLANNED until production readiness.
