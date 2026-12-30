# RKG-1 — Stored catalog and ruleset diff: evidence

- Spec: `docs/superpowers/specs/2026-12-29-catalog-diff-design.md`
- Plan: `docs/superpowers/plans/2026-12-29-catalog-diff.md`
- Runbook: `docs/runbooks/catalog-diff.md` (and `docs/runbooks/carry-forward.md`, "Retired rules are not carried again")
- Branch: `rkg-1-catalog-diff`, worktree `.claude/worktrees/rkg-1`. Everything here is local. Nothing was pushed, planned, applied or deployed, no Google Cloud call was made, and no query was run against a deployed database.

## 1. Status: NOT GREEN

`./mvnw -q verify` does **not** exit 0 on this branch. Four tests of `JdbcCarryDecisionRepositoryIT` fail with
`release of a1 did not publish: FAILED [RETIRED_RULE_RESURRECTION]`, and `TraceabilityIT` fails because of them
(rule 6: RKG-03, RKG-06 and RKG-08 are IMPLEMENTED but their tests failed). They fail the same way on commit
`115f8b9` (HEAD before this task) in a clean checkout, so they predate this task. Cause, not fixed here: the RKG-24
guard reads a retired base rule for as long as its unit stays in the catalog, and `RKG03_aNewerRetireSupersedesAnOlderKeep`
retires a rule on a unit that stays, so later drafts in the same shared test database get the finding.
Everything else passed: no other failure in any module.

## 2. Commits

-` `115f8b9 Make the backfill IT restore dates and scope its audit checks; fail closed without a V15 row
-` `d0fe7ac Backfill catalog diffs for published history
-` `84cc8e7 Name the published version in a preview refusal and refuse a preview that straddles a publication
-` `7728a52 Serve catalog diff previews and stored diffs to operators
-` `0226934 Refuse to carry a rule a reviewer retired
-` `117799c Store the catalog diff in each publication
-` `8ce9586 Prove the stored diff re-sort with locators the database orders differently
-` `e21a333 Read stored diff rows back in the core's String order
-` `a2041de Normalize unit text and read and write catalog diffs
-` `27cdeee Compute the catalog and ruleset diff deterministically
-` `94b7668 Add the catalog diff tables and their guards (V16)

## 3. Java: `cd platform && ./mvnw -q verify`

Run with `-Dmaven.test.failure.ignore=true` so every module ran past the failing IT (without it the build stops at
comply-adapters, exit 1). Exit 0 with that flag; real exit without it: 1. Counts (surefire unit / failsafe integration), from the last run:

| Module | Unit | Integration |
|---|---|---|
| comply-core | 320 | - |
| comply-adapters | 196 | 202 (4 failures, all `JdbcCarryDecisionRepositoryIT`) |
| comply-observability | 10 | - |
| comply-api | 35 | 140 |
| comply-ingestion | 5 | 25 |
| comply-scan-worker | 10 | 20 |
| comply-crawler-perf | 48 | 2 |
| comply-traceability-check | 101 | 1 (`TraceabilityIT`: fails only on the rule 6 lines above) |

Fixed in this task so the check could run: `Phase`/`SpecRegister` did not know phase `RKG-1`; the extra `@Tag`s on
`JdbcCatalogDiffPublicationIT.RKG16_theStoredDiffEqualsARecomputation` broke rule 4.

## 4. Eval harness

`RegulatoryIntelligenceEvalIT`: 2 tests, 0 failures. dev 21 cases (14 carry + `diff-001`..`diff-007`), 0 failed; every scorer including `diff_match` 21/21 (non-diff cases skip it); regression 2 cases, 0 failed. `EvalHarnessSelfCheckTest` and `EvalDatasetFilesTest` pass.

## 5. Web: `cd web`

| Command | Exit | Result |
|---|---|---|
| `npm test` | 0 | 24 files, 123 tests passed |
| `npm run lint` | 0 | pass |
| `npm run api:check` | 0 | generated API types match |

## 6. Order check: `-Dfailsafe.runOrder=reversealphabetical`

Run for `comply-adapters` and `comply-api` (with `-Dmaven.test.failure.ignore=true`; recorded, not fixed). Both: 202 integration tests in comply-adapters, 10 failures: `JdbcCarryDecisionRepositoryIT` 8 of 9 (4 in default order) and `JdbcCarryForwardPublicationIT` 2 of 3. `RegulatoryIntelligenceEvalIT` passed in this order.

## 7. Open items

1. Decide how the RKG-24 guard and `JdbcCarryDecisionRepositoryIT` should coexist (above); until then the build is red.
2. Dev rollout order is in the runbook (backup, push, backfill once, read one diff). Not run.
