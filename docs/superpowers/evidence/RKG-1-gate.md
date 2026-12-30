# RKG-1 — Stored catalog and ruleset diff: evidence

- Spec: `docs/superpowers/specs/2026-12-29-catalog-diff-design.md`
- Plan: `docs/superpowers/plans/2026-12-29-catalog-diff.md`
- Runbook: `docs/runbooks/catalog-diff.md` (and `docs/runbooks/carry-forward.md`, "Retired rules are not carried again")
- Branch: `rkg-1-catalog-diff`, worktree `.claude/worktrees/rkg-1`. Everything here is local. Nothing was pushed, planned, applied or deployed, no Google Cloud call was made, and no query was run against a deployed database.

## 1. Status: GREEN (default order)

`./mvnw -q verify` exits 0 on this branch, including `TraceabilityIT` and `ArchitectureTest`. The earlier red build
(four `JdbcCarryDecisionRepositoryIT` tests failing with `RETIRED_RULE_RESURRECTION`, and `TraceabilityIT` rule 6 as a
knock-on) came from the RKG-24 guard refusing every later publication once a reviewer retired a rule whose unit stayed
in the catalog. Owner decision 2026-12-30: exclude quietly instead of refusing. A base rule whose proposal has an
effective `RETIRE` in a published draft is now left out of carry-forward with no finding and no refusal, and
`RETIRED_RULE_RESURRECTION` no longer exists. One known limit: in `-Dfailsafe.runOrder=reversealphabetical` the two
classes in section 6 still fail (a shared-database order dependence unrelated to the guard).

## 2. Commits

-` `115f8b9 Make the backfill IT restore dates and scope its audit checks; fail closed without a V15 row
-` `d0fe7ac Backfill catalog diffs for published history
-` `84cc8e7 Name the published version in a preview refusal and refuse a preview that straddles a publication
-` `7728a52 Serve catalog diff previews and stored diffs to operators
-` `0226934 Refuse to carry a rule a reviewer retired (later changed to exclude quietly)
-` `117799c Store the catalog diff in each publication
-` `8ce9586 Prove the stored diff re-sort with locators the database orders differently
-` `e21a333 Read stored diff rows back in the core's String order
-` `a2041de Normalize unit text and read and write catalog diffs
-` `27cdeee Compute the catalog and ruleset diff deterministically
-` `94b7668 Add the catalog diff tables and their guards (V16)

## 3. Java: `cd platform && ./mvnw -q verify`

Exit 0 (no `-Dmaven.test.failure.ignore`). Counts (surefire unit / failsafe integration, 0 failures everywhere):

| Module | Unit | Integration |
|---|---|---|
| comply-core | 321 | - |
| comply-adapters | 196 | 202 |
| comply-observability | 10 | - |
| comply-api | 35 | 140 |
| comply-ingestion | 5 | 25 |
| comply-scan-worker | 10 | 20 |
| comply-crawler-perf | 48 | 2 |
| comply-traceability-check | 101 | 1 (`TraceabilityIT` passes) |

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

`./mvnw -q -pl comply-adapters -am verify -Dfailsafe.runOrder=reversealphabetical -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`: exit 1; 202 integration tests in comply-adapters, 10 failures: `JdbcCarryDecisionRepositoryIT` 8 of 9 and `JdbcCarryForwardPublicationIT` 2 of 3, the same counts as before the fix. The failure is now `release of a1 did not publish: FAILED [RULE_UNIT_AMBIGUOUS]`, not the retired-rule finding: in this order other classes' runs stay in the shared database with the same locators, so a1's request meets more than one base rule per unit. Not caused by the guard; not chased. Default order is green.

## 7. Open items

1. Reverse-alphabetical order still fails 10 integration tests (section 6): test isolation in the shared database, not product behaviour.
2. Dev rollout order is in the runbook (backup, push, backfill once, read one diff). Not run.
