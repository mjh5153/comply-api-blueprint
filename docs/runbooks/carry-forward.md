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

Decision errors: `409 CARRY_BASE_CHANGED` (the `baseHash` is stale: read again and decide on the new hash),
`422 CARRY_NOT_PENDING` (the locator is not pending), `409 ILLEGAL_TRANSITION` (wrong draft state) and `403` (not a
reviewer). A newer decision for the same locator overrides an older one. Each decision writes a
`catalog.carry_decision` audit event. `RULE_UNIT_AMBIGUOUS` is different: two accepted proposals for one locator on
one draft; reject one of them. It is also raised when the base ruleset already holds two rules for one locator; there
is no proposal to reject then, so run pre-deploy query 1 and report the ruleset to the owner.

Validate reports `DUPLICATE_CITATION` when two current catalog members share a unit locator; publication of such a
draft returns `409 PUBLICATION_CONFLICT`.

## Before the V15 deploy (read-only, dev, owner-approved)

V15 adds a unique index on `(ruleset_version_id, unit_locator)`. Run these three against the dev database before
merging to `platform`. Queries 1 and 3 should return no rows. Query 2 lists the dropped rules; rows are expected and are for the record.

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

3. Duplicate unit locators across the current catalog's member runs. Any row blocks every publication (validate
   shows `DUPLICATE_CITATION`; publish returns `409 PUBLICATION_CONFLICT`):

```sql
select nu.locator, count(distinct nu.run_id) from comply.current_published cp
join comply.catalog_version_member m on m.catalog_version_id = cp.catalog_version_id
join comply.normalized_unit nu on nu.run_id = m.run_id
group by nu.locator having count(distinct nu.run_id) > 1;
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

## Rollback limits

- **Before the first carried rule is published:** R15 plus the previous image digests is a full rollback. R15 drops
  `rule_carry_decision`, `audit_carry_decision`, the new columns and indexes, and restores the unique constraint on
  `proposal_id`.
- **After the first carried rule:** roll forward only. Carried rows share a `proposal_id`, so the old unique
  constraint cannot be restored. Published rulesets stay immutable and valid; rolled-back code would resume dropping
  rules on later publications.
- Concurrent publications are serialized by the pointer compare-and-swap; a failed publication writes nothing.
