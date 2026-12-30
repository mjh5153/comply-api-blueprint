# Catalog and ruleset diff (RKG-1) — design

Status: approved in brainstorming 2026-12-29, sections 1–4. Builds on RKG-0 carry-forward
(`2026-12-24-ruleset-carry-forward-design.md`) and RKG-0b copy-run membership
(`2026-12-27-copy-run-membership-design.md`), both live on dev since 2026-12-29 (platform d0d8798, V15).
Brief: `Comply_Regulatory_Knowledge_Graph_Claude_Code_Prompt.md` §4 (identity), §5 step 2 "Compare", §6 Examples 1–5,
§11 (evaluation).

## 1. Problem and goal

Every publication creates a new catalog and ruleset version, but nothing records what changed between consecutive
versions. Sub-project 2 (tenant impact) needs a durable, replayable, deterministic statement of the differences to
start from. The brief requires that deterministic comparison produce facts about differences, that ambiguous legal
significance go to review, and that ambiguous identities never be matched silently.

Goal: each publication stores an immutable diff between the version it replaces and the new version, in the same
transaction. Operators can preview the same diff for a draft before publishing.

## 2. Owner decisions (2026-12-29)

| # | Decision |
|---|---|
| Q1 | **A.** The diff is stored at publish, in the publish transaction, and is immutable. The same code serves a read-only draft preview. |
| Q2 | **A.** Facts only. A changed unit is `FORMAT_ONLY` (equal after whitespace, punctuation and case normalization) or `TEXT_CHANGED`, with moved and reordered flags. All changes stay "significance unreviewed"; `FORMAT_ONLY` is unverified editorial and never suppresses impact. |
| Q3 | **A.** Identity is the locator. Exact normalized-text matches between removed and added units become `RENUMBER`, `SPLIT` or `MERGE` candidates for review, never automatic matches. No fuzzy matching. |
| Q4 | **A.** Record before/after source published and effective dates; flag `FUTURE_EFFECTIVE` and `EFFECTIVE_UNKNOWN`. What becomes current does not change. |
| Approach | **1.** Typed relational tables `catalog_diff`, `catalog_diff_unit`, `catalog_diff_rule`, `catalog_diff_candidate`, append-only. |
| Judge | No LLM judge in RKG-1: every output is deterministic and scored exactly. Each eval case carries a human significance tag so the cases can later calibrate a judge for the first AI output (sub-project 2 or later). |

Change to the approach as first pitched: no outbox event. `comply.outbox_event` is tenant-scoped (RLS, `tenant_id`
required) and the publisher role has no grant on it; a catalog publication belongs to no tenant. The committed
`catalog_diff` row is the durable record of the change. Sub-project 2 owns delivery (for example an idempotent cursor
over unprocessed diffs, with fan-out to tenants).

## 3. Definitions

- **Canonical view of a catalog version.** Its member runs' units, keyed by locator, after RKG-0b membership: crawler
  units win, identical copy units collapse into the crawler unit, dropped stale copies are absent. This is the view
  `CarryForwardPlan` already builds; the diff reuses it, so dev demo and sample copies never produce diff rows.
- **Body hash.** `sha256` of the unit body as canonical JSON (keys sorted, no insignificant whitespace), prefixed
  `sha256:`.
- **Normalized text (normalizer version 1).** The concatenation, in document order, of the body's string values under
  the text fields known for the unit's schema, then Unicode NFKC, case-folded, every run of characters that are not
  letters or digits replaced by one space, trimmed. If the body has a field the normalizer does not know, the unit has
  no normalized text and cannot be `FORMAT_ONLY` or a candidate. The known text fields per canonical schema are fixed in
  the normalizer and pinned by test vectors; any change bumps `normalizer_version`.
- **Normalized hash.** `sha256` of the normalized text.

## 4. Unit diff

For each locator in either canonical view:

| Before | After | Row |
|---|---|---|
| absent | present | `ADDED` |
| present | absent | `REMOVED` |
| same body hash | same body hash | no row, unless parent or ordinal changed: `UNCHANGED_TEXT` with `moved` / `reordered` |
| different body hash, same normalized hash | | `FORMAT_ONLY` |
| different body hash, otherwise | | `TEXT_CHANGED` |

`moved` = parent locator differs. `reordered` = ordinal differs with the same parent. A kind change is recorded in
`before_kind` / `after_kind` and makes the row `TEXT_CHANGED` at least.

Every row records `before_run_id` / `after_run_id`, body hashes, parents and kinds (NULL on the absent side), and
`significance_reviewed = false`. Significance review is a later sub-project's own table; diff rows are never updated.

## 5. Candidates

Computed only between `REMOVED` and `ADDED` units that have a normalized hash:

- **RENUMBER:** a removed unit and an added unit with equal normalized hashes, where that hash occurs exactly once on
  each side.
- **SPLIT:** one removed unit whose normalized text equals the space-joined normalized texts of two or more added units
  that share one parent and are consecutive by ordinal, in ordinal order.
- **MERGE:** the reverse of SPLIT.
- **Ambiguous:** a normalized hash that occurs more than once on either side produces one `RENUMBER` candidate row that
  lists every removed and every added locator with that hash. Nothing is paired.

Candidates never change the unit rows: the units stay `REMOVED` and `ADDED`. Accepting or rejecting a candidate is a
later review decision in its own table.

## 6. Rule diff

Keyed by `unit_locator` (V15: at most one rule per locator per ruleset).

| Before | After | `rule_change` |
|---|---|---|
| absent | origin `ACCEPTED` | `NEW` |
| present | origin `CARRIED_IDENTICAL` | `CARRIED_IDENTICAL` |
| present | origin `CARRIED_BY_DECISION` | `CARRIED_BY_DECISION` |
| present | origin `ACCEPTED`, different predicate hash | `PREDICATE_CHANGED` |
| present | origin `ACCEPTED`, same predicate hash | `REACCEPTED` |
| present | absent | `RETIRED` |

The diff reads `origin` and `carried_from`; it does not rerun carry-forward. Rows record before/after rule ids and
predicate hashes. Rulesets written before V15 have no reliable `origin`; see §10 backfill.

## 7. Dates

For each unit row, `effective_flag` comes from the after-side run (the before-side run for `REMOVED`):
`EFFECTIVE_UNKNOWN` when `source_effective` is NULL, `FUTURE_EFFECTIVE` when it is later than the publish time,
otherwise NULL. An effective date earlier than the published date is stored as stated. The publish time is passed into
the diff and stored as `computed_at`. The diff also stores, per member run on each side, `source_published` and
`source_effective` (§8 `catalog_diff_run`).

## 8. Data model (V16, rollback R16)

`comply.catalog_diff`
- `diff_id uuid PK`; `to_catalog_version_id` unique FK; `from_catalog_version_id` nullable FK (NULL for the first
  publication); `to_ruleset_version_id`, `from_ruleset_version_id` FKs.
- `normalizer_version int`, `content_hash` (`sha256:` of the canonical serialization of all the diff's rows, so a
  recompute can be checked against the stored diff).
- Counts: `unit_added`, `unit_removed`, `unit_text_changed`, `unit_format_only`, `unit_moved`, `rule_new`,
  `rule_carried`, `rule_changed`, `rule_retired`, `candidate_count`.
- `computed_at timestamptz`, `source` in (`PUBLISH`, `BACKFILL`).

`comply.catalog_diff_unit` — PK `(diff_id, locator)`: `change_kind` in (`ADDED`, `REMOVED`, `TEXT_CHANGED`,
`FORMAT_ONLY`, `UNCHANGED_TEXT`), `moved`, `reordered`, `before_run_id`, `after_run_id`, `before_body_hash`,
`after_body_hash`, `before_parent`, `after_parent`, `before_kind`, `after_kind`, `effective_flag`,
`significance_reviewed boolean NOT NULL CHECK (NOT significance_reviewed)`.

`comply.catalog_diff_rule` — PK `(diff_id, unit_locator)`: `rule_change` (§6 values plus `NOT_CARRIED`, §10),
`before_rule_id`, `after_rule_id`, `before_predicate_hash`, `after_predicate_hash`.

`comply.catalog_diff_candidate` — PK `(diff_id, candidate_ordinal)`:
`candidate_ordinal` (integer >= 0, the index in the deterministic candidate order), `candidate_kind` in (`RENUMBER`, `SPLIT`, `MERGE`), `removed_locators text[]`, `added_locators text[]` (ordered),
`normalized_hash`.

2026-12-30 final review: candidate key is (diff_id, candidate_ordinal); the locator arrays exceeded the btree row limit.

`comply.catalog_diff_run` — PK `(diff_id, side, run_id)`: `side` in (`BEFORE`, `AFTER`), `source_id`,
`request_key`, `source_published`, `source_effective`.

Guards:
- `reject_mutation()` triggers refuse UPDATE, DELETE and TRUNCATE on all five tables.
- Grants: `publisher` INSERT, SELECT; `api_rw` SELECT (operator read and preview); `worker_rw` SELECT (sub-project 2).
  No RLS: no tenant data.
- A deferred constraint trigger on `catalog_version` INSERT refuses the commit when the new version has no
  `catalog_diff` row. Versions that existed before V16 are untouched.

R16 drops the trigger and the five tables, and refuses when any `catalog_diff` row has `source = 'PUBLISH'` (the same
guard style as R15). Backfilled rows can be recomputed and do not block rollback.

Size: Parts 160/162/164 are about 1–2k units; only changed units get rows.

## 9. Components

### comply-core (`review/domain`, pure)
- `TextNormalizer` — normalizer version 1 (§3).
- `CatalogDiff.compute(DiffInputs) -> DiffResult` — inputs: before and after canonical views (units with locator,
  parent, ordinal, kind, body hash, normalized hash or none, run id), before and after rules (locator, rule id,
  predicate hash, origin), member-run dates, publish time. Output: unit rows, rule rows, candidates, run rows, counts,
  content hash. No database, no clock, order-independent.
- `PublicationService` computes the diff after the carry-forward plan, against the current published version, and
  passes it to the publication repository.

### comply-adapters (JDBC)
- The publication repository writes the five tables in the publish transaction through the publisher pool.
- A reader builds `DiffInputs` for (current published, draft) and for any stored pair.
- Body and normalized hashes are computed in Java from the stored body, not in SQL, so preview, publish and backfill
  share one implementation.

### comply-api
- `GET /v1/admin/catalog-drafts/{draftId}/diff` — preview; read-only transaction; draft states `DRAFT_PARSED` to
  `HUMAN_APPROVED`; 409 `ILLEGAL_TRANSITION` for a published draft with the catalog version id; 404
  `DRAFT_NOT_FOUND`. When the carry-forward plan has findings, the response lists them and omits the rule diff; the
  unit diff is still returned. Labelled `"kind":"DRAFT_PREVIEW"`.
- `GET /v1/admin/catalog-versions/{catalogVersionId}/diff` — the stored diff; 404 `DIFF_NOT_FOUND`.
- Both: operator tenant and `CATALOG_REVIEWER` or `CATALOG_PUBLISHER` role, like the other admin catalog reads.
  Responses list unit rows, rule rows and candidates in locator order; no paging (sizes above).

### Backfill
- `POST /v1/admin/catalog-diffs/backfill` (§10); owner approval per run on each environment.

## 10. Backfill

Walks `previous_id` from the oldest version and writes a diff (`source = 'BACKFILL'`) for each version that has none.
Idempotent: a version that already has a diff is skipped.

It runs as an operator endpoint, `POST /v1/admin/catalog-diffs/backfill` (operator tenant, `CATALOG_PUBLISHER`),
because the backfill must use the same Java normalizer and diff as publication and the API already holds the
publisher pool. A shell bootstrap step could not share that code. Each call writes one `catalog.diff_backfill` audit
event with the number of diffs written, and returns that number.

Rulesets written before V15 have no reliable `origin`. For a pair whose after-side ruleset predates V15, a rule present
before and absent after is `NOT_CARRIED` (the RKG-0 bug), not `RETIRED`; present on both sides with the same predicate
hash is `CARRIED_IDENTICAL`; otherwise `NEW` or `PREDICATE_CHANGED`. A ruleset predates V15 when its catalog version's `published_at` is earlier than V15's `installed_on` in
`flyway_schema_history`.

## 11. Look-back guard (closes RKG-0 known limitation)

Today a run's base rules are read from the newest ruleset that holds any rule of that run. If a reviewer retired every
rule of a run while the run stayed in the catalog, a later publication would read the retired rules again from an
older ruleset and carry them as `CARRIED_IDENTICAL`.

Guard: when building base rules, a base rule whose `proposal_id` has a `RETIRE` row in `rule_carry_decision` for a
draft that reached `PUBLISHED` is excluded from carry-forward: it is not planned into the new ruleset, and there is no finding and no refusal. The
reviewer's retire stands until someone accepts a new rule for that locator (an accepted rule at the locator already
takes precedence over a base rule). The excluded rule is in no plan count and needs no carry decision.

2026-12-30 owner decision: exclude quietly instead of refusing (the first design raised a finding that refused every
later publication of any request while the unit stayed in the catalog).

This uses the carry decisions directly, not the diff tables, so it is correct before the backfill runs and cannot
mistake a pre-V15 drop for a retire.

## 12. Edge cases

- Diff computation or write fails: the publish rolls back with the existing `PUBLICATION_CONFLICT` or `UNAVAILABLE`.
  The deferred trigger is a second line of defence.
- Concurrent publications: the diff's before side is read in the publish transaction under the existing
  `current_published.version` check, so it is the version actually replaced. The loser retries against the new current.
- First publication: everything `ADDED` / `NEW`.
- A source leaves the catalog: its units `REMOVED`, its rules `RETIRED`.
- Unknown body shape: `TEXT_CHANGED`, never `FORMAT_ONLY`, never a candidate.
- Ambiguous candidates: one row with all locators (§5).

## 13. Testing and evaluation

Unit (comply-core): each change kind, moved/reordered, `FORMAT_ONLY` vs `TEXT_CHANGED`, unknown body shape, first
publication, source removed; renumber, ordered split, merge, ambiguous many-to-many; future, unknown and back-dated
effective dates; order-independence of rows and `content_hash`; identical copy and dropped stale copy produce no rows;
`TextNormalizer` fixed vectors pinned to version 1; `CarryForwardPlanTest` for the quiet exclusion of a retired rule (§11).

Integration (Testcontainers): one diff per publication with counts equal to rows; forced diff-write failure publishes
nothing; deferred trigger refuses a version without a diff; append-only on all five tables; grants; two concurrent
publications chain `from` to `to`; preview read-only, plan findings, 409 for a published draft; backfill idempotent
and `NOT_CARRIED` labelling; R16 in `MigrationRollbackIT` including its refusal. Assertions scope to the test's own
versions and drafts, never global counts (lesson of CI run 52396465103).

Eval (`evals/regulatory-intelligence/`): new `diff-0NN` cases and scenario ops `remove`, `renumber`, `reflow`,
`effective`; a scorer comparing stored diff rows exactly. Five fixtures modelled on brief Examples 1–5 within what a
diff can prove (Example 1 must produce zero rows and no candidates). Each case carries a human significance tag
(`editorial` / `substantive` / `none`) as future judge-calibration ground truth; no scorer reads it in RKG-1.

## 14. Contracts and docs

- `admin-catalog.yaml`: the three endpoints and the new enums; web types regenerated; `api:check` green. No UI.
- Requirement register rows RKG-16 onward; traceability check green.
- `docs/runbooks/catalog-diff.md`: reading a diff, the backfill, rollback limits. `carry-forward.md` known-limitation
  section points to §11.

## 15. Rollout (each step needs owner approval)

Cloud SQL backup; push `platform` (CI deploys dev, runs V16); call the backfill endpoint once on dev; read a stored diff through
the API.

## 16. Out of scope

Significance review workflow and candidate acceptance (later sub-projects); tenant impact and delivery (sub-project 2);
holding future-effective versions out of current; fuzzy matching; LLM judge; UI.

## 17. Changes made while writing the spec (for owner review)

Beyond the sections approved in brainstorming:
1. A fifth table, `catalog_diff_run`, holds per-run dates (§7) instead of repeating them on every unit row.
2. A `REACCEPTED` rule change (same predicate re-accepted) and a `unit_moved` count were added for completeness.
3. Backfill runs as an operator endpoint, not a bootstrap step, so it shares the Java normalizer (§10).
4. Backfilled pre-V15 pairs label missing rules `NOT_CARRIED`, not `RETIRED`: before RKG-0 rules were dropped by the
   bug, not retired by a reviewer (§10).
5. The look-back guard reads `RETIRE` carry decisions, not diff rows, so it works before the backfill and cannot
   mistake a pre-V15 drop for a retire (§11).
