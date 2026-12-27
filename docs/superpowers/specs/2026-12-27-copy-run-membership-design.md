# Copy-run catalog membership (RKG-0b) — design

Status: approved in brainstorming 2026-12-27. Builds on RKG-0 carry-forward
(`2026-12-24-ruleset-carry-forward-design.md`, local `platform` 32da606, unpushed).

## 1. Problem

The dev `carry-precheck` (execution `comply-db-bootstrap-chp99`) reported:

```
current|catalog_2026_12_13_1|ruleset_2026_12_13_1
dup-locator|ecfr:45/164/C/164.308(a)(1)(ii)(A)|2
summary|dup-rule|0|dropped|0|dup-locator|1
```

`CatalogMembership.next` keeps one member run per (source_id, request_key). The db-bootstrap
`sample-draft` and `demo-draft` steps copy a citation subtree verbatim from the newest crawler run into
a new run whose request key is `rgw5-sample` or `demo`. That copy run is therefore a member beside the
crawler run, so the same citation appears in two current member runs. After V15, every publish of a
draft whose catalog contains such a pair is refused with `DUPLICATE_CITATION`. Readers that build a
map by locator also pick one of the two bodies arbitrarily.

Scope decision (owner, 2026-12-27): only dev sample/demo copies cause overlap. Real crawler sources
never share a citation: Parts 160, 162 and 164 are disjoint. Every publish is still a new catalog and
ruleset version.

## 2. The rule

**Copy run.** A run whose request key is `rgw5-sample` or `demo`. Every other run is a crawler run.

**Invariant.** A copy run may be a member of a catalog version only if every unit it holds also
appears, with an identical `bodyHash`, in a crawler member of the same version. Crawler members never
overlap. So each citation in a catalog version has exactly one text, even when two runs hold it.

**Canonical unit.** When a citation appears in both a crawler run and a copy run, every reader uses
the crawler unit, so the choice is never arbitrary.

**At publish**, the next membership is computed as today and then checked against the invariant:

- **Draft's own run is a copy and is stale** (any unit missing from the crawler members, or present
  with a different hash): publication is refused with 409 `PUBLICATION_CONFLICT`, finding `STALE_COPY`.
- **Any other copy member is stale**: it is dropped from the new version's membership. It stays in
  history: the run and its earlier catalog versions are unchanged. One audit event is written per
  dropped run.
- **Otherwise** the publish proceeds as today.

**Duplicate citations.** `DUPLICATE_CITATION` is raised only when two units for one locator have
different hashes. Identical duplicates are allowed, and the crawler unit is chosen.

## 3. Components

### comply-core

- **`CopyRun`** (new, `review/domain`) holds the copy request keys `rgw5-sample` and `demo` as one
  constant set, plus `static boolean isCopy(String requestKey)`. No other core or adapter code
  hardcodes these keys.
- **`MembershipCheck`** (new, `review/domain`) is a pure function. Its inputs are the proposed member
  runs (run id, request key), their units (`CatalogUnit`), and the draft's run id. It returns either:
  - `Accepted(List<UUID> members, List<UUID> droppedCopyRuns)`; or
  - `Refused(List<StaleCitation> citations)`, where each `StaleCitation` holds the locator, the copy
    hash, and the crawler hash (null when missing).

  Crawler members are never dropped. Drop order is deterministic: by run id.
- **`CatalogMembership.next`** is unchanged. `PublicationService` calls `MembershipCheck` on its result.
- **`CarryForwardPlan.index`**: for a second unit with the same locator:
  - same `bodyHash`: keep the crawler unit (replace the indexed unit if it came from a copy run) and
    add no finding;
  - different hash: add `DUPLICATE_CITATION` as today.

  `CatalogUnit` gains `boolean copy`, so the plan can tell crawler units from copy units without the
  request key.
- **`DraftValidator`** raises `DUPLICATE_CITATION` only when the hashes differ.
- **`FindingCode`** gains `STALE_COPY`, appended last.

### comply-adapters

- **Publish path** (`JdbcPublicationRepository` / `PublicationService`):
  - loads the units of the proposed members;
  - runs `MembershipCheck`;
  - on `Refused`: records the failed decision with `STALE_COPY` and returns 409 `PUBLICATION_CONFLICT`;
  - on `Accepted`: writes the reduced membership, plus one `catalog_audit_event` per dropped run
    (action `catalog.copy_dropped`, target_type `run`, target_ref = run id, target_version = new
    catalog version, outcome `SUCCEEDED`).
- **Readers order the crawler unit first** (`ORDER BY locator, <is copy>, run_id`, where "is copy" is
  derived from the request key through one shared SQL fragment that comes from `CopyRun`). This
  applies to:
  - `JdbcPublishedRulesetReader`
  - `JdbcEvidenceReader.publishedBodies`
  - `ReviewDataAccess.membersOf`
  - `CarryForwardData.units` (which also fills `CatalogUnit.copy`)

  Code that takes the first unit per locator therefore takes the crawler unit.
- **Migration**: no new table or column. `STALE_COPY` is added to the
  `review_decision_findings_known` array in **V15** and to R15's validation rule (R15 validates the
  restored CHECK only when no V15-only code, now including `STALE_COPY`, is present). V15 has not run
  on any deployed database: the dev precheck confirmed dev is pre-V15. So editing it is safe, and it
  avoids a V16.
- **V15 rule guards are unchanged.** Carried rows are not checked for run id, and ACCEPTED rows still
  bind to the publishing draft's run.

### Bootstrap and runbook

- **`carry-precheck`**:
  - `dup-locator|<locator>|<n>` counts only locators where crawler members disagree (more than one
    distinct hash among crawler units). Under the scope decision this is always 0; a non-zero value
    blocks the deploy;
  - new information-only lines `same-copy|<run>|<locator>` list copy units identical to the crawler
    text;
  - new information-only lines `stale-copy|<run>|<locator>` list copy units missing from the crawler
    text or differing from it. Those runs will be dropped at the next publish;
  - the summary becomes `summary|dup-rule|N|dropped|N|dup-locator|N|same-copy|N|stale-copy|N`.

  The deploy rule stays the same: deploy only when dup-rule and dup-locator are 0.
- **`docs/runbooks/carry-forward.md`** documents copy runs, `STALE_COPY`, `catalog.copy_dropped`, and
  the new precheck lines.
- A test asserts that the request keys `db-bootstrap.sh` treats as copies equal `CopyRun`'s set.

## 4. Edge cases

- **A copy citation the crawler lacks** is stale, exactly like a differing text.
- **Dev today.** If the `rgw5-sample` copy of 164.308(a)(1)(ii)(A) differs from the crawler text,
  the next publish of any draft other than that copy drops it. Demo draft 51e64dd0 (164.312(e)(2))
  publishes if its own copy is current, and is refused with `STALE_COPY` if not.
- **Rules on a dropped copy run.** Carry-forward matches by locator:
  - where the crawler has the citation with a different hash, the normal changed-text path applies,
    and a person decides KEEP or RETIRE;
  - where only the copy had the citation, the existing missing-citation path applies.

  No rule is silently bound to different text.
- **Rules accepted on a copy draft whose text still matches** are written with the copy run's id, as
  the V15 ACCEPTED guard requires. On the next carry they rebind to the crawler unit, because
  carried rows take the target unit's run id.
- **Look-back resurrection** (RKG-0 known limitation I4) is unchanged.

## 5. Testing

- **Unit:**
  - `MembershipCheck`: all current; draft's copy stale (different hash) → refused; draft's copy
    missing a citation → refused; another copy stale → dropped and listed; crawler-only membership;
    two stale copies → dropped in run-id order.
  - `CarryForwardPlan.index`: identical duplicate (copy first in input) → crawler unit chosen, no
    finding; differing duplicate → `DUPLICATE_CITATION`.
  - `DraftValidator`: the same two cases.
  - `CopyRun.isCopy`.
- **IT (Testcontainers PostgreSQL 16):**
  - publishing a stale copy draft → 409, decision findings `{STALE_COPY}`;
  - publishing a crawler draft with a stale copy member → copy absent from the new membership,
    present in the previous version, and one `catalog.copy_dropped` event;
  - each of the four readers returns the crawler unit for an identical duplicate;
  - `DatabaseBootstrapIT`: the existing two-run case becomes a copy run beside a crawler run, with
    an identical-hash variant (`same-copy`, `dup-locator` 0), a differing-hash variant (`stale-copy`,
    `dup-locator` 0), and a case where two crawler runs differ (`dup-locator` 1);
  - V15/R15 migrate and roll back with `STALE_COPY` present.
- **Scenario harness**: two new cases: "copy rebinds to crawler" (identical text, carried rule ends
  on the crawler run) and "stale copy dropped then decided" (changed crawler text drops the copy, and
  the carry decision is required).
- **Script key test**: compares the copy keys in `db-bootstrap.sh` with `CopyRun`.

## 6. Rollout (each step needs owner approval)

1. Implement on branch `rkg-0b-copy-membership`, run a full `./mvnw -q verify`, and merge to local
   `platform`.
2. Do a targeted Terraform plan/apply of the bootstrap job script, then rerun `carry-precheck` on dev.
   The output shows whether the copy of 164.308(a)(1)(ii)(A) is identical (`same-copy`) or stale
   (`stale-copy`, which is dropped at the next publish). Either way `dup-locator` should be 0.
3. Take a Cloud SQL backup, push `platform` (which deploys dev and runs V15), and run the
   reconciliation query.

## 7. Out of scope

- Overlap between crawler sources, which the owner has ruled does not occur.
- An agent or human picking between two differing texts: the crawler text is canonical.
- Recording a copy run's source run in the schema.

## 8. Amendments found while planning (2026-12-27)

a. **`DraftValidator` is unchanged.** Its `DUPLICATE_CITATION` checks one draft's own run for a repeated locator, which
   is a parse error. The cross-run refusal comes from `CarryForwardPlan.index`, and only that changes.
b. **Only two readers need the crawler-first order.** They are `CarryForwardData.units` and
   `JdbcPublishedRulesetReader.unitBodies`. `JdbcEvidenceReader.publishedBodies` reads the single member with the
   run's own request key. `ReviewDataAccess.membersOf` returns runs, not units.
c. **`STALE_COPY` is a carry-forward plan finding.** `MembershipCheck` runs inside `CarryForwardPlan.of`, so validation,
   the carry-forward view and publication give one answer. Validation records the failed decision with `STALE_COPY`.
   Publication refuses with 409 `PUBLICATION_CONFLICT` and records nothing, because its transaction rolls back, like
   every other plan finding.
d. **The old catalog is reduced the same way, without refusal.** A stale copy leaves the old catalog's canonical view.
   A base rule compares the text of its own run's unit, so a rule written against a copy's text is never silently
   matched against the crawler's.
e. **Look-back filter.** `CarryForwardData.baseRules` no longer offers a rule from an older ruleset when the current
   ruleset already has a rule at that locator. Without it, a rule accepted on a copy draft, or carried from a copy
   onto the crawler run, would meet the run's older rule at the next publication, giving `RULE_UNIT_AMBIGUOUS`.
   Limitation l of the RKG-0 spec (a retired rule can come back) is unchanged.
f. **Identical duplicates between two crawler runs** are allowed too, as §2 states, and the first unit in run-id order
   is kept. Under the scope decision they do not occur.
g. **Test isolation.** ScenarioWorld copy runs use source id `copy-<world prefix>` with the real copy request key, so
   worlds in the shared test database never share a copy member.
h. **Requirements** are RKG-12 to RKG-15, in phase `RKG-0`, defined in the plan's "Requirements covered" table.
