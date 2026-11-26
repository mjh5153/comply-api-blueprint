# P2b gate evidence

This gate covers the 32 register rows with Phase `P2b`: the 31 rows in the umbrella register
and `OBS-29`, added by human decision at Gate A (2026-11-23) together with the TEST-05 split
(new row `TEST-17`, phase P3, for REST/OpenAPI contract tests).

## Build results (2026-11-25)
- Gate (final-review fix, I-1): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2b -Dcomply.gate=true`: BUILD SUCCESS. All 32 P2b rows `verified` in `matrix.md`. Unit tests 235 (comply-core 97, comply-adapters 63, comply-observability 6, comply-api 5, comply-ingestion 5, comply-traceability-check 59), integration tests 114 (comply-adapters 55, comply-api 27, comply-ingestion 25, comply-scan-worker 6, comply-traceability-check 1), 0 failures, 0 errors, 0 skipped. Run on the tree that this fix commit contains (HEAD ce5a6be plus the fix, the fix uncommitted when the build ran).
- Commit ce5a6be is the tree the Task 11 builds ran on (HEAD ad4c2e2 plus the uncommitted TEST-06 tags, TEST-17 row, runbook, this file and the five test edits), committed. The earlier Task 11 phase and gate builds (234 unit, 113 integration tests) are superseded by the build above.
- Prototype: root `mvn -B verify`: `Tests run: 23, Failures: 0, Errors: 0, Skipped: 0`, BUILD SUCCESS (DEC-PROTO; root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` and `.github` not modified in P2b).
- Terraform: text-only edit to `infra/terraform/modules/cloudrun-service/main.tf` and `infra/terraform/modules/comply-stack/main.tf` (management port 8081, probes on `/livez` and `/readyz`; decision 20). No plan or apply (PRE-05).

## PROC-01: sources of truth
Spec `docs/superpowers/specs/2026-11-23-phase-2b-normalize-design.md` (governed by the
umbrella spec) and plan `docs/superpowers/plans/2026-11-23-phase-2b-normalize.md`.
Deviations, each with its decision (log: `.superpowers/sdd/2026-11-23-phase-2b-normalize/progress.md`):
- Decision 1 (human): OSCAL 1.2.3 is vendored and supported exactly (umbrella §8.4 said 1.1.x); any other `oscal-version` fails `SCHEMA_INVALID`.
- Decision 2 (human): networknt `json-schema-validator` 1.5.9, not 2.0.8, to avoid Jackson version skew.
- Decision 3 (human): a section's `CITA` becomes a `NOTE` unit, because the downloaded eCFR parts contain no `NOTE` or `EDNOTE`.
- Decision 4 (human): five existing tests renamed with the `TEST06_` token to carry the `TEST-06` tag (TraceabilityIT rule 4); no assertion changed.
- Decision 5 (human): `ReactorStructureTest.APPROVED_MODULES` gains `comply-observability`.
- Decision 6 (human): `ApiRuntimeIT`, `ApiInfoIT` and `ScanWorkerIT` call the new management port; nothing else changed there.
- Decision 7 (human): `normalization_run`, `normalized_unit` and `catalog_draft` use `POL-REG-EVIDENCE` provisionally.
- Decision 8: `DraftState` lives in `comply-core/review`.
- Decision 9: each eCFR fixture was downloaded at its own latest amendment date.
- Decision 10: the TEST-05 contract test is a static helper (`ParserContract`) called from one tagged test per parser, not an abstract base.
- Decision 11: `RawArtifactStore` gains a default `open(String)` for streaming; `GcsRawArtifactStore` overrides it.
- Decision 12: meter tags use `source_id`, not `source`.
- Decision 13: new log keys (`request_key`, `parser_id`, `status`, `failure_reason`, `unit_count`) added to the register and to `PurposeRegisterIT`'s vocabulary, which is extended, not loosened.
- Decision 14: locators the spec left open are defined (`~<name>.<n>`, `(u<n>)`, `(def:<Term>)`, `(cita)`, `(note<n>)`, subpart omitted when absent).
- Decision 15: `comply/logback-json.xml` and `TenantRefHasher` move to `comply-observability`, content unchanged.
- Decision 16: the job gains `spring-boot-starter-actuator` and no web server; its hand-made `SimpleMeterRegistry` bean is removed.
- Decision 17: a FAILED artifact is retried on every run; each retry writes another FAILED row.
- Decision 18: P2a carry-overs fixed (`telemetry.recorded` moved out of the per-request `try`; the unrecorded log gains `error_type`).
- Decision 19 (human): `ArchitectureTest.CORE_PACKAGES` gains `normalization`.
- Decision 20 (human): observability ring rules in `ArchitectureTest`, and the actuator moves to management port 8081 with a text-only Terraform edit.
- Decision 21 (human): `ComplyMeterTagGuard` denies `comply.*` meters whose tag keys are outside the allowed set.
- Decision 22: `comply.source.check` is a point span recorded with the check, to leave P2a's core `IngestionRun` unchanged.
- Decision 23: StAX entity size limits are 1,000,000 and the input bound; a `JAXP000` limit breach maps to `INPUT_TOO_LARGE`.
- Decision 24: the parser itself rejects `DTD`, `ENTITY_REFERENCE`, `ENTITY_DECLARATION` and `NOTATION_DECLARATION` events with `XML_FORBIDDEN_CONSTRUCT`.
- Decision 25: the 200 MB bound is one shared helper, `InputBound`, not a `BoundedInputStream` class.
- Decision 26: a stream that breaks while the XML parser reads it is `PARSE_ERROR`; a failed `open` stays `ARTIFACT_UNREADABLE`.
- Decision 27: `ParserContract` is a static helper in the `adapters/normalize` test package, not a test-jar export.
- Decision 28: the OSCAL size and depth test is tagged `TEST-06` only.
- Decision 29: unreadable artifacts are reported as `Unread(...)` and unrecordable checks as `Unrecorded(check, errorType)`; both are logged, never thrown.
- Decision 30: a telemetry failure is swallowed and logged as `normalization_telemetry_failed`.
- Decision 31: the V6 migration moves the reported `schemaVersion` from 5 to 6; `ApiRuntimeIT:91` and `ApiInfoIT:50` stay exact.
- Decision 32: the job samples every trace (`management.tracing.sampling.probability: 1.0`).
- Decision 33: job tests capture spans with a small `RecordingSpanExporter` bean instead of `opentelemetry-sdk-testing`.
- Decision 34: `UpstreamStubs` adds per-test trailing whitespace so content hashes never collide across job tests.
- Decision 35: `OBS-29` is added in Task 9 Step 1 and `TEST-17` in Task 11.
- Decision 36 (human, 2026-11-24): `OfflineJsonSchemas` replaces the built-in `date-time` format with an RFC 3339 one that accepts `-00:00`; every other format assertion stays on.
- Decision 37 (human, 2026-11-24): "under 200 KB" means 204,800 bytes; the 201,319-byte `catalog-excerpt.json` stands.
- Decision 38 (human, 2026-11-24): `BuildContext` is a top-level record in `normalization.domain` (ARCH-02); `CanonicalSchemaVersion` declares `FORMAT` before `CURRENT`.
- Decision 39 (human, 2026-11-24): `DocumentBuilder` is a domain interface (ARCH-04) and `HipaaRecordBuilder`'s `Section` state is immutable (ARCH-05).
- Decision 40 (human, 2026-11-25): `NormalizationService` builds the succeeded run inside the `try` around `recordSuccess`; a new test covers a `RuntimeException` from `recordSuccess` giving FAILED / INTERNAL_ERROR.
- Decision 41 (human, 2026-11-25): the Step 5 secret scan is not run for Phase 2b (see SEC-19).
- Task 5 (execution): the `SchemaIT.ARCH22_TF10_TEST04` migration pin moved from 1..5 to 1..6 for the V6 migration. It is still an exact pin.
- Task 6 (execution): the test uses a type witness, `new ArrayList<Object>(catalog.keySet())`, because the plan's code did not compile.
- Task 7 (execution): `Thread.ofVirtual()` is not Java 17, so it was replaced with `new Thread` plus `start()`.
- Task 7 process incident: an implementer swept 12 scratch `.java` copies into the ecfr package. It then amended its own unpushed commit (52e69f4 became fdb93f0). The controller verified that the commit contains only the 8 intended files and moved the strays back out of the source tree.
- Task 10 (execution): `application.yaml` had no `management:` key, so one was created for the sampling setting.
- Final review I-1 (execution): an `Error` during normalization escaped `IngestionRunner` and left the exit code at 1. `IngestionRunner` now sets the exit code from the source checks before `normalize()` and `normalize()` contains every `Throwable`, logging `normalization_run_failed` with `error_type` only. `NormalizationService.process` records a `StackOverflowError` as FAILED / INTERNAL_ERROR. `OutOfMemoryError` is left to the runner-level catch. Two tests added (`ING14_aStackOverflowError...`, `ING14_DECACK_anErrorDuringNormalization...`); no assertion changed.

## PROC-04: no weakened tests
- Five existing tests gained the `TEST-06` tag and the `TEST06_` name token (decision 4); no assertion changed.
- `ApiRuntimeIT`, `ApiInfoIT` and `ScanWorkerIT`: the actuator checks call the management port (decision 6). `ApiRuntimeIT` and `ScanWorkerIT` also gained assertions, which strengthen them: the serving-port `/actuator` returns 404, `/readyz` and `/livez` return UP, and the management port differs from the serving port. `ObservabilityIT` is unchanged.
- `ApiRuntimeIT` and `ApiInfoIT`: the expected `schemaVersion` changed from 5 to 6 with the V6 migration.
- SchemaIT: the exact migration pin was extended from 1..5 to 1..6 with the V6 migration (still exact).
- `PurposeRegisterIT`: the test-local log-key vocabulary gained `request_key`, `parser_id`, `status`, `failure_reason` and `unit_count`. This extends the allowed set and is covered by decision 13 (extended, not loosened).
- `SchemaIT`: `SHARED_TABLES` gained `normalization_run`, `normalized_unit` and `catalog_draft`. This strengthens the test: the three new V6 tables are now checked as shared tables (decision 7 for their retention).
- `ArchitectureTest`: `CORE_PACKAGES` gained `normalization` (decision 19) and the observability ring rules were added (decision 20). Each adds a rule or an entry to an exact list; no rule was removed.
- `ReactorStructureTest`: `APPROVED_MODULES` gained `comply-observability` (decision 5).
- Final review I-1 added two tests and changed no assertion. The test fakes gained an `errorOnce` hook (`NormalizationFakes.TextParser`) and an `Error` injection (`FailingNormalizations`); no existing test behaviour changed.
- No other assertion was removed or loosened.

## SEC-19: secret scan
NOT RUN. The human deferred the gitleaks scan for Phase 2b on 2026-11-25 (decision 41: "bypass gitleaks for now, we need to finish this whole project by Sunday."). No scan result exists for P2b commits. The scan must run before merge or first deployment. The DEC-CRED credentials are still in history.

## Known limitations
- A FAILED artifact is retried on every run until it succeeds or new content arrives; each retry writes another FAILED row (decision 17). No alert fires on a FAILED normalization; the runbook gives the query.
- Retention dispositions are provisional: runs, units and drafts use `POL-REG-EVIDENCE`. A draft that is never published should become `POL-OPS-ATTEMPT`, which needs P3 review state to express (decision 7).
- eCFR designators inside running text, such as the `(i)` in 164.404(d)(1), stay text and are not split into their own units.
- Traces and metrics leave the process only when `COMPLY_METRICS_EXPORT=otlp` and `OTEL_EXPORTER_OTLP_ENDPOINT` are set. Neither is set in any deployed environment yet.
- The management port (8081) and the `/livez` and `/readyz` probe paths exist in the Terraform modules as text only; they take effect at the first deployment, which needs human approval (PRE-05).
- Final review M-2 (P2a, before first deployment) grows: normalization runs inside the same job, under the same 1800 s timeout, after the source checks.
- Final review M-3 (P2a, before first deployment): no alert on `source_check_unrecorded`; the same holds for `normalization_unrecorded`.
- Application logs carry `level`, not `severity` (P2a known limitation, unchanged).
- The `.terraform.lock.hcl` changes in `infra/terraform/env/dev` and `env/prod` are left uncommitted pending a human decision.
- Job memory for full-size inputs is unmeasured: the parsers hold several times the input in memory, and the tests use small fixtures, not the 200 MB input bound. Size the job before first deployment.
- Telemetry: an unrecorded normalization run is counted with reason=none; dashboards must key on status.

## Still open (human-owned)
- Credential rotation before the first deployment (DEC-CRED).
- The three deviations marked PENDING in `P1-gate.md`.
- The `source_check` purpose-register disposition (P2a Task 8, PENDING).
- Secret scan for Phase 2b commits (SEC-19, decision 41).

## PROC-08: Phase 2b approval
- Approved by the human on 2026-11-25 at commit 26eb0e5, in these words: "approve phase 2b".
- The approval does not cover the open items above. The SEC-19 secret scan (decision 41) and credential rotation (DEC-CRED) are still required before merge or first deployment.
- No decision was given on loosening `OBS07_anExceptionFromTheWork...` (final review M-3). That assertion is unchanged.
