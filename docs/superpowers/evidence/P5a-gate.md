# P5a gate evidence

Phase 5a, operational readiness. Specs and plan: umbrella `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`, plan `docs/superpowers/plans/2026-11-29-phase-5a-operational-readiness.md`. Runbook: `docs/runbooks/operations.md`. Load report: `docs/superpowers/evidence/P5a-load.md`. Progress ledger: `.superpowers/sdd/2026-11-29-phase-5a-operational-readiness/progress.md`.

**Approval: pending.** This file is evidence for the phase gate (PROC-08). It is not an approval and does not claim one.

## 1. Scope

This gate covers the 22 register rows with Phase `P5a` in the umbrella spec: 19 requirement rows and 3 decision rows. All 22 moved from `PLANNED` to `IMPLEMENTED` in Task 11; the `Verification` column was not changed. `grep -c "| P5a |.*| IMPLEMENTED |"` on the umbrella gives 22, and `grep -c "| P5b |.*| PLANNED |"` gives 4.

- Requirement rows (19): FR-14, NFR-02, NFR-03, NFR-09, DATA-42, GCP-12, SEC-22, REL-13, OBS-16, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, TEST-10, AC-03, AC-17, AC-18, PROC-09.
- Decision rows (3, added by Task 1): DEC-P5-SPLIT, DEC-LOAD-HARNESS, DEC-LOG-METRICS.
- Verification kinds: `T` for FR-14, NFR-02, NFR-03, NFR-09, DATA-42, GCP-12, REL-13, OBS-16, TEST-10, AC-03 and the three decision rows; `C` for SEC-22, OBS-20..OBS-24 and AC-17; `P` for AC-18 and PROC-09.

**Out of scope (the 4 P5b rows, still `PLANNED`).** Each needs a deployed stack, which this phase does not have:

- NFR-01 (availability target): needs a deployed environment and a measurement window.
- AC-16 (SLO report): needs production-like traffic on a deployed stack.
- DATA-43 (restore drill): needs a deployed database and a real backup. The rehearsals here ran against Testcontainers only.
- AC-14 (launch approval): follows P5b and needs the human's launch decision.

Commits (`git log --oneline 2469d98..HEAD`, oldest first). The two plan commits come first; Task 11 is the commit that carries this file ("Record the Phase 5a gate evidence").

- 8b9b6e3 Add the Phase 5a implementation plan
- 5f94cf1 Record Gate B approval of the Phase 5a plan
- 49d3ba8 Split Phase 5 into P5a and P5b (Task 1)
- 68defd5 Measure each terminal scan and estimate its cost (Task 2)
- 57164bf Signal a failed scan measurement (Task 2 fix round 1)
- d59a379 Carry the trace from scan acceptance to the worker (Task 3)
- 8b7fbd4 Pin the api_rw grant on source_check exactly (Task 3 fix round 1)
- cebc8d1 Add the daily derived-state check (Task 4)
- b094a57 Add the operations alerts and dashboard (Task 5)
- c4e28c1 Audit that every table has a registered purpose (Task 6)
- 940c9b7 Build, sign and attest the service images on main (Task 7)
- 682db21 Build each service image from its executable jar (Task 7 fix round 1)
- 4d906c0 Rehearse rollback and dead-letter replay, and add the operations runbook (Task 8)
- 67620ac Correct the runbook's replay and derived-state guidance (Task 8 fix round 1)
- 2e3852f Measure scans under local load (Task 9)
- bad1c98 Add the platform README with truth labels (Task 10)

## 2. Requirement evidence

Taken from the code, not from the plan: the implementing location is where `@Implements` (Java), a first-line or header `implements:` comment (other files) names the ID, and the verifying tests are the methods carrying `@Tag("<ID>")` under `platform/*/src/test/java`. Every test listed passed in the normal full build recorded in section 8.

| ID | Implements location | Verifying test(s) | Result |
|---|---|---|---|
| FR-14 | `ScanExecution`, `ScanMeasurement`, `ScanTelemetry`, `PublishedRulesetReader`, `JdbcPublishedRulesetReader`, `PushController`, `MicrometerWorkerTelemetry`, `WorkerScanTelemetry`, `WorkerConfiguration`, worker `application.yaml`, `comply-stack/main.tf` | `ScanMeasurementIT#FR14_OBS16_aCompletedScanLogsScanCompletedAndRecordsTheMetersWithoutATenantTag`, `MeasurementFailureSignalTest#FR14_OBS16_aFailedMeasurementIsCountedWithoutTagsAndWarnedAboutByClassNameOnly`, `ScanExecutionTest#FR14_aCompletedScanIsMeasuredOnceWithItsDeliveryAttemptAndCatalogAge`, `ScanExecutionTest#FR14_aPermanentFailureACancelAndAnExpiryAreMeasuredButARetryableFailureIsNot`, `ScanExecutionTest#FR14_aTerminalWriteThatLosesItsCompareAndSetIsNotMeasured`, `ScanExecutionTest#FR14_OBS16_aFailedMeasurementIsSignalledByClassNameAndNeverChangesTheScan`, `ScanMeasurementTest#FR14_OBS16_aCompletedScanIsMeasuredFromAcceptanceWithRetriesCatalogAgeAndCost`, `ScanMeasurementTest#FR14_OBS16_aScanOverTheBudgetIsFlaggedAndAnUnknownCatalogAgeIsEmpty`, `ScanMeasurementTest#FR14_onlyTerminalOutcomesAreMeasuredAttemptsStartAtOneAndSkewIsClampedToZero`, `DerivedCopyRebuildIT#FR14_catalogPublishedAtIsTheCatalogVersionsPublicationTime`, `InfraPolicyTest#FR14_theScanWorkerReadsTheTenantRefKeyFromSecretManager` | pass |
| NFR-02 | `LoadHarness`, `LoadReportTest` (test tree; `@Implements`) | `LoadReportTest#NFR02_scanLatencyIsBelowTenSecondsMedianAndThirtySecondsP95AtEveryCell` | pass |
| NFR-03 | `LoadHarness`, `LoadReportTest` | `LoadReportTest#NFR03_cachedResultRetrievalIsBelowOneSecondP95` | pass |
| NFR-09 | `LoadHarness`, `LoadReportTest` | `LoadReportTest#NFR09_twentyFiveConcurrentScansCompleteWithNoErrorBeyondDesignedRefusals` | pass |
| DATA-42 | `DerivedStateCheck`, `DerivedStateController`, `SourceFreshness`, `JdbcSourceFreshness`, `ScanConfiguration`, `V11__operational_readiness.sql`, `lifecycle.yaml`, `comply-stack/main.tf` | `DerivedStateCheckTest#DATA42_agreementAndCatalogAgePerSourceAreReportedAndNothingIsWritten`, `DerivedStateCheckTest#DATA42_aPointerThatDiffersFromTheLatestPublishedStatusIsDrift`, `DerivedStateCheckTest#DATA42_aSuccessInTheFutureIsAgeZeroNotNegative`, `DerivedStateCheckIT#DATA42_agreementDriftAndCatalogAgeAreReportedAndTheGaugeFollows`, `DerivedStateCheckIT#DATA42_onlyTheDerivedStateRoleMayCheck`, `DerivedStateCheckIT#DATA42_aCallWithoutATokenIsUnauthorized`, `DerivedStateCheckIT#DATA42_aSourceThatNeverSucceededIsReportedWithANullAge`, `InfraPolicyTest#DATA42_theDerivedStateCheckRunsDailyWithoutRetries` | pass |
| GCP-12 | `Traceparents`, `TraceparentSource`, `PendingEvent`, `JdbcScanRepository`, `JdbcOutboxRelayRepository`, `OutboxRelay`, `TracingCommandPublisher`, `ScanAcceptance`, `ScanAdapters`, `ScanConfiguration`, `LoggingScanTelemetry`, `ScanTelemetry`, `PushController`, `V11__operational_readiness.sql` | `TraceparentsTest#GCP12_aTraceparentIsW3cVersionZeroAndItsTraceIdIsTheSecondField`, `TraceparentsTest#GCP12_theCurrentTraceparentComesFromTheCurrentSpanAndIsEmptyWithoutOne`, `OutboxRelayTest#GCP12_theDrainSendsTheStoredTraceparentAndNoneWhenTheRowHasNone`, `ScanTraceCorrelationIT#GCP12_anAcceptedScanCarriesTheCallersTraceIntoItsLogEventOutboxRowAndPublish`, `ScanTraceCorrelationIT#GCP12_aScanAcceptedWithoutAnIncomingTraceStillGetsAValidTraceparent`, `WorkerTraceContinuationIT#GCP12_theWorkerContinuesTheTraceFromThePubSubAttributeIntoScanCompleted`, `WorkerTraceContinuationIT#GCP12_anInvalidTraceparentIsIgnoredAndTheScanStillCompletes` | pass |
| SEC-22 | `.github/workflows/ci.yml:105` (`# implements: SEC-22`, the `images` job) | `CiWorkflowTest#SEC22_imagesAreBuiltOnMainOnlyTaggedByCommitSignedKeylesslyAndCarryTheSbom`, `CiWorkflowTest#SEC22_platformJobGeneratesAndUploadsAnSbom` | pass (kind `C`: the job's text is checked, it was never run) |
| REL-13 | `LoadReport`, `LoadReportTest` | `LoadReportTest#REL13_theReportSaysItIsALocalMeasurementAndNotAGuarantee` | pass |
| OBS-16 | `CostModel`, `ScanCostPolicy`, `ScanMeasurement`, `MicrometerWorkerTelemetry`, `WorkerScanTelemetry`, `WorkerConfiguration`, `AiConfiguration`, API and worker `application.yaml` | `CostModelTest#OBS16_scanCostIsRuntimeTimesRatePlusTokensTimesOutputRate`, `ScanMeasurementTest#FR14_OBS16_...` (2), `ScanMeasurementIT#FR14_OBS16_...`, `MeasurementFailureSignalTest#FR14_OBS16_...`, `ScanExecutionTest#FR14_OBS16_aFailedMeasurementIsSignalledByClassNameAndNeverChangesTheScan` | pass |
| OBS-20 | `operations-monitoring/main.tf`, `docs/runbooks/operations.md` | `InfraPolicyTest#DECLOGMETRICS_OBS20_OBS21_OBS22_OBS23_OBS24_AC17_alertsAreBuiltOnLogMetrics` | pass (kind `C`; never planned or applied) |
| OBS-21 | `operations-monitoring/main.tf`, `docs/runbooks/operations.md` | same `InfraPolicyTest` method | pass (kind `C`) |
| OBS-22 | `PoolUsage`, `PoolUsageReporter`, `ObservabilityConfiguration`, `operations-monitoring/main.tf`, `docs/runbooks/operations.md` | `PoolUsageReporterTest#OBS22_usageIsActiveTimesHundredDividedByMaxRoundedDown`, `PoolUsageReporterTest#OBS22_eachConfiguredPoolLogsItsUsageAsAWholePercentage`, `PoolUsageReporterTest#OBS22_aPoolThatFailsToReportIsSkippedAndTheOthersStillLog`, plus the `InfraPolicyTest` method | pass (kind `C`) |
| OBS-23 | `ThrottleLoggingModelGateway` (`adapters.vertex`), `AiConfiguration`, `operations-monitoring/main.tf`, `docs/runbooks/operations.md` | `ThrottleLoggingModelGatewayTest#OBS23_aRateLimitedCallIsLoggedAsModelThrottledAndRethrownUnchanged`, `ThrottleLoggingModelGatewayTest#OBS23_otherFailuresAndSuccessesAreNotThrottling`, plus the `InfraPolicyTest` method | pass (kind `C`) |
| OBS-24 | `ScanCostPolicy`, `operations-monitoring/main.tf`, `docs/runbooks/operations.md` | same `InfraPolicyTest` method | pass (kind `C`) |
| TEST-10 | `LoadHarness`, `LoadStack`, `LoadStats`, `LoadReport`, `LoadReportTest` | `LoadReportTest#TEST10_percentilesAreNearestRank`, `LoadReportTest#TEST10_aReportSurvivesRenderingAndParsing`, `LoadReportTest#DECLOADHARNESS_TEST10_reportCoversTheWholeMatrix` | pass |
| AC-03 | `platform/data-dictionary/purpose-register.yaml` (first-line `implements:` comment) | `PurposeRegisterIT#AC03_everyTableHasOneClassWithAPurposeConsumerOwnerAndRetentionPolicyAndNoClassNamesAMissingTable` | pass |
| AC-17 | `operations-monitoring/main.tf`, `docs/runbooks/operations.md`, rollback scripts `R6` to `R11` under `db/rollback/` | `MigrationRollbackIT#AC17_eachRollbackScriptRestoresThePreviousSchemaAndForwardMigrationRestoresTheLatest`, `MigrationRollbackIT#AC17_everyMigrationSinceV6HasExactlyOneRollbackScriptWithTheSameDescription`, `DeadLetterReplayIT#AC17_aDeadLetteredScanIsReplayedThroughTheOutboxCompletesOnceAndTheReplayIsAudited`, `RunbookTest#AC17_theRunbookHasASectionForEveryAlertAnchorAndEveryRehearsal`, plus the `InfraPolicyTest` method | pass (kind `C`) |
| AC-18 | `platform/README.md` | `ReadmeTruthLabelsTest#AC18_PROC09_theReadmeLabelsAgreeWithTheRegisterAndClaimNoReadiness`, `ReadmeTruthLabelsTest#AC18_theLabelParserRejectsEachKindOfFalseLabel` | pass (kind `P`) |
| PROC-09 | `platform/README.md` | `ReadmeTruthLabelsTest#AC18_PROC09_theReadmeLabelsAgreeWithTheRegisterAndClaimNoReadiness` | pass (kind `P`) |
| DEC-P5-SPLIT | `Phase` (`ORDER` ends P4b, P5a, P5b) | `RegisterRulesTest#DECP5SPLIT_PROC02_phaseFiveSlicesFollowP4bAndP5IsUnknown` | pass |
| DEC-LOAD-HARNESS | `LoadHarness`, `LoadStack`, `LoadPushAuthenticator`, `LoadReportTest` | `LoadReportTest#DECLOADHARNESS_TEST10_reportCoversTheWholeMatrix` | pass |
| DEC-LOG-METRICS | `operations-monitoring/main.tf` | `InfraPolicyTest#DECLOGMETRICS_OBS20_OBS21_OBS22_OBS23_OBS24_AC17_alertsAreBuiltOnLogMetrics` | pass |

The `C` rows are checked by reading Terraform, workflow and runbook text. None of them has been planned, applied or run; see section 6.

## 3. Load results

Regenerated once on the final code in Task 11 (the harness command is the one Task 9 corrected, `-pl comply-scan-worker -am -Pcomply-load test-compile -DskipTests`). The report header, quoted from `P5a-load.md`:

> local, single machine, model stubbed, not a production measurement.

Machine: Mac OS X 15.7.9 x86_64; CPUs: 4; JDK: 17.0.20.1. Latency is accept to `COMPLETED`, measured by the client; percentiles are nearest-rank. 216 scans and 200 cached GETs; every cell is inside the envelope (`LoadReportTest` passes on this report).

| concurrency | size | scans | p50 ms | p95 ms | errors | refusals | mean cost micros |
|---|---|---|---|---|---|---|---|
| 1 | small | 24 | 91 | 115 | 0 | 0 | 4 |
| 10 | small | 24 | 214 | 462 | 0 | 0 | 15 |
| 25 | small | 24 | 213 | 465 | 0 | 0 | 21 |
| 1 | normal | 24 | 87 | 212 | 0 | 0 | 3 |
| 10 | normal | 24 | 190 | 222 | 0 | 0 | 12 |
| 25 | normal | 24 | 225 | 352 | 0 | 0 | 21 |
| 1 | large | 24 | 840 | 1697 | 0 | 0 | 19 |
| 10 | large | 24 | 2233 | 3612 | 0 | 2 | 69 |
| 25 | large | 24 | 2804 | 4427 | 0 | 0 | 97 |

Cached result retrieval: 200 GETs, p95 20 ms.

The thresholds the report is checked against (never changed): p50 below 10 s and p95 below 30 s at every cell, cached p95 below 1 s, 25 concurrent scans with no error beyond designed refusals. "Large" is a synthetic 300-rule ruleset, not the full NIST and HIPAA catalog (decision 1). The README labels these capabilities `Measured (locally)`, not production figures.

## 4. Decisions

The 17 decisions of the plan (`.superpowers/sdd/2026-11-29-phase-5a-operational-readiness/decisions.md`). Gate B was approved 2026-11-29 at 5f94cf1. Items marked **human** carry the Gate B ruling.

1. **Load harness shape. Human; Gate B: approved as written.** A plain `main` class `LoadHarness` in the worker test tree, run through the worker-pom profile `comply-load` (exec-maven-plugin 3.5.0, a new build plugin, approved), writing the committed `P5a-load.md`; `LoadReportTest` asserts the envelope in every build. Large context is a synthetic 300-rule ruleset. Task 9 departed from the exact command line (section 6).
2. **V11 migration. Human; Gate B: approved as written.** `outbox_event.traceparent` (nullable, format CHECK, registered in the purpose register) and `GRANT SELECT (source_id, outcome, finished_at) ON comply.source_check TO api_rw`. This grant forced a change to an existing test (section 5).
3. **Trace propagation.** The API writes the traceparent on the outbox row, `TracingCommandPublisher` adds it on the fast path, the drain sends the stored one, `PushController` continues it. Asserted by `ScanTraceCorrelationIT` and `WorkerTraceContinuationIT`.
4. **Retries** are the Pub/Sub `deliveryAttempt` minus 1; an envelope without it counts as attempt 1.
5. **What is measured.** Only the worker's terminal moves (`COMPLETED`, `FAILED_PERMANENT`, `EXPIRED`, `CANCELLED`). The API's lazy expiry and stale-cancel moves are not measured (section 6).
6. **`invalid_input` is dropped.** It is refused with 400 at intake and never becomes a scan; OBS-21 is failed over all terminal outcomes.
7. **Catalog age** is `acceptedAt` minus the pinned catalog version's `published_at`; unknown means no meter and no log field.
8. **One CostModel.** `shared.domain.CostModel` with a two-argument constructor; one API bean serves `AiConfiguration` and `ExplanationConfiguration`. Closes the P4b carry-over on duplicated cost defaults.
9. **Derived-state endpoint.** Role `DERIVED_STATE_CHECK`, gauge `comply.derived_state.drift{copy="published_pointer"}`, 500 code `DERIVED_STATE_CHECK_FAILED`, scheduler job `comply-derived-state-check` at `47 3 * * *` with `retry_count = 0`.
10. **OBS-23 source.** `ThrottleLoggingModelGateway` logs `model_throttled` on `RATE_LIMITED` and rethrows. Its package changed by a human ruling during execution (below).
11. **OBS-22 source.** `PoolUsageReporter` logs `db_pool_usage` every 60 s for each Hikari pool, with an integer `usage_pct`.
12. **Rollback rehearsal.** Six rollback scripts, V6 to V11; `MigrationRollbackIT` rolls back from V11 to V5 one step at a time and compares each schema snapshot with a fresh database.
13. **SEC-22 image build. Human; Gate B: approved as written.** An appended `images` job using `spring-boot:build-image`, tagged by commit SHA only, pushed through the existing WIF provider, signed with cosign keylessly, with the CycloneDX SBOM attached as an attestation; main pushes only. Nothing was run. The login step departs from the plan's YAML by a human ruling during execution (below).
14. **PROC-04 expected list.** Compared with what actually changed in section 5. **Human, ArchitectureTest entry: Gate B pre-approved `DerivedStateController` only, any other `ArchitectureTest` change to stop for a ruling.** Outcome: `ArchitectureTest` was not changed at all (Task 4 needed no entry; the Task 5 failure was resolved by moving a class, below).
15. **Worker tenant-ref key. Human; Gate B: approved as written.** The worker reads `COMPLY_TENANT_REF_KEY`; Terraform grants the scan service account the existing `comply-tenant-ref-key` secret and adds it to the worker's `env_from_sm`. Infrastructure change, edited and not applied (section 6).
16. **Count correction.** 23 `P5` rows, not 24; 19 non-decision P5a rows plus 3 decision rows is 22; P5b has 4.
17. **A new Terraform module for the operations alerts. Human; Gate B: approved as written.** Seven log metrics, five policies (OBS-20..OBS-24) and the dashboard in `infra/terraform/modules/operations-monitoring`, called from `comply-stack`. The existing alert-count assertions (`InfraPolicyTest:249` and `:431`) stay unchanged.

### Rulings during execution

Three human rulings were made while the phase ran. None changed a guard or a threshold.

- **Task 2: a signal for a failed scan measurement.** `ScanExecution.measure` swallowed any exception silently. The human ruled to keep the catch and add a signal: WARN `scan.measurement.failed` with `error_type` only (the exception's simple class name), and the counter `comply.scan.measurement_failures` (no tags). Commit 57164bf.
- **Task 5: where `ThrottleLoggingModelGateway` lives.** The first full build failed in `ArchitectureTest` (the `ModelGateway`-use rule flagged the decorator in `runtime.api.observability`). The human ruled to move the class to `io.github.mjh5153.comply.adapters.vertex` instead of `runtime.api`, so `ArchitectureTest` is untouched. Consequences: `comply-adapters/pom.xml` gained `logstash-logback-encoder` (version managed by the parent), and `ThrottleLoggingModelGatewayTest` stays in `comply-api` (it needs `LogCapture`).
- **Task 7: the CI registry login.** `RepositoryHygieneTest` flagged the plan's `docker/login-action` step (`password: ${{ ... }}`, `ci.yml`, SHA-256 prefix `5127c681443c`, length 3) as a plaintext password literal. The human ruled to pipe the token through `docker login --password-stdin` in a `run` step. No guard was changed and nothing was added to an allowlist.

## 5. PROC-04: changed assertions

No assertion was removed or loosened in this phase. Below is every change to an existing assertion, test fixture or guard list, gathered from the task reports (Task 1 to Task 10), with file, old value, new value and reason. Lines are as reported by the task that made the change.

### 5.1 Changes to existing assertions and guard lists

1. **`RegisterRulesTest.java:60`** (Task 1). Old: `Phase.isDue("—", "P5")`. New: `Phase.isDue("—", "P5a")`. Reason: `P5` is no longer a valid phase label. On decision 14.
2. **`RegisterRulesTest.java:103`** (Task 1). Old: `Phase.rank("P4b")).isLessThan(Phase.rank("P5"))`. New: `... Phase.rank("P5a")`. Reason: same; strength unchanged. On decision 14.
3. **`Phase.ORDER`** (Task 1, comply-traceability-check main code). Old: ends `"P4b","P5"`. New: ends `"P4b","P5a","P5b"`. Reason: the P5 split (DEC-P5-SPLIT). On decision 14.
4. **`ComplyMeterTagGuard.APPROVED_TAG_KEYS`** (`platform/comply-observability/.../ComplyMeterTagGuard.java:14-15`). Task 4 added `copy` (line 14), Task 5 added `pool` (line 15). Reason: the gauge `comply.derived_state.drift{copy=...}` and the pool usage meter tags. Guard grows only. On decision 14.
5. **`purpose-register.yaml` `logAttributes`** (`platform/data-dictionary/purpose-register.yaml`). Added `retries`, `catalog_age_s`, `billable_tokens`, `over_budget` (Task 2); `drift`, `sources`, `stalest_age_seconds` (Task 4); `pool`, `active`, `max`, `usage_pct`, `model_kind` (Task 5); the `traceparent` column line (Task 3). Reason: new log events and column. On decision 14 (new event fields).
6. **`infra/terraform/modules/comply-stack/main.tf`**, accessor list for `comply-tenant-ref-key` (Task 2). Old: `["api"]`. New: `["api", "scan"]`. Reason: decision 15. No `InfraPolicyTest` assertion pinned the list, so none changed (a new test was added). On decision 14.
7. **`ScanExecutionTest` and the other two `ScanExecution` construction sites** (Task 2). Constructor call gained a `ScanCostPolicy` argument; no assertion changed. On decision 14.
8. **`PurposeRegisterIT.java:~245`**, `assertLogAttributesWithinAllowList` test-local vocabulary (Tasks 2, 4, 5). Old (before the phase): ended `"finding_code", "deletion_state", "step"`. Task 2 added `"retries", "catalog_age_s", "billable_tokens", "over_budget"`; Task 4 added `"drift", "sources", "stalest_age_seconds"`; Task 5 added `"pool", "active", "max", "usage_pct", "model_kind"`. Reason: the register's `logAttributes` must stay within the test's vocabulary. The vocabulary only grows. **Not on decision 14.**
9. **`JdbcSourceCheckRepositoryIT`, REL01 test** (Task 3, strengthened in fix round 1, commit 8b7fbd4). Old: `api_rw`, `worker_rw` and `publisher` were each asserted to be denied `select count(*)`. New: the deny-all loop is `{worker_rw, publisher}` with the unchanged assertion; `api_rw` is no longer in it. For `api_rw`: selecting `attempts` is denied; `select *` is denied; selecting `source_id, outcome, finished_at` is allowed. Fix round 1 added: the set of columns `api_rw` can select (by `has_column_privilege` over every column in `information_schema.columns`) must be exactly `{source_id, outcome, finished_at}`; `INSERT`, `UPDATE`, `DELETE`, `TRUNCATE`, `REFERENCES` and `TRIGGER` table privileges are false for `api_rw`; column-level `INSERT` and `UPDATE` are false for every column. Reason: human decision 2 (the V11 grant) makes `count(*)` legitimately succeed for `api_rw`. A harness SECURITY flag on the removal was checked by the controller. **Not on decision 14.** Net strength: more checks for `api_rw` than before, but one assertion form (`count(*)` denied) no longer applies to it, so it is listed as a change to an existing test.
10. **`SchemaIT.java:83`** (Task 3). Old: expected versions `"1".."10"`. New: `"1".."11"` (still `containsExactly`). Reason: V11 added. **Not on decision 14.**
11. **`ApiInfoIT.java:54`** (Task 3). Old: `schemaVersion` `"10"`. New: `"11"`. Reason: V11 added. **Not on decision 14.**
12. **`ApiRuntimeIT.java:119`** (Task 3). Old: `schemaVersion` `"10"`. New: `"11"`. Reason: V11 added. **Not on decision 14.**

### 5.2 Fixture, wiring and import changes (no assertion changed)

- **`ExplanationConfigurationTest`** `runner()` (Task 2): added `.withBean(CostModel.class, ...)` and an import. The Task 2 report confirms this is fixture wiring only: `ExplanationConfiguration.explainScan` now takes the shared `CostModel` bean, and no assertion changed. Decision 14 did not list it.
- **Import-only changes** for the `CostModel` package move (Task 2): `ExplanationLimitsTest`, `ExplainScanTest`, `RunBudgetTest`, `AgentWorkflowTest`, `AgentEvaluationTest`.
- **`ScanWorkerIT` and `WorkerTestSupport`** (Task 2): register a test literal for `COMPLY_TENANT_REF_KEY`, which the worker now requires.
- **`ScanIntake`** (test helper, Task 3): gained an `accept(Map)` overload; `accept()` unchanged.
- **`@Implements` or `implements:` extensions on existing files** (not assertions): `OutboxRelayTest` (+GCP-12), `ScanConfiguration` (+DATA-42), `lifecycle.yaml` (+DATA-42), `comply-stack/main.tf` (+DATA-42), `AiConfiguration` (+OBS-23), `ObservabilityConfiguration` (+OBS-22), `Phase` (+DEC-P5-SPLIT), `purpose-register.yaml` header (+AC-03). Task 2's report omitted the `@Implements` extensions on existing test classes; the ledger flagged this for this record.
- **Production wiring** (Task 4): `RuntimeConfiguration` bearer filter patterns gained `/internal/derived-state/*`; `ScanProblems` `assignableTypes` gained `DerivedStateController`; `LifecycleProblems` got a title for the new code.

### 5.3 Comparison with decision 14

Decision 14's list, entry by entry:

| Decision 14 entry | What happened |
|---|---|
| `Phase.ORDER` | Done as listed (item 3). |
| `RegisterRulesTest:60` | Done as listed (item 1). |
| `RegisterRulesTest:103` | Done as listed (item 2). |
| `ComplyMeterTagGuard.APPROVED_TAG_KEYS` adds `copy` and `pool` | Done as listed (item 4). |
| `purpose-register.yaml` `logAttributes` | Done (item 5). |
| `comply-stack/main.tf` accessor list, and any `InfraPolicyTest` assertion pinning it | Done (item 6); no `InfraPolicyTest` assertion pinned it. |
| `ScanExecutionTest` and the two other construction sites | Done as listed (item 7). |
| Possibly `ArchitectureTest` (`DerivedStateController` only) | **Listed but not needed:** `ArchitectureTest` was not changed. It passed without an allow-list entry for `DerivedStateController` (Task 4), and the Task 5 failure was resolved by moving `ThrottleLoggingModelGateway`, not by editing the test. |

**On decision 14 but not done:** the `ArchitectureTest` entry only (above).

**Done but missing from decision 14:**

- `JdbcSourceCheckRepositoryIT` REL01 (item 9): `api_rw` moved out of the deny-all `count(*)` loop and replaced by column-scoped checks, an exact column grant set and the I/U/D/TRUNCATE/REFERENCES/TRIGGER denials. Forced by human decision 2.
- `SchemaIT` migration versions gained `"11"` (item 10).
- `ApiInfoIT` and `ApiRuntimeIT` `schemaVersion` 10 to 11 (items 11 and 12).
- The `PurposeRegisterIT` test-local log-attribute allow-list, grown across Tasks 2, 4 and 5 (item 8). Decision 14 lists the register's `logAttributes` but not this test-side vocabulary.
- `ExplanationConfigurationTest` gained a `CostModel` bean (section 5.2): fixture wiring, not an assertion.
- The `@Implements` extensions on existing test classes (section 5.2), and the production wiring edits of Task 4.

## 6. Known gaps and carry-overs

### 6.1 Gaps in this phase

- **Only the worker's terminal moves are measured** (decision 5). The API's lazy expiry and stale-cancel moves are not.
- **The dashboard's outbox-age tile reads the existing workload metric, not a log metric.** It has data only once a metrics export pipeline exists.
- **The load figures are local and the model is stubbed.** P5b re-measures on the deployed stack (NFR-01). Task 9 departures from the brief: (1) the `exec:java` goal is dropped from the command line, because with `-am` it also ran in the parent module, which has exec-maven-plugin 3.8.0 and no `mainClass`; the plugin execution `load-harness` is bound to `test-compile` inside the `comply-load` profile instead (same plugin, same version, worker pom only); (2) the profile sets `api.version=1.44` (what the parent gives failsafe) because Testcontainers cannot talk to the local Docker 29 daemon without it; (3) `LoadPushAuthenticator` is a `@TestConfiguration` rather than `@Configuration` so the worker ITs do not see two `@Primary` beans, and the worker is started with `--spring.main.allow-bean-definition-overriding=true` and the class as an explicit source; (4) `anyCompleted()` returns a `Completed(scanId, token)` record; (5) "small" contexts carry one assertion (`hipaa.covered_entity`) because the API refuses a fact no published rule needs (`FACT_NOT_REQUIRED`); (6) servers bind to `127.0.0.1` and the harness uses the JDK `HttpClient`; (7) after each cell the harness waits up to 10 s for the cost summary count to catch up; (8) push errors from the bridge are added to the cell's error count. No threshold, sleep or cell size was changed.
- **2 `ADMISSION_LIMIT` refusals at concurrency 10 / large** (in both Task 9's run and this gate's regenerated run). Expected behaviour, not a defect. The harness (`LoadHarness.java:142-161`) uses 5 tenants at concurrency 10 and submits 24 tasks round-robin to a FIFO pool. Scans finish out of order, so a later task can start while two earlier scans of the same tenant are still running, and the third is correctly refused by the per-tenant limit of 2 (`JdbcScanRepository.java:39`; the live count of active scans is at :133-143, so there is no slot-release lag). Large scans vary most in latency, which is why it shows at 10/large; at concurrency 25 all 24 tasks start at once with at most 2 per tenant, so there are none. Refusals carry Retry-After 30 s, the latency clock restarts at the retried 202, and there were zero errors. NFR-09 allows refusals. A per-tenant in-flight cap in the harness is a P5b option.
- **Worker pool usage is not observed.** Only the API logs `db_pool_usage` (`PoolUsageReporter`), so OBS-22 cannot see worker pool saturation. Wiring it into the worker is a P5b item.
- **The new scheduler job `comply-derived-state-check` will get 401 or 403 in production** (`infra/terraform/modules/comply-stack/main.tf:319-341`). Nothing maps the scheduler identity to the operator tenant and the `DERIVED_STATE_CHECK` role, and there is still no OIDC verifier. This is the same gap as the drain and disposition jobs in section 6.2, so the daily DATA-42/OBS-24 check looks deployed but will not run.
- **The `images` job has never run on a real runner.** It cannot succeed until three repository variables exist: `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY`. Nothing was pushed or signed in this phase; `CiWorkflowTest` checks the job's text only. The login step departs from the plan's YAML by human ruling (section 4). One aggregate SBOM is attested to all three images, and actions are pinned to major tags, not SHAs.
- **The `comply-tenant-ref-key` secret is a prerequisite for the scan service account** (decision 15). The secret already exists for the API (P4a); Terraform now also grants the scan service account access and adds `COMPLY_TENANT_REF_KEY` to the worker's `env_from_sm`. The worker will not start without the secret, and the Terraform change is edited, not planned or applied.
- **The GCP monitoring aggregations are unverified until a `terraform plan` runs.** `ALIGN_PERCENTILE_99` with `REDUCE_MAX` on a DELTA distribution metric, and `denominator_filter` on a log-based metric, were mandated by the plan's brief and could not be checked locally. No `terraform` command was run in this phase.
- **The rehearsals ran against Testcontainers.** The deployed restore drill is DATA-43 (P5b).
- **`DeadLetterReplayIT` failed on its first run** (Task 8 Step 5). It failed only at the last assertion (outbox rows 1, expected 2) because `ScanSeeds.scan` does not write the acceptance outbox row. All earlier assertions (replay, push, COMPLETED, original is a no-op, audit) passed. The test now inserts the original outbox row itself and passes. A fixture gap, not a product defect.
- **Task 7 and Task 8 notes.** The plan's `-pl $module -am` with `spring-boot:build-image` would also hit non-boot library modules; fix round 1 now installs first and builds the image with `-pl <module>` and the `exec` classifier. Unverified on a real runner. The runbook states a few details that were not verified against code at first writing (the output cost default 2500, the error codes `SCAN_TERMINAL` and `SCAN_NOT_FOUND`); fix round 1 grep-verified every cited event, field and meter name.
- **The Terraform change for the scan worker, the derived-state scheduler job and the operations-monitoring module are edited text.** Nothing was planned or applied (no `terraform`, no `gcloud`, no GCP auth).

### 6.2 P4b carry-overs that remain open

Copied from `P4b-gate.md` section 5.

- **DATA-25 checks the ingestion copies by inventory only.** `normalization_run` and `normalized_unit` are checked against the purpose register and not against a runtime registry.
- **The reconciler reports and never writes.** `PublishedPointerReconciler` returns `Optional<Drift>`. The derived-state check added in this phase (DATA-42) reads the published pointer and source freshness on a schedule, but the reconciler and the evidence-bundle rebuild remain library calls with no runtime trigger.
- **The `comply_disposer` login is created by hand.** The operator creates the login, adds it to `data_disposer` and stores its password as the value of the Secret Manager secret `comply-db-disposer-credential`, before the first apply that includes that change.
- **The operator tenant self-deletion** is resolved (409 `OPERATOR_TENANT_NOT_DELETABLE`).
- **V10 was edited in place before any deploy.** Any local dev database that already applied V10 needs a Flyway clean.
- **The disposition failure metric was dropped.** A failed retention run shows only in the log and as 500 `RETENTION_FAILED`.
- **`IngestionJobIT` TF06 flake** (failed once under load in P4b, 25/25 alone). Cause not established.
- **Duplicated cost defaults in `ExplanationConfiguration` and `AiConfiguration`: CLOSED by decision 8** (one shared `CostModel` bean).
- **P4a carry-overs still open** (from `P4a-gate.md` section 5, as copied into `P4b-gate.md`): SEC-19 secret scan not run in an earlier phase (required before merge or first deployment); Vertex IAM and Terraform not written or applied; P3b decision 21 residual (`api_rw` can insert a forged `review_decision` row); the six `PROVISIONAL` facts (`hipaa.covered_entity`, `hipaa.business_associate`, `hipaa.entity_type`, `hipaa.workforce_size`, `nist.control_baseline`, `nist.system_in_scope`); the P3b-gate section 5.1 minors; and the P4a production gaps (drain and replay answer 401 in production with no OIDC verifier; the worker push authenticator returns 403; the `comply_relay` and worker logins are created by the operator; persistent `INTERNAL` failures redeliver until dead-lettered; no metrics export pipeline, so the outbox-age alert has no data and `phi` gauges are dropped; `end_to_end` is not accept-to-complete; a cancel race can leave a result on a cancelled scan; lazy expiry only; the ack deadline equals the estimate; the retry window is shorter than the stage lease). The thinking-token budget item was closed in P4b.
- **P4b section 5.4 deferred minors** stay as recorded in `P4b-gate.md`.
- Not changed by this phase: the Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) and the root `Readme.md`. `.github/workflows/ci.yml` is append-only (the `images` job: 58 lines added, 0 removed). The two `infra/terraform/env/*/.terraform.lock.hcl` changes and `.claude/settings.json` are the user's uncommitted work and are left unstaged.

### 6.3 Deferred minor findings from this phase

All items below are **open and carried over** unless marked fixed (final review triage, see 6.4), grouped by task (from the progress ledger).

- **Task 1.** Umbrella spec:137 Phase column text still says `P0..P5`. DEC-P2/P3-SPLIT order text ends `< P5` (historical). PROC-09 sits in P5a while launch follows P5b: ruled intended (PROC-09 means no self-declared readiness, met by the README; launch approval itself follows P5b).
- **Task 2.**
  - `ScanMeasurementIT` was written after the worker code, so it has no separate RED.
  - `PushController.deliveryAttempt` re-parses the body, and there is no test for an absent or below-1 value being clamped.
  - The one-argument `MicrometerWorkerTelemetry` constructor was removed (unrequested, harmless).
  - `LogCapture` reads `getFieldValue` reflectively.
  - `MeasurementFailureSignalTest` does not assert the WARN level.
- **Task 3.**
  - No IT shows `JdbcOutboxRelayRepository.publishOldest` reading `traceparent` back.
  - `TracingCommandPublisher` lacks a unit test (the no-overwrite and no-trace branches).
  - `ScanTraceCorrelationIT` is in package `runtime.api`, not `.observability` (disclosed).
  - Import ordering in `ScanConfiguration` and `PushController`; one long line.
- **Task 4.**
  - The `DERIVED_STATE_CHECK_FAILED` 500 path and the `derived_state_*` log events are untested.
  - The gauge keeps its last value when the check throws (brief semantics).
  - `ScanConfiguration` import order.
- **Task 5.**
  - `PoolUsageReporter` swallows a per-pool `RuntimeException` silently.
  - No test for the `PoolUsage.of` guards or `ObservabilityConfiguration.unwrapped`.
  - `ThrottleLoggingModelGatewayTest` package does not mirror `adapters.vertex`.
  - The GCP aggregation warning (above).
- **Task 6.** Duplicated owner and policy assertions and a possible NPE on null meta (brief-verbatim).
- **Task 7.** One aggregate SBOM attested to all three images; actions pinned to major tags, not SHAs; the SEC-22 test is substring-only.
- **Task 8.** Runbook citations (`RunbookTest` does not verify cited event or tile names): **fixed in the final review wave** (operations.md OBS-20, OBS-23 and replay text corrected; extending the test is carried over). Open: no RED run for the rollback scripts; `RunbookTest` does not verify cited event names; the schema snapshot ignores column ordinal.
- **Task 9.** The 2 `ADMISSION_LIMIT` refusals' explanation: **fixed in the final review wave** (section 6.1). Open: the "refusals > 20" check runs after a sleep; stderr diagnostics; `scans >= 20` is not tied to 24.
- **Task 10.** **Fixed in the final review wave:** the README legend and the `phase:P0` evidence text (was: the README legend says `Implemented` rows "passed its phase gate" but the test checks only register status; the `phase:P0` row's evidence says "P1 gate record" (the file is `P0-discovery.md`)).

### 6.4 Final review

The final whole-branch review (`5f94cf1..33e0820`, no Critical findings) found 3 Important and 5 Minor items and triaged the 35 deferred minors in 6.3: 3 fixed, 32 carried over. Fixed in the final review wave (documentation only): the admission-refusal explanation (6.1), the runbook citations (OBS-20 worker pool tile, OBS-23 worker retry, DLQ tenant id), the derived-state job's production auth gap (6.1), and the README legend and P0 evidence text.

Carried over as the review triaged them:

- Minor 4: `PushController.java:96-97` starts the span twice (harmless).
- Minor 5: a drained outbox row from before V11 has a null traceparent, so `TracingCommandPublisher` stamps the drain thread's current span on it (low impact).
- Minor 6: `ComplyMeterTagGuard.java:15` approves a `pool` tag key that no meter uses.
- Minor 8: `PoolUsageReporter` swallows exceptions without logging.
- The remaining 32 deferred minors in 6.3 (Tasks 1 to 9 other than the three fixed items): no behaviour risk, covered end to end or needing a `terraform plan`.
- P5b recommendations: a per-tenant in-flight cap in the load harness, `db_pool_usage` from the worker, and a `RunbookTest` check that every cited `jsonPayload.event` exists in main code.

## 7. DEC-CRED

Two leaked database passwords remain in git history and **must be rotated before the first deployment, and before any P5b work touches a deployed stack**:

- `.github/copilot-instructions.md:524`, SHA-256 prefix `42dd643193d2`, length 13.
- `Readme.md:213`, SHA-256 prefix `4da337632304`, length 13.

No value is printed, used or reproduced here, and neither was added to any allowlist or ignore file. Rotation is the human's action; this phase did nothing about it. Silence is not approval of the rotation either: it remains open until the human confirms it.

## 8. Gate build

Gate command (from the worktree root):

`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`

Result: **BUILD SUCCESS** on the first run, on 1862cdb (after the final-review fix wave). Total time 10:00 min, finished 2026-11-30T14:31:23-05:00, all 8 modules SUCCESS. 785 tests run: failures 0, errors 0, skipped 0. Surefire and failsafe summaries in reactor order (comply-core, comply-adapters, comply-observability, comply-api, comply-ingestion, comply-scan-worker, comply-traceability-check): 245; 132 and 140; 10; 17 and 103; 5 and 25; 8 and 19; 80 and 1 (`TraceabilityIT` in gate mode, covering the 22 P5a rows). The `prod profile refuses to start` stack trace in the log is the expected refusal asserted by `ApiSecurityIT` SEC01.

Before the final review, Task 11 ran the normal full build without the gate flag, and the focused `ReadmeTruthLabelsTest` run:

- `ReadmeTruthLabelsTest` focused run (`-pl comply-traceability-check -am test -Dtest=ReadmeTruthLabelsTest`): 2 tests, 0 failures, BUILD SUCCESS, after the 22 register rows and the two README cells changed.
- Normal full build (`clean verify -Dcomply.phase=P5a`, no gate flag): BUILD SUCCESS on the first run, total time 10:34 min, finished 2026-11-30T14:13:26-05:00, all 8 modules SUCCESS. Failures 0, errors 0, skipped 0 in every module. Surefire and failsafe summaries in reactor order (comply-core, comply-adapters, comply-observability, comply-api, comply-ingestion, comply-scan-worker, comply-traceability-check): 245; 132 and 140; 10; 17 and 103; 5 and 25; 8 and 19; 80 and 1 (`TraceabilityIT`). `LoadReportTest` ran 7 tests, all passing, on the regenerated report. Log: `/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/t11-full.log`. This build ran on the Task 11 tree before its commit; the gate build is still to run.

## PROC-08: Phase 5a approval

- **Approval.** The human approved Phase 5a on 2026-11-30 with "Yes approve". The record presented was at b49f5b8.
- **DEC-CRED.** Still open. The human has said they will rotate both leaked database passwords (§7) before the first deployment, and before any P5b work touches a deployed stack.
- **Not covered.** The approval does not cover the carry-overs in §6, including the scheduler 401/403 gap and the three repository variables `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY`. They stay open as recorded.

## DEC-CRED closure (2026-11-30)

- **Ruling.** The human confirmed that both values (`.github/copilot-instructions.md:524`, SHA-256 prefix `42dd643193d2`, length 13; `Readme.md:213`, prefix `4da337632304`, length 13) were used only for local work and are not live credentials. DEC-CRED is closed: no rotation is required.
- **Where they appear.** A history scan by hash found them only in those two markdown files. Commit 49a79e6 (2026-11-21) replaced both with placeholders on this branch. `origin/main` still shows both values until this branch merges; the human accepts that.
- **Unchanged.** Neither value was added to any allowlist or ignore file.
