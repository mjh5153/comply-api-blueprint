# Demo drafts: a repeatable dev-only draft for review demos

- Date: 2026-12-22
- Status: design approved in brainstorming (sections 1–3), awaiting spec review
- Requirement: RGW-OPS-01 (existing row: dev sample-draft and ai-usage steps); no new register row

## Problem

Dev has no draft waiting for review. The crawler runs every 8 hours, but a draft is created only when a watched
document's content changes, and every run since 2026-12-18 reported `REUSED` for all four documents. All five drafts
in dev are `PUBLISHED`. The only way to make a draft by hand, the bootstrap job's `sample-draft` step, runs once and
was used for RGW-5.

Comply is about to be shown to recruiters and hiring managers at `https://comply.joelhess.com`, and a reviewer
signing in should find something to review.

## Decisions

| # | Decision |
|---|---|
| D1 | A demo draft is created only as a parsed draft. Running AI proposals on it is a separate, optional step with the existing `ops/rgw5/ai_run.py` (user choice C). |
| D2 | Demo drafts are made on demand, by running the bootstrap job. No scheduler, no automatic top-up. |
| D3 | All demo drafts share one request key, `demo`. Publishing one replaces the previous demo run in the live catalog, so the catalog holds at most one demo copy. Consequence: once a newer demo draft is published, an older one can no longer be published (the existing stale-run rule). It can still be reviewed, approved or rejected. |
| D4 | A read-only `demo-locators` step lists locators that fit, because RGW-5 found no way to find one (RGW-5 evidence, section on step 4). |
| D5 | Both steps live in the bootstrap job script, next to `sample-draft`: the database is reachable only inside the VPC, where the job runs as `comply_migrator`. No API endpoint, no local script. |
| D6 | Both steps are gated by the existing dev-only flag `COMPLY_ALLOW_SAMPLE_DRAFT` (Terraform `allow_sample_draft`, `true` in dev, off in prod). No new Terraform variable. |
| D7 | The existing `rgw5-sample` member of the live catalog stays. Removing it is out of scope. |

## 1. Behaviour

### `demo-draft <locator>`

- Without `COMPLY_ALLOW_SAMPLE_DRAFT=true` (exact, lower case): exit 3, nothing written.
- A locator that does not match `ecfr:45/164/[A-Za-z0-9.()/-]{1,200}`: exit 2, nothing written.
- Source run: the newest `SUCCEEDED` `ecfr-title45-hipaa` normalization run whose request key is neither
  `rgw5-sample` nor `demo` (that is, a crawler run) and that holds a unit with this locator. HIPAA arrives as three
  crawler runs (parts 160, 162 and 164), so "newest run" alone could pick a part without the locator. None: fail with
  `no SUCCEEDED ecfr-title45-hipaa run holds <locator>` (an unknown locator ends here).
- Copy: the unit at the locator and all its descendants, from the source run, into a new `SUCCEEDED` run with request
  key `demo`, a synthetic content hash (`sha256:` of the new run id, as `sample-draft` does), `unit_count` equal to
  the copied units, `processed_at = now()`, and the root unit's `parent_locator` set to null. A new
  `comply.catalog_draft` row in `DRAFT_PARSED`, version 0, points at the run.
- Guards, each a refusal that writes nothing (an unknown locator is refused by the source-run rule above):
  - the subtree must hold 1 to 4 `REQUIREMENT` or `APPLICABILITY` units, else
    `the locator must hold 1 to 4 REQUIREMENT or APPLICABILITY units, found <n>`;
  - an open demo draft for the same locator exists: `an open demo draft exists for this locator`. Open means a draft
    whose run has request key `demo`, whose root unit (the one with null `parent_locator`) has this locator, and
    whose state is not `PUBLISHED`, `SUPERSEDED`, `WITHDRAWN` or `REJECTED`.
- Success output, one line: `demo|<draftId>|DRAFT_PARSED|<units>|<routed>|<locator>`.
- The step can be run again; each successful run makes a new draft.

### `demo-locators [prefix]`

- Without the flag: exit 3. A prefix, when given, must match `ecfr:45/164[A-Za-z0-9.()/-]{0,200}`, else exit 2.
- Read-only transaction. Source run: the newest crawler run (as above) holding a unit whose locator starts with the
  prefix (default `ecfr:45/164`). None: no lines.
- One line per locator in the source run, starting with the prefix when given, whose subtree holds 1 to 4
  `REQUIREMENT` or `APPLICABILITY` units, ordered by locator:
  `locator|<locator>|<units>|<routed>|<demo status>|<heading>`.
  - `<demo status>`: from the newest demo draft whose root is this locator: `open` (as defined above), `published`
    (state `PUBLISHED` or `SUPERSEDED`), or `-` (none, or the newest is rejected or withdrawn).
  - `<heading>`: the unit body's heading (or, without one, its text), at most 60 characters, with `|`, carriage
    returns and line feeds removed.
- No password and no unit text beyond the heading is printed.

## 2. Structure

- `infra/terraform/modules/comply-stack/db-bootstrap.sh`:
  - The subtree copy (source run, recursive copy, count guard, run, units and draft insert, output line) becomes one
    shell function taking the request key and the output label. `sample-draft` calls it with `rgw5-sample` and
    `sample` and keeps its run-once check in front; `demo-draft` calls it with `demo` and `demo` and puts the
    open-draft check in front. Its output gains nothing; `sample-draft`'s output is unchanged.
  - The source-run choice excludes both `rgw5-sample` and `demo` and requires the locator, for both steps. This
    changes `sample-draft`'s choice too (it took the newest run, holding the locator or not); its test still passes.
  - `demo-locators` is its own read-only query, in the style of `drafts` and `counts`.
  - The header comment lists both steps; the unknown-step message lists them.
- Terraform: no variable or resource changes. The script is embedded in `module.bootstrap_job`, so the change alters
  that job's configuration only. The prod job keeps the flag off.
- `docs/runbooks/operations.md`: a "Demo drafts" section: list (`demo-locators ecfr:45/164/C`), make (`demo-draft
  '<locator>'`, quoted because zsh reads parentheses as a glob), optionally run `ai_run.py` when AI is on, then
  review and publish as usual, publishing demo drafts in the order they were made (D3).

## 3. Testing

In `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java`, which runs
the real script against Testcontainers PostgreSQL, two new `RGWOPS01_` methods:

1. `demo-draft`: flag absent and flag `TRUE` exit 3; a malformed locator exits 2; an unknown locator fails; a 5-unit
   locator is refused with nothing written; a good locator makes one `demo` run (unit count, null root parent,
   `sha256:` hash) and a `DRAFT_PARSED` draft, and the output line matches; the same locator again while open is
   refused with the open-draft message and no new run; after that draft is set `REJECTED`, the same locator succeeds
   again; a different locator succeeds while the first is open; the copied units come from the newest crawler run,
   not a `demo` run.
2. `demo-locators`: flag absent exits 3; a bad prefix exits 2; with a prefix only matching locators with 1 to 4 routed
   units are listed (a 5-unit one is absent); demo status reads `-`, then `open` after `demo-draft`, then `published`
   after the draft is set `PUBLISHED`; a heading with `|` or a line break prints on one line without them; table row
   counts are unchanged by the step.

The existing `RGWOPS01_theSampleDraftStepCopiesOneHipaaSubtreeIntoANewDraftOnceAndOnlyWhenAllowed` passes unchanged.

Before the PR: the full Maven build (including `DatabaseBootstrapIT` and the traceability check), `terraform fmt
-recursive -check infra/terraform`, and `validate` for `env/dev` and `env/prod`.

## 4. Rollout

Each step needs the user's approval.

1. PR into `platform` (never `main`).
2. Dev plan and apply with `-target=module.stack.module.bootstrap_job`, current image digests in dev tfvars. The plan
   must change only the bootstrap job's script.
3. `gcloud run jobs execute comply-db-bootstrap --args='demo-locators,ecfr:45/164/C' --wait`, then one
   `--args='demo-draft,<locator>'` run, leaving one draft waiting for review.

## Out of scope

Automatic top-up, a UI or API for making demo drafts, removing the `rgw5-sample` catalog member, and demo drafts for
sources other than eCFR Title 45 Part 164.
