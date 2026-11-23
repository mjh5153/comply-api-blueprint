# P1 gate evidence

## Build results (2026-11-22)
- Platform: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P1` at HEAD 0b4ec61 → BUILD SUCCESS. Unit tests 82 (core 30, adapters 1, api 5, traceability-check 46), integration tests 76 (adapters 38, api 27, ingestion 4, scan-worker 6, traceability-check 1), 158 in total, 0 failures, 0 errors, 0 skipped. The checker reported no errors.
- Prototype: root `mvn -B verify` (`mvn` was on PATH; the wrapper fallback was not needed) → `Tests run: 23, Failures: 0`, BUILD SUCCESS (DEC-PROTO). The root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` and `.github` were not modified by this task.
- Traceability: `platform/target/traceability/matrix.md` and `matrix.json` (generated on each build, not committed).
- Re-recorded in gate mode (2026-11-22, Phase 2a Task 0, after the ArchUnit non-vacuity change): `... clean verify -Dcomply.phase=P1 -Dcomply.gate=true` → BUILD SUCCESS. Tests: 84 unit, 76 integration, 0 failures, 0 errors, 0 skipped.

## PROC-01 — sources of truth
The executor followed `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (product) and `docs/superpowers/plans/2026-11-07-comply-crawler-normalizer-scan.md` (execution). Deviations, each with the decision behind it (the decision log is `.superpowers/sdd/2026-11-07-comply-crawler-normalizer-scan/progress.md`):

Human-decided deviations:
- Spec governs over the plan on the checker (Task 5, human decision 2026-11-21): the checker evaluates test outcomes for every verification kind and build freshness, and a `ready` state exists (status `PLANNED` with complete evidence; gate mode treats `ready` like `open`). The controller amended spec section 3.5 to match.
- `P0-discovery.md` was created in Task 5 instead of Task 18 (human decision 2026-11-21) and corrected to the facts found. Task 18 Step 1 became verification only.
- Task 1: `maven-site-plugin` pinned to 3.12.1 in `platform/pom.xml`; the plan text lacks it (accepted by the controller).
- Task 2: `application.properties:13` is not a secret and is allow-listed; `Readme.md:213` is a real credential and was removed; the plan and spec directories are excluded from the hygiene test while gitleaks still scans history (human decisions 2026-11-08).
- Task 15: ADR-004 cites the official multi-tenancy-managing-tenants page, because the page the plan cited does not mention `firebase.tenant`. The ADR says "field", not "claim", and defers confirmation against a real tenant to Phase 4 (human decision "Cite the right page", 2026-11-21).
- Task 16: scanner Option B (human decision 2026-11-21): unquoted Terraform references in `.tf` files are ignored, a quoted literal is still flagged, and the three line-pinned allowlist entries were removed.
- Task 17: secret-scan handling (human decision 2026-11-22): refine the rule for unquoted Terraform references (done in commit 0b4ec61) and add per-finding fingerprints for the remaining findings after the last Phase 1 commit. The fingerprints are a controller step and are not part of this build.
- Gate gaps (human decision 2026-11-22, "Re-phase in spec"): DATA-32 moved from P1+ to P3, where model calls arrive, and GCP-12 moved from P1 to P5, where cloud observability is proven. Only their Phase cells changed. Task 13 had dropped their tags because Phase 1 has no code that can meet them.

Deviations PENDING human acknowledgement (not approved as of this record):
- Task 16 fix round 1 renamed the Secret Manager secret ids from `-password` to `-credential`, because the new quoted-key scanner rule flagged the map keys. PENDING human acknowledgement.
- Task 17 dropped TF-05 from the CI test tags (the job builds no image) and moved the Terraform `validate` assertion to the GCP-10 test, with the PRE-05 test made stricter. PENDING human acknowledgement.
- Task 14 found that the ArchUnit runtime-class checks were vacuous from Task 12 until the repackage-classifier fix in commit 026fb87 (the main jar was a Boot fat jar, so no runtime classes were imported, and `allowEmptyShould` hid it). The fix added `<id>repackage</id>` to three POMs and an additive non-vacuity guard in `ArchitectureTest`, authorised by the controller. PENDING human acknowledgement.

## PROC-03 — task checklist and decision log
The decision log is the SDD ledger `.superpowers/sdd/2026-11-07-comply-crawler-normalizer-scan/progress.md` (one line per task, review round and human decision), the spec's session-decision rows (DEC-*) and `docs/adr/`. The checkboxes in the plan file were not ticked during execution; the per-task checklist was kept in the ledger and in the task briefs, reports and reviews in the same directory. The `.superpowers` directory is not tracked in the repository.

## PROC-04 — no weakened tests
No assertion was removed or loosened to pass a build. Test changes that the human approved or the controller authorised:
- SEC-18 scanner behaviour (Option B, human decision 2026-11-21): the hygiene scanner skips unquoted Terraform references in `.tf` files and detects quoted keys; two SEC-18 tests were added for it.
- Task 14 `ArchitectureTest` non-vacuity guard: additive only, controller-authorised.
- Terraform formatter text (Task 16 Step 6): no adjustment. `terraform fmt` did not change the cloud SQL alignment, and the two literal strings in the test match unchanged (Task 16 report, step 5).

Other changes recorded in the reports, none made to get a build through: several tests were strengthened after review (for example the DATA-39, DATA-27 and REC-01 assertions were made non-vacuous), several requirement tags were dropped from tests that did not honestly cover them, and a few assertions that could not fail were replaced or removed with the reason in the report (Task 10 catalog count, Task 12 `getRequestProperty("Content-Length")` check). In Task 17 the `build` job comparison uses `stripTrailing()` after the first green attempt failed on a separator line, and the validate assertion moved from one test to another (see PROC-01).

## PROC-05 — no unmeasured claims
Phase 1 makes no latency, cost or durability claims. The connection budget in ADR-011 is arithmetic checked by `InfraPolicyTest`. ADR-009 and ADR-007 give qualitative reasons for rejecting alternatives and no measurements. Load and cost measurements are Phase 5.

## PROC-06 — official documentation checked
- ADR-011 (fetched 2026-11-21): https://cloud.google.com/sql/docs/postgres/flags, https://cloud.google.com/sql/docs/postgres/managed-connection-pooling, https://cloud.google.com/sql/docs/postgres/editions-intro.
- ADR-004 (fetched 2026-11-21): https://cloud.google.com/identity-platform/docs/multi-tenancy-managing-tenants (the token field is shown in the Admin SDK samples) and https://cloud.google.com/identity-platform/docs/multi-tenancy-authentication (the page the plan cited; it does not mention `firebase.tenant`).
- Tool versions, checked 2026-11-21 (Task 17 report): gitleaks v8.28.0 kept (v8.30.1 is the latest; the bump is tracked together with a `.gitleaks.toml` revalidation), dependency-check-maven 13.0.0 (latest on Maven Central), cyclonedx-maven-plugin 2.9.3 (latest on Maven Central), setup-terraform v3 kept (v4.0.1 is the latest and needs Node 24). The GitHub actions are pinned by major tag, not by commit SHA (TRACK).

## PROC-07 — small reviewable commits only when asked
The human durably authorized per-task local commits on this worktree branch, with no push and no trailers. Commit subjects since the prototype base 0709258, oldest first (43 commits), plus this Task 18 commit as number 44:
1. Add approved Comply crawler spec, Phase 1 plan and source prompt
2. Add platform reactor skeleton with prototype isolation guard
3. Remove plaintext datasource passwords and add secret scanning
4. Enforce core dependency rule with ArchUnit and Maven Enforcer
5. Add requirement register parser and register rules
6. Add build-enforced traceability matrix
7. Enforce test outcomes and build freshness in traceability matrix
8. Exclude self-evaluating test from traceability outcomes
9. Add core kernel types: ids, content hash, scope, source times
10. Make DATA-39 source-time test non-vacuous
11. Add tenant context, guard and authenticator port
12. Harden tenant context: construction rule, redaction, fail-closed contract
13. Block request-bound principals and sanction authenticator location
14. Bar API-layer TenantId construction
15. Add core ports, audit and outbox records, disposition policies
16. Tighten Task 8 records and trim over-claimed test IDs
17. Add Flyway schema with roles, tenant RLS and append-only audit
18. Harden RLS guard, role hygiene and Docker 29 test config
19. Run migrations as a non-superuser and detect unexpected role attributes
20. Make function default privileges effective and widen role check
21. Add tenant-scoped JDBC adapters for outbox, audit and tenant directory
22. Bind tenant to scoped JDBC transactions and tighten adapter evidence
23. Tie tenant binding to the transaction connection and forbid @Transactional
24. Derive JDBC clients from the bound DataSource and widen the @Transactional rule
25. Add data purpose register enforced against the migrated schema
26. Make purpose register checks non-vacuous and drop unearned tags
27. Tighten purpose register access-path, nullability and scope checks
28. Add comply-api root with identity-derived tenant, body guard and bounded runtime
29. Harden comply-api body guard, info contributor and actuator exposure
30. Tighten comply-api migrator, body-bound and tag checks
31. Add JSON stdout logging, OpenTelemetry tracing and keyed tenant references
32. Log failed requests and normalised paths without leaking raw input
33. Silence Tomcat raw-input logging and harden request log status
34. Silence Tomcat cookie and parameter raw-input logging
35. Add ingestion job and scan worker composition roots
36. Make ArchUnit see runtime classes and tighten runtime tests
37. Record Phase 1 architecture decisions ADR-001 to ADR-011
38. Record ADR-004 Identity Platform decision with verified token field source
39. Cite AGT-11 and agent-pattern decisions in ADR-009; count Flyway lock connection in ADR-011
40. Add validated Terraform baseline with keyless CI identity and connection budget
41. Tighten Terraform policy tests and scanner handling of Terraform references
42. Add platform CI job with secret, dependency and SBOM scanning
43. Harden platform CI job checks and scope gitleaks Terraform-reference allowlist
44. Record Phase 1 evidence and mark verified requirements implemented (this Task 18 commit)

Nothing was pushed.

## PROC-10 — red before green
Each task's "confirm they fail" and "prove … bites" steps were run and failed for the stated reason before the code or the restore made them pass, with these exceptions recorded in the task reports:
- Task 5: the fix rounds had no separate RED build; the new tests reference symbols that did not exist, so they could not compile before the fix.
- Task 17: the PRE-05 test failed at RED, where the brief expected it to pass, because the Terraform `validate` assertion moved into it.
- Task 1: Step 1 as written could not reach the expected RED (the checker needs `comply-core` in the reactor), so RED ran with core plus the checker.
- Task 3: the first run of the brief's tests failed with "failed to check any classes" (empty-should) instead of a missing-feature failure; `allowEmptyShould` was added and its vacuity was only exposed by the Task 14 guard.
- Task 11: the first attempt at break 3 used a BSD `sed` that was a no-op and passed; it was redone with Python and logged.
- Task 13: no behavioural marker test was added for the Tomcat Parameters and Cookie loggers, because their once-per-24h state would make it vacuous or order dependent; the level setting is asserted instead.
- Task 9: environment failures before the RED run (Docker version) are not recorded as RED.

## PRE-04 — unrelated changes preserved
Scope of this evidence: this worktree. `PrototypeIsolationTest` passed in this build, so the root `pom.xml`, `src/`, `Dockerfile` and `render.yaml` are unchanged from the branch base. No task report records a destructive version-control command or a bare stash. Two incidents are recorded: in Task 16 a stale scratch edit script ran by mistake against a source file and the file was restored (the final diff did not contain it); in Task 17 the implementer ran a scan from a scratch script using the system binary to clone the worktree into the scratchpad (non-destructive, scratch clones only). This task did not inspect the main checkout and makes no claim about it.

## PRE-05 — no cloud provisioning
Terraform ran only as `fmt`, `init -backend=false` and `validate` in Docker (`hashicorp/terraform:1.9.8`, Task 16). `CiWorkflowTest.PRE05…` keeps workflows free of plan, apply, import and destroy, and passed in this build.

## DATA-04 — derive rather than store
No derived copies exist in Phase 1 (`derivedCopies: []` in `platform/data-dictionary/purpose-register.yaml`). Only systems of record and the outbox are persisted.

## DATA-44 — analyst location not collected
Recorded as the `analyst_location` non-collection decision in `platform/data-dictionary/purpose-register.yaml`. Enforced by `PurposeRegisterIT.DATA30_DATA44_DOM05_NG11…`, which passed in this build.

## ARCH-08 — smallest sufficient design
Two library modules, three runtimes and one checker (ADR-002). No Redis, vector store, GKE, workflow engine or agent framework (ADR-007).

## DEC-PLAN-FIXES — plan-time corrections
- Spring JDBC `JdbcClient` instead of JPA.
- `Unknown` only on source-derived times.
- Enforcement in `TraceabilityIT` (Failsafe).
- XML `implements` comments.
- `—` phase allowed only on DEFERRED/REJECTED rows.
- Java 17 `instanceof` instead of pattern switches.

## SEC-19 — secret scan
Recorded during Phase 2a Task 12 (2026-11-23). Tool: gitleaks v8.28.0, run by the human through the CI image `ghcr.io/gitleaks/gitleaks:v8.28.0` with `--log-opts="--all"` (full history, all refs), with the repository mounted at its real path so the worktree's git pointer resolves. First scan at HEAD 34344de: 20 findings, all false positives (test fixtures and runtime-generated test passwords, Secret Manager name references, CI step and ignore-file lines; no value is quoted). Human decision on 2026-11-23: "Ignore all 20 (Recommended)". The fingerprints were added to `.gitleaksignore` in commit 30ae1fd, and the DEC-CRED credential was not added. Re-scan at HEAD 30ae1fd: 0 findings, full history, all refs. The per-finding list (rule, file:line, commit prefix) is in `P2a-gate.md`, section SEC-19.

## Rows not verified at this gate
None. DATA-32 and GCP-12 had no mapped test (Task 13 retagged its tests honestly) and were re-phased to P3 and P5 by human decision on 2026-11-22 (see PROC-01). They stay PLANNED.

## Known limitations
- `ready` means the mapped tests pass. It does not mean the requirement is fully covered; several P1+ rows are ready from partial coverage (see the ledger notes on SEC-08, FR-12, SEC-07 and DATA-36).
- Gitleaks scans run from a worktree read 0 commits (the repository pointer file leads outside the mounted directory), so only fresh-clone or CI scans count. A scan that mounts the whole repository at its real path does read the history (the 2026-11-23 scan did).
- CI scans more refs than a local clone does.
- `.gitleaksignore` fingerprints include the commit SHA and break on rebase or squash.
- The spec worded the tenant source as "the `firebase.tenant` claim" (spec line 594). It was corrected to "field" on 2026-11-22 (Phase 2a Task 0), matching ADR-004.

## PROC-08 — Phase 1 approval
The human approved Phase 1 on 2026-11-22 at commit `e3c5261` ("Okay approve and continue to phase 2"), after the final whole-branch review (verdict Needs fixes, no Critical findings). Still open and carried into Phase 2: the three deviations marked PENDING above, the per-finding gitleaks ignores and the SEC-19 scan record, and the final review's ArchUnit non-vacuity finding and minor documentation fixes.
