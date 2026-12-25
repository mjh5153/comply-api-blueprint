# RKG-0: ruleset carry-forward and the regulatory-intelligence harness skeleton

- Date: 2026-12-24
- Status: design sections 1–5 approved 2026-12-24; written spec awaiting review
- Workstream: RKG (Regulatory Knowledge Graph and change impact), sub-project 0 of 5
- Brief: `~/Documents/Comply/Comply_Regulatory_Knowledge_Graph_Claude_Code_Prompt.md` (owner's master prompt)
- Branch: from `platform` (9d6d7c8); never `main` (ADR-014)

## 1. Context and problem

### Where RKG-0 sits

Phase 0 discovery split the brief into sub-projects, each with its own spec, plan and gate:

| # | Sub-project | Depends on |
|---|---|---|
| **0** | **Ruleset carry-forward + scenario harness skeleton (this spec)** | — |
| 1 | Deterministic catalog/ruleset diff, persisted and replayable; benchmark validation/holdout splits | 0 |
| 2 | Tenant impact over completed scans (`applicability_result` facts/locators, scope prefixes), impact API | 1 |
| 3 | Version-pinned targeted rescan through existing admission limits (FUT-01) | 2 |
| 4 | Change inbox and impact UI | 2 |

### Verified defect

`PublicationService.publishIn` builds the new ruleset from `tx.acceptedRules(draftId)` only: the accepted proposals
of the draft being published. The catalog is cumulative (`CatalogMembership.next` keeps one run per source and
request), but the ruleset is not. After any publication the current ruleset has lost:

- every rule of every other source and request;
- every rule of a unit of the same request that the change-impact stage labelled `UNCHANGED` or `EDITORIAL`, because
  `ChangeImpact.targets()` proposes only for `NEW` and `SUBSTANTIVE` units.

Scans pin the current ruleset (`JdbcPublishedRulesetReader` reads by ruleset id), so they evaluate too few rules. A
version-to-version diff (sub-project 1) would report almost everything as removed. The owner confirmed this is a
defect, not MVP intent (2026-12-24).

### Facts this design relies on

| Fact | Source |
|---|---|
| `catalog_rule.proposal_id` is UNIQUE; `catalog_rule` is append-only (update/delete triggers) | V8 |
| `rule_proposal` requires `agent_run_id` and `cardinality(inference_ids) >= 1`; statuses are AI-only | V8 |
| Nothing prevents two accepted proposals for one locator on one draft (one per agent run only) | V8 `rule_proposal_one_per_unit`, `DraftValidator` |
| Per-unit change-impact classes are model output and are not persisted (only counts) | `ChangeImpact`, V8 `agent_run` |
| `current_published` advances by compare-and-swap; stale/conflicting runs are refused at publish | V7, `CatalogMembership` |
| AI proposals are off in dev by default | `comply.ai.proposals.enabled` |

## 2. Decisions

| # | Decision |
|---|---|
| D1 | The carry-forward gap is a defect and is fixed before any diff or impact work (owner choice A). |
| D2 | A rule's stable identity is (source, request key, unit locator). A ruleset holds at most one rule per unit locator (owner confirmed). `rule_id` stays a per-ruleset row id. |
| D3 | Carry-forward is decided deterministically by comparing normalized unit bodies, never by the model's change-impact labels. |
| D4 | Identical unit and identical supporting units: the rule is carried automatically. Unit gone from the source: the rule is dropped and recorded. Unit or a supporting unit changed and no accepted rule: publication is blocked until a reviewer keeps or retires the old rule (owner choice A). No silent keep, no silent drop. |
| D5 | The reviewer's answer is a separate append-only `rule_carry_decision`; the pending set is derived on read, not staged (approach 1). `rule_proposal` keeps its AI-only provenance. Works with AI off. |
| D6 | The harness mirrors the MLflow 3 GenAI evaluation structure (records of `inputs`/`expectations`/`tags`/`source`, direct and answer-sheet modes, scorers returning `Feedback`, run manifest plus per-case results) in Java/JUnit inside the existing build. It does not run on Databricks; its files stay MLflow-compatible (owner choice A). |
| D7 | The harness skeleton ships in RKG-0 because carry-forward is a property of a sequence of publications (owner choice A). |

## 3. Data model: migration V15 (additive) and R15

### `catalog_rule`: new columns

| Column | Type | Meaning | Consumer |
|---|---|---|---|
| `run_id` | `uuid NOT NULL` → `normalization_run` | The member run whose unit the rule covers | Base-rule lookup at the next publication; diff (RKG-1) |
| `origin` | `text NOT NULL` ∈ `ACCEPTED`, `CARRIED_IDENTICAL`, `CARRIED_BY_DECISION` | How the rule entered this ruleset | Audit, publish result, harness |
| `carried_from` | `uuid NULL` → `catalog_rule (rule_id)` | The previous ruleset's row it was copied from | Lineage to the original proposal |

- `CHECK ((origin = 'ACCEPTED') = (carried_from IS NULL))`.
- Drop UNIQUE on `proposal_id`; add a plain index on `proposal_id`. A carried rule keeps its original `proposal_id`,
  predicate, `predicate_hash` and `supporting_locators`.
- Add `UNIQUE (ruleset_version_id, unit_locator)` (D2) and an index on `(run_id, ruleset_version_id)` for the
  base-rule lookup.
- Add `UNIQUE (rule_id, proposal_id)` (unique because `rule_id` is), the target of the decision table's foreign key.
- Backfill existing rows: `origin = 'ACCEPTED'`, `run_id` from `rule_proposal.draft_id → catalog_draft.run_id`. The
  migration disables the `catalog_rule` update trigger inside its own transaction, backfills, sets NOT NULL and
  re-enables the trigger. This is the only exception to append-only and is covered by an integration test that
  asserts the trigger is enabled afterwards.
- The backfill fails the migration if an existing ruleset already has two rules for one locator; the dev check before
  deploy (§8) confirms there are none.

### New table `rule_carry_decision` (append-only, shared catalog scope, no tenant column)

| Column | Type / constraint |
|---|---|
| `decision_id` | `uuid PRIMARY KEY` |
| `draft_id` | `uuid NOT NULL` → `catalog_draft` |
| `unit_locator` | `text NOT NULL`, 1–512 chars |
| `base_rule_id` | `uuid NOT NULL`: the base rule row the reviewer read |
| `base_proposal_id` | `uuid NOT NULL`: the proposal that originated the base rule; `(base_rule_id, base_proposal_id)` → `catalog_rule (rule_id, proposal_id)` |
| `base_hash` | `text NOT NULL`, `^sha256:[0-9a-f]{64}$` |
| `decision` | `KEEP` or `RETIRE` |
| `reason` | `EDITORIAL_ONLY`, `RULE_STILL_ACCURATE`, `RULE_NO_LONGER_SUPPORTED`, `AWAITING_NEW_PROPOSAL`, `OTHER` |
| `subject_ref` | `text NOT NULL`, 1–200 chars |
| `role` | `CATALOG_REVIEWER` |
| `decided_at` | `timestamptz NOT NULL` |

- Index `(draft_id, unit_locator, decided_at DESC)`. The newest decision per (draft, locator) is the effective one;
  earlier ones remain as history.
- `base_hash` = sha256 over the canonical concatenation of: base rule `predicate_hash`, the old and new body hashes of
  the unit, and the old and new body hashes of each supporting locator in sorted order. A decision whose `base_hash`
  differs from the recomputed one is ignored.
- A decision applies to a base rule when its `base_proposal_id` equals the rule's `proposal_id` and its `base_hash`
  matches; `base_rule_id` is not part of the key. Every publication copies the carried rules into the new ruleset
  under new `rule_id`s, and a carried row keeps its original `proposal_id`, so a decision keyed on the row would go
  stale whenever another source published (§11 k). The composite foreign key keeps `base_proposal_id` equal to the
  proposal of the row named by `base_rule_id`.
- One `catalog.carry_decision` audit event per decision: a partial unique index on `catalog_audit_event
  (target_version) WHERE action = 'catalog.carry_decision'` (§11 n).
- Update/delete/truncate triggers reject mutation, as for `review_decision`. Grants: `api_rw` SELECT, INSERT;
  `publisher` SELECT. No tenant role has access.

### Validation findings

`review_decision_findings_known` gains `CARRY_DECISION_MISSING` and `RULE_UNIT_AMBIGUOUS` (more than one accepted
proposal for one locator on one draft).

### Not added

No edge table, no generic graph, no per-unit date columns. RKG-1 decides those against a named consumer.

### R15

Drops `rule_carry_decision` (the decision history; export it first), `audit_carry_decision`, the new columns,
constraints and indexes, and restores UNIQUE on `proposal_id`. Valid only before the first carried rule is published
(§9). Validations recorded under V15 keep their `CARRY_DECISION_MISSING` and `RULE_UNIT_AMBIGUOUS` codes
(`review_decision` is append-only), so R15 restores the V14 findings list `NOT VALID` and validates it only when no
row holds a V15 code (§11 m).

## 4. Carry-forward algorithm

A pure domain function `CarryForwardPlan` (`comply-core`, `review/domain`). Validation, the carry-forward GET and
publication call it with identical inputs, so validation predicts publication exactly.

### Inputs

- **P**: the draft's run, with a semantic hash of every unit body (key order irrelevant).
- **B**: the current member run with the same source and request key as P, if any, with its unit body hashes and its
  base rules.
- **M₁…Mₙ**: the other current member runs, each with its base rules.
- The draft's accepted proposals, and the newest carry decision per locator.

**Base rules of run X** = the `catalog_rule` rows with `run_id = X` in the newest ruleset that has any such row. This
repairs rulesets already published without carry-forward: a source's rules are recovered from the ruleset published
with that source's own draft.

### Rules

Let **old catalog** = units of B ∪ M₁…Mₙ and **new catalog** = units of P ∪ M₁…Mₙ. Supporting locators may cross
runs (a part-164 rule supported by a §160.103 definition from another HIPAA run), so every comparison is between the
old and new catalog, not just B and P. Locators are assumed unique within a catalog; a duplicate across member runs
fails the plan with the existing `DUPLICATE_CITATION`
(validate shows the finding; publish returns 409 `PUBLICATION_CONFLICT`; see §11 g).

For each base rule r (of B or of any Mᵢ) and each accepted proposal of the draft, by locator L:

1. L in P has an accepted proposal → `ACCEPTED`, `run_id = P`. It replaces any base rule for L.
2. r's own unit L is absent from the new catalog → omitted, recorded `REMOVED_WITH_UNIT`. No decision is needed.
3. L and every locator in r's `supporting_locators` have identical bodies in the old and new catalog →
   `CARRIED_IDENTICAL`, `run_id` = the new-catalog run holding L (Mᵢ unchanged, or P), `carried_from` = base row.
   In the common case, rules of runs the publication does not touch fall here.
4. Otherwise (`changeKind` = `UNIT_CHANGED` if L's body differs, else `SUPPORT_CHANGED`; a supporting locator absent
   from the new catalog counts as changed), take the effective decision on this draft whose `base_proposal_id` is
   r's `proposal_id` and whose `base_hash` matches:
   `KEEP` → `CARRIED_BY_DECISION`; `RETIRE` → omitted, recorded `RETIRED`; none or stale →
   `CARRY_DECISION_MISSING`. This applies equally to a rule of Mᵢ whose supporting unit lives in the run P replaces.
5. Every resulting rule's `supporting_locators` must exist among the new catalog's units, else the existing
   `LOCATOR_MISSING` finding. (A `KEEP` cannot rescue a rule whose supporting unit disappeared.)

More than one accepted proposal for L → `RULE_UNIT_AMBIGUOUS`. A supporting locator equal to L, or a supporting
locator missing from B, is handled by the same comparison and needs no special case beyond tests.

### Outputs

The ordered rule list (by `unit_locator`) and the counts `accepted`, `carriedIdentical`, `carriedByDecision`,
`retired`, `removedWithUnit`, plus the pending list. Publication fails closed with `PUBLICATION_CONFLICT` if the plan
has any finding. `rule_count` = number of rules; the existing deferred trigger still enforces it. The counts are
added as attributes of the existing `catalog.publish` audit event.

### Consistency

- Carry decisions are allowed in the same draft states as proposal accept/reject; none after `HUMAN_APPROVED`.
- The existing stale and conflict checks, the pointer compare-and-swap and `base_hash` together ensure a decision
  can never apply to a base other than the one it was made against.
- Publication remains one transaction: a failure writes nothing.

### Known limitations

- Re-normalizing identical text with a new parser version changes body hashes; those units need a decision.
  Conservative, not incorrect.
- Rules lost before this fix for `UNCHANGED` units of an *older* run of the same request are not recovered
  automatically. A read-only reconciliation query lists them for re-proposal (§8).
- The "newest ruleset holding run X" look-back can revive a retired rule (§11 l). Impossible today; sub-project 1
  must add a guard before it introduces cross-run retires.

## 5. API and web (additive)

### API (`admin-catalog.yaml`, under `/v1/admin/catalog-drafts/{draftId}`)

| Method | Path | Role | Behaviour |
|---|---|---|---|
| GET | `/carry-forward` | `CATALOG_REVIEWER`, `CATALOG_PUBLISHER` | `baseCatalogVersionId`; outcome counts if published now; `pending[]` {`unitLocator`, `baseRuleId`, `predicate`, `changeKind`, `oldBody`, `newBody`, `baseHash`}; `decided[]` with the effective decision. 404 unknown draft. |
| POST | `/carry-decisions` | `CATALOG_REVIEWER` | Body `{unitLocator, baseRuleId, baseHash, decision, reason}`. 201 with the decision; 409 `CARRY_BASE_CHANGED` if `baseHash` is stale or `baseRuleId` is not the current base row; 422 `CARRY_NOT_PENDING` if the locator is not pending; 409 `ILLEGAL_TRANSITION` in a disallowed draft state; 403 wrong role. Writes catalog audit event `catalog.carry_decision`. |

- Locators travel in the body because they contain `/` and `:`.
- The validate response may carry the two new finding codes. The publish response gains
  `carryForward {accepted, carriedIdentical, carriedByDecision, retired, removedWithUnit}`.
- No existing field or status code changes. Logs and spans carry counts and ids only, never unit text.

### Web (operator workbench, draft page)

- A **Carry-forward** panel: outcome counts and the pending list. Each pending unit shows old and new text side by
  side, the predicate via the existing `predicate-view`, and Keep / Retire with a reason select. A 409 re-reads the
  panel.
- Validate shows how many decisions are missing.
- Reuses the `publication-store` and `draft-actions` patterns. `web-journey` gains one carry-forward step.
- The tenant scan API and results are unchanged.

## 6. Regulatory-intelligence harness skeleton

### Layout (repository root)

```
evals/regulatory-intelligence/
  README.md                 usage, record schema, splits, adding a case, limits
  dataset-manifest.json     dataset version; per-file sha256; per-case split and label status
  schemas/                  JSON Schemas: inputs, expectations, outputs, case result
  fixtures/                 synthetic eCFR-shaped source versions, marked synthetic
  dev/         inputs.jsonl  expectations.jsonl
  regression/  inputs.jsonl  expectations.jsonl
```

Inputs and expectations are separate files joined by `caseId` (MLflow keeps them in one record) so that RKG-1's
holdout expectations can live outside the repository. Validation and holdout splits arrive in RKG-1.

### Record

- `caseId`, `revision`, `split` (`dev` | `regression` in RKG-0).
- `source` {`type`: `SYNTHETIC` | `HUMAN`, `author`, `labelStatus`}. RKG-0 cases are all `SYNTHETIC`,
  `labelStatus = SYNTHETIC_ORACLE_VERIFIED` (hand-authored expectations, not derived from the implementation).
- `tags` {`stage`, `risk`[]}.
- `inputs`: fixture references and an ordered step script: `ingest`, `propose`, `accept`, `reject`, `decide`,
  `validate`, `approve`, `publish`.
- `expectations`: per `publish` step, the expected rules {`unitLocator`, `origin`, `predicateHash`}, outcome and
  findings; forbidden rules.

Fixtures are synthetic and labelled as such; no real legal claim, URL or expert approval is invented.

### Runner (`comply-adapters` tests, package `…adapters.evals`, JUnit tag `eval`)

- **Direct mode:** executes each step script through the real normalization, proposal-review, review and publication
  services against the existing integration-test Postgres. Proposals come from a scripted source, as in
  `AgentEvaluationTest`. No network.
- **Answer-sheet mode:** scores an existing `results.jsonl` without executing.
- **Scorers:** pure functions returning `Feedback{name, value, rationale, error}`. An exception becomes an error
  feedback; the run continues; an error is never a pass. RKG-0 scorers: `rules_after_match`,
  `publish_outcome_match`, `findings_match`, `no_forbidden_rules`, `history_immutable` (earlier rulesets byte-identical
  after later steps), `rule_count_consistent`.
- **Run output** in `target/eval-reports/<runId>/`: `manifest.json` (git SHA, dataset hash, scorer versions, mode,
  start time), `results.jsonl` (per case: inputs reference, outputs, assessments), `summary.json` (pass count and
  denominator per scorer and per tag). Any failing dev or regression case fails the build.
- **Self-check:** a meta-test feeds deliberately corrupted outputs and asserts the run fails.
- **Command:** `./mvnw -pl comply-adapters -am verify -Dgroups=eval`; CI runs it on `platform`.

### Seed cases

| # | Case | Expectation |
|---|---|---|
| 1 | First publish | All `ACCEPTED` |
| 2 | Identical republish of the same request | All `CARRIED_IDENTICAL`, no decisions |
| 3 | Source A published, then source B | A's rules retained (regression for the defect) |
| 4 | Changed unit with a newly accepted rule | `ACCEPTED` replaces the base rule |
| 5 | Changed unit, no rule, no decision | `CARRY_DECISION_MISSING`; nothing published |
| 6 | Changed unit + `KEEP` | `CARRIED_BY_DECISION` |
| 7 | Changed unit + `RETIRE` | Omitted; `retired = 1` |
| 8 | Unit removed from source | Omitted; `removedWithUnit = 1` |
| 9 | Only a supporting unit changed, including one in another source's run (definition in part 160 supporting a part-164 rule) | Decision required (`SUPPORT_CHANGED`) |
| 10 | Decision made, then base changes | Decision ignored; blocked |
| 11 | Two accepted proposals for one locator | `RULE_UNIT_AMBIGUOUS` |
| 12 | Legacy state (rulesets published before the fix) | Other sources' rules recovered |
| 13 | Several publications | Every earlier ruleset unchanged |

### Deferred

RICS composite and release gates (need impact data, RKG-2); a run-to-run diff tool (RKG-1); importing results into
OSS MLflow (format compatible, nothing built).

## 7. Requirements

New rows go into the umbrella register (Appendix A, new subsection "A.x Regulatory Knowledge Graph (RKG)") with quote
`(session decision)` and spec § `RKG`. `Phase.ORDER` gains `RKG-0` after the last RGW phase. UI rows use verification
`P` (Playwright evidence).

| ID | Phase | Requirement | Verification |
|---|---|---|---|
| RKG-01 | RKG-0 | A published ruleset contains every base rule of the current catalog unless it is replaced by an accepted rule, removed with its unit, or retired by decision. | T |
| RKG-02 | RKG-0 | A rule whose unit and supporting units are identical to the base is carried as `CARRIED_IDENTICAL` with lineage to the base row. | T |
| RKG-03 | RKG-0 | A rule whose unit or supporting unit changed and has no accepted replacement blocks validation and publication until an effective `KEEP` or `RETIRE` decision exists whose `base_hash` matches and whose base proposal is the base rule's originating proposal; a publication of another source does not invalidate it. | T |
| RKG-04 | RKG-0 | A rule whose unit is absent from the new run is omitted and counted as `removedWithUnit`. | T |
| RKG-05 | RKG-0 | A ruleset holds at most one rule per unit locator; two accepted proposals for one locator yield `RULE_UNIT_AMBIGUOUS`. | T |
| RKG-06 | RKG-0 | `rule_carry_decision` is append-only, shared-scope, and inaccessible to tenant roles. | T |
| RKG-07 | RKG-0 | V15 backfills existing rules as `ACCEPTED` with their run and leaves the `catalog_rule` append-only trigger enabled. | T |
| RKG-08 | RKG-0 | The carry-forward GET and decision POST behave as §5, including 409 on a stale `baseHash` and an audit event per decision. | T |
| RKG-09 | RKG-0 | The publish response carries the carry-forward counts. | T |
| RKG-10 | RKG-0 | The draft page lets a reviewer keep or retire each pending rule with a reason. | P |
| RKG-11 | RKG-0 | The eval harness runs the seed cases in direct and answer-sheet modes, writes manifest, results and summary, and fails on any failing case or corrupted output. | T |

## 8. Testing and rollout

### Tests

- Unit: `CarryForwardPlan` (every branch, empty base, supporting locator equal to its own unit, supporting locator
  missing from the base); `DraftValidator` new findings.
- Integration: V15 backfill and trigger state, R15; decision repository, triggers and grants; publication writing
  carried rows; API roles, 409, 422, audit.
- Web: panel specs; one `web-journey` step.
- Harness: 13 seed cases; corrupted-output meta-test.
- Traceability: RKG-01…RKG-11 rows tagged with `@Implements`; `comply-traceability-check` green.

### Rollout (each GCP step needs its own owner approval)

1. Branch from `platform` in a worktree; PR to `platform`; existing required checks.
2. Before merging (merge auto-deploys dev and runs V15): an on-demand Cloud SQL backup; a read-only dev query
   confirming no ruleset has two rules for one locator, and counting rules lost before the fix.
3. After deploy: the reconciliation query; publish one demo draft; confirm the publish counts and ruleset totals.
4. The API change is additive, so the API may ship before the web app; the new panel needs the new API (existing
   deploy order: API, then web).

## 9. Recovery

- **Before the first carried rule is published:** R15 plus the previous image digests rolls back the schema and the
  code. It is not lossless: it drops the carry decision history (export `rule_carry_decision` first), leaves the
  `catalog.carry_decision` audit events naming decisions that no longer exist, and, once a validation has recorded a
  V15 finding code, leaves the V14 findings constraint `NOT VALID` (§11 m).
- **After:** roll forward only. Carried rows share `proposal_id`, so the old UNIQUE cannot be restored. Published
  rulesets remain immutable and valid either way; rolled-back code would resume dropping rules on later publications.
- Concurrent publications are serialized by the pointer compare-and-swap; a failed publication writes nothing.

## 10. Effort

About 5–8 engineering days: migration and domain 1–2, API 1, web panel 1–2, harness skeleton and seed cases 2–3. An
estimate based on the existing codebase, not a commitment.

## 11. Planning and implementation notes

Deviations from the spec above, found while planning and building. The spec text is left as approved; these notes win
where they differ.

a. **V15 replaces V8's `catalog_rule` insert guard** with an origin-aware one: a carried row must copy an earlier rule
   exactly, and `CARRIED_BY_DECISION` needs an effective `KEEP` decision.
b. **`AuditEvent` has no attributes.** Publish carry-forward counts are in the publish response only; RKG-09 is
   reworded to "The publish response carries the carry-forward counts."
c. **Cross-run supporting locators cannot arise through the validated workflow today.** `CarryForwardPlan` handles
   them (unit test); harness case 9 uses an in-run supporting unit.
d. **The harness `run` inserts normalized runs and units directly;** the fixtures are NIST-shaped.
e. **The web journey asserts only the panel heading.** The decision flow is a Playwright test on fakes.
f. **The API role cannot write `catalog_audit_event` (SEC-07).** V15 adds `SECURITY DEFINER`
   `comply.audit_carry_decision(audit_id, decision_id, trace_ref)`, which writes only the audit row of a stored
   decision from that row's fields. `EXECUTE` is granted to `api_rw` only.
g. **Publication fails when two current catalog members share a unit locator:** validate shows `DUPLICATE_CITATION` and
   publish returns 409 `PUBLICATION_CONFLICT` (any plan finding does), consistent
   with §4. Test seeds share one request key (`ReviewSeeds.REQUEST_KEY`).
h. **The harness scorer `no_forbidden_rules` checks only the final published ruleset** (cases intentionally publish a
   rule before replacing or retiring it). A seventh scorer, `rules_after_match.counts`, reports counts separately. The scorer's own version string is "3". When no publication succeeded, it passes if the case lists no `forbiddenRules`, and otherwise returns a `skipped` feedback (value true, rationale `skipped: <reason>` in the stored assessment; it is tallied as passed in the per-scorer and per-case totals of `summary.json`, so it does not fail the case).
i. **Carry decisions are allowed in `DRAFT_PARSED` and `DRAFT_AI_PROPOSED`.** The web panel shows Keep and Retire only
   to `CATALOG_REVIEWER` in those states.
j. **Requirement IDs are `RKG-01`…`RKG-11`,** not `RKG-0.01`…: the traceability tool rejects dots.
k. **Carry decisions are keyed on the base rule's originating proposal, not its row (owner decision, 2026-12-25).** A
   decision applies when its `base_proposal_id` equals the base rule's `proposal_id` and its `base_hash` matches; the
   insert guard compares `base_proposal_id` with the carried row's `proposal_id`. Reason: every publication copies all
   carried rules into the new ruleset under new `rule_id`s, so a decision keyed on `base_rule_id` went stale whenever
   any other source published, even one that touched none of the draft's units. A draft still in `DRAFT_*` then needed
   its decisions re-recorded, and a `VALIDATED` or `HUMAN_APPROVED` draft, which takes no decisions, got 409 on every
   publish until it was rejected and re-normalized. `proposal_id` is stable across carries (the guard requires a
   carried row to copy it) and `base_hash` already covers the predicate and every body involved. `base_rule_id` stays
   as the row the reviewer read, tied to `base_proposal_id` by a composite foreign key. The API is unchanged: the POST
   still echoes `baseRuleId`, which must name the current base row (else 409 `CARRY_BASE_CHANGED`, read again); only
   the stored decision's validity changed. §3, §4 rule 4 and RKG-03 are updated in place.
l. **Known limitation: the look-back can revive a retired rule.** "Base rules of run X" falls back to the newest
   ruleset that holds any rule of X. If a later publication retired every rule of X while X stayed a member (a
   `SUPPORT_CHANGED` `RETIRE` whose changed support lives in another run, §4), the next publication would read the
   retired rules as base rules again. Their own unit and support are unchanged between that old and new catalog, so
   they would be carried as `CARRIED_IDENTICAL` with no decision, and the insert guard would accept them (it checks
   only that a carried row copies an earlier rule). This is impossible today because cross-run supports cannot arise
   through the validated workflow (deviation c), so no cross-run `RETIRE` exists. Sub-project 1 must add a guard (for
   example, record retirements and respect them in the look-back, or limit the look-back to rulesets published before
   V15) before it introduces cross-run retires. Owner decision 2026-12-25: documented, no code change in RKG-0.
m. **R15 and the V15 finding codes.** R15 cannot remove `CARRY_DECISION_MISSING` or `RULE_UNIT_AMBIGUOUS` from
   failed validations that recorded them (`review_decision` is append-only). It re-adds the V14 findings list
   `NOT VALID`, so every new row is checked against it and the stored rows are not, and validates it, which restores a
   schema identical to a fresh V14, only when no row holds a V15 code. This follows V14's own
   `review_decision_reason_by_action`. R15 also drops `rule_carry_decision` (the decision history) and leaves the
   `catalog.carry_decision` audit events in place. `MigrationRollbackIT` rehearses both paths.
n. **Two guards folded into V15 before its first run.** The `ACCEPTED` branch of the `catalog_rule` insert guard also
   requires `run_id` to be the publishing draft's run (base rules are found by `run_id`). A partial unique index on
   `catalog_audit_event (target_version) WHERE action = 'catalog.carry_decision'` makes a second
   `audit_carry_decision` call for one decision fail. The carried-row branch checks only that the row is a faithful
   copy of an earlier rule in another ruleset (same proposal, locator, predicate, hash and supporting locators) and, for
   `CARRIED_BY_DECISION`, that an effective `KEEP` exists; it does not check that the unit is unchanged or that `run_id`
   is right. `CarryForwardPlan` in the publisher computes those.
