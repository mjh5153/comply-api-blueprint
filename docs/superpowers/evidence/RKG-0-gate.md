# RKG-0 — Ruleset carry-forward and the regulatory-intelligence harness skeleton: evidence

- Spec: `docs/superpowers/specs/2026-12-24-ruleset-carry-forward-design.md` (section 11 lists the deviations below)
- Plan: `docs/superpowers/plans/2026-12-24-ruleset-carry-forward.md`
- Runbook: `docs/runbooks/carry-forward.md`
- Branch: `rkg-0-carry-forward`, worktree `.claude/worktrees/rkg-0`. Everything here is local. Nothing was pushed, planned, applied or deployed, no Google Cloud call was made, and no query was run against a deployed database.

## 1. What is now verified locally

All eleven RKG rows and `DEC-RKG-ORDER` are IMPLEMENTED in register section A.25 and A.23. `RKG-10` is a `P` row.

| Requirement | Proof |
|---|---|
| RKG-01 .. RKG-09, RKG-11 | `T` rows: each has `@Implements` code and at least one `@Tag` test that the traceability check requires to have run and passed (the check's rule 6) |
| RKG-07 (backfill on data) | `CarryForwardBackfillIT`: a scratch database migrated to V14 holds two rulesets published the pre-V15 way (accepted proposals with their review decisions, the second ruleset dropping the first's rules), then migrates to V15. Asserts each rule's `run_id` is its draft's run, `origin = ACCEPTED`, `carried_from` is null, the append-only trigger is enabled (`O`) and refuses an update, the new constraints are validated and the indexes exist. A second test seeds two rules for one locator and asserts V15 fails and leaves V14 in place. `PublisherRuleGuardsIT.RKG07_…` asserts an `ACCEPTED` rule under another run is refused |
| RKG-03 (decision survives another publication) | `JdbcCarryDecisionRepositoryIT.RKG03_aDecisionSurvivesAnotherSourcesPublicationAndTheApprovedDraftStillPublishes` (spec §11 k) |
| RKG-08 (one audit event per decision) | `JdbcCarryDecisionRepositoryIT.RKG08_aCarryDecisionIsAuditedOnceASecondAuditCallIsRefused` |
| AC-17 (R15 after V15 finding codes) | `MigrationRollbackIT.AC17_r15SucceedsAfterValidationsRecordedTheV15FindingCodes` |
| RKG-05 (runbook) | `CarryForwardRunbookQueriesIT`: every `sql` block of the runbook parses and runs against the migrated (post-V15) schema. It runs on an empty schema, so it proves only that the queries parse; it does not prove the pre-deploy queries work before V15 or return correct rows |
| RKG-10 | `P` row. Playwright, `web/e2e/review.spec.ts`: `RKG10 a reviewer keeps a changed rule by keyboard with a reason` (see section 3, `npm run e2e`: 25 passed). The traceability check requires an evidence record to cite the ID; this section is that record |
| DEC-RKG-ORDER | `RegisterRulesTest.DECRKGORDER_rkgSliceRanksAfterPerf1` |

Two traceability-tool changes were needed and are in this branch (see section 5): the tool's malformed-row check now knows the `RKG-0` phase, and `ManifestHashesTest` lost a stray `manifest` tag that the tool rejects.

## 2. Java: `cd platform && ./mvnw verify`

Run on this branch with all nine reactor modules (the parent, `comply-platform`, has no tests; the eight below do), unit tests, integration tests (Testcontainers PostgreSQL) and the eval harness (`comply-adapters`, tag `eval`). Test counts of the last full run (unit run, then integration run, per module):

| Module | Unit | Integration |
|---|---|---|
| comply-core | 279 | - |
| comply-adapters | 183 | 181 (includes `CarryForwardRunbookQueriesIT`, 1, and `CarryForwardBackfillIT`, 2) |
| comply-observability | 10 | - |
| comply-api | 35 | 134 |
| comply-ingestion | 5 | 25 |
| comply-scan-worker | 10 | 20 |
| comply-crawler-perf | 48 | 2 |
| comply-traceability-check | 101 | 1 (`TraceabilityIT`) |

Total: 1,034 tests, 0 failures, 0 errors, 0 skipped. See section 4 for the exit codes of each run.

### Eval harness (`summary.json`)

Reports are written to `platform/comply-adapters/target/eval-reports/<split>-<timestamp>/<mode>/summary.json`, in `direct` mode (the real services) and `answer-sheet` mode (the expected answers replayed). Both modes give identical results.

| Split | Cases | Failed | Scorers (each passed/total) | Tags |
|---|---|---|---|---|
| dev | 11 | 0 | `findings_match`, `history_immutable`, `no_forbidden_rules`, `publish_outcome_match`, `rule_count_consistent`, `rules_after_match`, `rules_after_match.counts`: 11/11 each | `carry-decision` 3/3, `carry-forward` 4/4, `publication` 1/1, `validation` 3/3 |
| regression | 2 | 0 | the same seven scorers: 2/2 each | `carry-forward` 1/1, `publication` 1/1 |

## 3. Web: `cd web`

| # | Command | Exit | Result |
|---|---|---|---|
| 1 | `npm test` | 0 | Test Files 24 passed (24); Tests 123 passed (123) |
| 2 | `npm run lint` | 0 | pass |
| 3 | `npm run lint:rules` | 0 | pass |
| 4 | `npm run api:check` | 0 | generated API types match |
| 5 | `npm run build` | 0 | pass |
| 6 | `npm run e2e` | 0 | 25 passed (1.3m), Playwright against the fakes, including `RKG10 …` |

## 4. Runs of `./mvnw verify` on this branch

| Run | Exit | Why |
|---|---|---|
| 1 | 1 | `TraceabilityIT` rule 4 and 5 (`ManifestHashesTest` had a second tag `manifest`), rule 6 (no test for `DEC-RKG-ORDER`, no evidence record citing `RKG-10`, and a runbook IT added during the run that had not run). All other modules passed |
| 2 | 1 | `RegisterRulesTest.DECRKGORDER_…`: `SpecRegister` did not treat an `RKG-0` row with a broken ID as malformed (fixed: the tool's phase list gained `RKG-0`) |
| 3 | 1 | Only `RKG-10 IMPLEMENTED but no evidence record cites RKG-10`. All modules but the traceability IT passed. Fixed by this record |
| 4 | 0 | BUILD SUCCESS, all nine modules, after this record was added (counts in section 2 are from this run) |

| 5 | 0 | Final fix wave (I1–I5, T1.2), `./mvnw -q verify`: all nine modules; counts in section 2 are from this run. This record was edited after the run (rows and counts only) |

Run 5, `cd platform && ./mvnw -q verify`, exited 0.

## 5. Deviations from the spec (section 11 of the spec)

a. V15 replaces V8's `catalog_rule` insert guard with an origin-aware guard: a carried row must copy an earlier rule exactly, and `CARRIED_BY_DECISION` needs an effective `KEEP`.
b. `AuditEvent` has no attributes. The carry-forward counts are in the publish response only; RKG-09 is reworded to "The publish response carries the carry-forward counts." (spec §7 and register).
c. Cross-run supporting locators cannot arise through the validated workflow today. `CarryForwardPlan` handles them (unit test); harness case 9 uses an in-run supporting unit.
d. The harness `run` inserts normalized runs and units directly; the fixtures are NIST-shaped.
e. The web journey asserts only the panel heading. The decision flow is a Playwright test on fakes.
f. The API role cannot write `catalog_audit_event` (SEC-07), so V15 adds `SECURITY DEFINER` `comply.audit_carry_decision(audit_id, decision_id, trace_ref)`. It writes only the audit row of a stored decision from that row's fields, and `EXECUTE` is granted to `api_rw` only.
g. When two current catalog members share a unit locator, validate shows `DUPLICATE_CITATION` and publish returns 409 `PUBLICATION_CONFLICT` (any plan finding does), as spec §4 says. Test seeds share one request key (`ReviewSeeds.REQUEST_KEY`).
h. The harness scorer `no_forbidden_rules` checks only the final published ruleset (cases intentionally publish a rule before replacing or retiring it). A seventh scorer, `rules_after_match.counts`, reports counts separately. The scorer's own version string is "3". When no publication succeeded, it passes if the case lists no `forbiddenRules`, and otherwise returns a `skipped` feedback (value true, rationale `skipped: <reason>` in the stored assessment; it is tallied as passed in the per-scorer and per-case totals of `summary.json`, so it does not fail the case).
i. Carry decisions are allowed in `DRAFT_PARSED` and `DRAFT_AI_PROPOSED`. The web panel shows Keep and Retire only to `CATALOG_REVIEWER` on those states.
j. Requirement IDs are `RKG-01` .. `RKG-11`, not `RKG-0.01` .. : the traceability tool rejects dots.
k. Carry decisions are keyed on `base_hash` plus the base rule's originating `proposal_id`, not on `base_rule_id`, so they survive another source's publication (owner decision 2026-12-25).
l. Known limitation: the "newest ruleset holding run X" look-back could revive a rule retired in a later run as `CARRIED_IDENTICAL`; impossible today (deviation c); sub-project 1 must guard it before cross-run retires.
m. R15 restores the V14 findings constraint `NOT VALID` when validations recorded a V15 finding code, and drops the carry decision history.
n. V15 also requires an `ACCEPTED` rule's `run_id` to be its draft's run, and allows one `catalog.carry_decision` audit event per decision.

## 6. Open items

Deferred minor findings are tracked separately. Open for the owner:

1. **Pre-deploy read-only queries on dev** (three, in `docs/runbooks/carry-forward.md`): one rule per locator (a row makes V15 fail), the count of legacy rules a publication dropped, and duplicate unit locators across the current catalog (a row blocks every publication). Not run: this record is local only. Each query is proven to parse by `CarryForwardRunbookQueriesIT`, against an empty database.
2. **Cloud SQL on-demand backup** before the V15 deploy. Merging to `platform` auto-deploys dev and runs V15.
3. **Approval to push** the branch (to `platform` through a PR). Not pushed. Rollback limit: R15 works only before the first carried rule is published (after that, roll forward), and it is never lossless: it drops the carry decision history (export `rule_carry_decision` first) and, after a validation recorded a V15 finding code, leaves the V14 findings constraint `NOT VALID`.
