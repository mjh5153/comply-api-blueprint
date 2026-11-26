# P3a gate evidence

## Scope
This gate covers the register rows with Phase `P3a`: `DEC-P3-SPLIT` and the 21 requirement rows
(22 rows in all; `grep -c "| P3a |.*| IMPLEMENTED |"` on the umbrella spec gives 22). DEC-P3-SPLIT is
marked IMPLEMENTED on the precedent of DEC-P2-SPLIT, by controller ruling. Verification kind `P`
needs a mention in this directory, so this file cites DEC-P3-SPLIT.

Specs and plan: umbrella `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`,
per-phase spec in `docs/superpowers/specs/`, plan `docs/superpowers/plans/2026-11-26-phase-3a-review-publish.md`.
Runbook: `docs/runbooks/review-publish.md`.

| ID | Implements location | Verifying test(s) |
|---|---|---|
| DEC-P3-SPLIT | `Phase.java`, this file | `RegisterRulesTest#DECP3SPLIT_PROC02_phaseThreeSlicesOrderBetweenP2bAndP4` |
| FR-07 | `ReviewService` | `ReviewServiceTest#FR07_AGT05_approveMovesValidatedToHumanApprovedAndRecordsTheApprover`, `AdminCatalogApiIT#FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished` |
| AGT-05 | `ReviewService`, `PublicationService` | `ReviewServiceTest#FR07_AGT05_approveMovesValidatedToHumanApprovedAndRecordsTheApprover`, `PublicationServiceTest#AGT05_FR07_onlyAHumanApprovedDraftCanBePublished` |
| SCAN-23 | `PublicationService`, `OperatorAccess` | `PublicationServiceTest#SCAN23_theApproverCannotPublishTheDraftTheyApproved`, `AdminCatalogApiIT#SCAN23_separationOfDutiesHoldsEvenForAPrincipalWithBothRoles` |
| DATA-18 | `ReviewDecision`, V7 | `ReviewDecisionTest#DATA18_oneReviewRecordCarriesActionOutcomeActorRoleTimeReasonAndFindings`, `JdbcReviewRepositoryIT#DATA18_DATA11_decisionsAreStoredInsertOnly` |
| FR-13 | `AdminCatalogDraftController` | `AdminCatalogApiIT#FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished` |
| SCAN-07 | `AdminCatalogDraftController` | `AdminCatalogApiIT#FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished` |
| TEST-17 | `admin-catalog.yaml`, `AdminCatalogContractIT` | `AdminCatalogContractIT#TEST17_everyAdminResponseMatchesTheOpenApiDocument`, `#TEST17_everyErrorCodeHasADocumentedProblemResponse` |
| DATA-11 | V7 | `PublishedTablesIT#DATA11_INV01_publishedRowsRejectUpdateDeleteAndTruncateEvenForTheSuperuser`, `JdbcReviewRepositoryIT#DATA18_DATA11_decisionsAreStoredInsertOnly` |
| INV-01 | `CatalogVersion`, V7 | `VersionRecordsTest#INV01_AGT22_versionRecordsAreImmutableAndSharedCatalogScoped`, `PublishedTablesIT#DATA11_INV01_publishedRowsRejectUpdateDeleteAndTruncateEvenForTheSuperuser` |
| AGT-22 | `CatalogVersion`, `RulesetVersion` | `VersionRecordsTest#INV01_AGT22_versionRecordsAreImmutableAndSharedCatalogScoped` |
| ING-19 | `PublicationService`, V7 | `PublicationServiceTest#NORM19_ING19_publishAdvancesThePointerAndSupersedesThePrevious`, `JdbcPublicationRepositoryIT#ING19_NORM19_concurrentPublishesCommitExactlyOnePointerAdvance` |
| NORM-15 | `JdbcPublicationRepository` | `JdbcPublicationRepositoryIT#NORM15_AC06_INV03_aFailureAtAnyStepLeavesNoPartialPublication` |
| NORM-16 | `PublicationService`, `ReviewService` | `PublicationServiceTest#NORM16_publishReverifiesTheRunAndItsStoredUnits`, `JdbcReviewRepositoryIT#FR07_NORM16_aSnapshotCarriesTheRunAndAPerUnitSchemaResult` |
| NORM-17 | `CatalogVersion`, `RulesetVersion`, `PublicationService` | `PublicationServiceTest#NORM17_NORM18_publishCreatesCatalogAndEmptyRulesetVersionsAndAnAuditEvent`, `JdbcPublicationRepositoryIT#NORM17_NORM18_TF12_publishStoresVersionsMembersStatusAuditAndDecision` |
| NORM-18 | `PublicationService`, `JdbcPublicationTx` | same as NORM-17 |
| NORM-19 | `PublicationService`, V7 | `PublicationServiceTest#NORM19_ING19_publishAdvancesThePointerAndSupersedesThePrevious`, `JdbcPublicationRepositoryIT#ING19_NORM19_concurrentPublishesCommitExactlyOnePointerAdvance` |
| AC-06 | `JdbcPublicationRepository` | `JdbcPublicationRepositoryIT#NORM15_AC06_INV03_aFailureAtAnyStepLeavesNoPartialPublication`, `AdminCatalogApiIT#AC06_INV03_twoConcurrentPublishesGiveOne200AndOne409` |
| INV-03 | `JdbcPublicationRepository` | same as AC-06 |
| TF-12 | `JdbcPublicationTx`, `PublicationService`, runbook | `JdbcPublicationRepositoryIT#NORM17_NORM18_TF12_publishStoresVersionsMembersStatusAuditAndDecision` |
| AGT-29 | V7, `PublisherPool` | `PublishedTablesIT#AGT29_onlyThePublisherRoleCanWritePublishedTablesOrMoveThePointer`, `AdminCatalogUnconfiguredPublisherIT#AGT29_anUnconfiguredPublisherPoolFailsClosedWith503` |
| OBS-08 | `MicrometerReviewTelemetry`, `ReviewGauges` | `ReviewObservabilityIT#OBS08_draftAgeAndPublicationLagGaugesAndOneReviewActionLogPerAction` |

The matrix (`platform/target/traceability/matrix.md`) lists the complete set of tagged tests per row;
it may name more tests than this table.

## Build evidence
- Gate (re-run after the final fix wave): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P3a -Dcomply.gate=true`: BUILD SUCCESS (log `/private/tmp/claude-501/p3a-gate-2.log`, total 05:52 min). Run on commit f9b393d (the fix wave's code commit) with this record's edits, the runbook and the register edit uncommitted; the docs commit follows this build. This replaces the earlier gate run on d4759f6 (log `/private/tmp/claude-501/p3a-gate.log`, 258 unit and 128 integration tests, BUILD SUCCESS), which preceded the fix wave.
- Earlier gate attempt failed once: `TraceabilityIT` rule 6 / gate, "DEC-P3-SPLIT IMPLEMENTED but no evidence record cites DEC-P3-SPLIT" (kind `P` needs a mention in `docs/superpowers/evidence/`). Fixed by writing this record, which cites it. No check was changed or loosened.
- Unit tests (surefire): comply-core 117, comply-adapters 65, comply-observability 7, comply-api 6, comply-ingestion 5, comply-scan-worker 0 (none), comply-traceability-check 60; total 260.
- Integration tests (failsafe): comply-adapters 62, comply-api 34, comply-ingestion 25, comply-scan-worker 6, comply-traceability-check 1; total 128.
- Failures 0, errors 0, skipped 0 in every module.
- Traceability (`platform/target/traceability/matrix.md`): all 22 P3a rows (21 requirements and DEC-P3-SPLIT) are `IMPLEMENTED` and `verified`; no row at or before P3a is open (zero `open` rows in the matrix). The build prints no summary line; the matrix is the evidence.
- Prototype untouched (DEC-PROTO): root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` and `.github` not modified. No Terraform file changed; no plan or apply (PRE-05).

## PROC-01: sources of truth and deviations
Deviations from the plan, each recorded in `.superpowers/sdd/2026-11-26-phase-3a-review-publish/progress.md`:
- Task 1: the FR-13 register quote had to stay verbatim (RegisterRules rule 1), so the P4 note moved to the §16 DEC-P3-SPLIT notes. The checker was not changed.
- Task 3: `CurrentPointer`, `LockedDraft` and `RunRecord` live in `review.application`, not `review.application.port`, because the ARCH-02 rule requires `..application.port..` to hold interfaces only. Loosening that rule is forbidden (PROC-04).
- Task 3: the plan's `NORM16_...` test and `NORM19_ING19_...` fake did not work as written (see PROC-04 notes below, "new tests adapted").
- Task 4: the concurrency IT barrier and four SQL-error assertions in new tests were adapted (see below).

## Decisions (Gate B, approved 2026-11-26)
Items marked human were explicit decisions at Gate B; the rest are corrections the plan makes.
1. (human) Catalog membership: a catalog version is cumulative and its members are runs (`catalog_version_member(catalog_version_id, run_id)`), replacing the spec's `catalog_version_unit`. Next members = previous members minus any run with the same `(source_id, request_key)`, plus the draft's run. `CURRENT_CONFLICT` = the current catalog already holds a run with the same source, request key and content hash.
2. (human) `CatalogVersionId` becomes a string (`catalog_<yyyy>_<mm>_<dd>_<n>`, at most 64 characters); `random()` is removed; new `RulesetVersionId` follows the same pattern. `KernelTypesTest:101` is replaced by a stronger assertion.
3. (human) Phase `P3` no longer exists: `Phase.ORDER` is `P0, P1, P2a, P2b, P3a, P3b, P4, P5` and `"P3"` throws. `RegisterRulesTest:68,72` change to `"P3a"`.
4. (human) Test tokens carry roles: `test:<uuid>:<sub>:<ROLE,ROLE>`; the three-part form still yields `analyst`.
5. (human) `SchemaIT.SHARED_TABLES` gains six tables.
6. (human) REL-09 budget: `InfraPolicyTest.connectionBudget` adds `apiInstances x publisherPoolSize` (2). Prod 36 + 6 = 42 <= 50; dev 17 + 2 = 19 <= 50.
7. (human) `PurposeRegisterIT` log vocabulary gains `review_action`, `draft_id`, `subject_ref`, `outcome`, `reason`.
8. Correction: the audit table is `comply.catalog_audit_event` (V3, `SELECT, INSERT` already granted to `publisher`); V7 adds no audit grant.
9. Correction: `DraftValidator` stays in `review.domain` and takes a `DraftSnapshot` with a precomputed `schemaValid` flag; the adapter computes it through the new port `UnitSchemaCheck`, implemented by `NetworkntCanonicalValidator`.
10. The publisher pool is not a `DataSource` bean; `ReviewAdapters` owns a `PublisherPool`. A blank URL gives a repository that throws `UNAVAILABLE` (503), so an unconfigured service fails closed.
11. Transactions are programmatic; publication runs at `SERIALIZABLE`. SQLSTATE `40001`, `40P01`, `23505` and a lost compare-and-set become `PUBLICATION_CONFLICT`; connection failures become `UNAVAILABLE`.
12. One exception type, `ReviewException(ReviewErrorCode)`, carries every workflow error code; its message is the code only (OBS-03). HTTP statuses are mapped in `comply-api` only.
13. Reject reasons are a fixed enum (no free text).
14. `OperatorAccess` compares the tenant id only; unset, blank and malformed values are covered by `OperatorAccessTest`.
15. `TenantRefHasher` gains `refForSubject(String)` giving `sr_` plus 32 hex characters, same key.
16. Retention: `review_decision` and the five published tables use `POL-REG-EVIDENCE`; REJECTED drafts follow `POL-OPS-ATTEMPT`. This closes P2b decision 7.
17. `ApiInfoIT:54` and `ApiRuntimeIT:119` expect `schemaVersion` `"7"` (was `"6"`).
18. The FR-13 register row gets the note from spec section 2 (P3a covers administrative publication; P4 names FR-13 again).
19. The previous catalog version's draft stays `PUBLISHED`; supersession is recorded only in `catalog_version_status`.
Execution rulings (controller): DEC-P3-SPLIT is also marked IMPLEMENTED (DEC-P2-SPLIT precedent); `SchemaIT:78` is added to the PROC-04 list.

## PROC-04: changed assertions
No assertion was removed or loosened. Changes to existing tests, each with file:line, old, new and reason:
- `platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/KernelTypesTest.java:101`
  - Old: `assertThat(CatalogVersionId.random().value()).isNotNull();`
  - New: `assertThat(CatalogVersionId.of("catalog_2026_11_26_1").value()).isEqualTo("catalog_2026_11_26_1");` plus `assertThatThrownBy(() -> CatalogVersionId.of("catalog_2026_11_26_0")).isInstanceOf(IllegalArgumentException.class);`
  - Reason: `random()` was removed with the string id (decision 2); the new check is exact-value plus malformed-id rejection, stronger than not-null.
- `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java:68` and `:72`
  - Old: `Phase.rank("P3")` and `Phase.isDue("P2b", "P3")`. New: `"P3a"` in both.
  - Reason: Phase `P3` no longer exists (decision 3). Same meaning: the slice after P2b.
- `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java:27-29` (`SHARED_TABLES`, an exact list)
  - Old: ends `"normalization_run", "normalized_unit", "catalog_draft"`. New: adds `review_decision`, `catalog_version`, `catalog_version_member`, `ruleset_version`, `catalog_version_status`, `current_published`.
  - Reason: the six V7 tables are now checked as shared tables (decision 5). Strengthens the test.
- `SchemaIT.java:78` (`ARCH22_TF10_TEST04...`)
  - Old: `containsExactly("1", "2", "3", "4", "5", "6")`. New: `containsExactly("1", "2", "3", "4", "5", "6", "7")`.
  - Reason: V7 was added in Task 4. Still an exact pin. Not named in the plan; found by the Task 4 implementer.
- `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java:239` (log-key allow-list)
  - Old: ends `..."failure_reason", "unit_count"`. New: adds `review_action`, `draft_id`, `subject_ref`, `outcome`, `reason`.
  - Reason: decision 7; extends the allowed set for the new log event. The real enforcement stays in `ObservabilityIT` against the register.
- `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java` (`connectionBudget`, line 73; new helper `publisherPoolSize()` at line 98)
  - Old: budget sum without the publisher pool. New: `+ apiInstances * publisherPoolSize()`, read from `publisher-pool-size` in comply-api's `application.yaml` (the helper fails if it is missing).
  - Reason: decision 6. The `<= maxConnections` (50) assertions are unchanged.
- `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:54` and `ApiRuntimeIT.java:119`
  - Old: `schemaVersion` `"6"`. New: `"7"`. Reason: V7 (decision 17).

Notes on new tests that differ from the plan's code (not PROC-04; no existing assertion changed, same strings or stronger):
- Task 3, `PublicationServiceTest` NORM16 test: the plan's `approved(sameContent)` ran after the first publish, so validation correctly reported `CURRENT_CONFLICT` and approval threw `ILLEGAL_TRANSITION`. Both drafts are now approved before the first publication; the assertions are unchanged.
- Task 3, `ReviewFakes.Store` for the NORM19 test: setting `pointerVersion = 99` did not simulate a lost race, because the fake's read and compare-and-set share the field. The fake gained `loseNextPointerCas` (the CAS returns false once); the assertion (`PUBLICATION_CONFLICT`) is unchanged.
- Task 4, `JdbcPublicationRepositoryIT` concurrency test: the barrier moved from `nextCatalogSequence` to `currentPointer`, because the service calls `currentPointer()` (`SELECT ... FOR UPDATE`) first and the second transaction blocks there. The test asserts exactly one `PUBLISHED` and one `PUBLICATION_CONFLICT`.
- Task 4, four new-test assertions (`JdbcReviewRepositoryIT` x2, `PublishedTablesIT` x2) moved from `hasMessageContaining("append-only" / "permission denied")` to `.rootCause().hasMessageContaining(...)`, because Spring's `BadSqlGrammarException` message omits the server text. The same strings are asserted (existing pattern: `JdbcNormalizationRepositoryIT:103`).
- Process: Tasks 3, 4 and 6 did not record a separate RED run (implementation written with the tests).

## Carry-overs, open for the human

### DEC-CRED (rotate before the first deployment)
Two leaked database passwords remain in git history. They must be rotated before the first deployment. They are referred to here only by path:line, SHA-256 prefix and length, never by value; no credential is added to any allowlist or ignore file.

### New this phase
- Deployment secrets needed before deployment and not yet created: `COMPLY_OPERATOR_TENANT_ID`, and `COMPLY_PUBLISHER_DB_URL`, `COMPLY_PUBLISHER_DB_USER`, `COMPLY_PUBLISHER_DB_PASSWORD` (a LOGIN member of `publisher`). Without them: 403 `NOT_OPERATOR` and 503 `UNAVAILABLE`. P3a changes no Terraform file.
- For the human, risk (Task 4, plan-mandated): `GRANT UPDATE (state, version) ON catalog_draft TO api_rw` lets direct SQL change a draft's state, including to `PUBLISHED`; there is no database transition guard. The application enforces transitions; the database does not.
- (strengthened in the final fix wave, F3) For the human (Task 6, plan-mandated): `ReviewObservabilityIT` `assertThat(waiting).isNotNull()` (line 143; the ledger said 516) asserts nothing useful, and the `draft_parsed` age is only asserted `>= 0.0`, which the initial value 0.0 satisfies.
- No alert exists for the two suggested review alerts (human_approved draft age above 7 days; publication lag above 14 days). The runbook states them.

### Carried from earlier phases
- SEC-19 secret scan was not run (P2b decision 41). It must run before merge or first deployment.
- The M-3 test question (P2a final review M-3, `OBS07_anExceptionFromTheWork...`): no decision was given on loosening it; that assertion is unchanged.
- The three P1 deviations marked PENDING in `P1-gate.md`, and the `source_check` purpose-register disposition (P2a Task 8, PENDING).
- `infra/terraform/env/dev/.terraform.lock.hcl` and `infra/terraform/env/prod/.terraform.lock.hcl` have uncommitted changes; they were never staged.

### Deferred minors (task ledger)
Task 1
- `RegisterRulesTest.java:675` `@Implements` is on the new DECP3SPLIT test only; the sibling DECP2SPLIT test has none (inconsistent, harmless).

Task 2
- `CatalogVersionId` / `RulesetVersionId` patterns accept impossible dates (`catalog_2026_13_45_1`); an optional `LocalDate` parse would reject them.
- `CatalogVersion.previous` may equal its own id (no self-reference check).
- `DraftSnapshot.recordedUnitCount` is stored but unused by `DraftValidator`.
- `ReviewDecisionTest` negatives assert only `IllegalArgumentException`, not which rule.

Task 3
- Package-level cycle `review.application` <-> `review.application.port`; the records (`CurrentPointer`, `LockedDraft`, `RunRecord`) could move to `review.domain`.
- No unit test for the publish-time `!run.succeeded()` branch (`PublicationService.java:131`).

Task 4
- (fixed in the final fix wave, F2) (plan-mandated) `JdbcReviewRepository.snapshot` runs the `units()` query inside the outer `RowMapper` (two API-pool connections per snapshot; pool-exhaustion risk).
- (plan-mandated) `PublisherPool` instances in `JdbcPublicationRepositoryIT` and `PublishedTablesIT` are never closed (Hikari leak in tests).
- The lost-CAS branch is not hit by the concurrency IT (`FOR UPDATE` wins first); it is covered at unit level by the Task 3 NORM19 `loseNextPointerCas`.
- (fixed in the final fix wave, F4: renamed "status append") The purpose-register entry said "idempotent status append", but `appendStatus` is a plain INSERT (a duplicate gives `PUBLICATION_CONFLICT`).
- The concurrency IT interceptor Javadoc still says "every call waits".
- (plan-mandated, risk for gate; see Decisions needed at the gate, item 3) the `catalog_draft` UPDATE grant to `api_rw`, flagged above.

Task 5
- `AdminCatalogDraftController` parses the draft id and reject body before the `actor()` check, so a non-operator gets 400, not 403, on a malformed id.
- Only `HttpMessageNotReadable` and `InvalidRequest` are mapped to problem+json; 415 and 405 fall through to the framework default body.
- `MicrometerReviewTelemetry`'s log in `finally` could throw `NullPointerException` on null arguments and mask the real result.
- `TestTenantAuthenticator` with duplicate roles: `Set.of` throws `IllegalArgumentException`, giving 500 (test-only).
- There is no unit test of the `AdminProblems` mapping table.

Task 6
- (strengthened in the final fix wave, F3) `ReviewObservabilityIT` weak assertion, flagged above.
- `ReviewObservabilityIT` parses every stdout line as JSON (fragile if non-JSON output appears); the ledger cited line 497, the file has 145 lines.
- `ReviewGauges` refresh interval `PT30S` is hardcoded.

## Final review fix wave
Code commit f9b393d ("Fix commit-time error translation, single-connection snapshots and the gauge assertions"); docs in the commit that follows it.
- F1: `PublisherPool` and `JdbcReviewRepository` use `JdbcTransactionManager` (a commit-time `SQLException` becomes a `DataAccessException`); `ReviewDataAccess.translate` also inspects the SQLSTATE of a `TransactionSystemException` (40001 gives the given conflict, class 08 gives UNAVAILABLE). New unit tests `ReviewDataAccessTest#FR07_DATA18_aSerializationFailureAtCommitMapsToTheGivenConflict` and `#FR07_DATA18_aConnectionFailureAtCommitMapsToUnavailable` (RED run seen: both failed with the `TransactionSystemException` check removed).
- F2: `JdbcReviewRepository.snapshot` maps the draft row first, then loads units, inside one read-only transaction (one connection, one consistent view). `JdbcReviewRepositoryIT` unchanged and green.
- F3: `ReviewObservabilityIT` seeds the waiting draft 3600 s old and the published draft 7200 s old, and asserts the `draft_parsed` age is `> 0` and between 3000 and 7200 s and the publication lag is `> 0` and between 6000 and 8000 s. `created_at` is immutable (V7 trigger), so the new test-only seeder `ReviewSeeds.nistDraftCreatedSecondsAgo` sets the age at insert; the existing `assertThat(waiting).isNotNull()` was kept (nothing removed, nothing loosened).
- F4: purpose-register access path renamed "status append" (no test keys on the name); the runbook now says triggers reject UPDATE, DELETE and TRUNCATE for every role including the superuser and that an owner or superuser could still disable them (outside normal operation); the Task 3 deferred minors were added above.
- PROC-04: no existing assertion was removed or changed in this wave.

## Decisions needed at the gate
1. **Parser fixes cannot be published for unchanged source content.** `CatalogMembership.conflicts` treats same source + request key + content hash as a conflict and ignores parser id, parser version and canonical schema version. A re-normalization with a fixed parser (same hash) is refused at validate (`CURRENT_CONFLICT`) and publish (`PUBLICATION_CONFLICT`). Options: (a) compare the full reuse key or the run id, with a new test; (b) accept for P3a and record as a known limitation (parser fixes publish only when the source changes).
2. **An older draft can replace newer published content.** `CatalogMembership.next` replaces the current member for the same source and request key regardless of age; publishing older draft A after newer draft B rolls the catalog back silently. Options: (a) refuse, or add a validator finding, when the draft's run is older than the current member's; (b) accept for P3a, rely on reviewers rejecting with `SUPERSEDED_BY_NEWER_DRAFT`, and document it in the runbook.
3. **The database does not enforce the draft state machine.** `api_rw` (and `ingestion_rw`) can `UPDATE catalog_draft SET state` to any value and insert `review_decision` rows directly; via direct SQL on those roles a REJECTED draft could be re-approved and published and separation of duties bypassed. Published tables and the pointer remain publisher-only (AGT-29 holds). Options: (a) a `BEFORE UPDATE` trigger enforcing legal transitions and allowing `→ PUBLISHED` only with a matching `catalog_version`; (b) accept as defence-in-depth risk for P3a.

## Closed
- P2b decision 7 (draft retention): closed by Gate B decision 16 (`catalog_draft` REJECTED drafts follow `POL-OPS-ATTEMPT`; published tables and review decisions `POL-REG-EVIDENCE`).

## Known limitations
- The runbook's observability thresholds are suggestions; no alert policy is deployed.
- Restoring an earlier catalog version as current is P4; P3a can only publish a corrected draft.
- Terraform is unchanged in P3a; the new secrets and the operator tenant must be provisioned at the first deployment, which needs human approval (PRE-05).

## PROC-08: Phase 3a approval
- Approved by the human on 2026-11-26 at commit a42b137, in these words: "Approve P3a".
- The approval gave no answer to Decisions needed at the gate, items 1-3. They stay open, are not recorded as accepted, and must be answered before P3b's plan (Gate B).
- The approval does not cover the open items above. The SEC-19 secret scan (P2b decision 41) and credential rotation (DEC-CRED) are still required before merge or first deployment.
