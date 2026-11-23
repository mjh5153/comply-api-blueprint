# P2a gate evidence

## DEC-P2-SPLIT: Phase 2 split
Phase 2 was split into P2a (fetch and store) and P2b (normalize and diff) by human decision on
2026-11-22. This gate covers the 57 register rows with Phase `P2a` (56 at the split, plus OBS-28 added by human decision on 2026-11-23). The P2b rows stay
`PLANNED` and are not due at this gate.

## Build results (2026-11-23)
- Phase check: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a` at HEAD 34344de: BUILD SUCCESS. 56 of the 57 P2a rows `ready` and DEC-P2-SPLIT `open` until this file named it. Unit tests 161 (comply-core 58, comply-adapters 38, comply-api 5, comply-ingestion 1, comply-traceability-check 59), integration tests 93 (comply-adapters 47, comply-api 27, comply-ingestion 12, comply-scan-worker 6, comply-traceability-check 1), 0 failures, 0 errors, 0 skipped.
- Gate: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a -Dcomply.gate=true` at HEAD 30ae1fd (the register and this file uncommitted): BUILD SUCCESS. All 57 P2a rows `verified` in `matrix.md`. Unit tests 161, integration tests 93, same per-module counts as the phase check, 0 failures, 0 errors, 0 skipped.
- Prototype: root `mvn -B verify` (`mvn` was on PATH): `Tests run: 23, Failures: 0`, BUILD SUCCESS (DEC-PROTO; root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` and `.github` not modified in P2a).
- Terraform (v1.16.3, local): `fmt -check -recursive` on `infra/terraform` exit 0 (no files to reformat); for `env/dev` and `env/prod`, `init -backend=false` then `validate`: "Success! The configuration is valid." for both. No plan or apply (PRE-05). The `.terraform.lock.hcl` diff stat in both envs was identical before and after `init` (1 insertion each, the pre-existing uncommitted change).

## PROC-01: sources of truth
Spec `docs/superpowers/specs/2026-11-22-phase-2a-fetch-and-store-design.md` (governed by the
umbrella spec) and plan `docs/superpowers/plans/2026-11-22-phase-2a-fetch-and-store.md`.
Deviations, each with its decision (log: `.superpowers/sdd/2026-11-07-comply-crawler-normalizer-scan/progress.md`; the per-task P2a ledger is `.superpowers/sdd/2026-11-22-phase-2a-fetch-and-store/progress.md`):
- Task 1 (human decision 2026-11-22, "Fix both"): `AllowRule` rejects `;` in the raw path, and `SourceRegistryLoader` fails on a duplicate classpath file name. Both go beyond the plan text.
- Task 3 (review finding, controller-accepted): `BlockedAddresses` also blocks IPv4-mapped IPv6 addresses (`::ffff:0:0/96`) delivered as `Inet6Address`; the spec's SEC-13 governs over the plan.
- Task 4 (human decision 2026-11-23, "Fix both"): a `Content-Length` above `Long.MAX_VALUE` is classified instead of escaping, and a mid-body connection cut stays `TRANSIENT`. Both plan-mandated code paths were changed.
- Task 8 (PENDING human decision at this gate): the purpose-register disposition for `source_check` is provisional (POL-OPS-ATTEMPT, to be confirmed).
- Task 8 (controller adjudication): the DEC-TIME unknown reason is kept in the manifest, not in `source_check`; the spec requires only the sealed Known/Unknown types and separate source and system times.
- Task 10 (human decision 2026-11-23): a `fetch_policy_rejected` security log event for `POLICY_REJECTED` (the plan had none); a network backstop (empty `jdk.net.hosts.file` in the test JVMs, `platform/test-hosts.txt`) plus a wider live-host regex; and a hardened SEC-09 ArchUnit rule (method references, non-vacuity pins on parameter types).
- Task 11 (human decision 2026-11-23): new register row OBS-28 (Phase P2a) for the policy-rejection alert, with the tests retagged away from SEC-12. The P2a count became 57.
- Task 12 (controller decision 2026-11-23, because the brief said STOP on open rows): `CodeScanner` now reads `@Implements` annotations that span several lines (commit 34344de); it had silently dropped them, which left NG-01, SEC-14, SEC-16 and DEC-CRAWL-SCOPE `open`.
- Task 12 (human decision 2026-11-23, "Ignore all 20 (Recommended)"): 20 gitleaks false positives were added to `.gitleaksignore` with group comments (commit 30ae1fd); see SEC-19.
- Task 12 runbook (human decision 2026-11-23 and review finding T11), three additions to the brief text of `docs/runbooks/ingestion.md`: an OBS-28 row in the Alerts table (`comply: fetch rejected by security policy`); a note that the absence alert has no series until the first completed run; and the real alert and scheduler names checked against Terraform (they matched the brief, so no change from it).
- Final review (human decision 2026-11-23, "Record FAILED, continue"): an unexpected RuntimeException records a FAILED row and the source's other requests continue; the DEC-ACK test was changed to match.

## PROC-04: no weakened tests
No assertion was removed or loosened. Test changes the human approved or the controller authorised: the OBS-28 retag of the policy-rejection alert tests away from SEC-12 (human decision 2026-11-23); the hardened SEC-09 ArchUnit rule and live-host isolation test (human decision 2026-11-23); `ApiInfoIT` and `ApiRuntimeIT` `schemaVersion` 4 to 5, tracking the latest migration with the same strictness (Task 8, controller-accepted as mechanical). Final review (human decision 2026-11-23, "Record FAILED, continue"): `IngestionJobIT.DECACK_anUnrecordedOutcomeFailsTheRunAndTheRerunCompletesIt` used to assert that after the first unrecordable eCFR request the other parts were skipped (exactly one `source_check_unrecorded` event, for part-160); it now asserts one event for each of part-160, part-162 and part-164, because each request fails alone. The exit status, the empty eCFR rows and the rerun assertions are unchanged.

## Emulator fidelity (spec §10)
Task 7: `GcsRawArtifactStoreIT.ING13_theEmulatorEnforcesCreate...` passed (2 of 2 integration tests) against fsouza/fake-gcs-server 1.56.1. The emulator enforced `ifGenerationMatch=0` and answered a second write with 412, so no gap note and no human decision was needed. The real-bucket behaviour of `roles/storage.objectCreator` is still unchecked (see Known limitations).

## SEC-19: secret scan
Tool: gitleaks v8.28.0, run by the human on 2026-11-23 through the CI image `ghcr.io/gitleaks/gitleaks:v8.28.0`, with `--log-opts="--all"` (full history, all refs). The repository was mounted at its real path so the worktree's git pointer resolves; this fixes the P1 limitation that worktree scans read 0 commits.

First scan at HEAD 34344de: 20 findings, all false positives, none quoted here. One line per group (rule, file:line, commit prefix):
- property-password-literal, `IngestionJobIT.java:152` (8498042) and `:69` (de69698): a JDBC URL built from the Testcontainers runtime password.
- property-password-literal, `.github/workflows/ci.yml:55` (141ec7a): the gitleaks CI step.
- property-password-literal, `RepositoryHygieneTest.java:60,62,73,74,75,77,78` (826321e): fake secrets planted on purpose for the hygiene test.
- property-password-literal, `infra/terraform/modules/cloudrun-service/main.tf:117` and `modules/secrets/main.tf:24` (f0262bd): Secret Manager name and id references.
- property-password-literal, `platform/comply-traceability-check/src/test/resources/hygiene-allowlist.txt:5,6` (f0262bd): lines describing those references.
- generic-api-key, `TomcatRawInputLoggingIT.java:52` (977255f) and `ObservabilityIT.java:195` (4d26b5f): test marker strings.
- property-password-literal, `PostgresTestDatabase.java:40` (9456f58) and `:61` (53a0571): test passwords generated at runtime.
- property-password-literal, `.gitleaksignore:26,28` (49a79e6): the ignore file's own fingerprint lines.

Human decision on 2026-11-23: "Ignore all 20 (Recommended)". The fingerprints were added to `.gitleaksignore` with group comments in commit 30ae1fd. The DEC-CRED credential was not added. The fingerprints include commit SHAs, so the branch must not be squashed or rebased on merge.

Re-scan at HEAD 30ae1fd: 0 findings, full history, all refs.

## Known limitations
- Meters live in the job's process only (SimpleMeterRegistry); alerting reads the run log.
- The raw bucket grant (`roles/storage.objectCreator`) is expected to answer an existing object with 412, not 403. This is checked on first deployment, which needs human approval (PRE-05).
- Identical bytes from two requests share one artifact key; each request still gets its own row.
- The absence alert (no completed run for 84600 s) is silent until the first completed run, because a metric-absence condition has no time series before then (Task 11 review, noted in the runbook). After the first deployment, confirm one run completed.
- Application logs carry `level`, not `severity`, so Cloud Logging shows them as DEFAULT severity (Task 11 review finding; a mapping in `logback-json.xml` is not done).
- Final review M-2 (before first deployment): the run log is written at run end only, and the job timeout (1800 s) is below the worst case (2100 s), so a task killed at its timeout loses its log entries.
- Final review M-3 (before first deployment): no alert on `source_check_unrecorded`.
- The `.terraform.lock.hcl` changes in `infra/terraform/env/dev` and `env/prod` are left uncommitted pending a human decision.

## Still open (human-owned)
- Credential rotation before the first deployment (DEC-CRED).
- The three deviations marked PENDING in `P1-gate.md`.

## PROC-08: Phase 2a approval
The human approved Phase 2a on 2026-11-23 at commit `b87c96e` ("Approve"), after the gate above. Not decided with the approval, so still open: the `source_check` purpose-register disposition (Task 8, PENDING), the uncommitted `.terraform.lock.hcl` changes, credential rotation before the first deployment (DEC-CRED) and the three PENDING P1 deviations. The final whole-branch review follows.
