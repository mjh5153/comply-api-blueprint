# RGW-1 — Rule Governance Workbench read API: evidence

- Spec: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` (Gate A, a8218ea)
- Plan: `docs/superpowers/plans/2026-12-05-rgw-1-read-api.md` (Gate B, recorded at 306b081)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| 1 | e03cee5 | Register the RGW rows and rank RGW-1..RGW-5 between P5a and P5b |
| 2 | b94b3ad | Add the workbench read service and its port |
| 3 | 131d5b0 | Read drafts and proposals for the workbench with bounded queries and a proposal index |
| 4 | f3de78c | Serve the workbench draft and proposal reads |
| 4 (fix round 1) | a78a4d4 | Size the read cursor for the longest stored locator |
| 5 | 96d32fa | Allow cross-origin calls only from configured workbench origins |
| Final review fixes | 82796cd | Raise the read cursor cap to 4096 and pin read-route access order and plan index |
| 6 | (this evidence commit) | Record the RGW-1 read API gate evidence |

The final whole-branch review (opus) answered "With fixes". Commit 82796cd fixed I1 (cursor cap 4096), I2 (role and flag
are checked before parameters, with tests), M1 (a tampered cursor is 400, not 503), M2 (the plan test asserts the index
name) and M3 and M4 (Javadoc, drift). The re-review found all of them addressed. The review triaged 21 minor findings:
5 fixed, 16 deferred with rulings in the progress ledger.

## 2. What is now verified locally

| Requirement | Route or component | Proof |
|---|---|---|
| RGW-API-01 | `GET /v1/admin/catalog-drafts` (list, state filter, keyset cursor, limit) | `AdminReadApiIT#RGWAPI01_RGWAPI07_draftListPagesNewestFirstWithAnOpaqueCursor`, `AdminReadApiIT#RGWAPI01_RGWAPI03_RGWAPI07_badParametersAreInvalidRequests`, `AdminReadFlagOffIT#RGWAPI01_RGWAPI02_draftReadsDoNotDependOnTheAiFlag` |
| RGW-API-01 | Draft page query | `JdbcReviewReadRepositoryIT#RGWAPI01_RGWAPI06_draftPageIsNewestFirstWithRunFieldsAndCountsInTwoStatements`, `JdbcReviewReadRepositoryIT#RGWAPI01_stateFilterAndKeysetCursorAreStableAcrossInsertsAndTies` |
| RGW-API-01 | `ReviewReadService.drafts` | `ReviewReadServiceTest#RGWAPI01_draftPageFetchesOneExtraRowAndPointsNextAtTheLastItem`, `ReviewReadServiceTest#RGWAPI01_limitOutsideOneToOneHundredIsRefused`, `ReviewReadServiceTest#RGWAPI01_draftSummaryCountsEveryStatusWithZeroForMissingOnes` |
| RGW-API-01 | `ReadCursor` | `ReadCursorTest#RGWAPI01_RGWAPI03_cursorsRoundTripAndRejectAnythingElse`, `ReadCursorTest#RGWAPI01_cursorLengthCapIs4096` |
| RGW-API-02 | `GET /v1/admin/catalog-drafts/{draftId}` | `AdminReadApiIT#RGWAPI02_RGWAPI07_draftDetailShowsLatestValidationAndDraftHistory`, `AdminReadFlagOffIT#RGWAPI01_RGWAPI02_draftReadsDoNotDependOnTheAiFlag` |
| RGW-API-02 | Draft detail query and service | `JdbcReviewReadRepositoryIT#RGWAPI02_RGWAPI06_draftDetailAndDraftOnlyHistoryInThreeStatements`, `ReviewReadServiceTest#RGWAPI02_draftDetailCarriesTheLatestValidationAndUnknownDraftIsNotFound` |
| RGW-API-03 | `GET …/ai-proposals?view=summary` (proposal queue) | `AdminReadApiIT#RGWAPI03_RGWAPI07_proposalSummariesPageByLocatorAndTheFullListIsUnchanged`, `AdminReadApiIT#RGWAPI01_RGWAPI03_RGWAPI07_badParametersAreInvalidRequests`, `AdminReadFlagOffIT#NG05_RGWAPI03_RGWAPI04_proposalReadsAreHiddenWhenTheFlagIsOff`, `AdminReadFlagOffIT#NG05_RGWAPI03_RGWAPI04_flagIsCheckedBeforeParameters` |
| RGW-API-03 | Proposal page query, service, cursor | `JdbcReviewReadRepositoryIT#RGWAPI03_RGWAPI06_proposalPageOrdersByLocatorFiltersAndUsesTwoStatements`, `ReviewReadServiceTest#RGWAPI03_proposalPagePassesFilterAndCursorAndPropagatesUnknownDraft`, `ReadCursorTest#RGWAPI01_RGWAPI03_cursorsRoundTripAndRejectAnythingElse` |
| RGW-API-04 | `GET …/ai-proposals/{proposalId}` (evidence, provenance, history only) | `AdminReadApiIT#RGWAPI04_RGWAPI07_proposalDetailShowsEvidenceProvenanceAndHistoryOnly`, `AdminReadFlagOffIT#NG05_RGWAPI03_RGWAPI04_proposalReadsAreHiddenWhenTheFlagIsOff` |
| RGW-API-04 | Proposal detail query and service | `JdbcReviewReadRepositoryIT#RGWAPI04_RGWAPI05_RGWAPI06_proposalDetailCitesUnitsAndHidesCrossDraftIds`, `JdbcReviewReadRepositoryIT#RGWAPI04_aBodyWithoutSupportingLocatorsCitesOnlyItsUnit`, `ReviewReadServiceTest#RGWAPI04_proposalDetailIsReturnedOnlyUnderItsOwnDraft` |
| RGW-API-05 | Reviewer or publisher of the operator tenant only; one 404 for unknown and cross-draft proposals | `AdminReadApiIT#RGWAPI05_readsAreForReviewersAndPublishersOfTheOperatorTenant`, `AdminReadApiIT#RGWAPI05_RGWAPI07_roleIsCheckedBeforeParametersOnEveryReadRoute`, `AdminReadApiIT#RGWAPI05_unknownAndCrossDraftProposalsGetTheSame404`, `ReviewReadServiceTest#RGWAPI05_readsNeedReviewerOrPublisher`, `JdbcReviewReadRepositoryIT#RGWAPI04_RGWAPI05_RGWAPI06_proposalDetailCitesUnitsAndHidesCrossDraftIds` |
| RGW-API-06 | Bounded queries: statement counts per read, and an index scan on a draft with 15,000 proposals | `ReviewReadPlanIT#RGWAPI06_proposalPagesUseAnIndexOnADraftWithFifteenThousandProposals`, `JdbcReviewReadRepositoryIT#RGWAPI01_RGWAPI06_draftPageIsNewestFirstWithRunFieldsAndCountsInTwoStatements`, `JdbcReviewReadRepositoryIT#RGWAPI02_RGWAPI06_draftDetailAndDraftOnlyHistoryInThreeStatements`, `JdbcReviewReadRepositoryIT#RGWAPI03_RGWAPI06_proposalPageOrdersByLocatorFiltersAndUsesTwoStatements`, `JdbcReviewReadRepositoryIT#RGWAPI04_RGWAPI05_RGWAPI06_proposalDetailCitesUnitsAndHidesCrossDraftIds` |
| RGW-API-07 | Plain-integer limit 1..100, strict enums and cursors give 400; `Cache-Control: no-store` on every read response and read problem | `AdminReadApiIT#RGWAPI01_RGWAPI03_RGWAPI07_badParametersAreInvalidRequests`, `AdminReadApiIT#RGWAPI01_RGWAPI07_draftListPagesNewestFirstWithAnOpaqueCursor`, `AdminReadApiIT#RGWAPI02_RGWAPI07_draftDetailShowsLatestValidationAndDraftHistory`, `AdminReadApiIT#RGWAPI03_RGWAPI07_proposalSummariesPageByLocatorAndTheFullListIsUnchanged`, `AdminReadApiIT#RGWAPI04_RGWAPI07_proposalDetailShowsEvidenceProvenanceAndHistoryOnly`, `AdminReadApiIT#RGWAPI05_RGWAPI07_roleIsCheckedBeforeParametersOnEveryReadRoute` |
| RGW-API-08 | Exact-origin CORS on `/v1/*`, no credentials, refused by default, no effect without `Origin` | `WebOriginsApiIT#RGWAPI08_theConfiguredOriginGetsPreflightAndResponseHeadersWithoutCredentials`, `WebOriginsApiIT#RGWAPI08_otherOriginsMethodsAndHeadersAreRefused`, `WebOriginsApiIT#RGWAPI08_requestsWithoutAnOriginAreUnaffected`, `WebOriginsDefaultIT#RGWAPI08_withNoConfiguredOriginEveryCrossOriginRequestIsRefused`, `WebOriginsConfigurationTest#RGWAPI08_onlyExactHttpsOriginsOrLocalhostAreAccepted` |
| DEC-RGW-ORDER | RGW-1..RGW-5 rank between P5a and P5b | `RegisterRulesTest#DECRGWORDER_PROC02_rgwSlicesSitBetweenP5aAndP5b` |

The proposal reads also carry NG-05: with the AI flag off, the summary view and the proposal detail answer 404
`FEATURE_DISABLED` before identity (`AdminReadFlagOffIT`, two NG-05 tests above).

No test uses the network. The CORS tests use made-up origins under `.example.test`.

## 3. Gaps closed

- Operators can list drafts and proposals, and read a proposal's evidence, without an ID or database access.
- The API can serve a browser app from an exact origin.

## 4. Gate B decisions applied

Approved by the human on 2026-12-05 with the words "Approve gate b", on ff94907. D1–D11 as written; recorded in the plan
Status line at 306b081.

- **D1:** `Phase.ORDER` ranks RGW-1..RGW-5 between P5a and P5b; `DEC-RGW-ORDER` records it.
- **D2:** the admin contract path count moves from 7 to 10.
- **D3:** `V13` adds `rule_proposal_by_draft_locator` on `(draft_id, unit_locator, proposal_id)`, because the plan test
  showed a sequential scan without it (section 6).
- **D4:** proposal reads check the AI flag first; draft reads have no flag.
- **D5:** `ReviewActor.requireReader()` accepts a reviewer or a publisher; the existing proposal list keeps `VALIDATE`.
- **D6:** one 404 `PROPOSAL_NOT_FOUND` for any proposal that is not under the given draft.
- **D7:** CORS runs at `HIGHEST_PRECEDENCE + 15`, before authentication; a refused origin gets Spring's plain 403.
- **D8:** draft order tiebreak is `draftId` descending.
- **D9:** draft history holds draft decisions only.
- **D10:** bad parameters are 400 (not clamped); read problems carry `no-store`.
- **D11:** tests isolate themselves in the shared database with far-future seed instants.

Human decisions during execution:

- **Cursor cap.** The plan's 1024 characters was too small for a 512-code-point non-ASCII locator (Task 4 review). The
  human chose "Raise the cap" on 2026-12-05: 2784 (a78a4d4). The human then chose 4096 for readability the same day
  (82796cd). The worst valid cursor is 2784 characters; `ReadCursorTest` keeps `<= 2784` and adds `<= MAX_LENGTH` and
  `MAX_LENGTH == 4096`.

## 5. PROC-04: changed assertions

Each row was checked against `git diff 306b081 HEAD`.

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `AdminCatalogContractIT` | 114 | `assertThat(document.at("/paths").size()).isEqualTo(7);` | `assertThat(document.at("/paths").size()).isEqualTo(10);` | D2: three new paths; still an exact match |
| `SchemaIT` | 84 | `containsExactly("1", …, "11", "12")` | `containsExactly("1", …, "11", "12", "13")` | D3: V13 added; still an exact match |
| `MigrationRollbackIT` | 33 | `static final int LATEST = 12;` | `static final int LATEST = 13;` | D3: V13 added; still an exact match |
| `ApiInfoIT` | 54 | `containsEntry("schemaVersion", "12")` | `containsEntry("schemaVersion", "13")` | D3: V13 added; still an exact match |
| `ApiRuntimeIT` | 119 | `containsEntry("schemaVersion", "12")` | `containsEntry("schemaVersion", "13")` | D3: V13 added; still an exact match |

`MigrationRollbackIT` also has its class Javadoc (lines 26–27) updated from V12 to V13. It is a comment, not an
assertion.

No other existing assertion changed. Task 5 and the final fix wave added tests only.

Test-helper refactors, no assertion changed:

- `ReviewSeeds.seed` gains a `createdAt` parameter; the old signature delegates to it (new `nistDraftCreatedAt`).
- `AgentSeeds.stagedProposal` is split so it calls the new `stagedProposalOn`; the file also gains `extraProposal` and
  `bulkProposals`, and the marker `@Implements` gains `RGW-API-06`.
- `RegisterRulesTest` gains a test and removes no line.

Data file change outside any test: `platform/data-dictionary/purpose-register.yaml` gained an `indexes:` entry and an
`accessPaths:` entry for `rule_proposal_by_draft_locator`, because
`PurposeRegisterIT#DATA41_everyIndexBeyondKeysAndEveryRegisteredAccessPathIsBackedByARealIndex` requires every
non-constraint index to be registered (Task 3, deviation 1).

## 6. Query plans

`EXPLAIN` on a draft holding 15,000 proposals (`ReviewReadPlanIT`). V13 was added.

Before V13 (the test failed on the sequential scan):

```
first page:
Limit  (cost=1636.59..1636.65 rows=26 width=119)
  ->  Sort  (cost=1636.59..1674.09 rows=15001 width=119)
        Sort Key: unit_locator, proposal_id
        ->  Seq Scan on rule_proposal  (cost=0.00..1209.03 rows=15001 width=119)
              Filter: (draft_id = '<uuid>'::uuid)

next page:
Limit  (cost=1404.03..1404.10 rows=26 width=119)
  ->  Sort  (cost=1404.03..1422.78 rows=7500 width=119)
        Sort Key: unit_locator, proposal_id
        ->  Seq Scan on rule_proposal  (cost=0.00..1190.27 rows=7500 width=119)
              Filter: ((draft_id = ...) AND (ROW(unit_locator, proposal_id) > ROW('nist:bulk-07500', '0000...')))
```

After V13 (`rule_proposal_by_draft_locator` on `(draft_id, unit_locator, proposal_id)`):

```
first page:
Limit  (cost=0.29..5.30 rows=26 width=119)
  ->  Index Scan using rule_proposal_by_draft_locator on rule_proposal  (cost=0.29..2892.48 rows=15001 width=119)
        Index Cond: (draft_id = '<uuid>'::uuid)

next page:
Limit  (cost=0.29..7.92 rows=26 width=119)
  ->  Index Scan using rule_proposal_by_draft_locator on rule_proposal  (cost=0.29..2200.88 rows=7498 width=119)
        Index Cond: ((draft_id = ...) AND (ROW(unit_locator, proposal_id) > ROW('nist:bulk-07500', '0000...')))
```

Since 82796cd, `ReviewReadPlanIT` also asserts that the plan names `rule_proposal_by_draft_locator`, so a different
index cannot satisfy it.

## 7. Security pass

Spec §8 check, read-only, against HEAD 82796cd. Every item passes.

| Check | Result | Where |
|---|---|---|
| Every new route resolves identity and role before reading any parameter | Pass | `AdminDraftReadController.java:47,58` call `reader()` (lines 63–67: `operators.actorFor` then `requireReader()`) before `ReadParams`, `ReadCursor` or `id()`. `AdminAiProposalController.java:107–108` (summary) and `126–127` (detail) call `actor()` then `requireReader()` before the `view`, `status`, cursor, limit or ID parsing. Pinned by `AdminReadApiIT#RGWAPI05_RGWAPI07_roleIsCheckedBeforeParametersOnEveryReadRoute` |
| Proposal reads check the AI flag before identity | Pass | `AdminAiProposalController.java:178–184`: `actor()` throws `FEATURE_DISABLED` when `enabled` is false, then calls `operators.actorFor`. Pinned by `AdminReadFlagOffIT#NG05_RGWAPI03_RGWAPI04_flagIsCheckedBeforeParameters` |
| No response carries a prompt, model output, storage URL or token | Pass | `ProposalDetailResponse.java:9–11` fields: proposalId, draftId, unitLocator, status, proposal, findings, citedUnits, history, modelId, promptVersion, stagedAt. `AdminReadApiIT.java:235–237` asserts that exact field list |
| No log line carries a message, body, locator or subject | Pass | `grep -n 'LOG\.'` on the two controllers: `AdminDraftReadController.java:82` (`event=draft_read_error`, `error_type` simple class name) and `AdminAiProposalController.java:223` (`event=ai_proposal_error`, `error_type`). Nothing else logs |
| Every SQL value is a bound parameter; concatenated fragments are fixed strings | Pass | `JdbcReviewReadRepository.java`: `draftPageSql` (89–94) and `proposalPageSql` (96–107) append only literal fragments chosen by two booleans; `DECISION_COLUMNS` (77–78) and `SUMMARY_SELECT` are constants, and the two `where` strings appended at 125 and 131–132, 181–182 are literals. Values (`fetch`, `state`, `status`, `createdAt`, `draftId`, `locator`, `proposalId`, `d`, `p`, `ids`) all go through `.param(...)` |
| The cursor is decoded, length-capped and parsed strictly; a bad cursor is 400 | Pass | `ReadCursor.java:83–92` rejects empty, over 4096 characters and bad base64url; `35–64` check the prefix, part count, instant range, locator length and NUL; `67–77` accept only canonical UUIDs. Every failure throws `InvalidRequest`, mapped to 400. `ReadCursorTest` and `AdminReadApiIT#RGWAPI01_RGWAPI03_RGWAPI07_badParametersAreInvalidRequests` cover it |
| CORS: no wildcard, no credentials, refused by default | Pass | `WebOriginsConfiguration.java:24–26` pattern allows only an exact https origin or `http://localhost`, so `*` fails at startup (`54–56`, naming the position only); `34` `setAllowCredentials(false)`; `47–48` an empty list gives no allowed origin. `WebOriginsDefaultIT` proves the refusal |

## 8. Gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-1 -Dcomply.gate=true`
- Commit: 82796cd, plus the uncommitted Step 1 edits to the spec and `platform/README.md` (committed with this evidence).
- Result: BUILD SUCCESS (all 8 modules; the traceability check ran with `-Dcomply.gate=true`).
- Finish time: 2026-12-05T14:09:09-05:00 (started 13:55:53).
- Total time: 13:11 min.
- Tests: 862 run, 0 failures, 0 errors, 0 skipped. Counted by summing the `tests`, `failures`, `errors` and `skipped`
  attributes of the `<testsuite>` element in all 224 `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files
  (a short Python script), and cross-checked against Maven's per-module "Tests run" summary lines in the build log.
  Unit (surefire) 536, integration (failsafe) 326:

  | Module | Unit | Integration |
  |---|---|---|
  | comply-core | 253 | - |
  | comply-adapters | 143 | 153 |
  | comply-observability | 10 | - |
  | comply-api | 28 | 127 |
  | comply-ingestion | 5 | 25 |
  | comply-scan-worker | 10 | 20 |
  | comply-traceability-check | 87 | 1 |

## 9. Still open

- `COMPLY_WEB_ORIGINS` is not set in any environment. Terraform for it is RGW-5.
- Dev has no proposals (AI proposals are off), so the read API is exercised against fixtures only until RGW-OPS-01.
- The web app (RGW-2..RGW-4) and its deployment (RGW-5).
- `V13` is not `CREATE INDEX CONCURRENTLY`. That is fine at the current size (dev has 0 proposals); revisit before
  large production volumes.
- The pre-existing full proposal list (`GET …/ai-proposals` without `view`) returns 200 without `no-store`; this is
  outside RGW-API-07. The 401 problems from the bearer filter carry no `no-store` either, outside D10.
- Carried to RGW-5: the CORS port pattern accepts `:0`, `:99999` and default ports that never match a browser
  `Origin`; there is no `server.forward-headers-strategy`, which matters for same-origin detection behind TLS
  termination.
- Carried to RGW-2: an IT that an allowed origin's 401 keeps `Access-Control-Allow-Origin`; the OpenAPI document lists
  the view parameters on the full list, which ignores them.
- The other deferred minor findings (16 of 21) and their rulings are in the progress ledger,
  `.superpowers/sdd/2026-12-05-rgw-1-read-api/progress.md`.

## 10. PROC-08

Approved by the human on 2026-12-05 ("Approve RGW-1 gate"), on eb95449.
