# P4a gate evidence

Phase 4a, the scan path. Specs and plan: umbrella `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`, plan `docs/superpowers/plans/2026-11-28-phase-4a-scan-path.md`. Runbook: `docs/runbooks/scan-path.md`. Progress ledger: `.superpowers/sdd/2026-11-28-phase-4a-scan-path/progress.md`.

**Approval: pending.** This file is evidence for the phase gate (PROC-08). It is not an approval and does not claim one.

## 1. Scope

This gate covers the 84 register rows with Phase `P4a` in the umbrella spec. All 84 moved from `PLANNED` to `IMPLEMENTED` in Task 10. The `Verification` column was not changed. The 84 include six decision rows (DEC-AST, DEC-RELAY, DEC-LOCALE, DEC-P4-SPLIT, DEC-RELAY-ROLE, DEC-SCOPE-SEL). The decision rows near the top of the spec's decisions table carry no status column and are unchanged.

**DEC-P4-SPLIT.** Phase 4 is split into P4a (the scan path: context, scope, applicability engine, scan API, outbox relay, worker, evidence bundle, observability and the Pub/Sub topology) and P4b (explanations, disposition, 17 rows, as the register's DEC-P4-SPLIT text says). DEC-P4-SPLIT has verification kind `P`; it is cited here, and `RegisterRulesTest#DECP4SPLIT_PROC02_phaseFourSlicesOrderBetweenP3bAndP5` proves the phase order (P3b < P4a < P4b < P5, and the old `P4` is no longer a phase). The register text of DEC-P4-SPLIT says 81 rows; the register holds 84 P4a rows: 78 relabelled rows plus six decision rows (DEC-AST, DEC-RELAY, DEC-LOCALE, DEC-P4-SPLIT, DEC-RELAY-ROLE, DEC-SCOPE-SEL), not three (a Task 1 note, brief-mandated wording).

**The 17 P4b rows remain `PLANNED`** and are out of this gate: AGT-19, AGT-20, SCAN-22, INV-10, AC-10, SEC-06, DATA-14, DATA-15, DATA-25, DATA-26, DATA-28, DATA-29, INV-13, INV-14, TEST-13, TEST-14, AC-12. `grep -c "| P4b |.*| PLANNED |"` on the umbrella gives 17.

**Kind `C` rows.** Four P4a rows are verified by infrastructure checks and a mention here, not by a tagged method alone:
- GCP-03 (Pub/Sub push subscription and topic) and GCP-04 (dead-letter topic and `max_delivery_attempts`): `infra/terraform/modules/pubsub/main.tf`, checked by `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter`.
- OBS-12 (outbox publish counters and oldest-unpublished age, with its alert) and OBS-19 (alert policies for dead letters, oldest unacked age and unpublished outbox age): `infra/terraform/modules/comply-stack/main.tf`, checked by `InfraPolicyTest#OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox`. The API module also has an extra `ScanObservabilityIT#OBS12_outboxPublishCountersAndOldestUnpublishedAgeAreRecorded` test for the meters.

No `terraform plan` or `apply`, no `gcloud` and no GCP auth were run. The checks parse the HCL text.

Commits (`git log --oneline 5925df2..HEAD`, oldest first). The base `5925df2` is the commit before the P4a plan. Task 10 is the commit that carries this file ("Prove the P4a scan path end to end and record the gate evidence").

- 9798e80 Split Phase 4 into P4a and P4b and record the scan path decisions
- 636596f Add the V9 scan path schema, the outbox relay role and the scan database guards
- 8fc7c66 Make scan seeds advance the published pointer, pin the shared-table foreign keys and cover every scan transition
- d75e056 Add the Kleene predicate evaluator, regulation-prefix scope selection and result mapping
- 2b3aca1 Reject exceptions outside the root or an all operand and try values between numeric thresholds in the deciding-path search
- 9731b32 Add operating context and assessment scope versions with their API
- b61f662 Keep worker failure codes from tenants, refuse non-string values for string members and validate every created version
- 3cc4059 Accept scans with idempotency, deduplication, admission and a fast-path relay
- 8c89468 Make scan ports pure interfaces, count catalog rules by delta and log the relay event id
- 8bdbbce Drain the outbox on a relay pool, publish to Pub/Sub over REST and replay scans
- 336a335 Assert exact drain counts and the whole replayed payload and mark the drain with DATA-37
- dad494a Assemble shared evidence bundles keyed by catalog version and rule set
- 27d2ce7 Store evidence bundle bodies verbatim so a stored bundle reproduces its hash
- f2c555d Execute scans in the worker with leases, cancellation and transient and permanent failures
- d5a5642 Honour a cancel that beats the permanent-failure write and assert the concurrent-push result directly
- 2ef026e Add scan metrics, the Pub/Sub topology, the drain scheduler and scan alerts
- 1a1f976 Remove the Pub/Sub subscription dependency cycle and time the end-to-end scan stage
- Task 10: Prove the P4a scan path end to end and record the gate evidence

### Requirement map

Copied from the plan's requirement map and verified against the test tree: every `Class#method` below exists under `platform/*/src/test/java`. One row was corrected. **The plan names `ScanObservabilityIT#OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` for OBS-11 and OBS-13, but that test is `ScanWorkerObservabilityIT#OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` in `comply-scan-worker`.** Task 9 split the observability test into an API class (`ScanObservabilityIT`: OBS-09, OBS-10, and the extra `OBS12_...` test) and a worker class (`ScanWorkerObservabilityIT`: OBS-11, OBS-13). Both rows below carry the real location. SEC-08 and SCAN-23 are earlier rows (P1 and P3a) that gained tags in this phase, which strengthens their verification. The traceability matrix is regenerated by the build, lists the complete tagged set per row, and may name more tests than this table.

| ID | Task | Implements location | Verifying test(s) |
|---|---|---|---|
| DEC-P4-SPLIT (P) | 1, 10 | `Phase` | `RegisterRulesTest#DECP4SPLIT_PROC02_phaseFourSlicesOrderBetweenP3bAndP5`; mentioned in `P4a-gate.md` |
| DEC-RELAY-ROLE | 2, 6 | V9, `RelayPool`, `JdbcOutboxRelayRepository` | `OutboxRelayRoleIT#DECRELAYROLE_SEC03_theRelayRoleReadsEveryTenantsOutboxAndCanOnlySetPublishedAt`, `OutboxDrainIT#DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly`, `OutboxRelayRoleIT#DECRELAYROLE_theApiCanPublishItsOwnRowOnceAndNeverAnotherTenants` |
| DEC-SCOPE-SEL | 3, 4 | `ScopeSelection`, `AssessmentScopeVersion` | `ScopeSelectionTest#DECSCOPESEL_aLocatorIsSelectedByAnIncludedPrefixAndNoExcludedPrefix`, `ApplicabilityMapperTest#DECSCOPESEL_INV09_anUnselectedRuleIsOutOfScope` |
| DOM-02 | 4 | `ContextService`, `ScopeService` | `ContextScopeApiIT#DOM02_FR08_aTenantSuppliesContextAndSelectsScope` |
| FR-08 | 4 | `ContextController`, `ScopeController` | `ContextScopeApiIT#DOM02_FR08_aTenantSuppliesContextAndSelectsScope` |
| NG-10 | 4, 8 | `AssertionSource`, `ContextService` | `ContextServiceTest#NG10_CTX01_noAssertionSourceOrMethodDerivesFromAuthorityDocuments`, `ArchitectureTest#NG10_NG03_scanHasNoPathToIngestionNormalizationOrFetching` |
| DATA-12 | 4 | `ContextService` | `ContextServiceTest#DATA12_onlyFactsARuleOrNamedUseCaseNeedsAreAccepted` |
| DATA-13 | 2, 4 | V9, `ContextController` | `ContextScopeApiIT#DATA13_aChangeIsANewVersionAndThereIsNoPutOrPatch`, `ScanTablesIT#DATA13_contextAndScopeRowsCannotBeUpdatedOrDeleted` |
| DATA-31 | 4 | `ContextService`, `ContextRequest` | `ContextScopeApiIT#DATA31_CTX06_bodiesAreTypedBoundedAndRejectUnknownMembers` |
| CTX-01 | 4 | `ContextService` | `ContextServiceTest#NG10_CTX01_noAssertionSourceOrMethodDerivesFromAuthorityDocuments` |
| CTX-02 | 4 | `ContextService` | `ContextServiceTest#CTX02_aJurisdictionFactIsAcceptedOnlyWhenARulePredicateReadsIt` |
| CTX-03 | 4 | `AssessmentScopeVersion`, V9 | `ContextScopeApiIT#CTX03_scopeItemsAreStoredPinnedAndReturnedWithReasons` |
| CTX-04 | 4 | `FactAssertion` | `ContextServiceTest#CTX04_everyAssertionNamesItsFactDefinitionAndVersion` |
| CTX-05 | 4 | `FactAssertion`, V9 | `ContextServiceTest#CTX05_anEvidenceReferenceIsAUriShapedIdNeverABody` |
| CTX-06 | 4 | `ContextRequest`, `openapi/scan.yaml` | `ContextScopeApiIT#DATA31_CTX06_bodiesAreTypedBoundedAndRejectUnknownMembers` |
| CTX-07 | 4 | `ContextController` | `ContextScopeApiIT#CTX07_clientLocationHeadersNeverBecomeFacts` |
| DOM-03 | 3 | `PredicateEvaluator`, `ApplicabilityMapper` | `ApplicabilityMapperTest#DOM03_AC09_theEngineJoinsContextScopeAndRules` |
| FR-11 | 3, 8 | `PredicateEvaluator`, `ScanExecution` | `PredicateEvaluatorTest#FR11_INV08_aTraceRecordsEveryNodeItsValueAndTheFactsItRead`, `ScanExecutionTest#FR11_SCAN19_resultsKeepMatchedMissingFactsEvidenceAndTraces` |
| INV-08 | 3 | `PredicateEvaluator` | `PredicateEvaluatorTest#FR11_INV08_aTraceRecordsEveryNodeItsValueAndTheFactsItRead` |
| INV-09 | 3 | `ApplicabilityMapper` | `ApplicabilityMapperTest#INV09_SCAN18_missingFactsGiveRequiresMoreInformationOrPotentiallyApplicable` |
| SCAN-18 | 3 | `ApplicabilityStatus` | `ApplicabilityMapperTest#INV09_SCAN18_missingFactsGiveRequiresMoreInformationOrPotentiallyApplicable`, `ApplicabilityMapperTest#SCAN18_theSixResultValuesAreTheOnlyValues` |
| SCAN-19 | 3, 8 | `RuleOutcome` | `ApplicabilityMapperTest#SCAN19_matchedAndUnmatchedPredicatesAreListedByNodePath`, `ScanExecutionTest#FR11_SCAN19_resultsKeepMatchedMissingFactsEvidenceAndTraces` |
| SCAN-20 | 3 | `RuleOutcome` | `ApplicabilityMapperTest#SCAN20_everyOutcomeCarriesEvaluatedAtAndEngineVersion` |
| SCAN-21 | 3 | `ReviewStatus`, `ApplicabilityMapper` | `ApplicabilityMapperTest#SCAN21_uncertainOrProvisionalResultsNeedHumanReview` |
| TEST-03 | 3, 5 | `PredicateEvaluator`, `ScanFingerprint` | `PredicateEvaluatorPropertyTest#TEST03_evaluationIsDeterministicAndKleeneLawsHold`, `PredicateEvaluatorPropertyTest#TEST03_assertingAMissingFactNeverFlipsAKnownRoot`, `ScanFingerprintTest#TEST03_ING21_theFingerprintIsStableUnderReordering` |
| AC-09 | 3 | `ApplicabilityMapper` | `ApplicabilityMapperTest#DOM03_AC09_theEngineJoinsContextScopeAndRules` |
| DEC-AST | 3 | `PredicateEvaluator` | `PredicateEvaluatorTest#DECAST_everyNodeFollowsTheKleeneTable` |
| FR-09 | 5 | `ScanAcceptance`, `ScanController` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| FR-10 | 5 | `PinnedVersions`, V9 | `ScanApiIT#FR10_INV04_aScanPinsEveryVersion` |
| NFR-05 | 5 | `ScanAcceptance` | `ScanApiIT#NFR05_ARCH19_aFailingPublisherStillLeavesTheScanAndOutboxRowCommitted` |
| NFR-06 | 10 | `ScanExecution` | `ScanEndToEndIT#TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` |
| ARCH-19 | 5 | `ScanAcceptance` | `ScanApiIT#NFR05_ARCH19_aFailingPublisherStillLeavesTheScanAndOutboxRowCommitted` |
| INV-02 | 5 | `JdbcPublishedRulesetReader`, V9 | `ScanApiIT#INV02_SCAN10_aScanPinsTheCurrentPublishedVersionsOrIsRefused`, `ScanTablesIT#INV02_aScanCannotReferenceAnUnpublishedRuleset` |
| INV-04 | 5 | `PinnedVersions` | `ScanApiIT#FR10_INV04_aScanPinsEveryVersion` |
| ING-21 | 5 | `ScanFingerprint` | `ScanFingerprintTest#TEST03_ING21_theFingerprintIsStableUnderReordering`, `ScanFingerprintTest#ING21_ING22_everyInputChangesTheFingerprint` |
| ING-22 | 5 | `ScanFingerprint`, `ScanAcceptance` | `ScanFingerprintTest#ING21_ING22_everyInputChangesTheFingerprint`, `ScanApiIT#AC08_ING22_aMatchingRequestIsDeduplicatedAndAnyChangedInputIsNot` |
| SCAN-01 | 5 | `ScanController`, `ScanAcceptance` | `ScanApiIT#SCAN01_SCAN12_idempotencyKeyIsRequiredAndReplaysOrRefuses` |
| SCAN-02 | 5 | `ScanController` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| SCAN-03 | 5 | `ScanAccepted` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| SCAN-04 | 5 | `ScanController`, `ScanReads` | `ScanApiIT#SCAN04_SCAN05_statusAndResultReadsFollowTheAcknowledgmentContract` |
| SCAN-05 | 5 | `ScanController`, `ScanReads` | `ScanApiIT#SCAN04_SCAN05_statusAndResultReadsFollowTheAcknowledgmentContract` |
| SCAN-08 | 5 | `ScanController` | `ScanApiIT#SCAN08_aTenantIdInTheBodyIsRefusedAndTheTenantComesFromThePrincipal` |
| SCAN-09 | 5 | `ScanAcceptance` | `ScanApiIT#SCAN09_contextAndScopeMustBelongToTheTenantAndToEachOther` |
| SCAN-10 | 5 | `ScanAcceptance` | `ScanApiIT#INV02_SCAN10_aScanPinsTheCurrentPublishedVersionsOrIsRefused` |
| SCAN-11 | 5 | `ScanFingerprint` | `ScanFingerprintTest#SCAN11_theFingerprintIsSha256OverTheCanonicalInputs` |
| SCAN-12 | 5 | `ScanAcceptance` | `ScanApiIT#SCAN01_SCAN12_idempotencyKeyIsRequiredAndReplaysOrRefuses`, `ScanAdmissionIT#REL11_SCAN12_admissionStopsAtTwoPerTenantAndTwentyFiveGlobally` |
| SCAN-13 | 5 | `ScanAcceptance`, `JdbcScanRepository` | `ScanApiIT#SCAN13_theScanAndItsOutboxEventAreInsertedInOneTransaction` |
| REL-11 | 2, 5 | V9, `ScanAcceptance` | `ScanAdmissionIT#REL11_SCAN12_admissionStopsAtTwoPerTenantAndTwentyFiveGlobally`, `ScanTablesIT#REL11_theAdmissionCounterFollowsScanStatusAndApiCannotWriteIt` |
| AC-07 | 5 | `ScanAcceptance` | `ScanApiIT#FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId` |
| AC-08 | 5 | `ScanAcceptance` | `ScanApiIT#AC08_ING22_aMatchingRequestIsDeduplicatedAndAnyChangedInputIsNot` |
| AC-11 | 10 | `ScanExecution` | `ScanEndToEndIT#TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` |
| NFR-04 | 6, 8 | `OutboxRelay`, `ScanExecution` | `OutboxDrainIT#NFR04_INV16_aRowPublishedTwiceIsHarmless` |
| DATA-37 | 5, 6 | `ScanAcceptance`, `OutboxRelay` | `OutboxDrainIT#DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly` |
| DEC-RELAY | 5, 6 | `ScanAcceptance` (fast path), `OutboxRelay`, `OutboxDrainController` | `OutboxRelayTest#DECRELAY_SCAN14_theFastPathPublishesAndMarksTheRow`, `OutboxDrainIT#DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly` |
| DATA-38 | 5, 6 | `ScanRequestedV1Codec` | `ScanRequestedCompatibilityTest#DATA38_TEST12_consumersReadPreviousAndNextMinorVersionsAndRefuseAnUnknownMajor` |
| GCP-03 (C) | 9 | `infra/terraform/modules/pubsub/main.tf` | `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` |
| GCP-04 (C) | 9 | `infra/terraform/modules/pubsub/main.tf` | `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` |
| SCAN-14 | 5, 6 | `OutboxRelay`, `PubSubRestPublisher` | `PubSubRestPublisherTest#SCAN14_publishPostsTheBase64MessageWithABearerToLocalhostOnly`, `OutboxRelayTest#DECRELAY_SCAN14_theFastPathPublishesAndMarksTheRow` |
| REL-06 | 6, 8, 9 | `PushController`, `AdminScanController`, `modules/pubsub` | `PushControllerIT#REL06_aPoisonMessageIsRefusedWith400AndNeverActedOn`, `ScanReplayIT#REL06_SCAN23_replayWritesAFreshOutboxRowForANonTerminalScanAndIsAudited`, `InfraPolicyTest#GCP03_GCP04_REL06_pubsubTopologyHasPushRetryAndDeadLetter` |
| TEST-12 | 5, 6 | `ScanRequestedV1Codec` | `ScanRequestedCompatibilityTest#DATA38_TEST12_consumersReadPreviousAndNextMinorVersionsAndRefuseAnUnknownMajor`, `ScanRequestedCompatibilityTest#TEST12_mixedVersionProducerAndConsumerRoundTrip` |
| SCAN-06 | 5, 8 | `ScanController`, `ScanExecution` | `ScanApiIT#SCAN06_cancelMovesANonTerminalScanToCancelRequested`, `ScanWorkerIdempotencyIT#SCAN06_SCAN16_aCancelRequestedMidScanEndsCancelled` |
| SCAN-15 | 2, 5 | `ScanState`, `Scan`, V9 | `ScanStateTest#SCAN15_SCAN17_everyLegalMoveIsAllowedAndEveryOtherThrows`, `ScanTablesIT#SCAN15_theDatabaseRefusesIllegalMovesAndStaleVersions` |
| SCAN-16 | 8 | `ScanExecution` | `ScanWorkerIdempotencyIT#SCAN06_SCAN16_aCancelRequestedMidScanEndsCancelled`, `ScanExecutionTest#SCAN16_aRedeliveryObservesTheCurrentStateAndResumesOrExits` |
| SCAN-17 | 5 | `ScanState` | `ScanStateTest#SCAN15_SCAN17_everyLegalMoveIsAllowedAndEveryOtherThrows` |
| REL-10 | 8 | `PushController`, worker `application.yaml` | `PushControllerIT#REL10_TF09_oneScanPerRequestAndGracefulShutdownIsConfigured` |
| INV-16 | 6, 8 | `OutboxRelay`, `ScanExecution` | `OutboxDrainIT#NFR04_INV16_aRowPublishedTwiceIsHarmless` |
| NG-03 | 8 | `ScanExecution` | `ArchitectureTest#NG10_NG03_scanHasNoPathToIngestionNormalizationOrFetching` |
| TF-09 | 8 | worker `application.yaml`, `PushController` | `PushControllerIT#REL10_TF09_oneScanPerRequestAndGracefulShutdownIsConfigured` |
| TEST-07 | 6, 8 | `ScanExecution`, `OutboxRelay`, `ScanAcceptance` | `ScanWorkerIdempotencyIT#NFR04_TEST07_INV16_duplicateAndOutOfOrderDeliveriesAreSafe`, `OutboxDrainIT#TEST07_repeatedDrainsPublishEachRowOnce` |
| TEST-08 | 6, 8 | `ScanExecution`, `PubSubRestPublisher` | `ScanWorkerFailureIT#TEST08_databaseInterruptionIsTransientAndResumes`, `ScanWorkerFailureIT#TEST08_aMissingPinnedVersionIsPermanent`, `PubSubRestPublisherTest#TEST08_timeouts429And5xxFailWithoutRetryInTheAdapter` |
| ING-20 | 7 | `EvidenceAssembler`, `JdbcEvidenceBundleStore` | `EvidenceAssemblerTest#ING20_DECLOCALE_aBundleIsReusedForTheSameCatalogVersionAndRuleSet` |
| DATA-22 | 7 | `EvidenceAssembler` | `EvidenceAssemblerTest#DATA22_theResultKeepsLocatorsAndABundleHashThatARebuildReproduces` |
| NFR-07 | 2, 7 | V9, `JdbcEvidenceBundleStore` | `JdbcEvidenceBundleStoreIT#NFR07_ARCH20_bundlesHoldNoTenantDataAndPurgeDeletesNothing`, `ScanTablesIT#NFR07_ARCH20_theEvidenceBundleTableHasNoTenantColumn` |
| ARCH-20 | 2, 7 | V9, `EvidenceBundle` | `JdbcEvidenceBundleStoreIT#NFR07_ARCH20_bundlesHoldNoTenantDataAndPurgeDeletesNothing`, `ScanTablesIT#NFR07_ARCH20_theEvidenceBundleTableHasNoTenantColumn` |
| DEC-LOCALE | 7 | `EvidenceBundle` | `EvidenceAssemblerTest#ING20_DECLOCALE_aBundleIsReusedForTheSameCatalogVersionAndRuleSet` |
| SEC-05 | 9 | `modules/comply-stack/main.tf` (no tenant bucket or grant) | `ArchitectureTest#SEC05_scanContextAndScopeNeverReachTheObjectStore`, `InfraPolicyTest#SEC05_noTenantBucketOrTenantPrefixGrantExists` |
| OBS-09 | 9 | `MicrometerScanTelemetry` | `ScanObservabilityIT#OBS09_OBS10_acceptRejectDedupAndActiveCountsAreRecorded` |
| OBS-10 | 9 | `MicrometerScanTelemetry` | `ScanObservabilityIT#OBS09_OBS10_acceptRejectDedupAndActiveCountsAreRecorded` |
| OBS-11 | 9 | `MicrometerWorkerTelemetry` | `ScanWorkerObservabilityIT#OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` |
| OBS-12 (C) | 9 | `MicrometerScanTelemetry`, `modules/comply-stack/main.tf` | `InfraPolicyTest#OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox` |
| OBS-13 | 9 | `MicrometerWorkerTelemetry` | `ScanWorkerObservabilityIT#OBS11_OBS13_stageLatencyAndResultDistributionsArePublished` |
| OBS-19 (C) | 9 | `modules/comply-stack/main.tf` | `InfraPolicyTest#OBS12_OBS19_alertsCoverDlqUnackedAgeAndUnpublishedOutbox` |
| AC-15 | 2, 10 | V9, `ScanController` | `ScanCrossTenantIT#AC15_SEC08_everyScanTableAndEndpointIsTenantIsolated`, `ScanTablesIT#AC15_SEC08_otherTenantsRowsAreInvisibleInEveryNewTable` |
| TEST-09 | 10 | `ScanEndToEndIT` | `ScanEndToEndIT#TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced` |

## 2. PROC-04: changed assertions

Rule: never remove or loosen a test assertion. Below is every existing test file modified since `5925df2` (checked with `git diff -U0 5925df2 HEAD` over `platform/*/src/test`) whose assertions or fixtures changed, with the old and new form and why the change is not weaker. Line numbers are approximate to the file as it stands. Tests created in P4a and changed later in P4a are in 2.3.

### 2.1 Forced by the phase split and the schema

1. **`RegisterRulesTest` (~L86).**
   - Old: `assertThat(Phase.rank("P3b")).isLessThan(Phase.rank("P4"))`.
   - New: `isLessThan(Phase.rank("P4a"))`.
   - Why not weaker: `P4` no longer exists (DEC-P4-SPLIT), and the same ordering is asserted against the first P4 slice. The new tests in the same file assert that `rank("P4")` throws, that P4a < P4b < P5, and that `P4c` and `P4a+` throw. Plan item 13; commit 9798e80.
2. **`CoreRecordsPresenceTest` (~L21).**
   - Old: `Scan` expected in phase `"P4"`.
   - New: `"P4a"`.
   - Why not weaker: the same record is required, only the phase label follows the split. Commit 9798e80.
3. **`SchemaIT` (comply-adapters, `adapters/jdbc`).**
   - `SHARED_TABLES` (~L31) gains `scan_admission` and `evidence_bundle`; `GROUP_ROLES` (~L33) gains `outbox_relay`; the migrations list (~L82) goes from `"1".."8"` to `"1".."9"`; the role-attribute SQL lists (~L184, ~L191, ~L195) gain `outbox_relay`. Each is a list that grows with the schema, so the assertions get more demanding, not less.
   - `ARCH23_SEC03_INV05` (~L134-175). Old: every tenant table has `hasSize(1)` policies. New: `hasSize(1)` applies to the `{public}` policies of each tenant table, which must be named `tenant_isolation` with the canonical expression for `USING` and `WITH CHECK` (unchanged); and `outbox_event` additionally has exactly two role-scoped policies, `relay_read` (SELECT, `{outbox_relay}`, qual `true`) and `relay_publish` (UPDATE, `{outbox_relay}`, qual `true`). No other table may have a non-`public` policy. Plan decision 7 (human, Gate B). Why not weaker: the policy-name pin and the exact-set check on the relay policies are new assertions, and the canonical predicate check is unchanged.
   - `SEC02_INV05` (~L91-119). Old: every primary, unique and foreign key of a tenant table contains `tenant_id`. New: the same, except the foreign keys from tenant tables to non-tenant tables that V9 requires, which must be exactly (`containsExactlyInAnyOrder`) these four: `scan(catalog_version_id)` to `catalog_version`; `scan(ruleset_version_id)` to `ruleset_version`; `fact_assertion(fact_id, fact_version)` to `fact_definition`; `applicability_result(rule_id)` to `catalog_rule`. This is a narrowing of the old rule, so it is a PROC-04 item raised by the Task 2 implementer and ruled by the human: **"Exempt an exact list"** (an open-ended exemption was refused; the exact list was pinned). Why not weaker: every other key, including a tenant table's reference to another tenant table, must still contain `tenant_id`, and a fifth exempt key fails the test. `KeyConstraint` gained a `referenced` column to express this.
4. **`PostgresTestDatabase.GROUP_ROLES` (~L19)** gains `outbox_relay`. A list that grows.
5. **`ApiInfoIT` (~L54) and `ApiRuntimeIT` (~L119):** `schemaVersion` `"8"` becomes `"9"`. Follows V9.
6. **`PurposeRegisterIT` (~L241), the test copy of the permitted log keys.** Gains `rule_count`, `active_tenant`, `active_global`, `published_count` and, by human ruling, `event_id`. The vocabulary of allowed keys is widened to the keys the scan path logs; no key was removed, and every log line is still checked against the allow-list (OBS-03, SEC-01). Note the parked minor that the test hand-copies the list.
7. **`AdminAiProposalApiIT` (~L71, L83, L108).** Old: the absolute `catalog_rule` count after a rejected proposal `isZero()` and after an accepted one `isEqualTo(1)`. New: `long rulesBefore = SEEDS.count("catalog_rule");` then `isEqualTo(rulesBefore)` and `isEqualTo(rulesBefore + 1)`. Human ruling: **"Delta count"**. Reason: the absolute count fails in the full build, because the new `ScanSeeds` and `ContextScopeApiIT` publish rules into the shared database before this class runs. Why not weaker: it asserts the same effects (a reject adds no rule; an accept adds exactly one) as differences, so it is independent of IT order.
8. **`InfraPolicyTest.connectionBudget` (~L74).** The sum gains `+ apiInstances * relayPoolSize()`, with a new helper `relayPoolSize()` (~L107). The `<= 50` assertion is unchanged. The sum grows, so the check is stricter (prod 48, dev 21 connections of 50). Plan decisions 13 and 14.

### 2.2 Exact lists that grow

`SHARED_TABLES`, `GROUP_ROLES` and the migrations list in 2.1 item 3 are exact-content assertions that must grow with the schema. Their growth is recorded here as plan decision 7 and 13 required.

### 2.3 Tests created in P4a and changed within P4a

These did not exist at `5925df2`, so they are additions to the baseline; each in-phase change is listed because it altered an assertion.

- `OutboxDrainIT`: `>= 2` became `== 2` and `>= 3` became `== 3` (Task 6 review; a tightening to exact counts).
- `ScanWorkerObservabilityIT`: the delivery loop bound `i < 3` became `i < stages.size()` (a strengthening, so every stage is covered).
- `InfraPolicyTest#GCP03_GCP04_REL06_...` gained a `depends_on` assertion (Task 9 cycle fix).
- `ScanWorkerIdempotencyIT`: the race outcomes are asserted before the settling push, and the concurrent-push result is asserted directly (d5a5642).
- `PredicateEvaluatorPropertyTest`: the generator was constrained to legal exception placement (human ruling "Reject misplaced"). That is a change to input generation, not an assertion; the properties are unchanged.
- Additions only, no assertion changed: `ScanFakes`, `ScanSeeds` (`withUnits`, `readableContext`, `readableScope`, `retireActiveScans`, advancing the published pointer), `ArchitectureTest` (new `NG10_NG03` and `SEC05` rules), `PredicateTypeCheckTest` (new `DECAST_anExceptionIsLegalOnlyAtTheRootOrDirectlyUnderAll`), and `ScanAdmissionIT` (backdating inside one transaction).
- `ScanApiIT#SCAN08...` also asserts the problem type `urn:comply:problem:tenant-in-body` (a stronger assertion; see section 4).
- `ScanTablesIT` SCAN-15 coverage grew from 12 to 28 legal chains plus a loop over the pinned columns (Task 2 review: "every legal move" and not only the fingerprint column).
- `OutboxRelayTest`: the fixture constructor changed in 8bdbbce. Constructor signature only; no assertion changed.
- `ScanReplayIT`: the replayed payload is asserted whole (336a335). An addition; no assertion removed or loosened.

### 2.3a Final fix wave (after the whole-branch review)

All additions; no assertion was removed or loosened. Human rulings of 2026-11-29: the expiry scope extension and the dedup exclusion set (section 3, human amendments).

- `ScanStateTest#SCAN15_aWorkingScanIsAbandonedOnlyPastBothTheExpiryAndTheLeaseAndACancelIsStaleOnlyPastTheLease` (new). `Scan.abandonedAt` is false one tick before the expiry or the lease, true at either bound once both are reached, true for each of the four working states, false while the stage lease is renewed by `takeOver`, and false for every non-working state. `Scan.staleCancelAt` is false before the lease lapses, true at it, and false for every state other than CANCEL_REQUESTED.
- `ScanReadsTest` (new class, four tests, tags SCAN-04 and SCAN-15):
  - a working scan past the expiry and the lease reads as EXPIRED; two writes, FAILED_RETRYABLE (with `resumeStatus` EVALUATING) then EXPIRED, at versions v+1 and v+2; the stored row is EXPIRED;
  - a working scan inside the lease, and one inside the expiry, are returned unchanged and nothing is written;
  - a CANCEL_REQUESTED scan past the lease reads as CANCELLED (one write);
  - a CANCEL_REQUESTED scan inside the lease is returned unchanged and nothing is written.
- `ScanExecutionTest#SCAN15_SCAN16_aWorkingScanPastBothTheExpiryAndTheLeaseExpiresInsteadOfBeingTakenOver` (new). Past both: EXPIRED, moves FAILED_RETRYABLE then EXPIRED, no result, no rule read. Past the expiry inside the lease: LEASE_HELD, no write, row unchanged. Inside the expiry past the lease: PROCESSED, and no EXPIRED or FAILED_RETRYABLE move. A cancel that lands before the first expiry write: CANCELLED through the lost-write path, one move.
- `ScanExecutionTest#SCAN15_SCAN16_aCancelRequestedScanIsCancelledOnDeliveryWhetherOrNotItsLeaseHasLapsed` (new). The delivery path is unchanged by the wave, so this test was green on arrival and pins it.
- `ScanExecutionTest.RecordingScans` gained a `beforeUpdate` hook. A fixture change only; no assertion changed.
- `ScanAdmissionIT#REL11_SCAN12_aWorkingScanPastBothTheExpiryAndTheLeaseFreesItsSlotOnTheNextAccept` (new). Past the expiry but with a one-minute-old status change, the accept is still refused (429) and the scan stays EVALUATING; past both (ten minutes), the next accept is 202, the stuck scan is EXPIRED with `resume_status` null, the other scan is not EXPIRED, and the global counter is 2. A `setClocks` helper (trigger disabled for one transaction, as `backdate` does) and `statusOf` were added.
- `ScanAdmissionIT#REL11_SCAN12_aCancelRequestNobodyFinishedIsCancelledByTheNextAcceptAfterTheLease` (new). A fresh CANCEL_REQUESTED scan keeps its slot (429, still CANCEL_REQUESTED); ten minutes on, the next accept is 202, the scan is CANCELLED and the counter is 2.
- `ScanApiIT#AC08_ING22_aCancelRequestedScanIsNotDeduplicatedAgainstAResubmission` (new). After a cancel, the same inputs under a new key give 202, a different scan id, `deduplicated` false, a valid `ScanAccepted`, and two stored scans.
- `ScanEndToEndIT`: a new assertion that the content hash recomputed from the newer ruleset differs from the stored one. The recompute lambda moved verbatim into a private `recompute` helper, so the existing `recomputed == storedContentHash` assertion is unchanged.
- Production changes: `Scan.abandonedAt` and `Scan.staleCancelAt` applied in `ScanReads.status`, `ScanExecution.Run.execute` and the accept-time SQL of `JdbcScanRepository` (`AcceptCommand` gained `stageLease`); the dedup query also excludes CANCEL_REQUESTED. `Scan.expiredAt` is unchanged. No migration: V9 already allows working to FAILED_RETRYABLE (with `resume_status`), FAILED_RETRYABLE to EXPIRED and CANCEL_REQUESTED to CANCELLED, `api_rw` can update the columns written, and no unique index covers the fingerprint.

- Lost-update retry (human ruling of 2026-11-29, section 4). No existing assertion expected `DUPLICATE` for a lost write on a scan that could still run (the `DUPLICATE` assertions in `ScanExecutionTest` are for scans already terminal, with no lost write), so none changed. New in `ScanExecutionTest`, all tagged SCAN-16:
  - `SCAN16_aScanTheRelayQueuedFirstIsRunAgainFromTheFreshRowAndCompletesOnce`: the relay moves ACCEPTED to QUEUED before the worker's first write; the delivery is PROCESSED, the scan COMPLETED, moves EVALUATING, RETRIEVING_EVIDENCE, PERSISTING, COMPLETED, exactly one result, one result counted, no stage counted twice, no failure.
  - `SCAN16_aWriteLostEveryTimeOnARunnableScanAsksForRedeliveryAndLeavesItRunnable`: another writer wins every compare-and-set and leaves the lease lapsed; the delivery makes three passes and answers TRANSIENT (503), writes nothing, stores no result, counts no stage or failure; the next delivery, with the other writer gone, takes the scan over and completes it.
  - `SCAN16_aLostWriteWhileAnotherDeliveryHoldsTheLeaseOrTheScanIsTerminalIsStillADuplicate`: a live lease held by another delivery gives DUPLICATE with no write, no result and no rule read; a scan that went terminal gives DUPLICATE with no write and no result.
  - The `RecordingScans` fixture gained `beforeEveryUpdate` (a hook that runs before every write); the existing one-shot `beforeUpdate` is unchanged.

### 2.4 Not a changed assertion

- The Task 10 tests `ScanEndToEndIT` and `ScanCrossTenantIT` are new.
- `RegisterRulesTest` and `CoreRecordsPresenceTest` were changed in 9798e80, before any P4a code existed.
- No assertion was removed in P4a. Two were relaxed, both in 2.1 item 3: `SEC02_INV05` (the exemption for four foreign keys to non-tenant tables, which the human narrowed to an exact list) and `ARCH23_SEC03_INV05` (`outbox_event` may carry two extra role-scoped policies, `relay_read` and `relay_publish`, plan decision 7). Nothing else was loosened.

## 3. Decisions

Gate B decisions 1-23 (plan `docs/superpowers/plans/2026-11-28-phase-4a-scan-path.md`, "Spec corrections and decisions for Gate B"). Items 1-13 were human decisions at Gate B; 14-23 were corrections the plan made. All 23 are implemented as written except where an amendment is listed below the table.

| # | Decision | Ruling and where it is implemented |
|---|---|---|
| 1 | Exception nodes are neutral in the body | Human, Gate B. An `exception` evaluates to TRUE, records `unless`; effective value is `body AND NOT (unless1 OR ... OR unlessN)` in Kleene logic. `PredicateEvaluator`. **Amended, see below.** |
| 2 | The deciding-path algorithm | Human, Gate B. Candidate values per leaf kind; `REQUIRES_MORE_INFORMATION` when UNKNOWN and every missing fact is on the deciding path, else `POTENTIALLY_APPLICABLE`. `ApplicabilityMapper`. **Amended, see below.** |
| 3 | `FactValue` has three states | Human, Gate B. `Known`, `Unknown`, `Absent`, plus a missing key. `FactValue`, `PredicateEvaluator`. |
| 4 | `ScanRequested v1.tenantRef` is the opaque tenant UUID | Human, Gate B. `ScanRequestedV1Codec`; logs keep the HMAC `tenant_ref`. |
| 5 | Drain and replay authorization | Human, Gate B. Operator-tenant principal with `OUTBOX_RELAY` (drain) or `SCAN_OPERATOR` (replay), else 403 `NOT_OPERATOR`. `OutboxDrainController`, `AdminScanController`, `OperatorTargetAuthenticator`. Production gap 5.1 item 1. |
| 6 | The worker binds the tenant through `ScanCommandAuthenticator` | Human, Gate B. `adapters.identity.ScanCommandAuthenticator`, called only after the push authenticated and the message decoded. `SEC01_INV07` unchanged. |
| 7 | `SchemaIT` policy assertion | Human, Gate B. See 2.1 item 3. V9 `relay_read` and `relay_publish`. |
| 8 | Admission lock is an advisory lock | Human, Gate B. `pg_advisory_xact_lock(7400401)`; `api_rw` has SELECT only on `scan_admission`. V9. |
| 9 | Each assertion's fact must be needed (DATA-12) | Human, Gate B. `FACT_UNDEFINED`, `FACT_NOT_REQUIRED`, `FACT_VALUE_INVALID`. `ContextService`. |
| 10 | The end-to-end test lives in `comply-scan-worker` | Human, Gate B. `ScanEndToEndIT` starts both applications on one PostgreSQL container; `comply-api` has a `test-jar` execution. |
| 11 | Resuming after `FAILED_RETRYABLE` | Human, Gate B. `scan.resume_status`; trigger allows the three exits. V9, `ScanState`. |
| 12 | Plan depth | Human, Gate B. Procedural; no code effect. |
| 13 | PROC-04 list | Human, Gate B. Section 2 is the final list. |
| 14 | Connection budget | Correction. 48 prod, 21 dev (of 50). `InfraPolicyTest`. |
| 15 | Per-tenant active scans without a tenant tag | Correction. `comply.scan.tenant_active` summary; admission log line carries `tenant_ref`, `active_tenant`, `active_global`. |
| 16 | `evidence_bundle` `DerivedCopy` | Correction. `invalidate` and `rebuild` implemented and tested; nothing calls `invalidate` in P4a (no withdrawal flow); `purge` deletes nothing. |
| 17 | Explanation is off in P4a | Correction. `RETRIEVING_EVIDENCE` goes to `PERSISTING`; model, prompt and classifier versions stored as NULL. |
| 18 | `CUR02` already allows `adapters.fetch` | Correction. `PubSubRestPublisher` needs no ArchUnit change. |
| 19 | Global lazy-expiry sweep deferred | Correction. Needs a cross-tenant role; with the stale-scan alert, deferred to P5. Expiry runs per tenant at acceptance and in the worker. |
| 20 | `outbox_event` publish guard | Correction. `BEFORE UPDATE` trigger permits only `published_at` NULL to a timestamp. V9, `OutboxRelayRoleIT`. |
| 21 | `FAILED_RETRYABLE` to `EXPIRED` is allowed | Correction. V9, `ScanState`. Adds a third expiry source to the umbrella section 6.3 table. |
| 22 | One assertion per fact per context version | Correction. `UNIQUE (tenant_id, context_version_id, fact_id)`. V9. |
| 23 | TEST-08 "model invalid JSON" | Correction. **TEST-08 note:** the P4a scan path calls no model (decision 17), so the "model invalid JSON" case of TEST-08 is not exercised by P4a tests. It stays covered by the P3b agent tests (`VertexModelGatewayTest`, `ProposalAgentTest`). P4a covers the database interruption, timeout, 429 and 5xx, and missing-version cases (`ScanWorkerFailureIT`, `PubSubRestPublisherTest`). |

### Human amendments made during execution

- **Decision 1 amended, "Reject misplaced"** (human, 2026-11-28, Task 3 review). The plan's neutral-exception rule corrupts the body if an exception sits under `any` or `not`. `PredicateTypeCheck` now rejects an `exception` node unless it is the root or a direct operand of `all`, with the finding kind `PredicateFinding.Kind.MISPLACED_EXCEPTION`; the evaluator also refuses a misplaced exception (the scan fails `SCAN_RULE_INVALID`). Commit 2b3aca1. Test: `PredicateTypeCheckTest#DECAST_anExceptionIsLegalOnlyAtTheRootOrDirectlyUnderAll`. Not enforced by `predicate.schema.json` or the codec (parked minor).
- **Decision 2 amended, "Add midpoints"** (human, 2026-11-28, Task 3 review). The candidate values in the deciding-path search missed values strictly between two numeric thresholds. The search now also tries values between the numeric thresholds used by the leaves that read the fact. Commit 2b3aca1.
- **`SEC02_INV05`, "Exempt an exact list"** (human; section 2.1 item 3).
- **`AdminAiProposalApiIT`, "Delta count"** (human; section 2.1 item 7).
- **`event_id` as a log key** (human, Task 5 review): registered as a permitted key (section 2.1 item 6).
- **`SCAN08` problem type** (human, Task 4 review): the tenant-in-body problem type is the URN `urn:comply:problem:tenant-in-body`, consistent with the other scan problems.
- **Expiry scope extended, "Fix A and B now"** (human, 2026-11-29, after the whole-branch review). Decisions 19 and 21 let only a scan no worker holds expire (ACCEPTED, QUEUED, FAILED_RETRYABLE). A scan stuck in a working state (its FAILED_RETRYABLE write failed, or its worker died) and a CANCEL_REQUESTED scan whose message dead-lettered would hold their admission slots forever. Lazy expiry now also moves a working scan past both the expiry and the stage lease to EXPIRED through FAILED_RETRYABLE, and a CANCEL_REQUESTED scan past the stage lease to CANCELLED, on the status read, at accept and in the worker. This overrides decisions 19 and 21 as written. See section 2.3a.
- **Dedup follows the spec** (human, 2026-11-29). A scan in CANCEL_REQUESTED no longer matches a resubmission (spec section 5.1 step 5: "non-failed, non-expired, non-cancelled"). The plan (L2204-2207) left it out of the exclusion set; the query now excludes CANCELLED, CANCEL_REQUESTED, FAILED_PERMANENT and EXPIRED. FAILED_RETRYABLE still matches: it is recoverable.
- **Pub/Sub `minimum_backoff` stays `10s`** (human, 2026-11-29). No Terraform change. Timing note: five attempts at a 10 s minimum backoff end in about 150 s, inside the 5-minute stage lease, so every redelivery of a scan stuck in a working state answers LEASE_HELD and the message dead-letters (section 5.1 item 11). Lazy expiry now recovers the scan.

## 4. Deviations

Differences from the plan or the specs, as recorded in the ledger and the task reports. None changes a requirement.

- Problem `type` is a URN (`urn:comply:problem:...`), not the `https` form in the spec.
- `provisionalFacts` decides provisional status from the latest version of a fact definition.
- `unitBodies` reads normalized unit bodies in chunks of 500 locators per `in (:locators)` query.
- `JdbcContextRepository` and `JdbcScanResultRepository` hold a private `ObjectMapper`.
- `ScanSeeds.publishedRuleset` takes a `PostgresTestDatabase` (the deferred guards need one transaction, and the published pointer must advance). `ScanSeeds` gained `withUnits`, `readableContext`, `readableScope` and `retireActiveScans`.
- `LoggingScanTelemetry` lives in `comply-observability` (rule `SEC01_INV07`).
- Port nested types became top-level types in `scan.application` (rule `ARCH-02`): `AcceptCommand`, `AcceptOutcome` (with `Kind`), `ScanMessageRejected` (with `Reason`).
- Log keys: `event_id` registered (ruling); the worker's keys are `error_type` and `failure_reason`; `message_id` is omitted.
- `ScanAdapters.evidenceBundleStore` is a static factory.
- Extra tests beyond the plan: DATA-24 ITs, `OutboxDrainAgeIT`, the `ScanIntake` helper and a 503 test, an extra `OBS12` API test, and the Task 4 fix-round tests.
- `PendingEvent` is a top-level type. `ScanOperatorAccess.asTenant` runs on a fresh thread. `comply.relay.drain-age` is `PT0.001S` in tests. The drain controller reads `relay-db.url`.
- `JdbcFailures` also maps `CannotCreateTransactionException`. `WorkerScanTelemetry` is log-only (the meters are added in Task 9); the default push authenticator is `DenyAllPushAuthenticator`.
- The plan's Task 9 test is split into `ScanObservabilityIT` (api) and `ScanWorkerObservabilityIT` (worker); see the requirement map note.
- Terraform: the `cloudrun-service` output name, an IAM comment, `tenant_active` seeded and recorded on accept, and a fix in `modules/pubsub/main.tf` for a dependency cycle between the push subscription, the topic and the service (1a1f976).
- Task 4 fix round: worker failure codes map to a generic 500 and never reach a tenant; string members refuse non-string values (`ScanBodies`).
- Task 1 concern: `-Dcomply.phase=P4a` failed on `REC01` until Task 5 created `Scan`. Later tasks did not treat that as a regression.
- Task 10 gate fix: the first gate run reached `TraceabilityIT` and reported SEC-05 as `IMPLEMENTED` with no `implements:` location, because Task 9 wrote the SEC-05 checks (`InfraPolicyTest`, `ArchitectureTest`) but did not add SEC-05 to the first-line marker of `infra/terraform/modules/comply-stack/main.tf`, the location the plan names. The fix is a comment-only edit of that marker. No Terraform resource changed and nothing was planned or applied.
- Task 10: `ScanEndToEndIT` starts the API inside the worker's test JVM with an explicit `--spring.config.location` built from the `ComplyApiApplication` code-source location, because the worker's `application.yaml` shadows the API's on the classpath. Both applications use ephemeral ports.
- Task 4: `contentHash` is `sha256:`-prefixed. `ScopeService` returns 404 before 400. `JsonBodyGuardFilter` and `Problems` gained an additive `code` member. The `FACT_VALUE_INVALID` length check is unreachable.
- Task 7: the rebuild IT uses a stub reader, because `ScanSeeds` has no `catalog_version_member` rows.
- Task 9: red-first was only partly captured.
- Lost-update retry (human ruling of 2026-11-29): a lost compare-and-set no longer means `DUPLICATE` for a scan that can still run. `ScanExecution.Run.lost()` re-reads the scan: missing or terminal gives `DUPLICATE`; CANCEL_REQUESTED keeps the cancel attempt; a working state whose stage lease another delivery still holds gives `DUPLICATE` (the holder finishes it, and lazy expiry recovers it if the holder dies); anything else (ACCEPTED, QUEUED, FAILED_RETRYABLE, a working state with an expired lease) runs the delivery again from the fresh row, three passes in all, then answers `TRANSIENT` (503) so Pub/Sub redelivers. This overrides the plan's rule that a lost update means a duplicate. A rerun does not count a stage it did not run (stage telemetry fires only when the write moved) and counts the result once per delivery; `results.insert` is idempotent (`putIfAbsent` in the fake, `on conflict (tenant_id, scan_id) do nothing` with the rule rows written only when the summary row was inserted in the JDBC repository). The permanent-failure path, when its write is lost to a runnable scan, answers `TRANSIENT` and lets the redelivery judge the failure again.
- Final fix wave: the expiry scope extension overrides decisions 19 and 21 (section 3, human amendments), and the dedup exclusion set follows spec section 5.1 step 5 rather than plan L2204-2207.

## 5. Not done

### 5.1 Production gaps before first deployment

The scan path is complete and tested behind test authenticators. Before a first deployment, these must be done or decided:

1. **Drain and replay answer 401 in production.** The production `TenantAuthenticator` is `DenyAll`, so no principal can be authenticated for `POST /internal/outbox/drain` or `POST /v1/admin/scans/{id}/replay`. The Scheduler OIDC token needs a verifier that maps to the operator-tenant principal (spec section 11 item 3).
2. **The worker's push authenticator returns 403.** The default `DenyAllPushAuthenticator` refuses every push until a Pub/Sub OIDC verifier exists. Until then no message is processed in production.
3. **The relay login does not exist.** The operator must create the `comply_relay` login, add it to `outbox_relay`, and store its password as the value of the Secret Manager secret `comply-db-relay-credential` (Terraform creates the container only). Until then the drain answers `503 RELAY_NOT_CONFIGURED`.
4. **The production worker login comes from `COMPLY_DB_USER`.** The `worker_rw` login and its secret value must be set up by the operator.
5. **Persistent `INTERNAL` failures redeliver** until the dead-letter policy (five attempts) stops them. An unexpected worker bug therefore shows up as dead letters, not as a failed scan.
6. **No metrics export pipeline.** There is no OTLP metrics pipeline in Terraform, so the outbox-age alert has no data. The `workload.googleapis.com/` metric naming used by the alert filters is unverified, and Cloud Monitoring ingest of Micrometer Summary meters is unverified. Percentile (`phi`) gauges are dropped by `ComplyMeterTagGuard`, so the `comply.scan.duration` percentiles are not exported. A human must decide between allowing a `phi` tag and using histogram buckets.
7. **`end_to_end` is not accept-to-complete.** The `comply.scan.duration{stage=end_to_end}` timer records the worker's handling time for the delivery that completes the scan, because `ScanRequested` has no timestamp. A decision is needed: add a timestamp to the message (a minor version, DATA-38) or measure from `scan.created_at`.
8. **A cancel race leaves a result on a cancelled scan** (Task 8). If a cancel lands between the `scan_result` insert and the `COMPLETED` compare-and-set, the scan ends `CANCELLED` but keeps a `scan_result` row. V9 allows it and the tenant cannot read it. The fix is one transaction for the insert and the compare-and-set.
9. **Lazy expiry only** (decision 19): even with the final-wave fix, an idle tenant's stale scans (expired, stuck working or a stale cancel) still count toward the global admission counter until a read, an accept or a delivery for that tenant finishes them, or until the P5 sweep and the stale-scan alert exist.
10. **The ack deadline equals the estimate.** The subscription's ack deadline (60 s) equals `estimatedCompletionSeconds`, so a stage that runs longer than 60 s uses up a delivery attempt.
11. **The retry window is shorter than the stage lease.** Five delivery attempts at `minimum_backoff = "10s"` end in about 150 s, shorter than the 5-minute stage lease, so a scan whose worker died is answered LEASE_HELD on every redelivery and the message dead-letters. This is kept by human ruling (2026-11-29, no Terraform change). Lazy expiry now recovers the scan once it is past both the expiry and the stage lease, and a stale cancel once it is past the stage lease.

### 5.2 Carried over

- **SEC-19 secret scan not run** in this phase (carried from P2b decision 41); it is required before merge or first deployment.
- **Vertex IAM and Terraform not written or applied.** The runtime service account needs Vertex AI user access; that binding needs approval first. No `terraform plan` or `apply`, no `gcloud` and no GCP auth were run.
- **Thinking tokens.** `VertexModelGateway` counts output tokens from `candidatesTokenCount` only, so a model that spends thinking tokens is under-counted against the token and cost budgets. The budget question from P3b is still unanswered and must be settled before the AI feature flag is enabled.
- **P3b decision 21 residual:** `api_rw` can still insert a forged `review_decision` row; the deferred guard does not check the decision's role or `subject_ref`. Unchanged by P4a.
- **The six facts are still `PROVISIONAL`:** `hipaa.covered_entity`, `hipaa.business_associate`, `hipaa.entity_type`, `hipaa.workforce_size`, `nist.control_baseline`, `nist.system_in_scope`. The human owner confirms or replaces them (spec section 10.1). The scan path marks results that depend on them as needing review (SCAN-21).
- **P3b-gate section 5.1 minors** stay parked as recorded in `docs/superpowers/evidence/P3b-gate.md`.
- Not changed by this phase: the Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) and `.github/workflows/ci.yml`. The two `infra/terraform/env/*/.terraform.lock.hcl` changes and `.claude/settings.json` are the user's uncommitted work and are left unstaged.

### 5.3 Parked minors (from the ledger)

None is judged blocking. Each was deferred during a task review and is parked here.

Resolved, no longer parked: the conditional `UnconfiguredCommandPublisher` (Task 5), the `AdminAiProposalApiIT` absolute count (the "Delta count" ruling, section 2.1 item 7) and the `ScanAdmissionIT` trigger disable (backdating inside one transaction, section 2.3).

- **Task 1.** The `DEC-P2-SPLIT` and `DEC-P3-SPLIT` decision rows still read "< P4 <" (historical text).
- **Task 2 (added).** `ReviewSeeds` seeds `normalized_unit` only for `nist:ac-1`.
- **Task 2.** The admission counter is left dirty by `ScanTablesIT` (about 12 non-terminal scans), so admission ITs must not assume a zero baseline. `track_scan_admission` has no DELETE branch (P4b DATA-15). `scan_ruleset_bound` relies on id naming and not on a composite foreign key. V9's header says result rows are insert-only, but `scan_result`, `applicability_result` and `scan_idempotency_key` are protected by grants only. The `publishedRuleset` multi-locator branch is unexercised. SCAN-15 lacks the `FAILED_RETRYABLE` to `ACCEPTED` resume chain in the legal-move list. `ScanTablesIT#INV02` asserts the global pointer and would flake if ITs ran concurrently. Narrow IT commands need `-Dfailsafe.failIfNoSpecifiedTests=false`.
- **Task 3.** Status is not monotone when the body is UNKNOWN and `unless` is TRUE (spec-literal). `ApplicabilityMapper` exempts `OUT_OF_SCOPE` from the provisional-review trigger (brief-mandated, deviates from spec section 6 literal; no test). `OUT_OF_SCOPE` outcomes carry `factsUsed` and `missingFacts`, which the `missing_fact_rate` meter must exclude. Property-test gaps (no equals on `p.n`, scale-0 numbers, `exists` on `p.s`, a vacuity guard in the monotonicity loop) and Kleene table gaps (`not(FALSE)`, `any(u,u)`, `all(u,u)`). The `instanceof` dispatch over `Predicate` is triplicated. Two misplaced exceptions with one locator collapse into one finding. A Javadoc line over 120 characters and a dead default branch in the generator. The placement rule is enforced by the type check and the evaluator only, not by the schema or codec.
- **Task 4.** `scan.yaml` omits the 38-digit number cap and the `observedAt` 1970-2200 bound. `FactAssertion` accepts `Known` values of other types (a `ClassCastException` in `canonicalValue`). `ScanBodies` catches `NullPointerException`. The context POST reloads and decodes the whole ruleset each time. No test for context supersedes-not-found, nor a direct `hashOf` order or late-unit test. A non-JSON content type gets the default 415 without a problem body. `CTX-04` is over-claimed on `ScanConfiguration` and `ScanSettings`. `ContextScopeApiIT`'s worker-code test `finally` can mask the original failure. No coercion cases for `regulations.include/exclude`, `subject`, `evidenceRef` or `state`. `ScanProblems.title()` throws for worker codes (safe because `of()` returns first).
- **Task 5 (added).** `JdbcScanResultRepository` decodes traces leniently (`path().asText()`) and has a private `ObjectMapper`.
- **Task 5.** The relay settings field is unused. A fully qualified class name in `JdbcScanRepository`. Cross-tenant 404 was tested only for GET status before Task 10 (now covered by `ScanCrossTenantIT`). `SCAN13` does not check the 500 body. Constructor signatures differ from the brief. `published(false)` is recorded when only `markPublished` failed (brief-mandated). The synchronous fast path may block the request thread on a real publisher. The global admission count includes stale scans of idle tenants (per-tenant expiry, brief-mandated). `PurposeRegisterIT` hand-copies the log allow-list. `ScanAdmissionIT.backdate` builds SQL by concatenation (test only).
- **Task 6.** `ScanOperatorAccess.asTenant` uses a raw non-daemon thread per call; an interrupt returns 500 while the worker may commit. `OutboxRelay` swallows an `oldestUnpublishedAge` failure silently. `OutboxDrainController` duplicates the `RelayPool` blank-URL check, and `ScanOperatorAccess` duplicates `OperatorAccess.parse`. `AdminScanController` without a `tenant` parameter gives the default 400, not a Problem. `ScanReplayIT:173` names a "without touching the database" claim it does not assert. `PubSubRestPublisher` follows redirects by default (a 307 or 308 re-POST), `forCloudRun` is untested, and `MetadataServerToken` refetches every call when `expires_in` is 60 or less. `ScanReplay` audits `REJECTED` only for `ScanException`, and the audit is in a separate transaction from the outbox insert.
- **Task 7.** The unused `Clock` in `JdbcEvidenceBundleStore` (plan-mandated). Rebuild does an N+1 load and a non-atomic select and delete. A tautological sentinel IT and lines over 120 characters. DATA-24 is tagged in an IT but no main class implements it. `readTree` tolerates trailing tokens. `bodyJson` embeds bodies verbatim, so a body that is valid JSON but breaks out of the document (for example `1}, "x": {`) would be accepted by the `jsonb` cast. This is safe in production, because the only source is `unitBodies` `jsonb` text, but the Javadoc overclaims.
- **Task 8.** Telemetry `results` is counted before the `COMPLETED` compare-and-set and can over-count. A `TransactionSystemException` at commit maps to `INTERNAL`, not `DB_UNAVAILABLE` (use `JdbcTransactionManager`). Resolved by the lost-update retry (section 4): a lost compare-and-set on a runnable scan is retried and then redelivered. Still parked, with its reason: a lost compare-and-set while another live delivery holds the stage lease answers `DUPLICATE` (204) on purpose, because the holder finishes the scan and lazy expiry recovers it if the holder dies; asking for redelivery would only add load. The plan-mandated `comply-api` test dependencies are partly unused, and the pom comment is wrong. `ScanSettings` placeholders are duplicated, with a copied `PATH` and two `Clock.systemUTC` instances. The `ScanCommandAuthenticator` comment says canonical-only but it lowercases. An unauthenticatable tenant gives 503, not 400. Fully qualified names in `ScanSeeds.readableContext` and `readableScope`. `run.lost()` in the permanent path runs outside the try block; a database failure there escapes `handle()` (documented as never throwing), and `PushController` catches it and answers transient, so it is safe.
- **Task 9.** The outbox age gauge is set at drain time only, so it goes stale if the drain stops, and the alert has no absent-data condition. `scan.active` reads 0.0 before the first read (NaN would be better). `InfraPolicyTest` does not assert the DLQ-ops retention or the worker topic. `LoggingScanTelemetry` hand-forwards four methods. Import order in `ScanConfiguration`. The `tenant_active` count-2 reading is accepted.
- **Task 10 (added).** `stopBridge` does not join its thread.

## 6. DEC-CRED

Two leaked DB passwords remain in git history and **must be rotated before the first deployment**. They are the two findings reported in `docs/superpowers/evidence/` by location, SHA-256 prefix and length only; no value is printed, used or reproduced here, and neither was added to any allowlist or ignore file. Rotation is the human's action; this phase did nothing about it. The runbook `docs/runbooks/scan-path.md` repeats the warning and holds no credential value.

## 7. Gate build

- Tree: HEAD 1a1f976 plus the Task 10 files (the two new ITs, the runbook, this file, the register edit and the SEC-05 marker in `infra/terraform/modules/comply-stack/main.tf`), built before the Task 10 commit. The user's two uncommitted `.terraform.lock.hcl` files and `.claude/settings.json` were present and are not read by the build.
- Command (from the worktree root): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P4a -Dcomply.gate=true`
- Result: **BUILD SUCCESS**, total time 07:26 min, finished 2026-11-28T20:55:32-05:00. This is the third run; the two earlier runs are described below and no assertion, tag or rule was weakened between them.
- Unit tests (surefire): comply-core 175, comply-adapters 128, comply-observability 7, comply-api 6, comply-ingestion 5, comply-scan-worker 0 (none), comply-traceability-check 68; total 389.
- Integration tests (failsafe): comply-adapters 102, comply-api 74, comply-ingestion 25, comply-scan-worker 14, comply-traceability-check 1 (`TraceabilityIT`); total 216.
- Failures 0, errors 0, skipped 0 in every module. For comparison, the P3b gate had 337 unit and 169 integration tests.
- Traceability: in the matrix regenerated by this build (`platform/target/traceability/matrix.md`), all 84 P4a rows are `IMPLEMENTED` and `verified`, and **0 rows are `open`** (none in any phase). `TraceabilityIT` passed with the gate flag on, including the kind `P` row (DEC-P4-SPLIT) and the kind `C` rows (GCP-03, GCP-04, OBS-12, OBS-19).
- Run 1 failed in comply-api: `ScanObservabilityIT#OBS09_OBS10_...` got `400` with the body "WebSockets request was expected" on its first context POST. The response did not come from the application under test (the API has no WebSocket endpoint). The test passed in every earlier run and in runs 2 and 3. Cause not established; no scan IT hard-codes a server port. The three older `SpringApplicationBuilder` contexts bind the default management port 8081; this is pre-existing and not part of P4a. It is recorded as a flake and not fixed.
- Run 2 failed in comply-traceability-check: SEC-05 had no `implements:` location (see section 4). Fixed with a comment-only marker; run 3 passed.
- **Final fix wave (2026-11-29, tree: HEAD 6b5ea1f plus the wave's files, built before its commit).** Same command. Result: **BUILD SUCCESS**, total time 08:02 min, finished 2026-11-29T05:28:45-05:00, on the second run of the wave.
  - Unit tests (surefire): comply-core 182, comply-adapters 128, comply-observability 7, comply-api 6, comply-ingestion 5, comply-scan-worker 0 (none), comply-traceability-check 68; total 396 (the previous 389 plus seven new: one `ScanStateTest`, four `ScanReadsTest`, two `ScanExecutionTest`).
  - Integration tests (failsafe): comply-adapters 102, comply-api 77, comply-ingestion 25, comply-scan-worker 14, comply-traceability-check 1; total 219 (the previous 216 plus three new: two `ScanAdmissionIT`, one `ScanApiIT`). Failures 0, errors 0, skipped 0 in every module.
  - Run 1 of the wave failed in comply-scan-worker: `ScanEndToEndIT` timed out waiting for its second scan, which stayed `QUEUED` while the worker logged one `duplicate` delivery for it. The trace fits a race that exists in unchanged code: the fast-path relay publishes, then moves an ACCEPTED scan to `QUEUED` in a separate compare-and-set (`OutboxRelay`), and the in-process bridge can deliver to the worker between the two, so the worker's own compare-and-set loses and answers `DUPLICATE` (204, acknowledged, section 5.3 Task 8 minor). The wave did not touch `OutboxRelay`, the worker's `enterWork` or the dedup path; the same test passed narrowly and in run 2 with no change. Fixed by the lost-update retry commit below (human ruling of 2026-11-29): the worker now re-reads the scan, runs it again from the fresh row and, if it still cannot, asks for redelivery instead of acknowledging.
- **Lost-update retry (2026-11-29, tree: HEAD c431d0a plus the commit's files, built before its commit).** Same command. Result: **BUILD SUCCESS** on the first run, total time 09:09 min, finished 2026-11-29T09:52:57-05:00. `ScanEndToEndIT` passed.
  - Unit tests (surefire): comply-core 185, comply-adapters 128, comply-observability 7, comply-api 6, comply-ingestion 5, comply-scan-worker 0 (none), comply-traceability-check 68; total 399 (the previous 396 plus three new `ScanExecutionTest` tests).
  - Integration tests (failsafe): 219, unchanged. Failures 0, errors 0, skipped 0 in every module.
- Prototype untouched (DEC-PROTO): root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md` and `.github` not modified. The only Terraform change is the comment marker above; no plan or apply.

## PROC-08: Phase 4a approval

- Approved by the human on 2026-11-29 at commit 52ea508, in these words: "Yes approve".
- The approval gave no answer to the open decisions below. They stay open.
- The approval does not cover the not-done items in section 5. The SEC-19 secret scan and credential rotation (DEC-CRED) are still required before merge or first deployment.

Open decisions the human needs to settle after the gate: the `end_to_end` definition and the metrics export design (section 5.1 items 6 and 7), the cancel-race fix (item 8), the thinking-token budget and the six provisional facts (section 5.2), and the production verifiers (items 1 and 2). DEC-CRED must be done before the first deployment.
