<!-- implements: RKG-05, RKG-06, RKG-07, RKG-08, RKG-09 -->
# Ruleset carry-forward runbook

What carry-forward does, how a reviewer reads and resolves it, the checks before the V15 deploy, the reconciliation
after it, and the limits on rollback. Spec: `docs/superpowers/specs/2026-12-24-ruleset-carry-forward-design.md`.
Every query here is read-only. Each is executed against a Testcontainers database by `CarryForwardRunbookQueriesIT`,
which fails if a query stops parsing against the migrated (post-V15) schema. It runs on an empty schema, so it proves
only that the queries parse; it cannot show that a pre-deploy query avoids V15-only columns.

## What carry-forward does

Publishing a draft used to produce a ruleset holding only the rules accepted on that draft, so rules for other sources
and for unchanged units dropped out. Now a publication builds the new ruleset from the current ruleset plus the draft:

- a rule accepted on this draft is `ACCEPTED`;
- a rule whose unit and supporting units are byte-for-byte the same body in the old and new catalog is
  `CARRIED_IDENTICAL`;
- a rule whose unit or supporting unit changed needs a reviewer decision: `KEEP` publishes it as
  `CARRIED_BY_DECISION`, `RETIRE` leaves it out;
- a rule whose own unit is gone is left out as `REMOVED_WITH_UNIT`, with no decision.

A ruleset holds at most one rule per unit locator. Validation, the carry-forward read and publication run the same
plan, so validation predicts publication.

## Reading `GET /v1/admin/catalog-drafts/{draftId}/carry-forward`

Roles `CATALOG_REVIEWER` and `CATALOG_PUBLISHER`. The body has:

- `baseCatalogVersionId`: the current catalog the plan starts from.
- `counts`: what a publication would produce now: `accepted`, `carriedIdentical`, `carriedByDecision`, `retired`,
  `removedWithUnit`.
- `pending[]`: rules that need a decision. Each has `unitLocator`, `baseRuleId`, `predicate`, `changeKind`
  (`UNIT_CHANGED` or `SUPPORT_CHANGED`), `oldBody`, `newBody` and `baseHash`.
- `decided[]`: locators with an effective decision.

The publish response carries the same counts (`carryForward`). The counts are not in the audit event.

## `CARRY_DECISION_MISSING`

Validation fails with this finding when at least one rule in `pending[]` has no decision whose
`baseHash` matches. Publication of such a draft returns `409 PUBLICATION_CONFLICT` and nothing is published (the
finding code itself is shown only by validate). To resolve it:

1. A `CATALOG_REVIEWER` reads `GET …/carry-forward` and compares `oldBody` with `newBody` for each pending rule.
2. For each one, POST `…/carry-decisions` with `{unitLocator, baseRuleId, baseHash, decision, reason}`. `decision` is
   `KEEP` or `RETIRE`; `reason` is `EDITORIAL_ONLY`, `RULE_STILL_ACCURATE`, `RULE_NO_LONGER_SUPPORTED`,
   `AWAITING_NEW_PROPOSAL` or `OTHER`.
3. Validate again. Decisions are allowed while the draft is `DRAFT_PARSED` or `DRAFT_AI_PROPOSED`.

A decision applies to the base rule's originating proposal and its `baseHash`, not to the `baseRuleId` row. Every
publication copies carried rules into the new ruleset under new rule ids, so publishing another source changes the
`baseRuleId` shown for a pending rule but leaves its decision effective as long as the `baseHash` is unchanged. A
draft already `VALIDATED` or `HUMAN_APPROVED` therefore still publishes after another source was published (spec §11 k).

Decision errors: `409 CARRY_BASE_CHANGED` (the `baseHash` is stale, or the `baseRuleId` sent is no longer the current
base row because another publication happened since the read: read again and decide on what it shows),
`422 CARRY_NOT_PENDING` (the locator is not pending), `409 ILLEGAL_TRANSITION` (wrong draft state) and `403` (not a
reviewer). A newer decision for the same locator overrides an older one. Each decision writes a
`catalog.carry_decision` audit event. `RULE_UNIT_AMBIGUOUS` is different: two accepted proposals for one locator on
one draft; reject one of them. It is also raised when the base ruleset already holds two rules for one locator; there
is no proposal to reject then, so run pre-deploy query 1 and report the ruleset to the owner.

Validate reports `DUPLICATE_CITATION` when two current catalog members hold different texts for one unit locator;
publication of such a draft returns `409 PUBLICATION_CONFLICT`. Members with identical text for a locator coexist (a
copy run identical to the crawler is fine). A copy draft whose text no longer matches the crawler is not a duplicate:
validate reports `STALE_COPY` for it instead (see the copy-run notes below).

## Before the V15 deploy (read-only, dev, owner-approved)

V15 adds a unique index on `(ruleset_version_id, unit_locator)`. Run these four against the dev database before
merging to `platform`. Queries 1 and 3 should return no rows. Query 2 lists the dropped rules; rows are expected and
are for the record. Query 4 lists copy-run units as same or stale; rows are information only.

The dev database has only a private IP, so the four run inside the VPC through the bootstrap job's read-only
`carry-precheck` step (as `comply_migrator`, `default_transaction_read_only = on`):
`gcloud run jobs execute comply-db-bootstrap --region=<region> --project=<project> --args=carry-precheck --wait`.
It prints `current|<catalog>|<ruleset>`, then one line per finding:
- `dup-rule|…` and `dropped|…` for queries 1–2;
- `dup-locator|<locator>|<n>` (query 3) when crawler members hold `<n>` different texts for one locator;
- `same-copy|<run>|<locator>` (query 4) for a copy unit (request key `rgw5-sample` or `demo`) identical to the crawler
  text;
- `stale-copy|<run>|<locator>` (query 4) for a copy unit missing from the crawler text or differing from it.

It ends with `summary|dup-rule|<n>|dropped|<n>|dup-locator|<n>|same-copy|<n>|stale-copy|<n>`.

Deploy only when both `dup-rule` and `dup-locator` are 0. `same-copy` and `stale-copy` are information only:
- an identical copy stays a member beside the crawler run, and the crawler unit is canonical;
- the next publication of any other draft drops a stale copy from the new catalog version, with one
  `catalog.copy_dropped` audit event (target the run, version the new catalog);
- a stale copy draft fails validation with `STALE_COPY` and is refused at publication (409 `PUBLICATION_CONFLICT`).

`DatabaseBootstrapIT.RKG07_RKG15_…` runs the step against seeded data.

1. One rule per locator. Applies only before V15 (afterwards the unique index prevents duplicates). Any row makes the V15
   migration fail:

```sql
select ruleset_version_id, unit_locator, count(*) from comply.catalog_rule
group by ruleset_version_id, unit_locator having count(*) > 1;
```

2. Legacy rules the current ruleset no longer holds for an identical unit (the rules that earlier publications
   dropped). This version works before V15 (it takes the run from the accepted proposal's draft). Rows are
   expected; the row count is the number carry-forward will not recover on its own and is for the record:

```sql
select old.unit_locator, d.run_id as old_run, cur_member.run_id as current_run
from comply.catalog_rule old
join comply.rule_proposal p on p.proposal_id = old.proposal_id
join comply.catalog_draft d on d.draft_id = p.draft_id
join comply.normalization_run oldrun on oldrun.run_id = d.run_id
join comply.current_published cp on true
join comply.catalog_version_member cur_member on cur_member.catalog_version_id = cp.catalog_version_id
join comply.normalization_run currun on currun.run_id = cur_member.run_id
     and currun.source_id = oldrun.source_id and currun.request_key = oldrun.request_key
     and currun.run_id <> oldrun.run_id
join comply.normalized_unit nu_old on nu_old.run_id = d.run_id and nu_old.locator = old.unit_locator
join comply.normalized_unit nu_cur on nu_cur.run_id = currun.run_id and nu_cur.locator = old.unit_locator
     and nu_cur.body = nu_old.body
where not exists (select 1 from comply.catalog_rule c
                  where c.ruleset_version_id = cp.ruleset_version_id and c.unit_locator = old.unit_locator)
group by old.unit_locator, d.run_id, cur_member.run_id
order by old.unit_locator;
```

3. Crawler disagreement: a locator for which the current catalog's crawler member runs (request key other than
   `rgw5-sample` and `demo`) hold more than one distinct text. Any row blocks every publication (validate shows
   `DUPLICATE_CITATION`; publish returns `409 PUBLICATION_CONFLICT`). Copy runs are left out here; query 4 covers them:

```sql
with members as (
  select m.run_id, r.request_key in ('rgw5-sample', 'demo') as copy from comply.current_published cp
  join comply.catalog_version_member m on m.catalog_version_id = cp.catalog_version_id
  join comply.normalization_run r on r.run_id = m.run_id
), crawler_unit as (
  select nu.locator, nu.body from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id
  where not mm.copy
)
select locator, count(distinct body) from crawler_unit group by locator having count(distinct body) > 1;
```

4. Copy-run units in the current catalog, same or stale. `same = true` is a copy identical to the crawler text (it
   stays a member); `same = false` is a stale copy (missing from the crawler text or differing from it), dropped at
   the next publication of another draft. Information only:

```sql
with members as (
  select m.run_id, r.request_key in ('rgw5-sample', 'demo') as copy from comply.current_published cp
  join comply.catalog_version_member m on m.catalog_version_id = cp.catalog_version_id
  join comply.normalization_run r on r.run_id = m.run_id
), crawler_unit as (
  select nu.locator, nu.body from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id
  where not mm.copy
)
select nu.run_id, nu.locator,
       exists (select 1 from crawler_unit c where c.locator = nu.locator and c.body = nu.body) as same
from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id
where mm.copy
order by nu.run_id, nu.locator;
```

Also take an on-demand Cloud SQL backup before the deploy. Merging to `platform` auto-deploys dev and runs V15.

## Reconciliation after the deploy

V15 backfills `run_id` and `origin` on existing rules. The same check as pre-deploy query 2, now using
`catalog_rule.run_id`: rules of an older run of a request that the current ruleset no longer holds for an identical
unit (spec §4 limits). Rows are rules to re-accept or carry by publishing a draft; they are not errors.

```sql
select old.unit_locator, old.run_id as old_run, cur_member.run_id as current_run
from comply.catalog_rule old
join comply.normalization_run oldrun on oldrun.run_id = old.run_id
join comply.current_published cp on true
join comply.catalog_version_member cur_member on cur_member.catalog_version_id = cp.catalog_version_id
join comply.normalization_run currun on currun.run_id = cur_member.run_id
     and currun.source_id = oldrun.source_id and currun.request_key = oldrun.request_key
     and currun.run_id <> oldrun.run_id
join comply.normalized_unit nu_old on nu_old.run_id = old.run_id and nu_old.locator = old.unit_locator
join comply.normalized_unit nu_cur on nu_cur.run_id = currun.run_id and nu_cur.locator = old.unit_locator
     and nu_cur.body = nu_old.body
where not exists (select 1 from comply.catalog_rule c
                  where c.ruleset_version_id = cp.ruleset_version_id and c.unit_locator = old.unit_locator)
group by old.unit_locator, old.run_id, cur_member.run_id
order by old.unit_locator;
```

Then publish one demo draft and confirm the `carryForward` counts in the response and the ruleset's rule count.

## What the database guard checks

The V15 `catalog_rule` insert guard checks that an `ACCEPTED` row comes from an accepted proposal of the publishing
draft, for that unit, with the draft's own `run_id`. For a carried row it checks only that the row is a faithful copy of
an earlier rule in another ruleset (same proposal, locator, predicate, predicate hash and supporting locators) and, for
`CARRIED_BY_DECISION`, that the draft's effective decision for the locator is a `KEEP` for that proposal. It does not
check that the unit is unchanged, that the copy is of the current base rule, or that a carried row's `run_id` is right:
the publisher computes those with `CarryForwardPlan`, the same plan validation runs.

## Retired rules are not carried again (RKG-24)

A rule that a reviewer retired must not come back by a later carry. Publication and validation now refuse to carry a
base rule when its originating proposal has an effective `RETIRE` decision (the latest decision on that unit in the
draft) in a draft that was published, and the unit is still in the catalog. The finding is `RETIRED_RULE_RESURRECTION`, shown by validation and returned by a
refused publication, and the unit is named in the draft's findings.

What the reviewer does:

- **To bring the rule back deliberately:** accept a new rule for the unit on the draft. A new accepted rule is not a
  carry, so the guard does not apply to it.
- **To leave it retired:** have no rule for the unit. The finding does not clear by itself: it remains, and blocks
  the publication, until the unit leaves the catalog (a later run without the unit), because the old rule is still
  the base rule and is still retired. Plainly: there is no "confirm it stays retired" decision; a retired unit that
  stays in the catalog with no new rule keeps the finding.

The guard reads decisions of published drafts only, so a `RETIRE` that was never published does not trigger it. A unit
that has left the catalog is `REMOVED_WITH_UNIT` as before and raises no finding.

## Rollback limits

- **R15 is not a lossless rollback at any point.** It drops `rule_carry_decision`, the whole carry decision history.
  Export it first (for example `select * from comply.rule_carry_decision order by decided_at` to a file). The
  `catalog.carry_decision` audit events stay, because `catalog_audit_event` is append-only, and afterwards name
  decisions that no longer exist.
- **Before the first carried rule is published:** R15 plus the previous image digests rolls back the schema and the
  code. R15 drops `rule_carry_decision`, `audit_carry_decision`, the new columns, constraints and indexes (including the
  one-audit-event-per-decision index), and restores the unique constraint on `proposal_id`.
- **After a validation recorded `CARRY_DECISION_MISSING` or `RULE_UNIT_AMBIGUOUS`** (likely on the first changed-unit
  draft): R15 still succeeds. Those `review_decision` rows are append-only and keep their codes, so R15 restores the
  V14 findings constraint `NOT VALID`: new rows are checked against the V14 list, the stored ones are not. Without such
  rows R15 validates it and the schema equals a fresh V14 (spec §11 m).
- **After the first carried rule:** roll forward only. Carried rows share a `proposal_id`, so the old unique
  constraint cannot be restored. Published rulesets stay immutable and valid; rolled-back code would resume dropping
  rules on later publications.
- Concurrent publications are serialized by the pointer compare-and-swap; a failed publication writes nothing.
