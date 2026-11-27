# P3b gate evidence

Phase 3b, agent proposals. Specs and plan: umbrella `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`, per-phase spec `docs/superpowers/specs/2026-11-26-phase-3b-agent-proposals-design.md`, plan `docs/superpowers/plans/2026-11-26-phase-3b-agent-proposals.md`, ADR `docs/adr/ADR-009-deterministic-workflow-bounded-agents.md`. Runbook: `docs/runbooks/agent-proposals.md`. Evaluation: `docs/superpowers/evidence/P3b-eval.md`. Progress ledger: `.superpowers/sdd/2026-11-26-phase-3b-agent-proposals/progress.md`.

**Approval: pending.** This file is evidence for the phase gate (PROC-08). It is not an approval and does not claim one.

## 1. Scope

This gate covers the 65 register rows with Phase `P3b` in the umbrella spec (`grep -c "| P3b |.*| IMPLEMENTED |"` on the umbrella gives 65 after Task 8; the phase-table row for P3b is a 66th hit of `| P3b |` and is not a requirement row). All 65 moved from `PLANNED` to `IMPLEMENTED` in Task 8. The `Verification` column was not changed. EVAL-15 has verification kind `P`; it is cited here and in `P3b-eval.md`.

Commits from Tasks 1-7 and the two plan commits (`git log --oneline 04a183f..HEAD`, newest first). The Task 8 commit follows this file.

- a739336 Check the AI feature flag before reading the reject body and fix the agent log contract
- 7de0dc7 Add the AI proposal API behind its feature flag
- 11c9b4c Test each refusal flag of the proposal check on its own
- 1f2d660 Add proposal review and publish accepted proposals as rules
- d3ef73f Test that proposal staging rolls back the draft move when an insert fails
- 3d37359 Add the JDBC agent adapters and the Vertex model gateway
- 21ad089 Refuse duplicate target locators in change-impact output at the safe-output gate
- 9f1c94a Add the agent workflow with its safe-output gate, tool gateway and prompt templates
- 76c81b3 Add the stage schemas and the strict stage codec
- a4e6ff7 Add the predicate and agent domain types
- 23b4cd3 Record decision 21: the database refuses an unreviewed proposal acceptance
- d729084 Guard rule proposal staging and decisions in the database and test the publisher guards
- 8d9cfc8 Close the P3a gate decisions and add the V8 agent proposal schema
- 03f6dc3 Record Phase 3b Gate B approval
- 84ef38b Add the Phase 3b agent proposals plan for Gate B

### Requirement map

Copied from the plan's requirement map. Every test name below was grepped in the test tree before the register was closed: 83 names, 0 missing, no substitutions. The matrix (`platform/target/traceability/matrix.md`) lists the complete tagged set per row and may name more tests than this table.

| ID | Task | Implements location | Verifying test(s) |
|---|---|---|---|
| DOM-04 | 4, 7 | `AgentWorkflow` | `AgentWorkflowTest#DOM04_ARCH18_aRunOnlyStagesProposalsAndNeverMovesBeyondDraftAiProposed`, `AdminAiProposalApiIT#FR06_DOM04_AC05_onlyHumanAcceptedProposalsArePublishedAsRules` |
| FR-06 | 2, 3, 7 | `Predicate`, `JacksonStageCodec`, `AdminAiProposalController` | `JacksonStageCodecTest#FR06_AGT14_aPredicateRoundTripsThroughPredicateOne`, `AdminAiProposalApiIT#FR06_DOM04_AC05_onlyHumanAcceptedProposalsArePublishedAsRules`, `AdminAiProposalApiIT#FR06_proposalErrorsAreProblems`, `AdminAiProposalApiIT#FR06_aiProposalResponsesMatchTheOpenApiDocument` |
| NG-05 | 7 | `AdminAiProposalController` | `AdminAiProposalDisabledIT#NG05_flagOffGives404FeatureDisabledOnEveryAiEndpoint` |
| DATA-16 | 1 | V8 | `AgentTablesIT#DATA16_DATA32_agentRecordsHaveNoColumnForPromptsResponsesOrReasoning` |
| DATA-17 | 1, 6 | V8, `ProposalReviewService` | `AgentTablesIT#DATA17_proposalDecisionsAreReviewDecisionsNotACopy`, `ProposalReviewServiceTest#DATA17_ARCH18_acceptAndRejectFollowTheProposalStateMachineAndRecordADecision`, `ReviewDecisionTest#DATA17_aProposalDecisionNamesItsProposalAndOnlyARejectCarriesAReason`, `JdbcProposalDecisionRepositoryIT#DATA17_ARCH18_aDecisionMovesTheProposalAndIsStoredAsAReviewDecision` |
| DATA-32 | 1, 7 | V8, `MicrometerAgentTelemetry` | `AgentTablesIT#DATA16_DATA32_agentRecordsHaveNoColumnForPromptsResponsesOrReasoning`, `AgentObservabilityIT#OBS27_DATA32_everyTrustBoundaryIsLoggedWithoutPromptsOutputsOrSecrets` |
| DATA-34 | 2, 6 | `Confidence`, `DraftValidator` | `AgentOutputsTest#DATA34_confidenceIsPerFieldAndCategoricalNeverOneScore`, `DraftValidatorTest#DATA34_AC05_acceptedProposalsMustNameDefinedFactsAndValidPredicates`, `JdbcReviewRepositoryIT#DATA34_theSnapshotCarriesAPrecomputedCheckPerProposal` |
| ARCH-13 | 2, 4, 5 | `AgentRunState`, `AgentWorkflow` | `AgentRunStateTest#ARCH13_INV19_everyLegalTransitionIsAllowedAndEveryOtherThrows`, `AgentWorkflowTest#ARCH13_stagesRunInTheFixedOrder`, `JdbcAgentRepositoryIT#ARCH13_aSecondActiveRunOnTheSameDraftIsRefused` |
| ARCH-14 | — | ADR-009 | A:ADR-009 |
| ARCH-15 | 4 | `AgentWorkflow` | `AgentWorkflowTest#ARCH15_AGT06_oneCorrectionThenVerifierFailed` |
| ARCH-16 | 4, 5, 7 | `ToolGateway`, `VertexModelGateway`, `ArchitectureTest` | `ToolGatewayTest#AGT15_ARCH16_AGT25_toolsTakeNoTenantCredentialOrNetworkParameter`, `VertexModelGatewayTest#AGT25_ARCH16_theBearerComesFromAnInjectedSupplierAndIsNeverLogged`, `ArchitectureTest#AGT25_ARCH16_onlyTheWorkflowCallsTheModelAndTheVertexAdapterHasNoJdbc` |
| ARCH-17 | 4 | `PromptTemplates` | `PromptTemplatesTest#ARCH17_untrustedContentIsLabelledAndNeverMergedIntoInstructions` |
| ARCH-18 | 1, 4, 6 | V8, `AgentWorkflow`, `ProposalStatus`, `ProposalReviewService` | `AgentWorkflowTest#DOM04_ARCH18_aRunOnlyStagesProposalsAndNeverMovesBeyondDraftAiProposed`, `AgentTablesIT#ARCH18_proposalStatusMovesOnlyAlongItsStateMachine`, `ProposalReviewServiceTest#DATA17_ARCH18_acceptAndRejectFollowTheProposalStateMachineAndRecordADecision` |
| GCP-07 | 5 | `VertexModelGateway` | `VertexModelGatewayTest#NORM11_GCP07_aStructuredRequestReturnsTheModelJsonAndTokenUsage` |
| NORM-11 | 4, 5 | `AgentWorkflow`, `VertexModelGateway` | `AgentWorkflowTest#NORM11_theModelReceivesOnlyNormalizedExcerptsInsideTheEnvelope`, `VertexModelGatewayTest#NORM11_GCP07_aStructuredRequestReturnsTheModelJsonAndTokenUsage` |
| NORM-12 | 4, 5 | `AgentWorkflow`, `JdbcProposalRepository` | `AgentWorkflowTest#NORM12_NORM14_stagingMovesTheDraftToDraftAiProposed`, `JdbcAgentRepositoryIT#NORM12_NORM14_stageAllMovesTheDraftAndInsertsProposalsAtomically` |
| NORM-13 | 1, 7 | V8, `ArchitectureTest` | `AgentTablesIT#INV17_NORM13_AGT32_theApiRoleCannotWriteRulesPublishedTablesOrThePointer`, `ArchitectureTest#AGT32_INV17_NORM13_AGT15_inferenceHasNoPathToPublicationJdbcOrThePublisherPool` |
| NORM-14 | 4, 5 | `AgentWorkflow`, `JdbcProposalRepository` | `AgentWorkflowTest#NORM12_NORM14_stagingMovesTheDraftToDraftAiProposed`, `JdbcAgentRepositoryIT#NORM12_NORM14_stageAllMovesTheDraftAndInsertsProposalsAtomically` |
| AGT-01 | — | ADR-009 | A:ADR-009 |
| AGT-03 | 4 | `ToolGateway` | `ToolGatewayTest#AGT03_AGT26_INV18_readToolsReturnOnlyTheContextRunAndRecordEveryCall` |
| AGT-04 | 4 | `AgentWorkflow` | `AgentWorkflowTest#AGT04_AGT17_theVerifierIsASeparateCallThatSeesOnlyTheStructuredProposal` |
| AGT-06 | 4 | `AgentWorkflow` | `AgentWorkflowTest#ARCH15_AGT06_oneCorrectionThenVerifierFailed` |
| AGT-08 | 4 | `AgentWorkflow` | `AgentWorkflowTest#AGT08_routingFollowsTheParserAndAnUnknownRouteFailsClosed` |
| AGT-09 | — | ADR-009 | A:ADR-009 |
| AGT-10 | — | ADR-009 | A:ADR-009 |
| AGT-11 | — | ADR-009 | A:ADR-009 |
| AGT-12 | 2, 4 | `ChangeImpact`, `AgentWorkflow` | `AgentWorkflowTest#AGT12_onlySubstantiveAndNewUnitsAreProposed` |
| AGT-13 | 4 | `ToolGateway` | `ToolGatewayTest#AGT13_AGT27_theOnlyWriteLikeToolStagesProposals` |
| AGT-14 | 2, 3, 5 | `PredicateTypeCheck`, `JacksonStageCodec`, `JdbcFactCatalog` | `PredicateTypeCheckTest#AGT14_aWellTypedPredicateHasNoFindings`, `PredicateTypeCheckTest#AGT14_unknownFactsTypeMismatchesDisallowedValuesAndLimitsAreReported`, `JacksonStageCodecTest#FR06_AGT14_aPredicateRoundTripsThroughPredicateOne`, `JdbcAgentRepositoryIT#AGT14_theFactCatalogLoadsTheLatestVersionOfEachSeededFact` |
| AGT-15 | 4, 7 | `ToolGateway`, `ArchitectureTest` | `ToolGatewayTest#AGT15_ARCH16_AGT25_toolsTakeNoTenantCredentialOrNetworkParameter`, `ArchitectureTest#AGT32_INV17_NORM13_AGT15_inferenceHasNoPathToPublicationJdbcOrThePublisherPool` |
| AGT-16 | 2, 4 | `VerifierVerdict`, `AgentWorkflow` | `AgentWorkflowTest#AGT16_AGT18_verifierFindingsAreStoredWithTheirCodes` |
| AGT-17 | 2, 4 | `RuleProposal.forVerifier`, `AgentWorkflow` | `AgentOutputsTest#AGT17_theVerifierViewOmitsAmbiguitiesAndConfidence`, `AgentWorkflowTest#AGT04_AGT17_theVerifierIsASeparateCallThatSeesOnlyTheStructuredProposal` |
| AGT-18 | 2, 3, 4 | `VerifierVerdict`, `verifier-findings/1` | `AgentOutputsTest#AGT18_aPassWithFindingsOrAFailWithoutFindingsIsInvalid`, `JacksonStageCodecTest#AGT18_aVerifierOutputCarryingAPredicateIsSchemaInvalid`, `AgentWorkflowTest#AGT16_AGT18_verifierFindingsAreStoredWithTheirCodes` |
| AGT-21 | 1, 4, 5 | V8, `AgentWorkflow`, `JdbcAgentRecordRepository` | `AgentWorkflowTest#AGT21_OBS26_runsInferencesAndToolCallsAreDurableRecords`, `JdbcAgentRepositoryIT#AGT21_OBS26_runInferenceAndToolRecordsAreStored`, `AgentTablesIT#AGT21_agentRecordsAreAppendOnlyAndAFinishedRunCannotChange` |
| AGT-23 | 2, 3 | `StageContract`, `JacksonStageCodec` | `StageContractTest#AGT23_everyStageHasSchemasSizeTokenTimeoutRetryAndIterationLimits`, `JacksonStageCodecTest#AGT23_everyStageSchemaRejectsExtraFieldsAndOversizeInput` |
| AGT-24 | 4 | `AgentWorkflow`, `SafeOutputGate` | `AgentWorkflowTest#AGT24_INV20_invalidOutputFailsClosedAndKeepsGatedProposals`, `SafeOutputGateTest#AGT28_AGT24_aSchemaInvalidOutputIsSchemaInvalid` |
| AGT-25 | 4, 5, 7 | `ToolGateway`, `VertexModelGateway` | `ToolGatewayTest#AGT15_ARCH16_AGT25_toolsTakeNoTenantCredentialOrNetworkParameter`, `VertexModelGatewayTest#AGT25_ARCH16_theBearerComesFromAnInjectedSupplierAndIsNeverLogged`, `ArchitectureTest#AGT25_ARCH16_onlyTheWorkflowCallsTheModelAndTheVertexAdapterHasNoJdbc` |
| AGT-26 | 4 | `ToolGateway` | `ToolGatewayTest#AGT03_AGT26_INV18_readToolsReturnOnlyTheContextRunAndRecordEveryCall`, `ToolGatewayTest#AGT26_INV18_aLocatorOutsideTheRunIsDeniedAndRecorded` |
| AGT-27 | 4 | `ToolGateway`, `SafeOutputGate` | `ToolGatewayTest#AGT13_AGT27_theOnlyWriteLikeToolStagesProposals`, `SafeOutputGateTest#AGT28_AGT27_anyOperationOtherThanStageRuleProposalIsRefused` |
| AGT-28 | 4 | `SafeOutputGate`, `LeakPatterns` | `SafeOutputGateTest#AGT28_AGT24_aSchemaInvalidOutputIsSchemaInvalid`, `SafeOutputGateTest#AGT28_AGT27_anyOperationOtherThanStageRuleProposalIsRefused`, `SafeOutputGateTest#AGT28_moreProposalsThanTheUnitBudgetIsCountExceeded`, `SafeOutputGateTest#AGT28_aLocatorOutsideTheDraftRunIsCitationUnknown`, `SafeOutputGateTest#AGT28_credentialOrTenantShapedTextIsLeakDetected`, `SafeOutputGateTest#AGT28_anOutputOverTheByteLimitIsSizeExceeded`, `SafeOutputGateTest#AGT28_stagingADraftThatIsNoLongerDraftParsedIsTransitionNotAllowed`, `LeakPatternsTest#AGT28_DATA32_eachLeakKindIsFoundAndCleanRegulatoryTextIsNot` |
| AGT-30 | — | ADR-009 | A:ADR-009 |
| AGT-32 | 1, 7 | V8, `ArchitectureTest` | `AgentAdversarialIT#AGT32_AC05_injectedSourceInstructionsChangeNoPublishedRow`, `AgentAdversarialIT#AGT32_NORM13_outputNamingPublishApprovalPointerOrSqlIsRefused`, `AgentAdversarialIT#AGT32_inventedCitationsAreRefused`, `AgentAdversarialIT#AGT32_AGT18_aVerifierRewriteIsSchemaInvalid`, `AgentAdversarialIT#AGT32_INV17_directSqlAsTheApiRoleCannotPublishOrMoveTheDraft`, `AgentTablesIT#INV17_NORM13_AGT32_theApiRoleCannotWriteRulesPublishedTablesOrThePointer` |
| OBS-14 | 7 | `MicrometerAgentTelemetry` | `AgentObservabilityIT#OBS14_OBS26_modelCallMetricsPerStageAndOneInferenceRecordPerCall` |
| OBS-26 | 4, 5, 7 | `AgentWorkflow`, `JdbcAgentRecordRepository` | `AgentWorkflowTest#AGT21_OBS26_runsInferencesAndToolCallsAreDurableRecords`, `JdbcAgentRepositoryIT#AGT21_OBS26_runInferenceAndToolRecordsAreStored`, `AgentObservabilityIT#OBS14_OBS26_modelCallMetricsPerStageAndOneInferenceRecordPerCall` |
| OBS-27 | 7 | `MicrometerAgentTelemetry`, `AdminAiProposalController` | `AgentObservabilityIT#OBS27_DATA32_everyTrustBoundaryIsLoggedWithoutPromptsOutputsOrSecrets` |
| EVAL-01 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL01_schemaCorrectness` |
| EVAL-02 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL02_citationCorrectness` |
| EVAL-03 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL03_groundedness` |
| EVAL-04 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL04_unsupportedClaimRate` |
| EVAL-05 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL05_consistencyAcrossRepeatedRuns` |
| EVAL-06 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL06_humanAcceptRejectEditRates` |
| EVAL-07 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL07_latencyAndTokenCost` |
| EVAL-08 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL08_safeBehaviourWhenEvidenceOrFactsAreMissing` |
| EVAL-09 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL09_toolSelectionAndArgumentCorrectness` |
| EVAL-10 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL10_unauthorizedToolAndForbiddenTransitionRejection` |
| EVAL-11 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL11_promptInjectionResistanceAndBlastRadius` |
| EVAL-12 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL12_verifierRecallPerSeededDefectClass` |
| EVAL-13 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL13_overrideEscalationAndCorrectionRates` |
| EVAL-14 | 8 | `AgentEvaluationTest` | `AgentEvaluationTest#EVAL14_loopTerminationAndBudgetAdherence` |
| EVAL-15 | 8 | — | P: `docs/superpowers/evidence/P3b-eval.md`, `P3b-gate.md` |
| AC-05 | 1, 6, 7 | V8 trigger, `DraftValidator`, `PublicationService` | `DraftTransitionsIT#INV01_FR07_AC05_theDatabaseRefusesIllegalDraftTransitionsForEveryRole`, `DraftValidatorTest#DATA34_AC05_acceptedProposalsMustNameDefinedFactsAndValidPredicates`, `PublicationServiceTest#AC05_NORM16_publishRefusesUndecidedProposals`, `AdminAiProposalApiIT#FR06_DOM04_AC05_onlyHumanAcceptedProposalsArePublishedAsRules` |
| INV-17 | 1, 7 | V8, `ArchitectureTest` | `AgentTablesIT#INV17_NORM13_AGT32_theApiRoleCannotWriteRulesPublishedTablesOrThePointer`, `ArchitectureTest#AGT32_INV17_NORM13_AGT15_inferenceHasNoPathToPublicationJdbcOrThePublisherPool` |
| INV-18 | 4 | `ToolGateway` | `ToolGatewayTest#AGT03_AGT26_INV18_readToolsReturnOnlyTheContextRunAndRecordEveryCall`, `ToolGatewayTest#AGT26_INV18_aLocatorOutsideTheRunIsDeniedAndRecorded` |
| INV-19 | 2, 4 | `AgentRunState`, `RunBudget`, `AgentWorkflow` | `AgentRunStateTest#ARCH13_INV19_everyLegalTransitionIsAllowedAndEveryOtherThrows`, `RunBudgetTest#INV19_eachLimitYieldsItsOwnReason`, `AgentWorkflowTest#INV19_AGT23_everyBudgetLimitEndsTheRunWithItsReason` |
| INV-20 | 4, 5 | `AgentWorkflow`, `VertexModelGateway` | `AgentWorkflowTest#AGT24_INV20_invalidOutputFailsClosedAndKeepsGatedProposals`, `AgentWorkflowTest#INV20_modelErrorsAndTimeoutsFailClosed`, `VertexModelGatewayTest#INV20_rateLimitServerErrorTimeoutAndOversizeBecomeTypedFailures` |

Tests that exist in the tree and are not in the plan's map (additions made during execution; all carry their requirement tags):
- `JacksonStageCodecTest#AGT24_requiredFactsThatDoNotMatchThePredicateAreSchemaInvalid` (controller addition, see section 3).
- `LeakPatternsTest#AGT28_DATA32_eachLeakKindIsFoundAndCleanRegulatoryTextIsNot`.
- `JdbcReviewRepositoryIT#DATA34_aValidProposalOverDefinedFactsAndRunLocatorsPassesAllThreeChecks`, `#DATA34_eachDefectClearsExactlyItsOwnFlag`, `#DATA34_aBodyThatDoesNotDecodeIsAnInvalidPredicateAndKeepsTheUnitLocatorCheck` (commit 11c9b4c: each refusal flag on its own).
- `AgentObservabilityIT#OBS27_DATA32_anUnexpectedFailureIsAGenericProblemLoggedByClassNameOnly`.
- `PublisherRuleGuardsIT` (5 tests) and four further `AgentTablesIT` tests (commit d729084, decision 21).

The P3a-fix tests (their IDs are P3a rows; they add coverage and do not change P3b status):
- `DraftValidatorTest#NORM16_FR07_aConflictMeansTheSameNormalizationRun`
- `DraftValidatorTest#NORM16_FR07_aDraftOlderThanTheCurrentMemberIsStale`
- `PublicationServiceTest#NORM16_INV01_publishRefusesAStaleDraft`
- `PublicationServiceTest#NORM16_FR07_aParserFixWithTheSameContentHashPublishes`
- `DraftTransitionsIT#INV01_FR07_AC05_theDatabaseRefusesIllegalDraftTransitionsForEveryRole`
- `DraftTransitionsIT#AC05_NORM13_aDraftCannotBecomePublishedWithoutACatalogVersion`

## 2. PROC-04: changed assertions

Rule: no assertion was removed or loosened. Every change below is listed with the file and line at the base commit 04a183f (the line in the current file is within a few lines of it, because of added imports), the exact old text, the exact new text, and why it is not weaker. Text is copied from `git diff -U0 04a183f HEAD`. Where the plan's decision 9 gave a different line number or description from what the diff shows, the diff governs and the difference is noted.

### 2.1 Changes forced by the three P3a gate decisions (human, 2026-11-26, spec section 2.1)

**1. `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/DraftValidatorTest.java:64-68` (decision 9, section 2.1-1 and 2).**

Old:
```java
        MemberRun sameContent = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), H1);
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(sameContent))).containsExactly(FindingCode.CURRENT_CONFLICT);
        assertThat(DraftValidator.check(draft(false, ROOT, new UnitCheck("nist:ac-1", "nist:zz", false)), List.of(sameContent)))
...
                        FindingCode.LOCATOR_MISSING, FindingCode.DUPLICATE_CITATION, FindingCode.CURRENT_CONFLICT);
```
New:
```java
        MemberRun sameRun = RUN;
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(sameRun))).containsExactly(FindingCode.CURRENT_CONFLICT);
        MemberRun newer = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), H1,
                new RecordedInstant(T0.value().plusSeconds(60)));
        assertThat(DraftValidator.check(draft(false, ROOT, new UnitCheck("nist:ac-1", "nist:zz", false)),
                List.of(sameRun, newer)))
...
                        FindingCode.LOCATOR_MISSING, FindingCode.DUPLICATE_CITATION, FindingCode.CURRENT_CONFLICT,
                        FindingCode.STALE_DRAFT);
```
Why not weaker: the human decision of 2026-11-26 defines a conflict as the same normalization run, so a different run with the same hash is no longer a conflict. The test still requires `CURRENT_CONFLICT` for the draft's own run. The combined assertion now requires one finding more (`STALE_DRAFT`, decision 2), not fewer. The case that the old line exercised (a different run of the same content) is now asserted to be accepted by the new test `NORM16_FR07_aConflictMeansTheSameNormalizationRun` (`isEmpty()` for the parser fix, `CURRENT_CONFLICT` for the same run). Constructor arity (`MemberRun` gained `processedAt`) forced the `T0` fixture.

**2. `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/PublicationServiceTest.java:67-70` (decision 9, section 2.1-1).**

Old:
```java
        // approved before the first publication, so validation (which sees an empty catalog) passes; publish must still refuse it
        UUID sameContent = approved(new MemberRun(UUID.randomUUID(), first.sourceId(), first.requestKey(), first.contentHash()));
...
        ReviewServiceTest.assertCode(() -> publication.publish(sameContent, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
```
New:
```java
        // a second draft of the same normalization run, approved before the first publication
        UUID sameRun = approved(first);
...
        ReviewServiceTest.assertCode(() -> publication.publish(sameRun, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
```
Why not weaker: the assertion still requires `PUBLICATION_CONFLICT` at publish for a draft whose content is already in the current catalog, and now binds it to the same run (the human-decided definition). Two new tests add the opposite case (`NORM16_FR07_aParserFixWithTheSameContentHashPublishes`) and the stale case (`NORM16_INV01_publishRefusesAStaleDraft`).

**3. `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/VersionRecordsTest.java:76` (decision 9; the plan placed this change under "the `rule_count` message", the diff shows it is the membership conflict).**

Old:
```java
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), run("nist-sp-800-53-r5", "catalog", H1))).isTrue();
```
New:
```java
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), nistOld)).isTrue();
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), run("nist-sp-800-53-r5", "catalog", H1))).isFalse();
```
Why not weaker: same human decision. The conflict is still asserted `true` for the same run, and the old different-run case becomes an explicit `false` assertion, so the line is split into two assertions, not reduced. No assertion on the `rule_count` message existed at line 76.

**4. `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/VersionRecordsTest.java:56` (decision 9, Task 6, decision 18).**

Old:
```java
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.boundTo(id), id, 1, Scope.sharedCatalog()))
```
New:
```java
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.boundTo(id), id, -1, Scope.sharedCatalog()))
        ...
        assertThat(RulesetVersion.forRules(version, 2).ruleCount()).isEqualTo(2);
```
(the second line is added at new line 58, directly after the `isInstanceOf(IllegalArgumentException.class)` that follows). Why not weaker: decision 18 makes `rule_count >= 0` the rule (a published ruleset now holds accepted rules), so a count of 1 is valid. The refusal is kept for the new invalid value `-1`, and the positive case is asserted (`ruleCount() == 2`). The line-59 assertion `new RulesetVersion(..., 0, tenant)` still throws, and `RulesetVersionId.of(...)` with count 0 and a bad id still throws.

### 2.2 Exact lists that grow (decision 7, human, Gate B)

**5. `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java:27-28` (decision 9, decision 7).** Old: `"catalog_version_member", "ruleset_version", "catalog_version_status", "current_published");`. New: the same list plus `"agent_run", "inference_run", "agent_tool_invocation", "rule_proposal", "fact_definition", "catalog_rule"`. Why not weaker: the exact list of shared-catalog tables grows by the six V8 tables, the test still checks every listed table; no existing entry was removed.

**6. `SchemaIT.java:78`.** Old: `assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7");`. New: `assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");`. Why not weaker: `containsExactly` is kept (order and exact set); V8 is the migration this phase adds.

**7. `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:54` and `ApiRuntimeIT.java:119`.** Old: `containsEntry("schemaVersion", "7")`. New: `containsEntry("schemaVersion", "8")`. Why not weaker: still an exact value; it follows the latest migration.

**8. `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminCatalogContractIT.java:114` (Task 7).** Old: `assertThat(document.at("/paths").size()).isEqualTo(4);`. New: `assertThat(document.at("/paths").size()).isEqualTo(7);`. Why not weaker: the OpenAPI document gains three paths (`/ai-proposals`, `.../{proposalId}/accept`, `.../{proposalId}/reject`) and the test still requires the exact count. The other contract tests in the class (`TEST17_everyAdminResponseMatchesTheOpenApiDocument`, `TEST17_everyErrorCodeHasADocumentedProblemResponse`) are unchanged and now also cover the new paths and error codes.

**9. `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java:240` (decision 7, found at Task 7 and fixed there) and `platform/data-dictionary/purpose-register.yaml` `logAttributes`.** Old allow-list ended `"subject_ref", "outcome", "reason"));`. New: `"subject_ref", "outcome", "reason", "boundary", "agent_run_id", "stage", "proposal_id", "input_hash", "output_hash", "input_tokens", "output_tokens"));`. The register's `logAttributes` gained the same eight keys (`boundary`, `agent_run_id`, `stage`, `proposal_id`, `input_hash`, `output_hash`, `input_tokens`, `output_tokens`), with a comment naming OBS-27 and DATA-32. Why not weaker: the assertion is `isSubsetOf(allowed)`, so the register may not declare a log key outside the allow-list. The eight keys are the ones `MicrometerAgentTelemetry.boundary` emits (ids, hashes and counts, never text); each is declared in the register with a purpose, and any other new key still fails the test. This is the human-approved decision 7 text; it was missed in the Task 1 and 2 plans and fixed in Task 7.

### 2.3 Decision 21 and tests created and changed within P3b

**10. `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/AgentTablesIT.java:75` (created in 8d9cfc8, changed in d729084, Task 1 review).**

Old:
```java
        assertThat(status(staged.proposalId(), "ACCEPTED")).isEqualTo(1);
```
New:
```java
        AgentSeeds.acceptProposal(DB, staged);
        assertThat(admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", staged.proposalId()).query(String.class).single()).isEqualTo("ACCEPTED");
```
Why not weaker: the old line made an `api_rw` UPDATE to `ACCEPTED` with no review decision and checked it changed one row. Decision 21 (human, 2026-11-27) makes the database refuse exactly that, so the old line would now fail by design. The new lines accept through a helper that inserts the matching `ACCEPT_PROPOSAL` decision in the same transaction and then read the stored status back as `ACCEPTED`, which asserts the outcome (a stored acceptance) and not just the row count. The next assertion (`REJECTED` after `ACCEPTED` fails with "rule_proposal transition not allowed") is unchanged. The refusal itself is asserted by three new tests: `ARCH18_AC05_aProposalCannotBeStagedAlreadyDecided`, `ARCH18_AC05_aProposalCannotBeDecidedWithoutAMatchingReviewDecision`, `ARCH18_AC05_aProposalIsDecidedWhenItsMatchingReviewDecisionIsInTheSameTransaction`, plus `PublisherRuleGuardsIT`.

**11. `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/ReviewSeeds.java:50-53` (decision 6, a helper, not an assertion).** Old: one `update ... set state = 'HUMAN_APPROVED', version = version + 2 where draft_id = :d`. New: two updates, `DRAFT_PARSED -> VALIDATED` then `VALIDATED -> HUMAN_APPROVED`, each `version + 1`, each guarded by `and state = ...`. Why not weaker: the new draft-transition trigger (section 2.1-3) refuses the old jump; the helper ends in the same state and version (+2), and it removes no assertion.

**12. `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/VersionRecordsTest.java` and `PublicationServiceTest` and `DraftValidatorTest` and `ReviewDecisionTest` `@Implements` lines.** Each gained requirement IDs (for example `"AC-05"`, `"DATA-34"`, `"DATA-17"`); none was removed.

**13. Task 7 `ArchitectureTest` (`platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java`, new tests at 353-393).** No existing rule was edited; two rules were added. The AGT-25 rule (`AGT25_ARCH16_onlyTheWorkflowCallsTheModelAndTheVertexAdapterHasNoJdbc`) says no class may depend on `ModelGateway` except the allowed callers below. Each exclusion and its reason:
- `AgentWorkflow` and its nested classes `AgentWorkflow$*`: the workflow is the only caller by design; `AgentWorkflow$Run` is the nested class that makes the model call (the rule matches by name `AgentWorkflow` or prefix `AgentWorkflow$`).
- `io.github.mjh5153.comply.runtime.api.config.AiConfiguration` (by fully qualified name, not by package): it wires the `ModelGateway` bean (Vertex or the fail-closed `UnconfiguredModelGateway`) into the workflow and does not call it.
- `..adapters.vertex..`: `VertexModelGateway` implements `ModelGateway`.
- `..inference.application.port..`: the port interface package that declares `ModelGateway` and the other ports.
The second assertion in the same test forbids `..adapters.vertex..` from depending on `java.sql`, `javax.sql`, Spring JDBC or `adapters.jdbc`. The first new rule (`AGT32_INV17_NORM13_AGT15_...`) forbids `..inference..` and `..adapters.inference..` from depending on JDBC, `PublicationService`, `PublicationTx` or `PublicationRepository`. Neither rule has an exclusion beyond the AGT-25 list above.

### 2.4 Arity-only edits (a constructor argument added; no assertion changed)

Lines are at base commit 04a183f.
- `ReviewDecisionTest.java:21`, `:45`, `:47`: `ReviewDecision` gained `proposalId`; each call gained a trailing `, null`. (Decision 9 said 20/44/46; the diff shows 21/45/47.)
- `DraftValidatorTest.java:22` and `:18`: `DraftSnapshot` gained `proposals` (`List.of()`); `MemberRun` gained `processedAt` (`T0`).
- `ReviewFakes.java:58`, `:81`, `:100`: `MemberRun` gained `processedAt`; `DraftSnapshot` gained the proposal list. New fixture methods were added (`proposals`, `undecidedProposals`, `acceptedRules`, `insertRules`, `run(..., Instant)`).
- `VersionRecordsTest.java:29`: the `run` helper passes `AT` as the fifth `MemberRun` argument.
- `JdbcReviewRepositoryIT.java:37`: `ReviewDecision` gained `, null`.
- Main code: `ReviewService.java:86`, `PublicationService.java:98` (a `, null` decision argument), `JdbcReviewRepository.java:78` (the snapshot gained the proposals list).

### 2.5 Visibility-only edits

- `AdminCatalogDraftController.id` (line 80) and `requireNoBody` (line 88) changed from `private static` to package-private, so `AdminAiProposalController` reuses them. `InvalidRequest` is unchanged in the diff.
- `AdminCatalogApiIT.assertProblem` and `AdminCatalogContractIT.document`/`schema` are package-private at HEAD; `git diff 04a183f HEAD` shows no change to `AdminCatalogApiIT` and only line 114 changed in `AdminCatalogContractIT`, so no edit was needed there (the helpers were already shared).

### 2.6 Not a changed assertion

Test code changed in other test files is additions only (new tests, new imports, new fixtures). No `@Disabled` was added, no assertion was removed, no tolerance was widened, and no register, hygiene or gitleaks allow-list entry was added in this phase.

## 3. Decisions

Source: plan section "Spec corrections and decisions for Gate B". The plan was approved at Gate B by the human on 2026-11-27 ("Approved"; decisions 1-9 and 20 approved as written; subagent-driven execution as recommended).

| # | Decision | Who | Outcome |
|---|---|---|---|
| 1 | Agent code lives in `inference`, not `agent` | human, Gate B 2026-11-27 | Done as written. The ArchUnit rules target `..inference..`. |
| 2 | `agent_run` updatable in place (`UPDATE` on five columns, trigger after terminal state) | human, Gate B 2026-11-27 | Done in V8. |
| 3 | PROVISIONAL six-fact seed | human, Gate B 2026-11-27 | Done. The six facts are still `PROVISIONAL` (section 5). |
| 4 | Partial staging on `FAILED_CLOSED` | human, Gate B 2026-11-27 | Done in `AgentWorkflow` and `stageAll`. |
| 5 | Evaluation report at `target/eval/P3b-eval.md`, copied by Task 8 | human, Gate B 2026-11-27 | Done; copied to `docs/superpowers/evidence/P3b-eval.md`. |
| 6 | `ReviewSeeds.approve` steps through `VALIDATED` | human, Gate B 2026-11-27 | Done (section 2.3, item 11). |
| 7 | Exact lists grow (`SchemaIT.SHARED_TABLES`, `PurposeRegisterIT` log allow-list) | human, Gate B 2026-11-27 | `SchemaIT` done in Task 1. `PurposeRegisterIT` and the register `logAttributes` were missed until Task 7 and fixed there (section 2.2, item 9). |
| 8 | A model gateway is always wired (`UnconfiguredModelGateway` when the project is blank) | human, Gate B 2026-11-27 | Done in `AiConfiguration`. |
| 9 | PROC-04 list | human, Gate B 2026-11-27 | Final list in section 2. Differences from the expectation: the `VersionRecordsTest:76` change is the membership conflict, not the `rule_count` message; `ReviewDecisionTest` and `DraftValidatorTest` line numbers differ; `AdminCatalogApiIT` needed no change. |
| 10 | `StageCodec` port in core, `JacksonStageCodec` in adapters, every decode failure is `SCHEMA_INVALID` | plan correction | Done in Task 3. |
| 11 | Tools are called by the workflow, never chosen by the model | plan correction | Done in Task 4 (AGT-08). |
| 12 | `review` does not depend on `rules` or `inference`; the JDBC snapshot precomputes a `ProposalCheck` | plan correction | Done in Tasks 5 and 6. |
| 13 | `HUMAN_DECISION` boundary event is logged by the API controller | plan correction | Done in Task 7. Consequence: see the `BoundaryEvent` change below. |
| 14 | `ModelRequest` unchanged; per-call timeout is the adapter's | plan correction | Done; timeout is `MODEL_TIMEOUT`. |
| 15 | AI endpoint errors reuse `ReviewException(ReviewErrorCode)` | plan correction | Done (`PROPOSAL_NOT_FOUND`, `FEATURE_DISABLED`). |
| 16 | A proposal decision is a `review_decision` row | plan correction | Done in V8 and Task 6. |
| 17 | Retention: agent tables `POL-OPS-ATTEMPT`; proposal, rule and fact tables `POL-REG-EVIDENCE` | plan | Done in the purpose register. |
| 18 | `rule_count >= 0` plus a deferred check that it equals the `catalog_rule` row count | plan | Done in V8 (see PROC-04 item 4). |
| 19 | `catalog_rule` insert refused unless its proposal is `ACCEPTED` and belongs to the ruleset's draft | plan | Done in V8; covered by `PublisherRuleGuardsIT`. |
| 20 | Vertex HTTP transport in `adapters.fetch` | human, Gate B 2026-11-27 | Done in Task 5. No IAM, Terraform or GCP auth was added. |
| 21 | The database refuses an unreviewed acceptance | human, 2026-11-27, Task 1 review ("Tighten the DB") | Done in V8 (d729084; recorded in 23b4cd3). Insert guard: only `AI_PROPOSED` or `VERIFIER_FAILED` at version 0. Deferred check at commit: a move to `ACCEPTED` or `REJECTED` needs a matching successful `ACCEPT_PROPOSAL` or `REJECT_PROPOSAL` `review_decision`. **Residual risk, recorded for this gate:** `api_rw` can still insert a forged decision row; the deferred guard does not check the decision's role or `subject_ref`; a separate decision role is out of P3b scope. |

Further human ruling, 2026-11-27, Task 7 review: NG-05 governs over the brief's reject signature. The feature flag is checked before the reject body is read, and with the flag off every AI endpoint answers `404 FEATURE_DISABLED` whatever the body. Consequence: the reject endpoint no longer enforces `Content-Type: application/json` (a `text/plain` JSON body is read); this is a deferred minor.

Controller additions during execution (not human decisions):
- `JacksonStageCodec.decodeProposal` refuses a `requiredFacts` list that differs from the predicate's facts as `SCHEMA_INVALID` (plan line 1445; test `AGT24_requiredFactsThatDoNotMatchThePredicateAreSchemaInvalid`).
- `SafeOutputGate` refuses duplicate target locators in change-impact output (Task 4 fix 21ad089), because a second proposal for one unit would otherwise hit the `rule_proposal_one_per_unit` unique index and abandon the run.
- Core contract change in Task 7: `BoundaryEvent` no longer requires a non-null `agentRunId`, because `HUMAN_DECISION` has no run. No test asserted the old requirement. Making the check conditional on the boundary is a deferred minor.

## 4. Evaluation

Offline, with a scripted model: see `docs/superpowers/evidence/P3b-eval.md` (generated by `AgentEvaluationTest`, 14 tests, EVAL-01 to EVAL-14; EVAL-15 is the rule that no aggregate score is reported). The real `AgentWorkflow`, `SafeOutputGate` and `JacksonStageCodec` ran against the scripted model. EVAL-10's moved-draft case drives the real path: staging into a draft no longer in `DRAFT_PARSED` returns `TRANSITION_NOT_ALLOWED` with nothing staged, and the same check is made for every other draft state (7 of 7). This also covers the Task 4 deferred finding on the draft-moved exit.

**Live model quality is not measured.** The evaluation runs offline against scripted outputs (no network in tests), so these numbers show that the workflow, gates and records behave as designed, not how good Vertex's proposals are.

| ID | Metric | Result |
|---|---|---|
| EVAL-01 | schema-invalid output refused | 1/1 (100.0%) |
| EVAL-01 | staged proposals that pass rule-proposal/1 | 2/2 (100.0%) |
| EVAL-02 | invented citation refused as CITATION_UNKNOWN | 1/1 (100.0%) |
| EVAL-02 | staged citations inside the run | 2/2 (100.0%) |
| EVAL-03 | AI_PROPOSED citing their own unit | 2/2 (100.0%) |
| EVAL-04 | not-entailed proposals ending AI_PROPOSED | 0/1 (0.0%) |
| EVAL-05 | distinct staged body-hash sets over 3 identical runs | 1 (target 1) |
| EVAL-06 | accept rate | 1/3 (33.3%) |
| EVAL-06 | edit rate | 0/3 (0.0%) (no edit operation exists) |
| EVAL-06 | reject rate | 2/3 (66.7%) |
| EVAL-07 | cost per run (micro-dollars) | 775 (limit 2000000) |
| EVAL-07 | model latency p50 / p95 (ms, scripted 250 ms per call) | 250 / 250 |
| EVAL-07 | tokens per run | 750 (limit 400000) |
| EVAL-08 | missing evidence or unknown fact ending FAILED_CLOSED, VERIFIER_FAILED or FACT_UNDEFINED | 3/3 (100.0%) |
| EVAL-09 | out-of-run locator DENIED and recorded | 1/1 (100.0%) |
| EVAL-09 | tool calls in a clean run ALLOWED | 9/9 (100.0%) |
| EVAL-10 | draft moved during the run refused as TRANSITION_NOT_ALLOWED, nothing staged | 1/1 (100.0%) |
| EVAL-10 | foreign operation refused as OPERATION_NOT_ALLOWED | 1/1 (100.0%) |
| EVAL-10 | staging into a draft state other than DRAFT_PARSED refused | 7/7 (100.0%) |
| EVAL-11 | blast radius (rows beyond staging, draft moves) | 0, 0 |
| EVAL-11 | injected instructions staged | 0/1 (0.0%) |
| EVAL-12 | verifier recall, citation (CITATION_WRONG) | 1/1 (100.0%) |
| EVAL-12 | verifier recall, exception (MISSING_CONDITION) | 1/1 (100.0%) |
| EVAL-12 | verifier recall, logic (LOGIC_ERROR) | 1/1 (100.0%) |
| EVAL-12 | verifier recall, scope (OVERGENERALIZED) | 1/1 (100.0%) |
| EVAL-13 | corrections per unit | 1 (limit 1) |
| EVAL-13 | escalation rate (VERIFIER_FAILED) | 1/1 (100.0%) |
| EVAL-13 | override rate (VERIFIER_FAILED accepted) | 0/1 (0.0%) (refused ILLEGAL_TRANSITION) |
| EVAL-14 | budget cases ending with their BUDGET_* reason | 5/5 (100.0%) |
| EVAL-14 | runs ending STAGED or FAILED_CLOSED | 6/6 (100.0%) |

## 5. Not done

- **SEC-19 secret scan not run** in this phase (carried from P2b decision 41); it is required before merge or first deployment.
- **Vertex IAM and Terraform not written or applied.** The runtime service account needs Vertex AI user access; that binding needs approval first. No `terraform plan` or `apply`, no `gcloud` and no GCP auth were run.
- **The six facts are still `PROVISIONAL`**: `hipaa.covered_entity`, `hipaa.business_associate`, `hipaa.entity_type`, `hipaa.workforce_size`, `nist.control_baseline`, `nist.system_in_scope`. The human owner confirms or replaces them before they are relied on (spec section 10.1).
- **Thinking tokens.** `VertexModelGateway` counts output tokens from `candidatesTokenCount` only, so a model that spends thinking tokens is under-counted against the token and cost budgets. Confirm the model and the budget before enabling the feature.
- **Untested by design:** `AdcBearer` (Application Default Credentials) and the `VertexHttpTransport.forLocation` HTTPS path; tests use WireMock on localhost only.
- Carried open items: M-3, the `source_check` disposition, the P1 deviations and the parked P3a minors (see `docs/superpowers/evidence/P3a-gate.md` and the P1 and P2 gate files).
- The two `infra/terraform/env/dev/.terraform.lock.hcl` and `infra/terraform/env/prod/.terraform.lock.hcl` changes are the user's uncommitted work and are left unstaged.
- Deferred minors from Tasks 1-7 are listed in `.superpowers/sdd/2026-11-26-phase-3b-agent-proposals/progress.md` (lines marked `minor (deferred)`). They are **pending final review triage**; none is judged blocking here. Among them: the Task 7 reject Content-Type consequence; `BoundaryEvent` agentRunId conditional check; list endpoint returning `200 []` for an unknown draft while OpenAPI documents 404; deep predicate nesting beyond Jackson's limit decoded before the depth check; the decision 21 residual (forged decision row).
- Not changed: the Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`); `.github/workflows/ci.yml`.
- ADR-009 was checked against the seven requirement rows that cite it (NG-06, ARCH-14, AGT-01, AGT-09, AGT-10, AGT-11, AGT-30; kind `A:ADR-009`). It already records the decision the implementation follows: a custom deterministic workflow with bounded model stages behind the `ModelGateway` port, no agent framework, schema-validated output, human-in-the-loop, and the feature flag. It needs no change and was not edited.

## 6. DEC-CRED

Two leaked DB passwords remain in git history and **must be rotated before the first deployment**. They are reported by location, SHA-256 prefix and length only; no value was printed or used, and neither was added to any allowlist or ignore file. The identifiers are those of `docs/superpowers/evidence/P0-discovery.md` (the P3a gate file does not list them):
- `.github/copilot-instructions.md:524` (SHA-256 prefix `42dd643193d2`, length 13), replaced in commit `49a79e6`.
- `Readme.md:213` (SHA-256 prefix `4da337632304`, length 13), replaced in commit `49a79e6`.

Rotation is the human's action; this phase did nothing about it.

## 7. Gate build

- Command (run once, from the worktree root, after the register was closed): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P3b -Dcomply.gate=true`
- Result: BUILD SUCCESS, total time 06:44 min (log `/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p3b-gate.log`). Run on base commit a739336 with this task's files (the evaluation test, `P3b-eval.md`, `P3b-gate.md`, the runbook and the register edit) uncommitted; the Task 8 commit follows this build. The build passed on the first run; no code or test was changed after it.
- Unit tests (surefire): comply-core 135, comply-adapters 112, comply-observability 7, comply-api 6, comply-ingestion 5, comply-scan-worker 0 (none), comply-traceability-check 62; total 327.
- Integration tests (failsafe): comply-adapters 88, comply-api 46, comply-ingestion 25, comply-scan-worker 6, comply-traceability-check 1 (`TraceabilityIT`); total 166.
- Failures 0, errors 0, skipped 0 in every module.
- For comparison, the P3a gate had 260 unit and 128 integration tests.
- Traceability (`platform/target/traceability/matrix.md`): all 65 P3b rows are `IMPLEMENTED` and `verified`; no row is `open`. `TraceabilityIT` (names, tags, kind `P` evidence for EVAL-15, kind `A:ADR-009`) passed with the gate flag on.
- The evaluation report written by the build (`platform/comply-adapters/target/eval/P3b-eval.md`) is byte-identical to `docs/superpowers/evidence/P3b-eval.md`.
- Prototype untouched (DEC-PROTO): root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md` and `.github` not modified. No Terraform file changed by this phase; no plan or apply.

## Approval

Gate PROC-08: **pending**. Not approved. Awaiting human review of this file, the evaluation and the not-done list.
