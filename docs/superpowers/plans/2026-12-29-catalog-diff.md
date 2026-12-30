# Catalog and ruleset diff (RKG-1) Implementation Plan

> 2026-12-30 owner decision: RKG-24 now excludes a retired rule quietly instead of refusing; `RETIRED_RULE_RESURRECTION` was removed. Task 4 and the V16/R16 text below describe the superseded first design.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every publication stores, in its own transaction, an immutable deterministic diff between the catalog and
ruleset it replaces and the new ones; operators can preview the same diff for a draft, read stored diffs, and backfill
diffs for history; carry-forward refuses to resurrect a rule a reviewer retired.

**Architecture:** A pure `CatalogDiff.compute(DiffInputs)` in comply-core turns two catalog "sides" (units plus run
dates) and two rule lists into unit rows, rule rows, candidates, run rows, counts and a content hash. comply-core has no
JSON library, so the adapters normalize unit text (`UnitText`, normalizer version 1) while reading a side
(`DiffData`), and hand the core plain strings and hashes. `PublicationService` computes the diff after the
carry-forward plan and the publication transaction writes it; a deferred constraint trigger refuses a publisher commit
that adds a catalog version without its diff. `CatalogDiffService` serves the preview, the stored diff and the backfill.

**Tech Stack:** Java 21 source (CI runs Java 17 — no Java 21-only APIs), Spring Boot 3.5.16 multi-module Maven
(`platform/`), PostgreSQL 16 via Testcontainers, Flyway V16 + rollback R16, Jackson (adapters/API only), OpenAPI +
generated web types (`web/`).

**Spec:** `docs/superpowers/specs/2026-12-29-catalog-diff-design.md` (approved 2026-12-29 including §17).

## Global Constraints

- Work on branch `rkg-1-catalog-diff` in worktree `/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/rkg-1`, created from local `platform` (7a5c5d2 or later). Never push. Never touch `main`. No GCP or deployed-database action.
- Commit messages carry no Co-Authored-By or "Generated with" trailers.
- Migration is `V16__catalog_diff.sql`, rollback `R16__catalog_diff.sql` (same description). V15 is live on dev: never edit V1–V15 or R1–R15.
- Table names exactly: `comply.catalog_diff`, `comply.catalog_diff_unit`, `comply.catalog_diff_rule`, `comply.catalog_diff_candidate`, `comply.catalog_diff_run`.
- Enum values exactly — unit `change_kind`: `ADDED`, `REMOVED`, `TEXT_CHANGED`, `FORMAT_ONLY`, `UNCHANGED_TEXT`; `rule_change`: `NEW`, `CARRIED_IDENTICAL`, `CARRIED_BY_DECISION`, `PREDICATE_CHANGED`, `REACCEPTED`, `RETIRED`, `NOT_CARRIED`; `candidate_kind`: `RENUMBER`, `SPLIT`, `MERGE`; `effective_flag`: `FUTURE_EFFECTIVE`, `EFFECTIVE_UNKNOWN` (or NULL); `source`: `PUBLISH`, `BACKFILL`; run `side`: `BEFORE`, `AFTER`.
- `normalizer_version` is `1`; `CatalogDiff.NORMALIZER_VERSION = 1`.
- Finding code `RETIRED_RULE_RESURRECTION` is appended last to `FindingCode`, to the V16 `review_decision_findings_known` array, to the OpenAPI findings enum, to `web` types and labels.
- Endpoints exactly: `GET /v1/admin/catalog-drafts/{draftId}/diff` (preview), `GET /v1/admin/catalog-versions/{catalogVersionId}/diff` (stored), `POST /v1/admin/catalog-diffs/backfill`.
- New error code `DIFF_NOT_FOUND` → HTTP 404, title "No diff is stored for that catalog version".
- Backfill audit: action `catalog.diff_backfill`, target_type `catalog_diff`, target_ref = newest catalog version id written or `none`, target_version = number written as decimal text, outcome `SUCCEEDED`.
- New requirement IDs RKG-16…RKG-25, phase `RKG-1`, quote `(session decision)`, spec § `RKG`, verification `T`. Added `PLANNED` in Task 1, set `IMPLEMENTED` in Task 8.
- Test method names `RKGnn_camelCaseSentence` with `@Tag("RKG-nn")`; main and test classes carry `@Implements({...})`.
- Integration-test assertions scope to the test's own drafts, versions and locators, never to global counts (the shared test database runs classes in any order; CI run 52396465103 failed on exactly this).
- Commands run from `platform/`. Unit: `./mvnw -q -pl <module> -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`. IT: `./mvnw -q -pl <module> -am verify -Dit.test=<Class> -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`. Never resume a build with `-rf`. If a command shape fails, read `platform/pom.xml` and adapt the command, without changing the pom.

### Requirement IDs

| ID | Meaning | Main task |
|---|---|---|
| RKG-16 | Each publication stores exactly one diff in its own transaction; a publisher commit adding a catalog version without one is refused | 1, 5 |
| RKG-17 | Unit diff: change kinds, moved/reordered, normalizer version 1 (FORMAT_ONLY only for known body shapes) | 2, 3 |
| RKG-18 | Candidates: exact normalized-text RENUMBER/SPLIT/MERGE, ambiguous hashes listed together, never paired silently | 2 |
| RKG-19 | Dates: per-run published/effective stored; FUTURE_EFFECTIVE / EFFECTIVE_UNKNOWN flags; current pointer unaffected | 2 |
| RKG-20 | Rule diff from origin; pre-V15 history labelled NOT_CARRIED, never RETIRED | 2, 7 |
| RKG-21 | Diff tables append-only, grants, R16 refuses after a PUBLISH diff | 1 |
| RKG-22 | Operator preview (read-only) and stored-diff read endpoints | 6 |
| RKG-23 | Idempotent operator backfill, audited | 7 |
| RKG-24 | Carry-forward excludes, quietly (no finding, no refusal; owner decision 2026-12-30), a base rule with an effective RETIRE decision in a published draft | 4 |
| RKG-25 | Eval `diff-0NN` cases scored exactly, each with a human significance tag | 8 |

### Planning clarifications of the spec (bind every task)

1. **Normalizer location.** comply-core bans dependencies (no Jackson), so `UnitText` lives in comply-adapters and the
   core receives `normalizedText` and `formatHash` per unit (spec §9 placed it in core; behaviour is unchanged).
2. **FORMAT_ONLY vs candidates use different inputs.** `normalizedText` = the normalized string values under the text
   keys only (used for candidates, where identity fields such as `designator` or `id` legitimately change on a
   renumber). `formatHash` = sha256 of `kind`, `normalizedText` and the canonical JSON of every non-text field (used
   for FORMAT_ONLY, so a changed designator or id is never "format only"). Both are null for an unknown body shape.
   Units with empty normalized text never become candidates.
3. **Reordered** = the unit's rank among the siblings present on both sides under the same parent changed, not a raw
   ordinal change (an insertion earlier in the list shifts ordinals without reordering anything).
4. **Body hash** = the existing SQL expression `'sha256:' || encode(sha256(convert_to(body::text,'UTF8')),'hex')`
   (PostgreSQL's jsonb text is canonical), the same one carry-forward uses.
5. **Counts** gain `unit_moved`, `rule_reaccepted` and `rule_not_carried` so every row kind has a count.
6. **Deferred guard scope.** The trigger checks commits by non-superuser roles (production publisher). Test fixtures
   that insert catalog versions as the Testcontainers superuser are exempt; Cloud SQL has no true superuser.
7. **Eval ops.** No `remove`/`renumber`/`reflow` ops are needed: a later `run` step simply omits, renames or reflows
   units. `run` units gain optional `parent`; `run` gains optional `effective`; a new reported op `diff` reads the
   stored diff of the draft's publication.
8. **Backfill authorization** uses `ReviewAction.PUBLISH`'s role (`CATALOG_PUBLISHER`); no new `ReviewAction`.

---

## File structure

| File | Change | Responsibility |
|---|---|---|
| `platform/comply-adapters/src/main/resources/db/migration/V16__catalog_diff.sql` | create | five tables, guards, grants, findings array |
| `platform/comply-adapters/src/main/resources/db/rollback/R16__catalog_diff.sql` | create | rollback with PUBLISH-diff refusal |
| `platform/comply-core/.../review/domain/Diff*.java`, `UnitChange`, `RuleChange`, `CandidateKind`, `EffectiveFlag`, `DiffOrigin` | create | diff value types |
| `platform/comply-core/.../review/domain/CatalogDiff.java` | create | the pure diff |
| `platform/comply-adapters/.../adapters/jdbc/UnitText.java` | create | normalizer version 1 |
| `platform/comply-adapters/.../adapters/jdbc/DiffData.java` | create | read sides and rules, write and read stored diffs |
| `platform/comply-core/.../review/domain/{FindingCode,CarryForwardInputs,CarryForwardPlan}.java` | modify | look-back guard |
| `platform/comply-adapters/.../adapters/jdbc/CarryForwardData.java` | modify | retired proposals |
| `platform/comply-core/.../review/application/port/PublicationTx.java`, `PublicationService.java` | modify | compute and write the diff |
| `platform/comply-adapters/.../adapters/jdbc/JdbcPublicationTx.java` | modify | diff reads/writes in the publish tx |
| `platform/comply-core/.../review/application/CatalogDiffService.java`, `port/CatalogDiffReadRepository.java` | create | preview, stored read, backfill |
| `platform/comply-adapters/.../adapters/jdbc/JdbcCatalogDiffReadRepository.java` | create | read-only diff reads (api_rw) |
| `platform/comply-api/.../web/AdminCatalogDiffController.java`, `dto/CatalogDiffResponse.java` | create | three endpoints |
| `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`, `web/src/**/types.gen.ts`, `web/src/**/labels.ts` | modify | contract |
| `evals/regulatory-intelligence/**`, `ScenarioWorld.java`, `Scorers.java` | modify | diff cases |
| `docs/runbooks/catalog-diff.md` (create), `docs/runbooks/carry-forward.md`, register, `platform/README.md`, `docs/superpowers/evidence/RKG-1-gate.md` | docs | |

Paths abbreviated `.../review/...` are under `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/`;
`.../adapters/jdbc/...` under `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/`;
`.../web/...` under `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/`. Tests mirror them
under `src/test/java`.

---

### Task 0: Worktree

- [ ] **Step 1:** From `/Users/mickeyjoelhess/projects/comply-api-blueprint`:

```bash
git worktree add .claude/worktrees/rkg-1 -b rkg-1-catalog-diff platform
cd .claude/worktrees/rkg-1/platform && ./mvnw -q -DskipTests install
```

Expected: exit 0. All later paths are relative to this worktree.

---

### Task 1: Schema V16, rollback R16, register rows

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V16__catalog_diff.sql`
- Create: `platform/comply-adapters/src/main/resources/db/rollback/R16__catalog_diff.sql`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/CatalogDiffSchemaIT.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (appendix A.25 register)
- Modify: `platform/README.md` (only if `ReadmeTruthLabelsTest` requires it)

**Interfaces:** Produces the five tables and the `RETIRED_RULE_RESURRECTION` finding in the database CHECK.

- [ ] **Step 1: Write V16**

```sql
-- implements: RKG-16, RKG-21, RKG-24
-- RKG-1 (spec 2026-12-29-catalog-diff-design.md §8). Each publication stores an immutable diff against the version it
-- replaces. Written by the publisher in the publish transaction; read by the API (operators) and the worker.

CREATE TABLE comply.catalog_diff (
    diff_id                 uuid        PRIMARY KEY,
    to_catalog_version_id   text        NOT NULL UNIQUE REFERENCES comply.catalog_version (catalog_version_id),
    from_catalog_version_id text        REFERENCES comply.catalog_version (catalog_version_id),
    to_ruleset_version_id   text        NOT NULL REFERENCES comply.ruleset_version (ruleset_version_id),
    from_ruleset_version_id text        REFERENCES comply.ruleset_version (ruleset_version_id),
    normalizer_version      integer     NOT NULL CHECK (normalizer_version >= 1),
    content_hash            text        NOT NULL CHECK (content_hash ~ '^sha256:[0-9a-f]{64}$'),
    unit_added              integer     NOT NULL CHECK (unit_added >= 0),
    unit_removed            integer     NOT NULL CHECK (unit_removed >= 0),
    unit_text_changed       integer     NOT NULL CHECK (unit_text_changed >= 0),
    unit_format_only        integer     NOT NULL CHECK (unit_format_only >= 0),
    unit_moved              integer     NOT NULL CHECK (unit_moved >= 0),
    rule_new                integer     NOT NULL CHECK (rule_new >= 0),
    rule_carried            integer     NOT NULL CHECK (rule_carried >= 0),
    rule_changed            integer     NOT NULL CHECK (rule_changed >= 0),
    rule_reaccepted         integer     NOT NULL CHECK (rule_reaccepted >= 0),
    rule_retired            integer     NOT NULL CHECK (rule_retired >= 0),
    rule_not_carried        integer     NOT NULL CHECK (rule_not_carried >= 0),
    candidate_count         integer     NOT NULL CHECK (candidate_count >= 0),
    computed_at             timestamptz NOT NULL,
    source                  text        NOT NULL CHECK (source IN ('PUBLISH', 'BACKFILL')),
    CONSTRAINT catalog_diff_from_pair CHECK ((from_catalog_version_id IS NULL) = (from_ruleset_version_id IS NULL)),
    CONSTRAINT catalog_diff_to_bound CHECK (substr(to_ruleset_version_id, 9) = substr(to_catalog_version_id, 9))
);

CREATE TABLE comply.catalog_diff_unit (
    diff_id               uuid    NOT NULL REFERENCES comply.catalog_diff (diff_id),
    locator               text    NOT NULL CHECK (length(locator) BETWEEN 1 AND 512),
    change_kind           text    NOT NULL CHECK (change_kind IN ('ADDED', 'REMOVED', 'TEXT_CHANGED', 'FORMAT_ONLY',
                                      'UNCHANGED_TEXT')),
    moved                 boolean NOT NULL,
    reordered             boolean NOT NULL,
    before_run_id         uuid    REFERENCES comply.normalization_run (run_id),
    after_run_id          uuid    REFERENCES comply.normalization_run (run_id),
    before_body_hash      text    CHECK (before_body_hash ~ '^sha256:[0-9a-f]{64}$'),
    after_body_hash       text    CHECK (after_body_hash ~ '^sha256:[0-9a-f]{64}$'),
    before_parent         text,
    after_parent          text,
    before_kind           text,
    after_kind            text,
    effective_flag        text    CHECK (effective_flag IN ('FUTURE_EFFECTIVE', 'EFFECTIVE_UNKNOWN')),
    significance_reviewed boolean NOT NULL CHECK (NOT significance_reviewed),
    PRIMARY KEY (diff_id, locator),
    CONSTRAINT catalog_diff_unit_sides CHECK (
        (change_kind = 'ADDED' AND before_run_id IS NULL AND after_run_id IS NOT NULL)
        OR (change_kind = 'REMOVED' AND before_run_id IS NOT NULL AND after_run_id IS NULL)
        OR (change_kind IN ('TEXT_CHANGED', 'FORMAT_ONLY', 'UNCHANGED_TEXT')
            AND before_run_id IS NOT NULL AND after_run_id IS NOT NULL))
);

CREATE TABLE comply.catalog_diff_rule (
    diff_id               uuid NOT NULL REFERENCES comply.catalog_diff (diff_id),
    unit_locator          text NOT NULL CHECK (length(unit_locator) BETWEEN 1 AND 512),
    rule_change           text NOT NULL CHECK (rule_change IN ('NEW', 'CARRIED_IDENTICAL', 'CARRIED_BY_DECISION',
                              'PREDICATE_CHANGED', 'REACCEPTED', 'RETIRED', 'NOT_CARRIED')),
    before_rule_id        uuid REFERENCES comply.catalog_rule (rule_id),
    after_rule_id         uuid REFERENCES comply.catalog_rule (rule_id),
    before_predicate_hash text CHECK (before_predicate_hash ~ '^sha256:[0-9a-f]{64}$'),
    after_predicate_hash  text CHECK (after_predicate_hash ~ '^sha256:[0-9a-f]{64}$'),
    PRIMARY KEY (diff_id, unit_locator),
    CONSTRAINT catalog_diff_rule_sides CHECK (
        (rule_change IN ('RETIRED', 'NOT_CARRIED')) = (after_rule_id IS NULL))
);

CREATE TABLE comply.catalog_diff_candidate (
    diff_id          uuid   NOT NULL REFERENCES comply.catalog_diff (diff_id),
    candidate_kind   text   NOT NULL CHECK (candidate_kind IN ('RENUMBER', 'SPLIT', 'MERGE')),
    removed_locators text[] NOT NULL CHECK (cardinality(removed_locators) >= 1),
    added_locators   text[] NOT NULL CHECK (cardinality(added_locators) >= 1),
    normalized_hash  text   NOT NULL CHECK (normalized_hash ~ '^sha256:[0-9a-f]{64}$'),
    PRIMARY KEY (diff_id, candidate_kind, removed_locators, added_locators)
);

CREATE TABLE comply.catalog_diff_run (
    diff_id          uuid        NOT NULL REFERENCES comply.catalog_diff (diff_id),
    side             text        NOT NULL CHECK (side IN ('BEFORE', 'AFTER')),
    run_id           uuid        NOT NULL REFERENCES comply.normalization_run (run_id),
    source_id        text        NOT NULL,
    request_key      text        NOT NULL,
    source_published timestamptz,
    source_effective timestamptz,
    PRIMARY KEY (diff_id, side, run_id)
);

CREATE TRIGGER catalog_diff_append_only BEFORE UPDATE OR DELETE ON comply.catalog_diff
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_no_truncate BEFORE TRUNCATE ON comply.catalog_diff
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_unit_append_only BEFORE UPDATE OR DELETE ON comply.catalog_diff_unit
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_unit_no_truncate BEFORE TRUNCATE ON comply.catalog_diff_unit
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_rule_append_only BEFORE UPDATE OR DELETE ON comply.catalog_diff_rule
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_rule_no_truncate BEFORE TRUNCATE ON comply.catalog_diff_rule
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_candidate_append_only BEFORE UPDATE OR DELETE ON comply.catalog_diff_candidate
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_candidate_no_truncate BEFORE TRUNCATE ON comply.catalog_diff_candidate
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_run_append_only BEFORE UPDATE OR DELETE ON comply.catalog_diff_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_diff_run_no_truncate BEFORE TRUNCATE ON comply.catalog_diff_run
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

-- RKG-16: a publication commit that adds a catalog version must add its diff. Superuser maintenance and test fixtures
-- are exempt (Cloud SQL grants no true superuser); versions that existed before V16 are untouched.
CREATE FUNCTION comply.check_catalog_version_has_diff() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF (SELECT rolsuper FROM pg_roles WHERE rolname = current_user) THEN
        RETURN NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM comply.catalog_diff WHERE to_catalog_version_id = NEW.catalog_version_id) THEN
        RAISE EXCEPTION 'catalog version % has no catalog_diff', NEW.catalog_version_id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_catalog_version_has_diff() FROM PUBLIC;
CREATE CONSTRAINT TRIGGER catalog_version_has_diff AFTER INSERT ON comply.catalog_version
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION comply.check_catalog_version_has_diff();

GRANT SELECT, INSERT ON comply.catalog_diff, comply.catalog_diff_unit, comply.catalog_diff_rule,
    comply.catalog_diff_candidate, comply.catalog_diff_run TO publisher;
GRANT SELECT ON comply.catalog_diff, comply.catalog_diff_unit, comply.catalog_diff_rule,
    comply.catalog_diff_candidate, comply.catalog_diff_run TO api_rw, worker_rw;

ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED',
        'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY', 'RETIRED_RULE_RESURRECTION']::text[]);
```

The trigger function runs as the invoking role, which must be able to read `pg_roles` (every role can) and
`catalog_diff` (publisher can). If `RETURN NULL` from an AFTER constraint trigger is flagged by the test, keep it: the
return value of an AFTER trigger is ignored.

- [ ] **Step 2: Write R16**

```sql
-- implements: AC-17, RKG-21
-- Rolls back V16; rehearsed by MigrationRollbackIT. Not a Flyway migration. Run in ONE transaction (psql -1).
-- Refused after the first diff written by a publication (source PUBLISH): roll forward instead. Backfilled diffs can be
-- recomputed and are dropped. Validations recorded under V16 may hold RETIRED_RULE_RESURRECTION; see the end.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM comply.catalog_diff WHERE source = 'PUBLISH') THEN
        RAISE EXCEPTION 'R16 refused: a publication already stored a catalog diff';
    END IF;
END
$$;
DROP TRIGGER catalog_version_has_diff ON comply.catalog_version;
DROP FUNCTION comply.check_catalog_version_has_diff();
DROP TABLE comply.catalog_diff_run;
DROP TABLE comply.catalog_diff_candidate;
DROP TABLE comply.catalog_diff_rule;
DROP TABLE comply.catalog_diff_unit;
DROP TABLE comply.catalog_diff;
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED',
        'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY']::text[])
    NOT VALID;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM comply.review_decision
                   WHERE findings && ARRAY['RETIRED_RULE_RESURRECTION']::text[]) THEN
        ALTER TABLE comply.review_decision VALIDATE CONSTRAINT review_decision_findings_known;
    END IF;
END
$$;
DELETE FROM comply.flyway_schema_history WHERE version = '16';
```

- [ ] **Step 3: Extend MigrationRollbackIT**

Read `MigrationRollbackIT` first. Its header and the main test walk from the latest version down; update "V15" in the
Javadoc to "V16" and let the existing loop include R16 (it finds rollback scripts by version; if it hard-codes 15 as
the top, change it to 16). Add:

```java
    /** R16 refuses once a publication stored a diff (spec §8); a backfilled diff does not block it. */
    @Test
    @Tag("RKG-21")
    void RKG21_r16RefusesAfterAPublicationDiffAndSucceedsWithOnlyBackfilledDiffs() throws Exception {
        // Fresh database at V16 using this class's existing helpers (migrate(login, 16) on a new Login).
        // 1. seed(login) as the other tests do, then insert, as the superuser, one catalog_version + ruleset_version
        //    pair (reuse whatever the class's seed creates if it creates one) and one catalog_diff row for it with
        //    source 'BACKFILL'. rollBack(login, 16) must succeed and catalog_diff must no longer exist.
        // 2. Migrate forward to 16 again, insert a catalog_diff with source 'PUBLISH'; rollBack(login, 16) must throw
        //    with a message containing "R16 refused", and catalog_diff must still exist (the script ran in one
        //    transaction).
    }
```

Write the body with the class's own helpers (`migrate`, `rollBack`, `seed`, `PostgresTestDatabase.Login`); the
comments above are the required assertions, not placeholders for optional work.

- [ ] **Step 4: Write CatalogDiffSchemaIT**

`@Implements({"RKG-16", "RKG-21"})`, using the shared `PostgresTestDatabase` the other `jdbc` ITs use (read
`JdbcCopyRunPublicationIT` for how it gets the admin and publisher `JdbcClient`s and how it seeds a draft, a run and a
published version). Tests:

- `RKG21_everyDiffTableRefusesUpdateDeleteAndTruncate` — insert one row in each table as the superuser, then each of
  UPDATE, DELETE, TRUNCATE throws (message from `reject_mutation`).
- `RKG21_publisherInsertsAndReadsAndApiAndWorkerOnlyRead` — query `information_schema.role_table_grants` for the five
  tables: publisher has exactly SELECT, INSERT; api_rw and worker_rw exactly SELECT.
- `RKG16_aPublisherCommitOfACatalogVersionWithoutADiffIsRefused` — as the publisher login, in one transaction insert a
  `catalog_version` (use a fresh draft whose state permits it, following how `PublisherRuleGuardsIT` inserts versions
  as publisher) and its `ruleset_version` but no diff; commit throws with `has no catalog_diff`. Same again with a
  `catalog_diff` row inserted in the transaction: commit succeeds.

Then run `PublisherRuleGuardsIT`: any test there that commits a catalog version as the publisher now needs a
`catalog_diff` row inserted in the same transaction. Add a small static helper in that test class
(`insertEmptyDiff(JdbcClient, String catalogId, String rulesetId, String fromCatalog, String fromRuleset)` writing
zeros, `normalizer_version` 1, `content_hash` `sha256:` + 64 zeros, `source` 'PUBLISH') and call it there. Do not
weaken any assertion.

- [ ] **Step 5: Register rows and README**

Append to appendix A.25 of `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`, after
RKG-15, and change the line above the table to also name `2026-12-29-catalog-diff-design.md`:

```
| RKG-16 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-17 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-18 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-19 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-20 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-21 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-22 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-23 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-24 | RKG-1 | (session decision) | RKG | T | PLANNED |
| RKG-25 | RKG-1 | (session decision) | RKG | T | PLANNED |
```

Find the README truth test with `grep -rl ReadmeTruthLabelsTest platform`, run it, and if it requires a README row
for phase `RKG-1`, add after the RKG-0 row in `platform/README.md`:

```
| Catalog and ruleset diff: stored per publication, draft preview, backfill, retired-rule guard | Planned | phase:RKG-1 | - |
```

- [ ] **Step 6: Run**

```bash
./mvnw -q -pl comply-adapters -am verify -Dit.test='CatalogDiffSchemaIT,MigrationRollbackIT,PublisherRuleGuardsIT,CarryForwardMigrationIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-traceability-check -am verify
```

Expected: exit 0 both. Also run the README truth test; expected PASS. Do not run `AdminCatalogContractIT` here: the
OpenAPI findings enum gains `RETIRED_RULE_RESURRECTION` in Task 4.

- [ ] **Step 7: Commit** — `git add` the files above; `git commit -m "Add the catalog diff tables and their guards (V16)"`.

---

### Task 2: Pure CatalogDiff in comply-core

**Files:** create in `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/`:
`UnitChange.java`, `RuleChange.java`, `CandidateKind.java`, `EffectiveFlag.java`, `DiffOrigin.java`, `DiffUnit.java`,
`DiffRun.java`, `DiffSide.java`, `DiffRule.java`, `DiffInputs.java`, `DiffUnitRow.java`, `DiffRuleRow.java`,
`DiffCandidate.java`, `DiffRunRow.java`, `DiffCounts.java`, `DiffResult.java`, `DiffHeader.java`, `CatalogDiff.java`.
Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/CatalogDiffTest.java`.

**Interfaces:**
- Consumes: `CatalogUnit(locator, runId, bodyHash, copy)`, `MembershipCheck.check(units, null).units()`,
  `PlannedRule` (`unitLocator()`, `predicateHash()`, `origin()`), `RuleOrigin`, `ContentHash.of(byte[])`,
  `CatalogVersionId`, `RulesetVersionId`.
- Produces: every type below, and `CatalogDiff.compute(DiffInputs) -> DiffResult`,
  `CatalogDiff.NORMALIZER_VERSION`, `CatalogDiff.textHash(String)`.

- [ ] **Step 1: Value types** (each in its own file, `@Implements` as shown, package `io.github.mjh5153.comply.review.domain`)

```java
@Implements({"RKG-17"}) public enum UnitChange { ADDED, REMOVED, TEXT_CHANGED, FORMAT_ONLY, UNCHANGED_TEXT }
@Implements({"RKG-20"}) public enum RuleChange { NEW, CARRIED_IDENTICAL, CARRIED_BY_DECISION, PREDICATE_CHANGED, REACCEPTED, RETIRED, NOT_CARRIED }
@Implements({"RKG-18"}) public enum CandidateKind { RENUMBER, SPLIT, MERGE }
@Implements({"RKG-19"}) public enum EffectiveFlag { FUTURE_EFFECTIVE, EFFECTIVE_UNKNOWN }
@Implements({"RKG-16"}) public enum DiffOrigin { PUBLISH, BACKFILL }
```

```java
/**
 * One unit of a catalog side as the diff sees it. normalizedText and formatHash come from the adapters' normalizer
 * (version 1) and are both null when the body has a shape the normalizer does not know.
 */
@Implements({"RKG-17"})
public record DiffUnit(String locator, UUID runId, boolean copy, ContentHash bodyHash, String parent, int ordinal,
                       String kind, String normalizedText, ContentHash formatHash) {
    public DiffUnit {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(bodyHash, "bodyHash");
        Objects.requireNonNull(kind, "kind");
        if ((normalizedText == null) != (formatHash == null)) {
            throw new IllegalArgumentException("normalizedText and formatHash are null together");
        }
    }

    public CatalogUnit catalogUnit() {
        return new CatalogUnit(locator, runId, bodyHash, copy);
    }
}
```

```java
@Implements({"RKG-19"})
public record DiffRun(UUID runId, String sourceId, String requestKey, Instant published, Instant effective) {
    public DiffRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
    }
}
```

```java
@Implements({"RKG-17", "RKG-19"})
public record DiffSide(List<DiffUnit> units, List<DiffRun> runs) {
    public static final DiffSide EMPTY = new DiffSide(List.of(), List.of());

    public DiffSide {
        units = List.copyOf(units);
        runs = List.copyOf(runs);
    }
}
```

```java
/** A rule of a ruleset as the diff sees it. ruleId is null for a rule planned but not yet inserted. */
@Implements({"RKG-20"})
public record DiffRule(String unitLocator, UUID ruleId, ContentHash predicateHash, RuleOrigin origin) {
    public DiffRule {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicateHash, "predicateHash");
        Objects.requireNonNull(origin, "origin");
    }

    public static DiffRule planned(PlannedRule p) {
        return new DiffRule(p.unitLocator(), null, p.predicateHash(), p.origin());
    }
}
```

```java
/**
 * legacyRules: the after ruleset predates V15, whose origin column was backfilled as ACCEPTED for every rule; origin
 * is then ignored and a missing rule is NOT_CARRIED (spec §10).
 */
@Implements({"RKG-16", "RKG-20"})
public record DiffInputs(DiffSide before, DiffSide after, List<DiffRule> beforeRules, List<DiffRule> afterRules,
                         boolean legacyRules, Instant publishedAt) {
    public DiffInputs {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        beforeRules = List.copyOf(beforeRules);
        afterRules = List.copyOf(afterRules);
        Objects.requireNonNull(publishedAt, "publishedAt");
    }
}
```

```java
@Implements({"RKG-17", "RKG-19"})
public record DiffUnitRow(String locator, UnitChange change, boolean moved, boolean reordered, UUID beforeRunId,
                          UUID afterRunId, ContentHash beforeBodyHash, ContentHash afterBodyHash, String beforeParent,
                          String afterParent, String beforeKind, String afterKind, EffectiveFlag effectiveFlag) {
}

@Implements({"RKG-20"})
public record DiffRuleRow(String unitLocator, RuleChange change, UUID beforeRuleId, UUID afterRuleId,
                          ContentHash beforePredicateHash, ContentHash afterPredicateHash) {
}

@Implements({"RKG-18"})
public record DiffCandidate(CandidateKind kind, List<String> removedLocators, List<String> addedLocators,
                            ContentHash normalizedHash) {
    public DiffCandidate {
        removedLocators = List.copyOf(removedLocators);
        addedLocators = List.copyOf(addedLocators);
    }
}

@Implements({"RKG-19"})
public record DiffRunRow(String side, UUID runId, String sourceId, String requestKey, Instant published,
                         Instant effective) {
}

@Implements({"RKG-16"})
public record DiffCounts(int unitAdded, int unitRemoved, int unitTextChanged, int unitFormatOnly, int unitMoved,
                         int ruleNew, int ruleCarried, int ruleChanged, int ruleReaccepted, int ruleRetired,
                         int ruleNotCarried, int candidateCount) {
}

@Implements({"RKG-16"})
public record DiffResult(List<DiffUnitRow> units, List<DiffRuleRow> rules, List<DiffCandidate> candidates,
                         List<DiffRunRow> runs, DiffCounts counts, ContentHash contentHash) {
    public DiffResult {
        units = List.copyOf(units);
        rules = List.copyOf(rules);
        candidates = List.copyOf(candidates);
        runs = List.copyOf(runs);
    }
}

/** from* are null for the first publication. */
@Implements({"RKG-16"})
public record DiffHeader(UUID diffId, CatalogVersionId to, CatalogVersionId from, RulesetVersionId toRuleset,
                         RulesetVersionId fromRuleset, DiffOrigin origin, Instant computedAt) {
}
```

`DiffUnitRow`, `DiffRuleRow`, `DiffRunRow`, `DiffCounts`, `DiffHeader` each go in their own file; the blocks above
are grouped only to save space.

- [ ] **Step 2: Write CatalogDiffTest (failing)**

Test helpers in the test class:

```java
    static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");
    static final UUID RUN_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID RUN_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    static final UUID COPY = UUID.fromString("00000000-0000-0000-0000-0000000000c0");

    static ContentHash h(String s) { return ContentHash.of(s.getBytes(StandardCharsets.UTF_8)); }

    /** body = the text; normalized text = lower-cased text; formatHash = hash of kind + normalized text. */
    static DiffUnit u(UUID run, String locator, String parent, int ordinal, String text) {
        String n = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return new DiffUnit(locator, run, run.equals(COPY), h(text), parent, ordinal, "REQUIREMENT", n,
                h("REQUIREMENT\n" + n));
    }

    static DiffSide side(UUID run, Instant effective, DiffUnit... units) {
        return new DiffSide(List.of(units), List.of(new DiffRun(run, "ecfr", "part-164", null, effective)));
    }

    static DiffResult diff(DiffSide before, DiffSide after) {
        return CatalogDiff.compute(new DiffInputs(before, after, List.of(), List.of(), false, AT));
    }

    static DiffUnitRow row(DiffResult r, String locator) {
        return r.units().stream().filter(x -> x.locator().equals(locator)).findFirst().orElseThrow();
    }
```

Tests (`@Implements({"RKG-16","RKG-17","RKG-18","RKG-19","RKG-20"})` on the class), each with the named tag:

```java
    @Test @Tag("RKG-17")
    void RKG17_identicalSidesProduceNoRowsNoCandidatesAndZeroCounts() {
        DiffSide s = side(RUN_A, AT, u(RUN_A, "p", null, 1, "Part"), u(RUN_A, "a", "p", 1, "Alpha text."));
        DiffResult r = diff(s, side(RUN_B, AT, u(RUN_B, "p", null, 1, "Part"), u(RUN_B, "a", "p", 1, "Alpha text.")));
        assertThat(r.units()).isEmpty();
        assertThat(r.candidates()).isEmpty();
        assertThat(r.counts()).isEqualTo(new DiffCounts(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
    }

    @Test @Tag("RKG-17")
    void RKG17_addedRemovedTextChangedAndFormatOnlyAreClassified() {
        DiffResult r = diff(
                side(RUN_A, AT, u(RUN_A, "a", "p", 1, "Keep logs."), u(RUN_A, "b", "p", 2, "Encrypt data."),
                        u(RUN_A, "c", "p", 3, "Old rule.")),
                side(RUN_B, AT, u(RUN_B, "a", "p", 1, "keep   LOGS"), u(RUN_B, "b", "p", 2, "Encrypt all data."),
                        u(RUN_B, "d", "p", 3, "New rule.")));
        assertThat(row(r, "a").change()).isEqualTo(UnitChange.FORMAT_ONLY);
        assertThat(row(r, "b").change()).isEqualTo(UnitChange.TEXT_CHANGED);
        assertThat(row(r, "c").change()).isEqualTo(UnitChange.REMOVED);
        assertThat(row(r, "c").afterRunId()).isNull();
        assertThat(row(r, "d").change()).isEqualTo(UnitChange.ADDED);
        assertThat(row(r, "d").beforeRunId()).isNull();
        assertThat(r.counts().unitFormatOnly()).isEqualTo(1);
        assertThat(r.counts().unitTextChanged()).isEqualTo(1);
    }

    @Test @Tag("RKG-17")
    void RKG17_anUnknownBodyShapeIsNeverFormatOnly() {
        DiffUnit before = new DiffUnit("a", RUN_A, false, h("x"), "p", 1, "REQUIREMENT", null, null);
        DiffUnit after = new DiffUnit("a", RUN_B, false, h("X"), "p", 1, "REQUIREMENT", null, null);
        DiffResult r = diff(new DiffSide(List.of(before), List.of()), new DiffSide(List.of(after), List.of()));
        assertThat(row(r, "a").change()).isEqualTo(UnitChange.TEXT_CHANGED);
    }

    @Test @Tag("RKG-17")
    void RKG17_aKindChangeIsTextChangedEvenWithTheSameText() {
        DiffUnit before = u(RUN_A, "a", "p", 1, "Same.");
        DiffUnit after = new DiffUnit("a", RUN_B, false, before.bodyHash(), "p", 1, "EXCEPTION",
                before.normalizedText(), before.formatHash());
        assertThat(row(diff(side(RUN_A, AT, before), side(RUN_B, AT, after)), "a").change())
                .isEqualTo(UnitChange.TEXT_CHANGED);
    }

    @Test @Tag("RKG-17")
    void RKG17_aMoveAndASwapAreUnchangedTextRowsButAnInsertionShiftsNothing() {
        DiffResult moved = diff(side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B.")),
                side(RUN_B, AT, u(RUN_B, "a", "q", 1, "A."), u(RUN_B, "b", "p", 2, "B.")));
        assertThat(row(moved, "a").change()).isEqualTo(UnitChange.UNCHANGED_TEXT);
        assertThat(row(moved, "a").moved()).isTrue();
        assertThat(moved.counts().unitMoved()).isEqualTo(1);

        DiffResult swapped = diff(side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B.")),
                side(RUN_B, AT, u(RUN_B, "a", "p", 2, "A."), u(RUN_B, "b", "p", 1, "B.")));
        assertThat(swapped.units()).extracting(DiffUnitRow::locator, DiffUnitRow::reordered)
                .containsExactly(tuple("a", true), tuple("b", true));

        DiffResult inserted = diff(side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B.")),
                side(RUN_B, AT, u(RUN_B, "z", "p", 1, "Z."), u(RUN_B, "a", "p", 2, "A."), u(RUN_B, "b", "p", 3, "B.")));
        assertThat(inserted.units()).extracting(DiffUnitRow::locator).containsExactly("z");
    }

    @Test @Tag("RKG-17")
    void RKG17_theFirstPublicationAddsEverything() {
        DiffResult r = diff(DiffSide.EMPTY, side(RUN_B, AT, u(RUN_B, "a", "p", 1, "A."), u(RUN_B, "b", "p", 2, "B.")));
        assertThat(r.units()).extracting(DiffUnitRow::change).containsOnly(UnitChange.ADDED);
        assertThat(r.counts().unitAdded()).isEqualTo(2);
    }

    @Test @Tag("RKG-17")
    void RKG17_anIdenticalCopyAndADroppedStaleCopyProduceNoRows() {
        DiffSide before = side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."));
        DiffSide identical = new DiffSide(List.of(u(RUN_B, "a", "p", 1, "A."), u(COPY, "a", null, 1, "A.")),
                List.of(new DiffRun(RUN_B, "ecfr", "part-164", null, AT), new DiffRun(COPY, "ecfr", "demo", null, AT)));
        assertThat(diff(before, identical).units()).isEmpty();
        DiffSide stale = new DiffSide(List.of(u(RUN_B, "a", "p", 1, "A."), u(COPY, "a", null, 1, "Old A.")),
                List.of(new DiffRun(RUN_B, "ecfr", "part-164", null, AT), new DiffRun(COPY, "ecfr", "demo", null, AT)));
        assertThat(diff(before, stale).units()).isEmpty();
    }

    @Test @Tag("RKG-18")
    void RKG18_aRenumberIsACandidateAndTheUnitsStayRemovedAndAdded() {
        DiffResult r = diff(side(RUN_A, AT, u(RUN_A, "s1", "p", 1, "Protect keys.")),
                side(RUN_B, AT, u(RUN_B, "s2", "p", 1, "Protect keys.")));
        assertThat(r.units()).extracting(DiffUnitRow::change).containsExactly(UnitChange.REMOVED, UnitChange.ADDED);
        assertThat(r.candidates()).containsExactly(new DiffCandidate(CandidateKind.RENUMBER, List.of("s1"),
                List.of("s2"), CatalogDiff.textHash("protect keys")));
    }

    @Test @Tag("RKG-18")
    void RKG18_anOrderedSplitAndAMergeAreCandidates() {
        DiffResult split = diff(side(RUN_A, AT, u(RUN_A, "s", "p", 1, "Log access. Review logs.")),
                side(RUN_B, AT, u(RUN_B, "s-1", "p", 1, "Log access."), u(RUN_B, "s-2", "p", 2, "Review logs.")));
        assertThat(split.candidates()).extracting(DiffCandidate::kind, DiffCandidate::removedLocators,
                DiffCandidate::addedLocators).containsExactly(tuple(CandidateKind.SPLIT, List.of("s"),
                List.of("s-1", "s-2")));
        DiffResult merge = diff(side(RUN_A, AT, u(RUN_A, "s-1", "p", 1, "Log access."), u(RUN_A, "s-2", "p", 2, "Review logs.")),
                side(RUN_B, AT, u(RUN_B, "s", "p", 1, "Log access. Review logs.")));
        assertThat(merge.candidates()).extracting(DiffCandidate::kind).containsExactly(CandidateKind.MERGE);
        DiffResult wrongOrder = diff(side(RUN_A, AT, u(RUN_A, "s", "p", 1, "Review logs. Log access.")),
                side(RUN_B, AT, u(RUN_B, "s-1", "p", 1, "Log access."), u(RUN_B, "s-2", "p", 2, "Review logs.")));
        assertThat(wrongOrder.candidates()).isEmpty();
    }

    @Test @Tag("RKG-18")
    void RKG18_anAmbiguousTextIsOneCandidateListingEveryUnitAndNothingIsPaired() {
        DiffResult r = diff(side(RUN_A, AT, u(RUN_A, "x1", "p", 1, "Reserved."), u(RUN_A, "x2", "p", 2, "Reserved.")),
                side(RUN_B, AT, u(RUN_B, "y1", "p", 1, "Reserved.")));
        assertThat(r.candidates()).containsExactly(new DiffCandidate(CandidateKind.RENUMBER, List.of("x1", "x2"),
                List.of("y1"), CatalogDiff.textHash("reserved")));
    }

    @Test @Tag("RKG-18")
    void RKG18_unitsWithEmptyOrUnknownTextAreNeverCandidates() {
        DiffUnit empty1 = u(RUN_A, "e1", "p", 1, "...");
        DiffUnit empty2 = u(RUN_B, "e2", "p", 1, "!!!");
        assertThat(diff(side(RUN_A, AT, empty1), side(RUN_B, AT, empty2)).candidates()).isEmpty();
    }

    @Test @Tag("RKG-19")
    void RKG19_effectiveDatesFlagFutureAndUnknownAndKeepBackDatedAsStated() {
        DiffResult future = diff(DiffSide.EMPTY, side(RUN_B, AT.plusSeconds(86400), u(RUN_B, "a", "p", 1, "A.")));
        assertThat(row(future, "a").effectiveFlag()).isEqualTo(EffectiveFlag.FUTURE_EFFECTIVE);
        DiffResult unknown = diff(DiffSide.EMPTY, side(RUN_B, null, u(RUN_B, "a", "p", 1, "A.")));
        assertThat(row(unknown, "a").effectiveFlag()).isEqualTo(EffectiveFlag.EFFECTIVE_UNKNOWN);
        DiffSide backDated = new DiffSide(List.of(u(RUN_B, "a", "p", 1, "A.")), List.of(new DiffRun(RUN_B, "ecfr",
                "part-164", AT, AT.minusSeconds(86400))));
        DiffResult past = diff(DiffSide.EMPTY, backDated);
        assertThat(row(past, "a").effectiveFlag()).isNull();
        assertThat(past.runs()).containsExactly(new DiffRunRow("AFTER", RUN_B, "ecfr", "part-164", AT,
                AT.minusSeconds(86400)));
    }

    @Test @Tag("RKG-20")
    void RKG20_ruleChangesFollowOriginAndPredicate() {
        ContentHash p1 = h("p1");
        ContentHash p2 = h("p2");
        UUID r1 = UUID.randomUUID();
        List<DiffRule> before = List.of(new DiffRule("a", r1, p1, RuleOrigin.ACCEPTED),
                new DiffRule("b", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("c", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("d", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("e", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED));
        List<DiffRule> after = List.of(new DiffRule("a", null, p1, RuleOrigin.CARRIED_IDENTICAL),
                new DiffRule("b", null, p1, RuleOrigin.CARRIED_BY_DECISION),
                new DiffRule("c", null, p2, RuleOrigin.ACCEPTED),
                new DiffRule("d", null, p1, RuleOrigin.ACCEPTED),
                new DiffRule("f", null, p2, RuleOrigin.ACCEPTED));
        DiffResult r = CatalogDiff.compute(new DiffInputs(DiffSide.EMPTY, DiffSide.EMPTY, before, after, false, AT));
        assertThat(r.rules()).extracting(DiffRuleRow::unitLocator, DiffRuleRow::change).containsExactly(
                tuple("a", RuleChange.CARRIED_IDENTICAL), tuple("b", RuleChange.CARRIED_BY_DECISION),
                tuple("c", RuleChange.PREDICATE_CHANGED), tuple("d", RuleChange.REACCEPTED),
                tuple("e", RuleChange.RETIRED), tuple("f", RuleChange.NEW));
        assertThat(r.rules().get(0).beforeRuleId()).isEqualTo(r1);
        assertThat(r.counts()).isEqualTo(new DiffCounts(0, 0, 0, 0, 0, 1, 2, 1, 1, 1, 0, 0));
    }

    @Test @Tag("RKG-20")
    void RKG20_legacyRulesIgnoreOriginAndAMissingRuleIsNotCarried() {
        ContentHash p1 = h("p1");
        List<DiffRule> before = List.of(new DiffRule("a", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("b", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED));
        List<DiffRule> after = List.of(new DiffRule("a", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED));
        DiffResult r = CatalogDiff.compute(new DiffInputs(DiffSide.EMPTY, DiffSide.EMPTY, before, after, true, AT));
        assertThat(r.rules()).extracting(DiffRuleRow::change)
                .containsExactly(RuleChange.CARRIED_IDENTICAL, RuleChange.NOT_CARRIED);
    }

    @Test @Tag("RKG-16")
    void RKG16_theResultAndContentHashDoNotDependOnInputOrder() {
        List<DiffUnit> b = List.of(u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B."), u(RUN_A, "c", "p", 3, "C."));
        List<DiffUnit> a = List.of(u(RUN_B, "a", "p", 1, "A!"), u(RUN_B, "d", "p", 2, "C."), u(RUN_B, "b", "q", 3, "B."));
        DiffResult one = diff(new DiffSide(b, List.of()), new DiffSide(a, List.of()));
        List<DiffUnit> b2 = new ArrayList<>(b);
        List<DiffUnit> a2 = new ArrayList<>(a);
        Collections.reverse(b2);
        Collections.reverse(a2);
        DiffResult two = diff(new DiffSide(b2, List.of()), new DiffSide(a2, List.of()));
        assertThat(two).isEqualTo(one);
        assertThat(one.contentHash()).isNotNull();
    }
```

Imports: `org.assertj.core.api.Assertions.assertThat`, `org.assertj.core.groups.Tuple.tuple`, JUnit `Test`/`Tag`,
`java.util.*`, `java.time.Instant`, `java.nio.charset.StandardCharsets`, `ContentHash`, `Implements`.

Run: `./mvnw -q -pl comply-core -am test -Dtest=CatalogDiffTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (CatalogDiff missing).

- [ ] **Step 3: Implement CatalogDiff**

```java
package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Spec §4–§7: the deterministic difference between two catalog sides and two rulesets. Pure: no database, no clock.
 * Sides are reduced to their canonical view first (RKG-0b: crawler units win, identical copies collapse, stale copy
 * runs are dropped), so dev copies never produce rows.
 */
@Implements({"RKG-16", "RKG-17", "RKG-18", "RKG-19", "RKG-20"})
public final class CatalogDiff {
    public static final int NORMALIZER_VERSION = 1;
    private static final String NONE = "-";

    private CatalogDiff() {
    }

    public static ContentHash textHash(String normalizedText) {
        return ContentHash.of(normalizedText.getBytes(StandardCharsets.UTF_8));
    }

    public static DiffResult compute(DiffInputs in) {
        Map<String, DiffUnit> before = canonical(in.before());
        Map<String, DiffUnit> after = canonical(in.after());
        Map<UUID, DiffRun> runs = new HashMap<>();
        in.before().runs().forEach(r -> runs.put(r.runId(), r));
        in.after().runs().forEach(r -> runs.put(r.runId(), r));
        Set<String> reordered = reordered(before, after);

        List<DiffUnitRow> units = new ArrayList<>();
        Set<String> locators = new TreeSet<>(before.keySet());
        locators.addAll(after.keySet());
        for (String l : locators) {
            DiffUnit b = before.get(l);
            DiffUnit a = after.get(l);
            boolean moved = b != null && a != null && !Objects.equals(b.parent(), a.parent());
            boolean re = reordered.contains(l);
            UnitChange change;
            if (b == null) {
                change = UnitChange.ADDED;
            } else if (a == null) {
                change = UnitChange.REMOVED;
            } else if (b.bodyHash().equals(a.bodyHash()) && b.kind().equals(a.kind())) {
                if (!moved && !re) {
                    continue;
                }
                change = UnitChange.UNCHANGED_TEXT;
            } else if (b.kind().equals(a.kind()) && b.formatHash() != null && b.formatHash().equals(a.formatHash())) {
                change = UnitChange.FORMAT_ONLY;
            } else {
                change = UnitChange.TEXT_CHANGED;
            }
            DiffUnit dated = a != null ? a : b;
            units.add(new DiffUnitRow(l, change, moved, re, b == null ? null : b.runId(), a == null ? null : a.runId(),
                    b == null ? null : b.bodyHash(), a == null ? null : a.bodyHash(), b == null ? null : b.parent(),
                    a == null ? null : a.parent(), b == null ? null : b.kind(), a == null ? null : a.kind(),
                    flag(runs.get(dated.runId()), in.publishedAt())));
        }
        List<DiffCandidate> candidates = candidates(before, after, units);
        List<DiffRuleRow> rules = rules(in.beforeRules(), in.afterRules(), in.legacyRules());
        List<DiffRunRow> runRows = new ArrayList<>();
        in.before().runs().stream().sorted(Comparator.comparing(r -> r.runId().toString()))
                .forEach(r -> runRows.add(runRow("BEFORE", r)));
        in.after().runs().stream().sorted(Comparator.comparing(r -> r.runId().toString()))
                .forEach(r -> runRows.add(runRow("AFTER", r)));
        DiffCounts counts = counts(units, rules, candidates);
        return new DiffResult(units, rules, candidates, runRows, counts, hash(units, rules, candidates, runRows));
    }

    /** One unit per locator: the crawler unit first, then by run id, after MembershipCheck drops stale copy runs. */
    static Map<String, DiffUnit> canonical(DiffSide side) {
        Set<UUID> kept = MembershipCheck.check(side.units().stream().map(DiffUnit::catalogUnit).toList(), null)
                .units().stream().map(CatalogUnit::runId).collect(Collectors.toSet());
        Map<String, DiffUnit> byLocator = new TreeMap<>();
        side.units().stream().filter(u -> kept.contains(u.runId()))
                .sorted(Comparator.comparing(DiffUnit::copy).thenComparing(u -> u.runId().toString()))
                .forEach(u -> byLocator.putIfAbsent(u.locator(), u));
        return byLocator;
    }

    /** Units whose rank among the siblings present on both sides under the same parent changed (clarification 3). */
    static Set<String> reordered(Map<String, DiffUnit> before, Map<String, DiffUnit> after) {
        Map<String, List<String>> common = new TreeMap<>();
        for (Map.Entry<String, DiffUnit> e : before.entrySet()) {
            DiffUnit a = after.get(e.getKey());
            if (a != null && Objects.equals(e.getValue().parent(), a.parent())) {
                common.computeIfAbsent(String.valueOf(a.parent()), k -> new ArrayList<>()).add(e.getKey());
            }
        }
        Set<String> out = new TreeSet<>();
        for (List<String> group : common.values()) {
            List<String> byBefore = group.stream()
                    .sorted(Comparator.comparingInt((String l) -> before.get(l).ordinal()).thenComparing(l -> l)).toList();
            List<String> byAfter = group.stream()
                    .sorted(Comparator.comparingInt((String l) -> after.get(l).ordinal()).thenComparing(l -> l)).toList();
            for (int i = 0; i < byBefore.size(); i++) {
                if (!byBefore.get(i).equals(byAfter.get(i))) {
                    out.add(byBefore.get(i));
                }
            }
        }
        return out;
    }

    static EffectiveFlag flag(DiffRun run, Instant at) {
        if (run == null || run.effective() == null) {
            return EffectiveFlag.EFFECTIVE_UNKNOWN;
        }
        return run.effective().isAfter(at) ? EffectiveFlag.FUTURE_EFFECTIVE : null;
    }

    static List<DiffCandidate> candidates(Map<String, DiffUnit> before, Map<String, DiffUnit> after,
                                          List<DiffUnitRow> rows) {
        List<DiffUnit> removed = rows.stream().filter(r -> r.change() == UnitChange.REMOVED)
                .map(r -> before.get(r.locator())).filter(CatalogDiff::hasText).toList();
        List<DiffUnit> added = rows.stream().filter(r -> r.change() == UnitChange.ADDED)
                .map(r -> after.get(r.locator())).filter(CatalogDiff::hasText).toList();
        Map<String, List<String>> removedByText = new TreeMap<>();
        removed.forEach(u -> removedByText.computeIfAbsent(u.normalizedText(), k -> new ArrayList<>()).add(u.locator()));
        Map<String, List<String>> addedByText = new TreeMap<>();
        added.forEach(u -> addedByText.computeIfAbsent(u.normalizedText(), k -> new ArrayList<>()).add(u.locator()));

        Set<DiffCandidate> out = new LinkedHashSet<>();
        Set<String> paired = new HashSet<>();
        for (Map.Entry<String, List<String>> e : removedByText.entrySet()) {
            List<String> match = addedByText.get(e.getKey());
            if (match != null) {
                out.add(new DiffCandidate(CandidateKind.RENUMBER, sorted(e.getValue()), sorted(match),
                        textHash(e.getKey())));
                paired.addAll(e.getValue());
                paired.addAll(match);
            }
        }
        Map<String, List<DiffUnit>> addedByParent = byParent(added, paired);
        Map<String, List<DiffUnit>> removedByParent = byParent(removed, paired);
        for (DiffUnit whole : removed) {
            if (!paired.contains(whole.locator())) {
                addedByParent.values().forEach(g -> windows(g, whole, true, out));
            }
        }
        for (DiffUnit whole : added) {
            if (!paired.contains(whole.locator())) {
                removedByParent.values().forEach(g -> windows(g, whole, false, out));
            }
        }
        return out.stream().sorted(Comparator.comparing((DiffCandidate c) -> c.kind())
                .thenComparing(c -> String.join("\u0000", c.removedLocators()))
                .thenComparing(c -> String.join("\u0000", c.addedLocators()))).toList();
    }

    private static boolean hasText(DiffUnit u) {
        return u != null && u.normalizedText() != null && !u.normalizedText().isEmpty();
    }

    private static List<String> sorted(List<String> l) {
        return l.stream().sorted().toList();
    }

    private static Map<String, List<DiffUnit>> byParent(List<DiffUnit> units, Set<String> paired) {
        Map<String, List<DiffUnit>> out = new TreeMap<>();
        units.stream().filter(u -> !paired.contains(u.locator()))
                .sorted(Comparator.comparingInt(DiffUnit::ordinal).thenComparing(DiffUnit::locator))
                .forEach(u -> out.computeIfAbsent(String.valueOf(u.parent()), k -> new ArrayList<>()).add(u));
        return out;
    }

    /** Two or more adjacent units of one parent whose joined texts equal the whole unit's text, in order. */
    private static void windows(List<DiffUnit> group, DiffUnit whole, boolean split, Set<DiffCandidate> out) {
        String target = whole.normalizedText();
        for (int i = 0; i < group.size(); i++) {
            StringBuilder acc = new StringBuilder(group.get(i).normalizedText());
            for (int j = i + 1; j < group.size() && acc.length() < target.length(); j++) {
                acc.append(' ').append(group.get(j).normalizedText());
                if (acc.toString().equals(target)) {
                    List<String> parts = group.subList(i, j + 1).stream().map(DiffUnit::locator).toList();
                    out.add(split
                            ? new DiffCandidate(CandidateKind.SPLIT, List.of(whole.locator()), parts, textHash(target))
                            : new DiffCandidate(CandidateKind.MERGE, parts, List.of(whole.locator()), textHash(target)));
                }
            }
        }
    }

    static List<DiffRuleRow> rules(List<DiffRule> beforeRules, List<DiffRule> afterRules, boolean legacy) {
        Map<String, DiffRule> b = byLocator(beforeRules);
        Map<String, DiffRule> a = byLocator(afterRules);
        Set<String> locators = new TreeSet<>(b.keySet());
        locators.addAll(a.keySet());
        List<DiffRuleRow> rows = new ArrayList<>();
        for (String l : locators) {
            DiffRule br = b.get(l);
            DiffRule ar = a.get(l);
            RuleChange c;
            if (ar == null) {
                c = legacy ? RuleChange.NOT_CARRIED : RuleChange.RETIRED;
            } else if (legacy) {
                c = br == null ? RuleChange.NEW
                        : br.predicateHash().equals(ar.predicateHash()) ? RuleChange.CARRIED_IDENTICAL
                        : RuleChange.PREDICATE_CHANGED;
            } else if (ar.origin() == RuleOrigin.CARRIED_IDENTICAL) {
                c = RuleChange.CARRIED_IDENTICAL;
            } else if (ar.origin() == RuleOrigin.CARRIED_BY_DECISION) {
                c = RuleChange.CARRIED_BY_DECISION;
            } else if (br == null) {
                c = RuleChange.NEW;
            } else {
                c = br.predicateHash().equals(ar.predicateHash()) ? RuleChange.REACCEPTED : RuleChange.PREDICATE_CHANGED;
            }
            rows.add(new DiffRuleRow(l, c, br == null ? null : br.ruleId(), ar == null ? null : ar.ruleId(),
                    br == null ? null : br.predicateHash(), ar == null ? null : ar.predicateHash()));
        }
        return rows;
    }

    private static Map<String, DiffRule> byLocator(List<DiffRule> rules) {
        Map<String, DiffRule> out = new TreeMap<>();
        for (DiffRule r : rules) {
            if (out.put(r.unitLocator(), r) != null) {
                throw new IllegalArgumentException("two rules for one locator in a ruleset");
            }
        }
        return out;
    }

    private static DiffRunRow runRow(String side, DiffRun r) {
        return new DiffRunRow(side, r.runId(), r.sourceId(), r.requestKey(), r.published(), r.effective());
    }

    static DiffCounts counts(List<DiffUnitRow> u, List<DiffRuleRow> r, List<DiffCandidate> c) {
        return new DiffCounts(count(u, UnitChange.ADDED), count(u, UnitChange.REMOVED),
                count(u, UnitChange.TEXT_CHANGED), count(u, UnitChange.FORMAT_ONLY),
                (int) u.stream().filter(DiffUnitRow::moved).count(),
                rules(r, RuleChange.NEW), rules(r, RuleChange.CARRIED_IDENTICAL) + rules(r, RuleChange.CARRIED_BY_DECISION),
                rules(r, RuleChange.PREDICATE_CHANGED), rules(r, RuleChange.REACCEPTED), rules(r, RuleChange.RETIRED),
                rules(r, RuleChange.NOT_CARRIED), c.size());
    }

    private static int count(List<DiffUnitRow> rows, UnitChange k) {
        return (int) rows.stream().filter(x -> x.change() == k).count();
    }

    private static int rules(List<DiffRuleRow> rows, RuleChange k) {
        return (int) rows.stream().filter(x -> x.change() == k).count();
    }

    /** sha256 over one line per row, in result order; rule ids are excluded (unknown until insert). */
    static ContentHash hash(List<DiffUnitRow> units, List<DiffRuleRow> rules, List<DiffCandidate> candidates,
                            List<DiffRunRow> runs) {
        StringBuilder s = new StringBuilder("catalog-diff/").append(NORMALIZER_VERSION).append('\n');
        for (DiffUnitRow u : units) {
            s.append(String.join("|", "U", u.locator(), u.change().name(), String.valueOf(u.moved()),
                    String.valueOf(u.reordered()), str(u.beforeRunId()), str(u.afterRunId()), str(u.beforeBodyHash()),
                    str(u.afterBodyHash()), str(u.beforeParent()), str(u.afterParent()), str(u.beforeKind()),
                    str(u.afterKind()), str(u.effectiveFlag()))).append('\n');
        }
        for (DiffRuleRow r : rules) {
            s.append(String.join("|", "R", r.unitLocator(), r.change().name(), str(r.beforePredicateHash()),
                    str(r.afterPredicateHash()))).append('\n');
        }
        for (DiffCandidate c : candidates) {
            s.append(String.join("|", "C", c.kind().name(), String.join(",", c.removedLocators()),
                    String.join(",", c.addedLocators()), c.normalizedHash().value())).append('\n');
        }
        for (DiffRunRow r : runs) {
            s.append(String.join("|", "X", r.side(), r.runId().toString(), r.sourceId(), r.requestKey(),
                    str(r.published()), str(r.effective()))).append('\n');
        }
        return ContentHash.of(s.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String str(Object o) {
        if (o == null) {
            return NONE;
        }
        return o instanceof ContentHash h ? h.value() : o.toString();
    }
}
```

- [ ] **Step 4: Run** the Step 2 command. Expected: all tests pass. If a test fails, fix the code, not the test,
unless the test contradicts the spec — then report it.

- [ ] **Step 5: Commit** — `git commit -m "Compute the catalog and ruleset diff deterministically"`.

---

### Task 3: Normalizer and diff data access (adapters)

**Files:**
- Create: `.../adapters/jdbc/UnitText.java`, `.../adapters/jdbc/DiffData.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/UnitTextTest.java`,
  `.../jdbc/DiffDataIT.java`

**Interfaces:**
- Consumes: Task 2 types; `CopyRun.REQUEST_KEYS`.
- Produces:
  - `UnitText.Normalized UnitText.of(String kind, String bodyJson)` with `record Normalized(String text, ContentHash formatHash)`.
  - `DiffData.side(JdbcClient, List<UUID> runIds) -> DiffSide`
  - `DiffData.rules(JdbcClient, RulesetVersionId) -> List<DiffRule>`
  - `DiffData.insert(JdbcClient, DiffHeader, DiffResult)` (fills `after_rule_id` for planned rules)
  - `DiffData.stored(JdbcClient, CatalogVersionId) -> Optional<StoredDiff>` with core record
    `StoredDiff(DiffHeader header, int normalizerVersion, DiffResult result)` — create
    `.../review/domain/StoredDiff.java` (`@Implements({"RKG-22"})`) in this task.

- [ ] **Step 1: UnitTextTest (failing)** — `@Implements({"RKG-17"})`, pinned vectors:

```java
    @Test @Tag("RKG-17")
    void RKG17_normalizerVersion1VectorsArePinned() {
        UnitText.Normalized n = UnitText.of("REQUIREMENT",
                "{\"designator\":\"(a)\",\"heading\":\"Access  Control.\",\"text\":\"A covered entity MUST—\\nlog.\"}");
        assertThat(n.text()).isEqualTo("access control a covered entity must log");
        assertThat(n.formatHash()).isEqualTo(ContentHash.of(
                "REQUIREMENT\naccess control a covered entity must log\n{\"designator\":\"(a)\"}"
                        .getBytes(StandardCharsets.UTF_8)));
    }

    @Test @Tag("RKG-17")
    void RKG17_reflowAndCaseKeepTheFormatHashButADesignatorChangeDoesNot() {
        String a = "{\"designator\":\"(a)\",\"text\":\"Keep logs.\"}";
        String b = "{\"designator\":\"(a)\",\"text\":\"keep\\n  LOGS\"}";
        String c = "{\"designator\":\"(b)\",\"text\":\"Keep logs.\"}";
        assertThat(UnitText.of("REQUIREMENT", b).formatHash()).isEqualTo(UnitText.of("REQUIREMENT", a).formatHash());
        assertThat(UnitText.of("REQUIREMENT", c).formatHash()).isNotEqualTo(UnitText.of("REQUIREMENT", a).formatHash());
        assertThat(UnitText.of("REQUIREMENT", c).text()).isEqualTo(UnitText.of("REQUIREMENT", a).text());
    }

    @Test @Tag("RKG-17")
    void RKG17_nestedProseIsTextAndAnUnknownTopLevelKeyGivesNoNormalization() {
        UnitText.Normalized p = UnitText.of("PARAMETER",
                "{\"id\":\"p1\",\"guidelines\":[{\"prose\":\"Choose one.\"}],\"label\":\"x\"}");
        assertThat(p.text()).isEqualTo("choose one");
        UnitText.Normalized unknown = UnitText.of("REQUIREMENT", "{\"text\":\"a\",\"novel\":\"b\"}");
        assertThat(unknown.text()).isNull();
        assertThat(unknown.formatHash()).isNull();
    }
```

The pinned rest-JSON format in the first vector is: the body with every text-key string removed, keys sorted at every
level, compact (no spaces), as Jackson writes it with `ORDER_MAP_ENTRIES_BY_KEYS`.

- [ ] **Step 2: Implement UnitText**

```java
package io.github.mjh5153.comply.adapters.jdbc;

/**
 * Normalizer version 1 (spec §3, plan clarification 2). Text keys' string values, at any depth, in sorted-key order,
 * NFKC, lower-cased, every run of non-letters/digits to one space, trimmed, joined by one space. Everything else is
 * the "rest", serialized as compact sorted-key JSON. An unknown top-level key: no normalization (both null).
 */
@Implements({"RKG-17"})
final class UnitText {
    static final Set<String> TEXT_KEYS = Set.of("text", "heading", "term", "title", "prose");
    static final Set<String> KNOWN_KEYS = Set.of("text", "heading", "term", "title", "prose", "designator", "implicit",
            "element", "section", "subpart", "part", "authority", "source", "id", "name", "class", "group", "links",
            "props", "withdrawn", "guidelines", "label", "select", "last-modified", "oscal-version", "uuid", "version");
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    record Normalized(String text, ContentHash formatHash) {
    }

    private UnitText() {
    }

    static Normalized of(String kind, String bodyJson) {
        JsonNode body;
        try {
            body = JSON.readTree(bodyJson);
        } catch (JsonProcessingException e) {
            return new Normalized(null, null);
        }
        if (!body.isObject()) {
            return new Normalized(null, null);
        }
        for (Iterator<String> it = body.fieldNames(); it.hasNext(); ) {
            if (!KNOWN_KEYS.contains(it.next())) {
                return new Normalized(null, null);
            }
        }
        List<String> parts = new ArrayList<>();
        JsonNode rest = strip(body, false, parts);
        String text = parts.stream().map(UnitText::normalize).filter(s -> !s.isEmpty())
                .collect(Collectors.joining(" "));
        String restJson;
        try {
            restJson = JSON.writeValueAsString(JSON.convertValue(rest, Object.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return new Normalized(text, ContentHash.of((kind + "\n" + text + "\n" + restJson)
                .getBytes(StandardCharsets.UTF_8)));
    }

    /** Copy of node without text-key strings; their values are appended to parts in sorted-key, array order. */
    private static JsonNode strip(JsonNode node, boolean underTextKey, List<String> parts) {
        if (node.isTextual() && underTextKey) {
            parts.add(node.asText());
            return null;
        }
        if (node.isObject()) {
            ObjectNode out = JSON.createObjectNode();
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            for (String name : names) {
                JsonNode child = strip(node.get(name), TEXT_KEYS.contains(name), parts);
                if (child != null) {
                    out.set(name, child);
                }
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = JSON.createArrayNode();
            for (JsonNode child : node) {
                JsonNode c = strip(child, underTextKey, parts);
                if (c != null) {
                    out.add(c);
                }
            }
            return out;
        }
        return node;
    }

    static String normalize(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
```

Imports as needed (Jackson `ObjectMapper`, `JsonNode`, `ObjectNode`, `ArrayNode`, `JsonMapper`,
`SerializationFeature`, `JsonProcessingException`; `java.text.Normalizer`; `java.util.*`;
`java.util.stream.Collectors`; `ContentHash`; `Implements`). An empty object left after stripping is kept (`{}`), so
two bodies differing only in text keys produce the same rest. Run UnitTextTest; expected PASS. If the first vector's
rest JSON differs only because the stripped `guidelines` array keeps empty objects (`[{}]`), keep that behaviour and
fix the vector — it is deterministic either way; say so in the report.

- [ ] **Step 3: DiffData**

```java
package io.github.mjh5153.comply.adapters.jdbc;

/** Diff sides, rulesets and stored diffs (spec §8–§9), with the caller's connection and transaction. */
@Implements({"RKG-16", "RKG-17", "RKG-19", "RKG-22"})
final class DiffData {
    private DiffData() {
    }

    static DiffSide side(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return DiffSide.EMPTY;
        }
        UUID[] ids = runs.toArray(UUID[]::new);
        List<DiffUnit> units = jdbc.sql("""
                        select u.run_id, u.locator, u.parent_locator, u.ordinal, u.kind, u.body::text as body,
                               r.request_key = any(:copyKeys) as copy,
                               'sha256:' || encode(sha256(convert_to(u.body::text, 'UTF8')), 'hex') as body_hash
                        from comply.normalized_unit u join comply.normalization_run r on r.run_id = u.run_id
                        where u.run_id = any(:runs) order by u.locator, copy, u.run_id""")
                .param("runs", ids).param("copyKeys", CopyRun.REQUEST_KEYS.toArray(String[]::new))
                .query((rs, n) -> {
                    String kind = rs.getString("kind");
                    UnitText.Normalized t = UnitText.of(kind, rs.getString("body"));
                    return new DiffUnit(rs.getString("locator"), rs.getObject("run_id", UUID.class),
                            rs.getBoolean("copy"), ContentHash.parse(rs.getString("body_hash")),
                            rs.getString("parent_locator"), rs.getInt("ordinal"), kind, t.text(), t.formatHash());
                })
                .list();
        List<DiffRun> dated = jdbc.sql("""
                        select run_id, source_id, request_key, source_published, source_effective
                        from comply.normalization_run where run_id = any(:runs) order by run_id""")
                .param("runs", ids)
                .query((rs, n) -> new DiffRun(rs.getObject("run_id", UUID.class), rs.getString("source_id"),
                        rs.getString("request_key"), instant(rs.getObject("source_published", OffsetDateTime.class)),
                        instant(rs.getObject("source_effective", OffsetDateTime.class))))
                .list();
        return new DiffSide(units, dated);
    }

    static List<DiffRule> rules(JdbcClient jdbc, RulesetVersionId ruleset) {
        return jdbc.sql("""
                        select unit_locator, rule_id, predicate_hash, origin from comply.catalog_rule
                        where ruleset_version_id = :r order by unit_locator""")
                .param("r", ruleset.value())
                .query((rs, n) -> new DiffRule(rs.getString("unit_locator"), rs.getObject("rule_id", UUID.class),
                        ContentHash.parse(rs.getString("predicate_hash")), RuleOrigin.valueOf(rs.getString("origin"))))
                .list();
    }

    static void insert(JdbcClient jdbc, DiffHeader h, DiffResult r) { /* see below */ }

    static Optional<StoredDiff> stored(JdbcClient jdbc, CatalogVersionId catalog) { /* see below */ }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
```

`insert` writes, in this order: one `catalog_diff` row (all `DiffCounts` fields to the matching columns,
`normalizer_version` = `CatalogDiff.NORMALIZER_VERSION`, `content_hash`, `computed_at` = `h.computedAt()` as
`OffsetDateTime` UTC, `source` = `h.origin().name()`, from/to ids, null when absent); then each unit row
(`significance_reviewed` false); each rule row, where `after_rule_id` is
`coalesce(:afterRule, (select rule_id from comply.catalog_rule where ruleset_version_id = :toRuleset and unit_locator = :loc))`
when the change is neither `RETIRED` nor `NOT_CARRIED`, else null; each candidate (`text[]` via `toArray(String[]::new)`);
each run row. Use one `jdbc.sql(...).param(...).update()` per row, as `JdbcPublicationTx.insertRules` does.

`stored` selects the `catalog_diff` row by `to_catalog_version_id`, then its rows ordered as the core produces them
(units by `locator`, rules by `unit_locator`, candidates by `candidate_kind, removed_locators, added_locators`, runs by
`side, run_id::text`), and rebuilds `DiffHeader`, `DiffCounts`, `DiffResult` with the stored `content_hash`.
`candidate_kind` order must match `CandidateKind` declaration order: order in SQL with
`array_position(array['RENUMBER','SPLIT','MERGE'], candidate_kind)`; sides with `array_position(array['BEFORE','AFTER'], side)`.

- [ ] **Step 4: DiffDataIT** — `@Implements({"RKG-16", "RKG-17"})`. Seed (as the superuser, like `JdbcCopyRunPublicationIT`)
two runs with a few units with real HIPAA-shaped bodies (`{"designator":"(a)","text":"..."}`), one with
`source_effective` set; a catalog version + ruleset with two `catalog_rule` rows (follow `CarryForwardBackfillIT` for
how it inserts rules as the superuser). Tests:

- `RKG17_aSideCarriesNormalizedTextBodyHashAndRunDates` — `DiffData.side` returns the units with the same body hash
  the SQL in `CarryForwardData.units` gives, `UnitText` text, and the run dates.
- `RKG16_aComputedDiffStoredAndReadBackIsEqual` — compute with `CatalogDiff.compute`, `insert` under a new header
  (superuser connection), `stored(...)` returns a `StoredDiff` whose `result()` equals the computed result (rule ids:
  set them on the `DiffRule`s you pass in so the round trip is exact) and whose header equals the inserted one.

Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test=DiffDataIT -Dtest=UnitTextTest -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 5: Commit** — `git commit -m "Normalize unit text and read and write catalog diffs"`.

---

### Task 4: Look-back guard (RETIRED_RULE_RESURRECTION)

**Files:**
- Modify: `.../review/domain/FindingCode.java`, `CarryForwardInputs.java`, `CarryForwardPlan.java`
- Modify: `.../adapters/jdbc/CarryForwardData.java`
- Modify: `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml` (findings enum),
  `web/` generated types (`npm run api:generate`) and `labels.ts` (+ its spec)
- Test: `CarryForwardPlanTest.java` (core), `JdbcCarryForwardPublicationIT.java` (adapters)

**Interfaces:**
- Produces: `FindingCode.RETIRED_RULE_RESURRECTION` (last); `CarryForwardInputs` gains a 7th component
  `Set<UUID> retiredProposals` with the existing 6-argument constructor kept (empty set).

- [ ] **Step 1: Failing core test** in `CarryForwardPlanTest` (read the class's helpers first and use them):

```java
    /** RKG-24: a base rule whose proposal a reviewer retired in a published draft is not carried again. */
    @Test
    @Tag("RKG-24")
    void RKG24_aRetiredRuleReadByLookBackRefusesThePlan() {
        // Old and new catalogs hold the same unit text; one base rule at that unit whose proposalId is in
        // retiredProposals. Expect: findings == [RETIRED_RULE_RESURRECTION], the rule is not in rules().
    }

    @Test
    @Tag("RKG-24")
    void RKG24_aRetiredRuleReplacedByAnAcceptedRuleOrWhoseUnitWasRemovedRaisesNothing() {
        // Same base rule and retiredProposals, but (1) the draft accepted a rule at that locator: no finding, the
        // accepted rule is planned; (2) the new catalog lacks the unit: no finding, removed count 1.
    }
```

Write both bodies with the class's builders; the comments are the required assertions.

- [ ] **Step 2: Implement**
  - Append `RETIRED_RULE_RESURRECTION` to `FindingCode`; add `"RKG-24"` to its `@Implements`.
  - `CarryForwardInputs`: add `Set<UUID> retiredProposals` (copied with `Set.copyOf`), keep a 6-arg constructor
    delegating with `Set.of()`.
  - `CarryForwardPlan.of`: in the base-rule loop, after the `acceptedByLocator.containsKey` skip and after the
    `target == null` (removed) branch, add:

```java
            if (in.retiredProposals().contains(r.proposalId())) {
                findings.add(FindingCode.RETIRED_RULE_RESURRECTION); // RKG-24: never carry a retired rule again
                continue;
            }
```

  - `CarryForwardData.inputs`: pass `retired(jdbc, baseRules)` as the 7th argument, where

```java
    /** Proposals with an effective RETIRE decision in a draft that was published (RKG-24). */
    static Set<UUID> retired(JdbcClient jdbc, List<BaseRule> base) {
        if (base.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("""
                        select d.base_proposal_id from comply.rule_carry_decision d
                        join comply.catalog_version v on v.draft_id = d.draft_id
                        where d.base_proposal_id = any(:p)
                          and d.decision = 'RETIRE'
                          and d.decided_at = (select max(d2.decided_at) from comply.rule_carry_decision d2
                                              where d2.draft_id = d.draft_id and d2.unit_locator = d.unit_locator)""")
                .param("p", base.stream().map(BaseRule::proposalId).distinct().toArray(UUID[]::new))
                .query(UUID.class).list());
    }
```

  (The publisher and api_rw both read `rule_carry_decision` and `catalog_version`; V15 granted them.)
  - OpenAPI: append `RETIRED_RULE_RESURRECTION` to the findings enum in `admin-catalog.yaml`; in `web/` run
    `npm run api:generate`, add the label `"A retired rule would come back; accept a new rule for this unit"` in
    `labels.ts` and its spec, as `STALE_COPY` was done (`git log -p -S STALE_COPY -- web` shows the pattern).
  - Add `"RKG-24"` to `CarryForwardPlan`'s and `CarryForwardData`'s `@Implements`.

- [ ] **Step 3: IT** in `JdbcCarryForwardPublicationIT` — `RKG24_aRuleRetiredWhileItsRunStayedIsNotResurrected`:
publish a draft with an accepted rule at unit U of run R; publish a second draft of the same request whose U text
changed, with a RETIRE carry decision (the class already has helpers for carry decisions); publish a third draft of a
different request so R's rules are read by look-back; expect the third publish to fail with `PUBLICATION_CONFLICT`
and its validation to report `RETIRED_RULE_RESURRECTION`. If the existing helpers cannot reach the look-back path
(the retired rule's run must have no rule in the current ruleset), seed the rulesets directly as the superuser and
explain how in the report.

- [ ] **Step 4: Run**

```bash
./mvnw -q -pl comply-core -am test -Dtest=CarryForwardPlanTest -Dsurefire.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-adapters -am verify -Dit.test='JdbcCarryForwardPublicationIT,CatalogDiffSchemaIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-api -am verify -Dit.test=AdminCatalogContractIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
cd ../web && npm test && npm run lint && npm run api:check
```

Expected: all exit 0.

- [ ] **Step 5: Commit** — `git commit -m "Refuse to carry a rule a reviewer retired"`.

---

### Task 5: Write the diff in the publication transaction

**Files:**
- Modify: `.../review/application/port/PublicationTx.java`, `.../review/application/PublicationService.java`
- Modify: `.../adapters/jdbc/JdbcPublicationTx.java`
- Test: `PublicationServiceTest` (core, if it exists with a fake `PublicationTx`; otherwise skip the unit part),
  `platform/comply-adapters/src/test/java/.../jdbc/JdbcCatalogDiffPublicationIT.java` (create)

**Interfaces:**
- Consumes: Task 2 types; `DiffData.side/rules/insert`.
- Produces on `PublicationTx`:
  - `DiffSide diffSide(List<UUID> runIds);`
  - `List<DiffRule> diffRules(RulesetVersionId ruleset);`
  - `void insertDiff(DiffHeader header, DiffResult result);`

- [ ] **Step 1: Failing IT** `JdbcCatalogDiffPublicationIT` (`@Implements({"RKG-16", "RKG-17", "RKG-20"})`). Build
on `JdbcCopyRunPublicationIT`'s seeding and publish helpers (read it). Every assertion reads only rows for this
test's catalog version ids and this test's locator prefix.

- `RKG16_eachPublicationStoresOneDiffWhoseCountsMatchItsRows` — publish draft 1 (two units, one accepted rule), then
  draft 2 of the same request with one unit's text changed and one unit added and no rule change needed (or a KEEP
  decision, using the class helpers). For draft 2's catalog version: exactly one `catalog_diff`, `source` PUBLISH,
  `from_catalog_version_id` = draft 1's version; `unit_text_changed` and `unit_added` equal the number of
  `catalog_diff_unit` rows of those kinds for this test's locators; `catalog_diff_rule` has the rule with an
  `after_rule_id` equal to the rule's id in the new ruleset.
- `RKG16_theStoredDiffEqualsARecomputation` — `DiffData.stored` for draft 2's version; recompute with
  `CatalogDiff.compute` from `DiffData.side` of each version's members and `DiffData.rules` of each ruleset; contents
  hash equal.
- `RKG16_twoConcurrentPublicationsChainTheirDiffs` — follow the existing concurrent-publication test in
  `JdbcPublicationRepositoryIT` (read it); after both succeed (one may need its retry), the second diff's
  `from_catalog_version_id` equals the first one's `to_catalog_version_id`.

Run the IT; expected FAIL (no diff written).

- [ ] **Step 2: Implement**

`PublicationTx`: add the three methods with Javadoc ("diff inputs read in this transaction; RKG-16").

`JdbcPublicationTx`: implement them by delegating to `DiffData.side(jdbc, runIds)`, `DiffData.rules(jdbc, ruleset)`,
`DiffData.insert(jdbc, header, result)`.

`PublicationService.publishIn`: after `tx.insertRules(ruleset.id(), plan.rules(), at);` insert:

```java
        // RKG-16: the diff against the version this publication replaces, in the same transaction.
        DiffSide before = pointer.catalogVersionId() == null ? DiffSide.EMPTY
                : tx.diffSide(current.stream().map(MemberRun::runId).toList());
        List<DiffRule> beforeRules = pointer.catalogVersionId() == null ? List.of()
                : tx.diffRules(RulesetVersionId.boundTo(pointer.catalogVersionId()));
        DiffResult diff = CatalogDiff.compute(new DiffInputs(before, tx.diffSide(members), beforeRules,
                plan.rules().stream().map(DiffRule::planned).toList(), false, now));
        tx.insertDiff(new DiffHeader(UUID.randomUUID(), catalog.id(), pointer.catalogVersionId(), ruleset.id(),
                pointer.catalogVersionId() == null ? null : RulesetVersionId.boundTo(pointer.catalogVersionId()),
                DiffOrigin.PUBLISH, now), diff);
```

Add `"RKG-16"` to `PublicationService`'s `@Implements` and extend its class Javadoc by one sentence. Note `current`
holds the replaced version's members, so the before side includes stale copies that the canonical view drops — this
is intended (spec §12).

Every other implementation of `PublicationTx` (test fakes; find with `grep -rl "implements PublicationTx" platform`)
gets the three methods: fakes return `DiffSide.EMPTY`, `List.of()` and record the insert.

- [ ] **Step 3: Unit test for failure** — if a core `PublicationServiceTest` with a fake tx exists, add
`RKG16_aDiffWriteFailureFailsThePublication`: the fake's `insertDiff` throws `IllegalStateException`; `publish`
throws and the fake's `casPointer` was never called. If no such test exists, do not add one: Task 1's
`RKG16_aPublisherCommitOfACatalogVersionWithoutADiffIsRefused` is the proof, and the report says so.

- [ ] **Step 4: Run**

```bash
./mvnw -q -pl comply-adapters -am verify -Dit.test='JdbcCatalogDiffPublicationIT,JdbcCopyRunPublicationIT,JdbcCarryForwardPublicationIT,JdbcPublicationRepositoryIT,RegulatoryIntelligenceEvalIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-core -am test
```

Expected: exit 0.

- [ ] **Step 5: Commit** — `git commit -m "Store the catalog diff in each publication"`.

---

### Task 6: Preview and stored-diff endpoints

**Files:**
- Create: `.../review/application/CatalogDiffService.java`, `.../review/application/port/CatalogDiffReadRepository.java`,
  `.../review/application/DiffPreview.java`
- Create: `.../adapters/jdbc/JdbcCatalogDiffReadRepository.java`; register it where `JdbcReviewRepository` is wired
  (`ReviewAdapters` / `ReviewConfiguration` — read them)
- Create: `.../web/AdminCatalogDiffController.java`, `.../runtime/api/dto/CatalogDiffResponse.java`
- Modify: `ReviewErrorCode` (append `DIFF_NOT_FOUND`), `AdminProblems` (404 + title), `admin-catalog.yaml`, `web/` types
- Test: `CatalogDiffServiceTest` (core), `AdminCatalogDiffControllerIT` (api)

**Interfaces:**
- `CatalogDiffReadRepository`: `Optional<CatalogVersionId> currentCatalog(); DiffSide side(List<UUID> runIds);
  List<DiffRule> rules(RulesetVersionId ruleset); Optional<StoredDiff> stored(CatalogVersionId id);
  Optional<CatalogVersionId> publishedVersionOf(UUID draftId);` — each one read-only transaction.
- `DiffPreview(CatalogVersionId against, DiffResult result, List<FindingCode> findings, boolean rulesIncluded)`.
- `CatalogDiffService(DraftRepository drafts, CatalogDiffReadRepository diffs, PublicationRepository publication, Clock clock)`
  with `DiffPreview preview(ReviewActor, UUID draftId)`, `StoredDiff stored(ReviewActor, CatalogVersionId)` and (Task 7)
  `int backfill(ReviewActor)`.

- [ ] **Step 1: Failing core tests** `CatalogDiffServiceTest` (`@Implements({"RKG-22"})`) with in-memory fakes of
`DraftRepository` and `CatalogDiffReadRepository`:

- `RKG22_thePreviewDiffsTheDraftsNextCatalogAgainstTheCurrentOne` — a current catalog with run A (unit `a`), a draft
  run B of a different request (unit `b`): the preview has `b` ADDED, nothing REMOVED, `rulesIncluded` true.
- `RKG22_aPreviewWithPlanFindingsOmitsTheRuleDiffButKeepsTheUnits` — make the plan report `CARRY_DECISION_MISSING`
  (base rule at a changed unit, no decision): `findings` lists it, `result().rules()` empty, `rulesIncluded` false,
  unit rows present.
- `RKG22_aPublishedDraftIsAnIllegalTransitionAndAnUnknownDraftIsNotFound`.
- `RKG22_aMissingStoredDiffIsDiffNotFound`.
- `RKG22_readsNeedAReviewerOrPublisherRole` — an actor without either role gets `MISSING_ROLE`.

- [ ] **Step 2: Implement CatalogDiffService.preview / stored**

```java
    public DiffPreview preview(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSnapshot draft = drafts.snapshot(draftId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        if (!PREVIEWABLE.contains(draft.state())) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
        List<MemberRun> current = drafts.currentMembers();
        CarryForwardPlan plan = CarryForwardPlan.of(drafts.carryForwardInputs(draftId, draft.run(), current));
        List<UUID> next = CatalogMembership.next(current, draft.run()).stream()
                .filter(id -> !plan.droppedCopyRuns().contains(id)).toList();
        CatalogVersionId against = diffs.currentCatalog().orElse(null);
        DiffSide before = against == null ? DiffSide.EMPTY : diffs.side(current.stream().map(MemberRun::runId).toList());
        boolean rules = plan.findings().isEmpty();
        List<DiffRule> beforeRules = against == null || !rules ? List.of() : diffs.rules(RulesetVersionId.boundTo(against));
        List<DiffRule> afterRules = rules ? plan.rules().stream().map(DiffRule::planned).toList() : List.of();
        DiffResult result = CatalogDiff.compute(new DiffInputs(before, diffs.side(next), beforeRules, afterRules, false,
                clock.instant()));
        return new DiffPreview(against, result, plan.findings(), rules);
    }
```

`PREVIEWABLE` = `DRAFT_PARSED, DRAFT_AI_PROPOSED, VALIDATED, HUMAN_APPROVED`. (`CatalogMembership.next` — check its
signature in `CatalogMembership.java`; it is what `PublicationService` calls.) `stored` = `requireReader`, then
`diffs.stored(id).orElseThrow(DIFF_NOT_FOUND)`.

`JdbcCatalogDiffReadRepository` uses the API pool (api_rw) in read-only transactions (copy how
`JdbcReviewReadRepository` opens one) and delegates to `DiffData`; `currentCatalog` reads
`comply.current_published.catalog_version_id`.

- [ ] **Step 3: Controller and DTO**

`AdminCatalogDiffController` (`@Implements({"RKG-22", "RKG-23", "OBS-03"})`), structured like
`AdminCarryForwardController` (same `OperatorAccess`, `ReadParams.ok`, the three exception handlers):

```java
    @GetMapping("/v1/admin/catalog-drafts/{draftId}/diff")
    public ResponseEntity<CatalogDiffResponse> preview(@PathVariable String draftId) { ... CatalogDiffResponse.preview(...) }

    @GetMapping("/v1/admin/catalog-versions/{catalogVersionId}/diff")
    public ResponseEntity<CatalogDiffResponse> stored(@PathVariable String catalogVersionId) { ... }
```

An unparseable catalog version id → `INVALID_REQUEST` (catch `IllegalArgumentException` from `new CatalogVersionId`).

`CatalogDiffResponse` (record, JSON field names exactly):
`kind` (`"DRAFT_PREVIEW"` or `"STORED"`), `fromCatalogVersionId`, `toCatalogVersionId` (null in a preview),
`normalizerVersion`, `contentHash`, `computedAt` (stored only), `source` (stored only), `findings` (preview only, else
`[]`), `rulesIncluded`, `counts` {the twelve `DiffCounts` fields in camelCase}, `units` [{`locator`, `changeKind`,
`moved`, `reordered`, `beforeRunId`, `afterRunId`, `beforeBodyHash`, `afterBodyHash`, `beforeParent`, `afterParent`,
`beforeKind`, `afterKind`, `effectiveFlag`, `significanceReviewed` (always false)}], `rules` [{`unitLocator`,
`ruleChange`, `beforeRuleId`, `afterRuleId`, `beforePredicateHash`, `afterPredicateHash`}], `candidates` [{`kind`,
`removedLocators`, `addedLocators`, `normalizedHash`}], `runs` [{`side`, `runId`, `sourceId`, `requestKey`,
`sourcePublished`, `sourceEffective`}]. No unit text is returned.

Add `DIFF_NOT_FOUND` to `ReviewErrorCode` (last) and `AdminProblems` (404, title from Global Constraints). Wire
`CatalogDiffService` in `ReviewConfiguration` next to `CarryForwardService`.

OpenAPI: add both GET paths, the `CatalogDiffResponse` schema with the enums from Global Constraints, the 404
`DIFF_NOT_FOUND` problem, then `cd web && npm run api:generate`.

- [ ] **Step 4: API IT** `AdminCatalogDiffControllerIT` (`@Implements({"RKG-22"})`), following
`AdminCarryForwardControllerIT` for tokens, seeding and the shared DB:
- `RKG22_previewReturnsTheDraftDiffAndWritesNothing` — count of `catalog_diff` rows for this test's versions before
  and after the call is equal; response `kind` DRAFT_PREVIEW and the expected ADDED unit for this test's locator.
- `RKG22_theStoredDiffOfAPublishedVersionIsReturned` — publish via the API path the IT class uses, then GET the
  version's diff: `kind` STORED, `source` PUBLISH, `toCatalogVersionId` equals the version.
- `RKG22_previewOfAPublishedDraftIs409AndAnUnknownVersionIs404` and `RKG22_aCallerWithoutACatalogRoleIs403`.

- [ ] **Step 5: Run**

```bash
./mvnw -q -pl comply-core -am test -Dtest=CatalogDiffServiceTest -Dsurefire.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-api -am verify -Dit.test='AdminCatalogDiffControllerIT,AdminCatalogContractIT,AdminCarryForwardControllerIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
cd ../web && npm test && npm run lint && npm run api:check
```

Expected: exit 0.

- [ ] **Step 6: Commit** — `git commit -m "Serve catalog diff previews and stored diffs to operators"`.

---

### Task 7: Backfill

**Files:**
- Modify: `PublicationTx` (+ `JdbcPublicationTx`, fakes), `CatalogDiffService`, `AdminCatalogDiffController`,
  `admin-catalog.yaml`, `web/` types
- Test: `CatalogDiffServiceTest`, `platform/comply-adapters/src/test/java/.../jdbc/CatalogDiffBackfillIT.java` (create),
  `AdminCatalogDiffControllerIT`

**Interfaces:** on `PublicationTx`:
- `List<VersionToBackfill> versionsWithoutDiff();` oldest first (`published_at`, then id), with core record
  `VersionToBackfill(CatalogVersionId id, CatalogVersionId previous, boolean legacyRules)` (create in
  `.../review/application/`).
- `List<UUID> memberRunIds(CatalogVersionId id);`
- existing `diffSide`, `diffRules`, `insertDiff`, `audit`.

- [ ] **Step 1: Failing tests**
  - Core `RKG23_backfillWritesAMissingDiffPerVersionOldestFirstAndAuditsOnce` (fake tx with two versions to backfill;
    the second's `from` is the first) and `RKG23_backfillNeedsThePublisherRole`.
  - `CatalogDiffBackfillIT` (`@Implements({"RKG-20", "RKG-23"})`): seed, as the superuser, two consecutive catalog
    versions with rulesets and no diffs (the superuser is exempt from the Task 1 trigger), the second
    ruleset missing one rule of the first; set the versions' `published_at` before the V16 install time so they
    count as legacy only if they are also before V15's — use V15's `installed_on` from `flyway_schema_history`:
    published 1 hour before it. Call the service's backfill through the real `PublicationRepository` with a
    publisher actor:
    - `RKG23_backfillIsIdempotent` — first call returns ≥ 2 (other classes' versions may also lack diffs; assert on
      this test's versions having exactly one `BACKFILL` diff each), second call writes none for them.
    - `RKG20_aPreV15PairLabelsAMissingRuleNotCarried` — the second version's diff has `NOT_CARRIED` for the missing
      rule's locator, and no `RETIRED` row.
    - `RKG23_eachCallWritesOneAuditEvent` — `catalog_audit_event` gains one `catalog.diff_backfill` row per call
      with `target_version` equal to the returned count.

- [ ] **Step 2: Implement**

`JdbcPublicationTx.versionsWithoutDiff`:

```sql
select v.catalog_version_id, v.previous_id,
       v.published_at < (select installed_on from comply.flyway_schema_history where version = '15') as legacy
from comply.catalog_version v
where not exists (select 1 from comply.catalog_diff d where d.to_catalog_version_id = v.catalog_version_id)
order by v.published_at, v.catalog_version_id
```

If the publisher role cannot read `comply.flyway_schema_history`, add `GRANT SELECT ON comply.flyway_schema_history TO
publisher;` to V16 (and `REVOKE` in R16) — V16 is not deployed yet, so editing it in this branch is allowed. Check
where Flyway's history table lives (`comply` schema or `public`) and use that.

`memberRunIds`: `select run_id from comply.catalog_version_member where catalog_version_id = :id order by run_id`.

`CatalogDiffService.backfill`:

```java
    public int backfill(ReviewActor actor) {
        actor.require(ReviewAction.PUBLISH);
        return publication.inTransaction(tx -> {
            Instant now = clock.instant();
            int written = 0;
            CatalogVersionId newest = null;
            for (VersionToBackfill v : tx.versionsWithoutDiff()) {
                DiffSide before = v.previous() == null ? DiffSide.EMPTY : tx.diffSide(tx.memberRunIds(v.previous()));
                List<DiffRule> beforeRules = v.previous() == null ? List.of()
                        : tx.diffRules(RulesetVersionId.boundTo(v.previous()));
                DiffResult r = CatalogDiff.compute(new DiffInputs(before, tx.diffSide(tx.memberRunIds(v.id())),
                        beforeRules, tx.diffRules(RulesetVersionId.boundTo(v.id())), v.legacyRules(), now));
                tx.insertDiff(new DiffHeader(UUID.randomUUID(), v.id(), v.previous(), RulesetVersionId.boundTo(v.id()),
                        v.previous() == null ? null : RulesetVersionId.boundTo(v.previous()), DiffOrigin.BACKFILL, now), r);
                written++;
                newest = v.id();
            }
            tx.audit(new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), BACKFILL_ACTION,
                    BACKFILL_TARGET, newest == null ? "none" : newest.value(), String.valueOf(written),
                    AuditOutcome.SUCCEEDED, now, null));
            return written;
        });
    }
```

with `BACKFILL_ACTION = "catalog.diff_backfill"`, `BACKFILL_TARGET = "catalog_diff"`. Backfilled diffs use the
backfill time as `publishedAt`, so `FUTURE_EFFECTIVE` is judged as of the backfill; document this in the runbook.

Controller: `@PostMapping("/v1/admin/catalog-diffs/backfill")` returning `{"written": n}` with 200. OpenAPI path +
`BackfillResponse` schema; regenerate web types.

- [ ] **Step 3: Run**

```bash
./mvnw -q -pl comply-core -am test -Dtest=CatalogDiffServiceTest -Dsurefire.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-adapters -am verify -Dit.test='CatalogDiffBackfillIT,CatalogDiffSchemaIT,MigrationRollbackIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-api -am verify -Dit.test='AdminCatalogDiffControllerIT,AdminCatalogContractIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
cd ../web && npm run api:check
```

Add to `AdminCatalogDiffControllerIT`: `RKG23_backfillNeedsThePublisherRoleAndReturnsTheCount` (reviewer-only token
403; publisher token 200 with an integer `written`).

- [ ] **Step 4: Commit** — `git commit -m "Backfill catalog diffs for published history"`.

---

### Task 8: Eval cases, docs, register

**Files:**
- Modify: `ScenarioWorld.java`, `Scorers.java`, `EvalDatasetFilesTest.java` (case list), `evals/regulatory-intelligence/{dev,regression}/*.jsonl`, `schemas/inputs.schema.json`, `schemas/expectations.schema.json`, `schemas/outputs.schema.json`, `dataset-manifest.json`, `README.md`
- Create: `docs/runbooks/catalog-diff.md`, `docs/superpowers/evidence/RKG-1-gate.md`
- Modify: `docs/runbooks/carry-forward.md`, register (A.25), `platform/README.md`

- [ ] **Step 1: Scenario support**
  - `run` units accept optional `parent` (scenario locator of another unit in the same step; default: the run root)
    and keep their ordinal = position in the step. Units still must be `CONTROL`; titles carry the text.
  - `run` accepts optional `effective` (ISO instant) written to `normalization_run.source_effective`.
  - New reported op `diff` (`{"op":"diff","draft":"a2"}`): reads, through `DiffData.stored`, the stored diff of the
    catalog version the draft published, and reports `units` [{`locator` (scenario form via `unloc`), `change`,
    `moved`, `reordered`, `effectiveFlag`}], `rules` [{`unitLocator`, `change`}], `candidates` [{`kind`,
    `removed`, `added`}] — each filtered with `ours(...)` so other worlds' rows are excluded — plus `outcome`
    `SUCCEEDED`. A draft with no published version reports `outcome` `ERROR`, `error` `DIFF_NOT_FOUND`.
  - Scorer `diff_match` (version "1"): for steps whose expectation has `diff`, the reported `units`, `rules` and
    `candidates` each equal the expected ones as sets. Register it in `Scorers.all()`.
  - Update the three schemas for the new fields and op, and the README's records/scorers sections.

- [ ] **Step 2: Cases** — add to `dev` (author `"rkg-1 plan"`, `labelStatus` `SYNTHETIC_ORACLE_VERIFIED`), each with a
`tags.significance` of `none`, `editorial` or `substantive` written by hand (the human label for later judge
calibration; no scorer reads it). Expected rows are written from the spec before running.

| Case | Brief example | Script (after a first `release` of draft a1) | Expected diff of a2's publication | significance |
|---|---|---|---|---|
| diff-001 | 1 no-op | a2 republishes identical units | no units, no candidates; rules CARRIED_IDENTICAL | none |
| diff-002 | 1 reflow | a2 changes one title's case/spacing only | that unit FORMAT_ONLY; its rule needs a carry decision (`decide` KEEP) then CARRIED_BY_DECISION | editorial |
| diff-003 | 2 applicability | a2 rewrites one title's words | TEXT_CHANGED; rule needs a decision (RETIRE) → RETIRED | substantive |
| diff-004 | 3 definition + renumber | a2 removes `nist:ac-2` and adds `nist:ac-20` with the same title | REMOVED + ADDED; one RENUMBER candidate [ac-2]→[ac-20] | editorial |
| diff-005 | 4 future-effective | a2 has `effective` one year after now, one new unit | ADDED with FUTURE_EFFECTIVE | substantive |
| diff-006 | 5 withdrawal, ambiguous successor | a1 has two units with the same title; a2 removes both and adds one with that title | both REMOVED, one ADDED, one RENUMBER candidate listing both removed | substantive |
| diff-007 | split | a2 replaces `ac-3` ("Log access. Review logs.") with `ac-3-a` "Log access." and `ac-3-b` "Review logs." | SPLIT candidate [ac-3]→[ac-3-a, ac-3-b] | editorial |

Put `diff-001` in `regression` as well only if the README's regression rule allows duplicates; otherwise leave the
regression split unchanged. Where a draft needs a carry decision to publish, script the `decide` step as the
existing carry cases do. Add the cases to `EvalDatasetFilesTest`'s list, regenerate `dataset-manifest.json` exactly
as the README's "Adding a case" section says, and bump `datasetVersion` from `rkg-0.x` to `rkg-1.0` if the README
documents it.

- [ ] **Step 3: Docs**
  - `docs/runbooks/catalog-diff.md`: what a diff is (one per publication, same transaction, immutable); reading
    `GET …/catalog-versions/{id}/diff` and the preview; every enum value in one sentence; that `FORMAT_ONLY` is
    unverified editorial and never suppresses impact; candidates are suggestions, never matches; backfill
    (`POST /v1/admin/catalog-diffs/backfill`, publisher token, idempotent, `NOT_CARRIED` for pre-V15 history,
    `FUTURE_EFFECTIVE` judged as of the backfill time, audit event); rollback limits (R16 refused after the first
    PUBLISH diff; roll forward); the dev rollout order (backup, push, call backfill once, read one diff).
  - `docs/runbooks/carry-forward.md`: replace the "Known limitation: a retired rule could come back" section with
    "Retired rules are not carried again (RKG-24)" describing `RETIRED_RULE_RESURRECTION` and what the reviewer does
    (accept a new rule for the unit, or leave it retired by having no rule — then the finding remains until the unit
    leaves the catalog; say so plainly). Add `RETIRED_RULE_RESURRECTION` to the findings list in
    `docs/runbooks/review-publish.md`.
  - `docs/superpowers/evidence/RKG-1-gate.md` in the format of `RKG-0-gate.md`: the commits, the test commands and
    their results from Step 4.
  - Register: RKG-16…RKG-25 → `IMPLEMENTED`. `platform/README.md`: the RKG-1 row → `Implemented`, evidence
    `RKG-1-gate.md` (add the row now if Task 1 did not).

- [ ] **Step 4: Full verification**

```bash
cd platform && ./mvnw -q verify
cd ../web && npm test && npm run lint && npm run api:check
```

Expected: exit 0. Then the ordering check that caught CI run 52396465103:

```bash
cd platform && ./mvnw -q -pl comply-api -am verify -Dfailsafe.runOrder=reversealphabetical -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
./mvnw -q -pl comply-adapters -am verify -Dfailsafe.runOrder=reversealphabetical -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
```

Expected: exit 0. Record the surefire/failsafe totals in `RKG-1-gate.md`.

- [ ] **Step 5: Commit** — `git commit -m "Add catalog diff eval cases, runbook and gate evidence"`.

---

## Self-review (done while writing)

- Spec coverage: §3 definitions → Tasks 2–3 (clarifications 1–4); §4 → Task 2; §5 → Task 2; §6 → Task 2;
  §7 → Task 2; §8 → Task 1; §9 → Tasks 2–7; §10 → Task 7; §11 → Task 4; §12 → Tasks 2, 5, 6; §13 → each task's
  tests and Task 8; §14 → Tasks 4, 6, 7, 8; §15 rollout is the owner's, after merge (not a task); §17 additions →
  Tasks 1 (fifth table, counts), 2 (`REACCEPTED`), 7 (endpoint, `NOT_CARRIED`), 4 (decisions-based guard).
- Types: `DiffUnit`, `DiffSide`, `DiffRule`, `DiffInputs`, `DiffResult`, `DiffHeader`, `StoredDiff` are defined in
  Tasks 2–3 and used with the same signatures in Tasks 5–8.
