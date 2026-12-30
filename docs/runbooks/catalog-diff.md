<!-- implements: RKG-16, RKG-17, RKG-18, RKG-19, RKG-20, RKG-21, RKG-22, RKG-23, RKG-24, RKG-25 -->
# Catalog diff runbook

What a catalog diff is, how an operator reads it, what each value means, how to backfill history, the limits on
rollback and the order of the dev rollout. Spec: `docs/superpowers/specs/2026-12-29-catalog-diff-design.md`.

## What a diff is

Every publication stores exactly one diff: what the new catalog version changed against the one before it, in units,
rules and candidate pairings. The diff is written in the same transaction as the publication, so a version never
exists without its diff (a publisher commit that adds a catalog version without one is refused by the database). The
diff tables are append-only: a stored diff is never updated or deleted. It is deterministic: the same two versions
always give the same diff (`contentHash`), under the same `normalizerVersion` (now `1`).

The diff holds locators, change kinds and body hashes, never unit text. It carries no judgement about whether a change
matters: `significanceReviewed` is always `false`, and no code reads a significance label (the eval cases carry a human
tag for later calibration only).

## Reading a diff

Both endpoints need an operator reader role (`CATALOG_REVIEWER` or `CATALOG_PUBLISHER`).

- **Stored:** `GET /v1/admin/catalog-versions/{catalogVersionId}/diff`. `404 DIFF_NOT_FOUND` ("No diff is stored for
  that catalog version") means the version has no diff: published before V16 and not yet backfilled, or not a
  version at all.
- **Preview:** `GET /v1/admin/catalog-drafts/{draftId}/diff`. The diff that publishing the draft now would store,
  computed read-only against the current catalog. It works on `DRAFT_PARSED`, `DRAFT_AI_PROPOSED`, `VALIDATED` and
  `HUMAN_APPROVED` drafts. If the draft has plan findings (for example `CARRY_DECISION_MISSING`), they are listed in
  `findings`, `rulesIncluded` is `false` and the rule diff is omitted; the unit diff is still shown. A draft that is
  already published answers `409` and names the version it produced; read that version's stored diff instead. A
  preview that straddles a publication is refused with `409 CONCURRENT_UPDATE`: retry.

Body: `kind` (`DRAFT_PREVIEW` or `STORED`), `fromCatalogVersionId`, `toCatalogVersionId`, `normalizerVersion`,
`contentHash`, `computedAt`, `source`, `findings`, `rulesIncluded`, `counts`, `units[]`, `rules[]`, `candidates[]`
and `runs[]` (the source runs on each side, with their published and effective dates).

## Values

Unit `changeKind`:

- `ADDED`: the locator is in the new catalog only.
- `REMOVED`: the locator is in the old catalog only.
- `TEXT_CHANGED`: the unit's body changed in more than formatting.
- `FORMAT_ONLY`: the body changed, but its normalized text and every non-text field are the same (case, spacing,
  punctuation).
- `UNCHANGED_TEXT`: the body is the same but the unit moved to another parent or changed rank among its siblings
  (`moved`, `reordered`); unchanged units with neither are not listed.

`FORMAT_ONLY` is an unverified editorial judgement by the normalizer. It never suppresses impact: the unit's body hash
still changed, so carry-forward still asks a reviewer to decide any rule on it. A body shape the normalizer does not
know is never `FORMAT_ONLY`; it is `TEXT_CHANGED`.

Rule `change`:

- `NEW`: a rule accepted on this publication for a unit with no rule before.
- `CARRIED_IDENTICAL`: carried with no decision because the unit and its support are byte-identical.
- `CARRIED_BY_DECISION`: carried because a reviewer decided `KEEP`.
- `PREDICATE_CHANGED`: the unit had a rule before and the new rule has another predicate.
- `REACCEPTED`: the unit had a rule before and a reviewer accepted a new rule with the same predicate.
- `RETIRED`: the unit had a rule before and has none now (a `RETIRE` decision, or the unit left the catalog).
- `NOT_CARRIED`: a rule in a version published before carry-forward (before V15) that the next ruleset did not hold.
  Those publications dropped rules by design, so this is history, never a retirement.

Candidate `kind`:

- `RENUMBER`: removed units and added units have the same normalized text. If several removed (or added) units share
  the text they are listed together; nothing is paired silently.
- `SPLIT`: one removed unit's text equals the text of two or more adjacent added units of one parent, in order.
- `MERGE`: the reverse of `SPLIT`.

Candidates are suggestions for a reviewer to look at, never matches. No rule, decision or publication uses them.

`effectiveFlag` on a unit: `FUTURE_EFFECTIVE` (its source run's effective date is after the publication, or for a
backfill the backfill time), `EFFECTIVE_UNKNOWN` (the run has no effective date), or absent (already effective). It
does not move the current pointer: a version with future-effective units is still the current catalog.

`source`: `PUBLISH` (written by the publication) or `BACKFILL` (written by the operator backfill).

## Backfill

Versions published before V16 have no diff. After the V16 deploy an operator writes them once:

```bash
curl -sS -X POST https://<api-host>/v1/admin/catalog-diffs/backfill -H "Authorization: Bearer <publisher token>"
```

- It needs the publisher role (`CATALOG_PUBLISHER`, the role that publishes). A reviewer token gets `403`.
- It answers `{"written": N}`. It writes, oldest version first, a diff (`source` `BACKFILL`) for every version that
  has none, and skips versions that already have one, so a second call writes `0`. It is idempotent.
- It is audited: one `catalog.diff_backfill` event (target type `catalog_diff`, target reference the newest catalog
  version written or `none`, target version the number written, outcome `SUCCEEDED`), written in the same
  transaction, including when `written` is `0`.
- Versions published before V15 (carry-forward) have rules that were not carried by design; their rule rows are
  `NOT_CARRIED`, never `RETIRED`.
- **`FUTURE_EFFECTIVE` is judged as of the backfill time, not the original publish time.** A unit that was in the
  future when it was published, but is effective by the time of the backfill, is not flagged in its backfilled diff;
  a date still in the future at the backfill is. Read `computedAt` on a `BACKFILL` diff as the backfill time.
- **The backfill is one transaction.** A single malformed version fails the whole batch: nothing is written, no audit
  event is recorded and the call answers `503` ("Review storage is unavailable"), with a `catalog_diff_error` log
  event carrying only the exception's simple class name (no text, by design). The known malformation is a
  `catalog_version` with no `ruleset_version` row (the diff's `to_ruleset_version_id` is a foreign key). To recognise
  it, run this read-only query on the database and expect no rows:

  ```
  select v.catalog_version_id from comply.catalog_version v
  left join comply.ruleset_version r on r.catalog_version_id = v.catalog_version_id
  where r.ruleset_version_id is null;
  ```

  This query is not executed by a test. A returned version is a data defect in published history, which is
  append-only: do not delete or edit around it from the API. Stop, record the version, and decide with the owner
  how the missing row is repaired as the database admin; then call the backfill again (nothing was written, so it
  starts from the same place). There is no way to skip one version: until it is repaired no later version gets a
  stored diff by backfill. Publications keep storing their own diffs meanwhile.

## Rollback limits

- **R16 drops the diff tables.** It is refused once any `PUBLISH` diff exists, because dropping it would lose
  stored history that cannot be recomputed from the then-current catalog. Roll forward instead: fix the code and
  deploy it. Before the first publication after V16, R16 plus the previous image digests rolls back cleanly.
- Backfilled diffs do not block R16: they can be recomputed, and R16 drops them with the tables.
- R16 also takes `RETIRED_RULE_RESURRECTION` out of the allowed findings. If a validation already recorded it, the
  constraint is restored `NOT VALID` (stored rows keep the code, new rows are checked against the old list); otherwise
  it is validated, as for R15.

## Dev rollout order

1. Take a Cloud SQL on-demand backup of the dev database.
2. Push the branch to `platform` (the green push auto-deploys dev and runs V16).
3. Call the backfill once, with a publisher token. Expect `{"written": N}` with `N` equal to the number of catalog
   versions on dev.
4. Read one diff: `GET /v1/admin/catalog-versions/<id>/diff` for the newest version, and check `source`,
   `fromCatalogVersionId` and `counts`. Calling the backfill again must answer `{"written": 0}`.

This runbook was written locally. None of these steps has been run against a deployed database.
