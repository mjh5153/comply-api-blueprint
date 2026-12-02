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

## 2. PROC-04: changed assertions

Line numbers are as they stand at HEAD (2e9c147).

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `IdentityPlatformVerifierTest#SEC04_aVerifierWithoutAProjectRefusesEverything` (a4ee582) | 148–149 | 9 reason codes, ending `"tenant", "unconfigured"` | 10, with `"anonymous"` after `"tenant"` | D3; still an exact `containsExactly` |
| `InfraPolicyTest#DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily` (981782f) | 137 | accessors `["api"]` | accessors `["api", "bootstrap"]` | D1; still an exact pattern |
| `InfraPolicyTest#DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily` (981782f) | 153 and 156 | comment "one accessor list (api)"; reference count `2` | comment reworded ("read by the api and the bootstrap job, ... referenced only in their env_from_sm"); reference count `3`; an exact assertion on the third reference was added at line 157 (the bootstrap job's `env_from_sm` sets `COMPLY_DISPOSER_DB_PASSWORD` to `module.secrets.ids["comply-db-disposer-credential"]`) | D1; still exact |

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

## 4. Deployment

Filled in during Task 8: image digests (old and new), the `postgres` image digest, each apply's plan summary and time.

## 5. Checks

One row per spec §5 check: command, time (UTC), raw result file, numbers or status, pass or fail.

## 6. Gaps and open items

- **Runbook ordering, awaiting the human's decision before Task 8:** the bootstrap job is created before its secrets have versions.
- **Runbook ordering, awaiting the human's decision before Task 8:** the ingestion schedule is live from step 6 until it is paused at step 10.
- **Cloud SQL:** confirm on dev that `postgres` can grant CREATEROLE.

## 7. PROC-08
