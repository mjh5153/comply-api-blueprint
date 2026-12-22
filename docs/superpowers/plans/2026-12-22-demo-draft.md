# Demo drafts Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add dev-only `demo-draft <locator>` and `demo-locators [prefix]` steps to the comply-db-bootstrap job, so a parsed HIPAA draft can be made on demand for review demos.

**Architecture:** Both steps live in `infra/terraform/modules/comply-stack/db-bootstrap.sh`, the shell script the `comply-db-bootstrap` Cloud Run job runs inside the VPC as `comply_migrator`. `sample-draft` and `demo-draft` share one shell function, `copy_subtree`, that copies a HIPAA subtree into a new run and `DRAFT_PARSED` draft in one transaction; `demo-locators` is a read-only query. `DatabaseBootstrapIT` runs the real script against Testcontainers PostgreSQL.

**Tech Stack:** POSIX sh + psql (postgres:16-alpine image), PostgreSQL 16, Java 17 / JUnit 5 / AssertJ / Testcontainers, Maven (`./platform/mvnw`), Terraform (validate only).

**Spec:** `docs/superpowers/specs/2026-12-22-demo-draft-design.md` (approved 2026-12-22).

## Global Constraints

- Branch `demo-draft`, cut from `origin/platform`. Never commit to or merge into `main`.
- Commit messages carry no `Co-Authored-By` or "Generated with" trailer.
- No `gcloud`, no `terraform plan/apply`, no push. Rollout is a separate, approved step after the PR.
- Both new steps are gated by `COMPLY_ALLOW_SAMPLE_DRAFT` set to exactly `true`; otherwise exit 3 and write nothing.
- `demo-draft` locator must match `ecfr:45/164/[A-Za-z0-9.()/-]{1,200}`, else exit 2. `demo-locators` prefix (default `ecfr:45/164`) must match `ecfr:45/164[A-Za-z0-9.()/-]{0,200}`, else exit 2.
- Request key for every demo run: `demo`. Source run (both steps, and `sample-draft`): the newest `SUCCEEDED` `ecfr-title45-hipaa` run whose request key is not `rgw5-sample` or `demo` and that holds the locator (`demo-locators`: holds a unit starting with the prefix).
- Exact messages: `a sample draft exists already`, `an open demo draft exists for this locator`, `no SUCCEEDED ecfr-title45-hipaa run holds <locator>`, `the locator must hold 1 to 4 REQUIREMENT or APPLICABILITY units, found <n>`.
- Open demo draft: run key `demo`, root unit (null `parent_locator`) has the locator, state not in `PUBLISHED`, `SUPERSEDED`, `WITHDRAWN`, `REJECTED`.
- Output lines: `sample|<draftId>|DRAFT_PARSED|<units>|<routed>` (unchanged), `demo|<draftId>|DRAFT_PARSED|<units>|<routed>|<locator>`, `locator|<locator>|<units>|<routed>|<demo status>|<heading>` with status `open`, `published` (`PUBLISHED` or `SUPERSEDED`) or `-`, heading = body `heading` (else `text`) with `|`, CR, LF removed, at most 60 characters.
- The existing test `RGWOPS01_theSampleDraftStepCopiesOneHipaaSubtreeIntoANewDraftOnceAndOnlyWhenAllowed` must pass unchanged.
- Requirement tag for new tests: `RGW-OPS-01` (existing register row). No new row.
- Docker must be running for the IT. Narrow IT command (from the worktree root):
  `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=DatabaseBootstrapIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`

## Files

- Modify: `infra/terraform/modules/comply-stack/db-bootstrap.sh` — header comment, `copy_subtree` function, `sample-draft|demo-draft` case, `demo-locators` case, unknown-step message.
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java` — `unitWithBody`, body support in `hipaaRun`, helpers, two new tests (`@Order(6)`, `@Order(7)`).
- Modify: `docs/runbooks/operations.md` — new `## Demo drafts` section before `## Custom domains`.

---

### Task 1: `demo-draft` step and the shared copy routine

**Files:**
- Modify: `infra/terraform/modules/comply-stack/db-bootstrap.sh` (header lines 10–16; new function after `tenant_entries()`; the `sample-draft)` case; the `*)` message)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java`

**Interfaces:**
- Produces (test helpers, used by Task 2): `static String[] unitWithBody(String locator, String parent, String kind, String bodyJson)`; `hipaaRun` uses `u[3]` as the body when a unit array has 4 entries; `static long count(JdbcClient admin, String table)`; `static UUID demoDraft(String locator, int units, int routed)`; `static final Map<String, String> ALLOWED = Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "true")`.
- Produces (script): `copy_subtree <request key> <output label> <locator>`.

- [ ] **Step 1: Add the test helpers**

In `DatabaseBootstrapIT.java`, add next to `unit(...)`:

```java
    static final Map<String, String> ALLOWED = Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "true");

    /** A unit row with its own JSON body: locator, parent locator (or null), kind and body. */
    static String[] unitWithBody(String locator, String parent, String kind, String bodyJson) {
        return new String[] {locator, parent, kind, bodyJson};
    }

    static long count(JdbcClient admin, String table) {
        return admin.sql("select count(*) from comply." + table).query(Long.class).single();
    }

    /** Runs demo-draft, checks its one output line, and returns the new draft's id. */
    static UUID demoDraft(String locator, int units, int routed) throws Exception {
        Container.ExecResult made = run("demo-draft", locator, ALLOWED);
        assertThat(made.getExitCode()).as(made.getStderr()).isZero();
        List<String> lines = made.getStdout().lines().filter(l -> !l.isBlank()).toList();
        assertThat(lines).hasSize(1);
        String[] parts = lines.get(0).split("\\|", -1);
        assertThat(parts).hasSize(6);
        assertThat(parts[0]).isEqualTo("demo");
        assertThat(parts[1]).matches("[0-9a-f-]{36}");
        assertThat(parts[2]).isEqualTo("DRAFT_PARSED");
        assertThat(parts[3]).isEqualTo(String.valueOf(units));
        assertThat(parts[4]).isEqualTo(String.valueOf(routed));
        assertThat(parts[5]).isEqualTo(locator);
        return UUID.fromString(parts[1]);
    }

    /** The copied run's units, each compared with the same unit in the source run. */
    static List<String> copiedUnits(JdbcClient admin, UUID source, UUID copy) {
        return admin.sql("""
                select s.locator || '|' || coalesce(s.parent_locator, '-') || '|' || s.ordinal || '|' || s.kind
                       || '|' || (s.body = o.body)
                  from comply.normalized_unit s
                  join comply.normalized_unit o on o.run_id = :source and o.locator = s.locator
                 where s.run_id = :copy order by s.ordinal""")
                .param("source", source).param("copy", copy).query(String.class).list();
    }

    static UUID runOf(JdbcClient admin, UUID draft) {
        return admin.sql("select run_id from comply.catalog_draft where draft_id = :d").param("d", draft)
                .query(UUID.class).single();
    }
```

In `hipaaRun`, replace the body parameter line:

```java
                    .param("kind", u[2]).param("body", "{\"text\": \"" + u[0] + "\"}").update();
```

with:

```java
                    .param("kind", u[2]).param("body", u.length > 3 ? u[3] : "{\"text\": \"" + u[0] + "\"}")
                    .update();
```

- [ ] **Step 2: Write the failing test**

Add after the `ai-usage` test (end of class):

```java
    /** Demo drafts (spec 2026-12-22): one shared request key, on demand, refused while one for the locator is open. */
    @Test
    @Order(6)
    @Tag("RGW-OPS-01")
    void RGWOPS01_theDemoDraftStepCopiesAHipaaSubtreeUnderTheDemoKeyAndRefusesWhileOneForTheLocatorIsOpen()
            throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        String section = "ecfr:45/164/C/164.308";
        String root = section + "(a)";
        String other = section + "(b)";

        assertThat(run("demo-draft", root, Map.of()).getExitCode()).as("not allowed").isEqualTo(3);
        assertThat(run("demo-draft", root, Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "TRUE")).getExitCode())
                .as("only the exact value true").isEqualTo(3);

        // Ordinals: PART 1, SUBPART 2, SECTION 3, root 4, root(1) 5, root(note1) 6, other 7, (c) 8, (c)(1..4) 9-12.
        List<String[]> units = new ArrayList<>(List.of(unit("ecfr:45/164", null, "PART"),
                unit("ecfr:45/164/C", "ecfr:45/164", "SUBPART"), unit(section, "ecfr:45/164/C", "SECTION"),
                unit(root, section, "REQUIREMENT"), unit(root + "(1)", root, "REQUIREMENT"),
                unit(root + "(note1)", root, "NOTE"), unit(other, section, "APPLICABILITY"),
                unit(section + "(c)", section, "REQUIREMENT")));
        for (int i = 1; i <= 4; i++) {
            units.add(unit(section + "(c)(" + i + ")", section + "(c)", "REQUIREMENT"));
        }
        UUID crawler = hipaaRun(admin, "part-164", "2026-12-10T00:00:00Z", units);
        // A newer crawler run for another part must not hide part 164.
        hipaaRun(admin, "part-162", "2026-12-11T00:00:00Z", List.<String[]>of(unit("ecfr:45/162", null, "PART"),
                unit("ecfr:45/162/A/162.100", "ecfr:45/162", "REQUIREMENT")));
        long runs = count(admin, "normalization_run");

        for (String bad : List.of("", "ecfr:45/160/A", root + ";x", "nist:ac-2", root + " " + root)) {
            assertThat(run("demo-draft", bad, ALLOWED).getExitCode()).as("[%s]", bad).isEqualTo(2);
        }
        Container.ExecResult unknown = run("demo-draft", section + "(z)", ALLOWED);
        assertThat(unknown.getExitCode()).as("unknown locator").isNotZero();
        assertThat(unknown.getStderr()).contains("no SUCCEEDED ecfr-title45-hipaa run holds " + section + "(z)");
        Container.ExecResult tooMany = run("demo-draft", section + "(c)", ALLOWED);
        assertThat(tooMany.getExitCode()).as("5 routed units exceed the budget bound").isNotZero();
        assertThat(tooMany.getStderr()).contains("1 to 4 REQUIREMENT or APPLICABILITY units, found 5");
        assertThat(count(admin, "normalization_run")).as("refusals write nothing").isEqualTo(runs);

        UUID first = demoDraft(root, 3, 2);

        Map<String, Object> made = admin.sql("""
                select r.request_key, r.status, r.unit_count, r.content_hash, d.state, d.version
                  from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
                 where d.draft_id = :d""").param("d", first).query().singleRow();
        assertThat(made).containsEntry("request_key", "demo").containsEntry("status", "SUCCEEDED")
                .containsEntry("unit_count", 3).containsEntry("state", "DRAFT_PARSED").containsEntry("version", 0L);
        assertThat((String) made.get("content_hash")).matches("sha256:[0-9a-f]{64}");
        assertThat(copiedUnits(admin, crawler, runOf(admin, first))).containsExactly(
                root + "|-|4|REQUIREMENT|true", root + "(1)|" + root + "|5|REQUIREMENT|true",
                root + "(note1)|" + root + "|6|NOTE|true");

        Container.ExecResult again = run("demo-draft", root, ALLOWED);
        assertThat(again.getExitCode()).as("refused while open").isNotZero();
        assertThat(again.getStderr()).contains("an open demo draft exists for this locator");
        assertThat(count(admin, "normalization_run")).as("the refusal writes nothing").isEqualTo(runs + 1);

        UUID second = demoDraft(other, 1, 1);
        assertThat(copiedUnits(admin, crawler, runOf(admin, second))).containsExactly(other + "|-|7|APPLICABILITY|true");
        assertThat(run("drafts", Map.of()).getStdout())
                .contains("draft|" + second + "|DRAFT_PARSED|ecfr-title45-hipaa|demo|");

        // A newer demo-keyed run holding the root, with one unit, must never be the source.
        hipaaRun(admin, "demo", "2026-12-12T00:00:00Z", List.<String[]>of(unit(root, null, "REQUIREMENT")));
        admin.sql("update comply.catalog_draft set state = 'REJECTED', version = version + 1 where draft_id = :d")
                .param("d", first).update();

        UUID third = demoDraft(root, 3, 2);

        assertThat(third).isNotEqualTo(first);
        assertThat(copiedUnits(admin, crawler, runOf(admin, third))).hasSize(3);
    }
```

- [ ] **Step 3: Run the test to see it fail**

Run the narrow IT command from Global Constraints.
Expected: `RGWOPS01_theDemoDraftStepCopies…` FAILS on its first assertion, "not allowed": expected exit 3 but was 2, because the script does not know `demo-draft` yet and prints `unknown step`. The other five tests pass.

- [ ] **Step 4: Add `copy_subtree` to the script**

In `db-bootstrap.sh`, insert after the closing `}` of `tenant_entries()`:

```sh
# copy_subtree <request key> <output label> <locator>: copies one HIPAA unit and its descendants from the newest
# crawler run holding the locator into a new SUCCEEDED run under the request key, plus a DRAFT_PARSED draft, in one
# transaction. rgw5-sample runs once; demo is refused while a demo draft for the same locator is open.
copy_subtree() {
  sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v key="$1" -v label="$2" -v root="$3" <<'SQL'
SET client_min_messages = warning;
-- A volatile raise: a constant failing cast would be folded, and so raised, at plan time even when no row matches.
CREATE FUNCTION pg_temp.fail(msg text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', msg; END $$;
BEGIN;
SELECT pg_temp.fail('a sample draft exists already')
 WHERE :'key' = 'rgw5-sample'
   AND EXISTS (SELECT 1 FROM comply.normalization_run
                WHERE source_id = 'ecfr-title45-hipaa' AND request_key = 'rgw5-sample');
SELECT pg_temp.fail('an open demo draft exists for this locator')
 WHERE :'key' = 'demo'
   AND EXISTS (SELECT 1 FROM comply.catalog_draft d
                 JOIN comply.normalization_run r ON r.run_id = d.run_id
                 JOIN comply.normalized_unit u ON u.run_id = r.run_id AND u.parent_locator IS NULL
                WHERE r.source_id = 'ecfr-title45-hipaa' AND r.request_key = 'demo' AND u.locator = :'root'
                  AND d.state NOT IN ('PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED'));
-- HIPAA arrives as one crawler run per part, so the source is the newest crawler run that holds the locator.
CREATE TEMP TABLE sample_source ON COMMIT DROP AS
SELECT r.* FROM comply.normalization_run r
 WHERE r.source_id = 'ecfr-title45-hipaa' AND r.status = 'SUCCEEDED' AND r.request_key NOT IN ('rgw5-sample', 'demo')
   AND EXISTS (SELECT 1 FROM comply.normalized_unit x WHERE x.run_id = r.run_id AND x.locator = :'root')
 ORDER BY r.processed_at DESC, r.run_id LIMIT 1;
SELECT pg_temp.fail('no SUCCEEDED ecfr-title45-hipaa run holds ' || :'root')
 WHERE NOT EXISTS (SELECT 1 FROM sample_source);
CREATE TEMP TABLE sample_unit ON COMMIT DROP AS
WITH RECURSIVE picked AS (
  SELECT u.* FROM comply.normalized_unit u JOIN sample_source s ON s.run_id = u.run_id WHERE u.locator = :'root'
  UNION ALL
  SELECT c.* FROM comply.normalized_unit c JOIN picked p ON c.run_id = p.run_id AND c.parent_locator = p.locator
)
SELECT * FROM picked;
SELECT count(*) AS units, count(*) FILTER (WHERE kind IN ('REQUIREMENT', 'APPLICABILITY')) AS routed
  FROM sample_unit \gset
-- 1 change-impact call plus at most 2 iterations x (proposal + verifier) per routed unit must fit RunBudget.DEFAULT
-- (80 calls, 120 s); 4 routed units is at most 17 calls.
SELECT pg_temp.fail('the locator must hold 1 to 4 REQUIREMENT or APPLICABILITY units, found ' || :routed)
 WHERE :routed NOT BETWEEN 1 AND 4;
SELECT gen_random_uuid() AS run_id, gen_random_uuid() AS draft_id \gset
-- A synthetic content hash: the copy has no raw artifact of its own (no DATA-23 lineage; RGW-5 evidence).
INSERT INTO comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id, parser_version,
       canonical_schema_version, registry_hash, status, failure_reason, unit_count, source_published,
       source_effective, edition_note, processed_at)
SELECT :'run_id'::uuid, s.source_id, :'key',
       'sha256:' || encode(sha256(convert_to(:'run_id', 'UTF8')), 'hex'), s.parser_id, s.parser_version,
       s.canonical_schema_version, s.registry_hash, 'SUCCEEDED', NULL, :units, s.source_published,
       s.source_effective, s.edition_note, now()
  FROM sample_source s;
INSERT INTO comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
SELECT :'run_id'::uuid, u.locator, CASE WHEN u.locator = :'root' THEN NULL ELSE u.parent_locator END, u.ordinal,
       u.kind, u.body
  FROM sample_unit u;
INSERT INTO comply.catalog_draft (draft_id, run_id, state, version, created_at)
VALUES (:'draft_id'::uuid, :'run_id'::uuid, 'DRAFT_PARSED', 0, now());
COMMIT;
SELECT :'label' || '|' || :'draft_id' || '|DRAFT_PARSED|' || :units || '|' || :routed
       || CASE WHEN :'key' = 'demo' THEN '|' || :'root' ELSE '' END;
SQL
}
```

- [ ] **Step 5: Replace the `sample-draft)` case**

Replace the whole `sample-draft)` case, from the line `  sample-draft)` through its closing `    ;;` (the line after the heredoc's `SQL` terminator), with:

```sh
  sample-draft|demo-draft)
    require COMPLY_MIGRATOR_PASSWORD
    if [ "${COMPLY_ALLOW_SAMPLE_DRAFT:-}" != "true" ]; then
      echo "db-bootstrap: $step is for dev only and needs COMPLY_ALLOW_SAMPLE_DRAFT=true" >&2
      exit 3
    fi
    if ! printf '%s\n' "$arg" | grep -Eqx 'ecfr:45/164/[A-Za-z0-9.()/-]{1,200}'; then
      echo "db-bootstrap: $step needs a HIPAA locator argument (ecfr:45/164/...)" >&2
      exit 2
    fi
    if [ "$step" = sample-draft ]; then
      copy_subtree rgw5-sample sample "$arg"
    else
      copy_subtree demo demo "$arg"
    fi
    ;;
```

Replace the unknown-step line:

```sh
    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts, counts, sample-draft or ai-usage)" >&2
```

with:

```sh
    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts, counts, sample-draft, demo-draft or ai-usage)" >&2
```

- [ ] **Step 6: Update the header comment**

Replace header lines 10–16 (from `#   sample-draft <locator>` through `# this script, its arguments or its output. Every step except sample-draft can be rerun.`) with:

```sh
#   sample-draft <locator>  as comply_migrator, dev only (COMPLY_ALLOW_SAMPLE_DRAFT=true): copies one HIPAA unit and
#            its descendants from the newest crawler run holding it into a new run (request key rgw5-sample) and a
#            DRAFT_PARSED draft, for the one RGW-5 AI run. Runs once; a second run is refused.
#   demo-draft <locator>    as comply_migrator, dev only (same flag): the same copy under the shared request key demo,
#            for review demos (spec 2026-12-22-demo-draft-design.md). Refused while a demo draft for the locator is
#            open; each run makes a new draft.
#   ai-usage <draft id>     as comply_migrator, read-only: the draft's agent runs, model calls, tokens, cost and
#            proposal counts (RGW-5 cost table)
# Passwords come only from Secret Manager env references. psql reads them with \getenv, so they never appear in
# this script, its arguments or its output. Every step except sample-draft can be rerun.
```

- [ ] **Step 7: Run the tests to see them pass**

Run the narrow IT command. Expected: `Tests run: 6, Failures: 0, Errors: 0` for `DatabaseBootstrapIT`, including the unchanged sample-draft test.

- [ ] **Step 8: Commit**

```bash
git add infra/terraform/modules/comply-stack/db-bootstrap.sh platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
git commit -m "Add the dev-only demo-draft bootstrap step and share the subtree copy with sample-draft"
```

---

### Task 2: `demo-locators` step

**Files:**
- Modify: `infra/terraform/modules/comply-stack/db-bootstrap.sh` (header; new case before `ai-usage)`; unknown-step message)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java`

**Interfaces:**
- Consumes (from Task 1): `ALLOWED`, `unitWithBody`, `hipaaRun` with 4-entry units, `count`, `demoDraft`.

- [ ] **Step 1: Write the failing test**

Add at the end of the class:

```java
    /** Demo drafts: the read-only list of locators that fit, with each one's demo status. */
    @Test
    @Order(7)
    @Tag("RGW-OPS-01")
    void RGWOPS01_theDemoLocatorsStepListsLocatorsThatFitWithTheirDemoStatusReadOnly() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        String section = "ecfr:45/164/C/164.310";
        // The section holds 7 routed units and (c) holds 5: both too many. (a)(1) is a NOTE only: none routed.
        List<String[]> units = new ArrayList<>(List.of(unit("ecfr:45/164", null, "PART"),
                unit("ecfr:45/164/C", "ecfr:45/164", "SUBPART"), unit(section, "ecfr:45/164/C", "SECTION"),
                unit(section + "(a)", section, "REQUIREMENT"), unit(section + "(a)(1)", section + "(a)", "NOTE"),
                unitWithBody(section + "(b)", section, "APPLICABILITY",
                        "{\"heading\": \"Facility | access\\ncontrols\"}"),
                unit(section + "(c)", section, "REQUIREMENT")));
        for (int i = 1; i <= 4; i++) {
            units.add(unit(section + "(c)(" + i + ")", section + "(c)", "REQUIREMENT"));
        }
        hipaaRun(admin, "part-164", "2026-12-15T00:00:00Z", units);

        assertThat(run("demo-locators", section, Map.of()).getExitCode()).as("not allowed").isEqualTo(3);
        for (String bad : List.of("nist:ac", "ecfr:45/164;x", "ecfr:45/160", section + " x")) {
            assertThat(run("demo-locators", bad, ALLOWED).getExitCode()).as("[%s]", bad).isEqualTo(2);
        }
        long runs = count(admin, "normalization_run");
        long drafts = count(admin, "catalog_draft");

        Container.ExecResult listed = run("demo-locators", section, ALLOWED);

        assertThat(listed.getExitCode()).as(listed.getStderr()).isZero();
        List<String> expected = new ArrayList<>(List.of(
                "locator|" + section + "(a)|2|1|-|" + section + "(a)",
                "locator|" + section + "(b)|1|1|-|Facility  accesscontrols"));
        for (int i = 1; i <= 4; i++) {
            expected.add("locator|" + section + "(c)(" + i + ")|1|1|-|" + section + "(c)(" + i + ")");
        }
        assertThat(listed.getStdout().lines().filter(l -> !l.isBlank())).containsExactlyElementsOf(expected);
        assertThat(count(admin, "normalization_run")).as("read-only").isEqualTo(runs);
        assertThat(count(admin, "catalog_draft")).as("read-only").isEqualTo(drafts);

        Container.ExecResult everything = run(List.of("demo-locators"), ALLOWED);
        assertThat(everything.getExitCode()).as(everything.getStderr()).isZero();
        assertThat(everything.getStdout().lines().filter(l -> !l.isBlank()))
                .as("without a prefix: every candidate in the newest part-164 run").containsExactlyElementsOf(expected);

        UUID draft = demoDraft(section + "(a)", 2, 1);
        assertThat(run("demo-locators", section + "(a)", ALLOWED).getStdout().lines().filter(l -> !l.isBlank()))
                .containsExactly("locator|" + section + "(a)|2|1|open|" + section + "(a)");

        admin.sql("update comply.catalog_draft set state = 'PUBLISHED', version = version + 1 where draft_id = :d")
                .param("d", draft).update();
        assertThat(run("demo-locators", section + "(a)", ALLOWED).getStdout().lines().filter(l -> !l.isBlank()))
                .containsExactly("locator|" + section + "(a)|2|1|published|" + section + "(a)");
    }
```

Note: the prefix `section + "(a)"` also matches `(a)(1)`, which holds no routed unit and so is not listed.

- [ ] **Step 2: Run the test to see it fail**

Run the narrow IT command. Expected: the new test FAILS on `isEqualTo(3)` (the script prints `unknown step` and exits 2). The other six pass.

- [ ] **Step 3: Add the `demo-locators)` case**

Insert before the `  ai-usage)` line:

```sh
  demo-locators)
    require COMPLY_MIGRATOR_PASSWORD
    if [ "${COMPLY_ALLOW_SAMPLE_DRAFT:-}" != "true" ]; then
      echo "db-bootstrap: demo-locators is for dev only and needs COMPLY_ALLOW_SAMPLE_DRAFT=true" >&2
      exit 3
    fi
    prefix="${arg:-ecfr:45/164}"
    if ! printf '%s\n' "$prefix" | grep -Eqx 'ecfr:45/164[A-Za-z0-9.()/-]{0,200}'; then
      echo "db-bootstrap: demo-locators takes an optional HIPAA locator prefix (ecfr:45/164...)" >&2
      exit 2
    fi
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v prefix="$prefix" <<'SQL'
SET default_transaction_read_only = on;
WITH RECURSIVE source AS (
  SELECT r.run_id FROM comply.normalization_run r
   WHERE r.source_id = 'ecfr-title45-hipaa' AND r.status = 'SUCCEEDED' AND r.request_key NOT IN ('rgw5-sample', 'demo')
     AND EXISTS (SELECT 1 FROM comply.normalized_unit x
                  WHERE x.run_id = r.run_id AND starts_with(x.locator, :'prefix'))
   ORDER BY r.processed_at DESC, r.run_id LIMIT 1
), tree AS (
  SELECT u.locator AS root, u.run_id, u.locator, u.kind
    FROM comply.normalized_unit u JOIN source s ON s.run_id = u.run_id
   WHERE starts_with(u.locator, :'prefix')
  UNION ALL
  SELECT t.root, c.run_id, c.locator, c.kind
    FROM comply.normalized_unit c JOIN tree t ON c.run_id = t.run_id AND c.parent_locator = t.locator
), fits AS (
  SELECT root, count(*) AS units, count(*) FILTER (WHERE kind IN ('REQUIREMENT', 'APPLICABILITY')) AS routed
    FROM tree GROUP BY root
), latest_demo AS (
  SELECT DISTINCT ON (u.locator) u.locator, d.state
    FROM comply.catalog_draft d
    JOIN comply.normalization_run r ON r.run_id = d.run_id
    JOIN comply.normalized_unit u ON u.run_id = r.run_id AND u.parent_locator IS NULL
   WHERE r.source_id = 'ecfr-title45-hipaa' AND r.request_key = 'demo'
   ORDER BY u.locator, d.created_at DESC, d.draft_id
)
SELECT 'locator|' || f.root || '|' || f.units || '|' || f.routed || '|'
       || CASE WHEN l.state IS NULL OR l.state IN ('REJECTED', 'WITHDRAWN') THEN '-'
               WHEN l.state IN ('PUBLISHED', 'SUPERSEDED') THEN 'published'
               ELSE 'open' END
       || '|' || left(translate(coalesce(nullif(u.body ->> 'heading', ''), u.body ->> 'text', ''), E'|\r\n', ''), 60)
  FROM fits f
  JOIN source s ON true
  JOIN comply.normalized_unit u ON u.run_id = s.run_id AND u.locator = f.root
  LEFT JOIN latest_demo l ON l.locator = f.root
 WHERE f.routed BETWEEN 1 AND 4
 ORDER BY f.root COLLATE "C";
SQL
    ;;
```

Replace the unknown-step line with:

```sh
    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts, counts, sample-draft, demo-draft, demo-locators or ai-usage)" >&2
```

In the header comment, after the `demo-draft` entry (ending `open; each run makes a new draft.`), add:

```sh
#   demo-locators [prefix]  as comply_migrator, dev only (same flag), read-only: locators under the prefix (default
#            ecfr:45/164) whose subtree holds 1 to 4 REQUIREMENT or APPLICABILITY units, with their demo status
```

- [ ] **Step 4: Run the tests to see them pass**

Run the narrow IT command. Expected: `Tests run: 7, Failures: 0, Errors: 0`.

- [ ] **Step 5: Commit**

```bash
git add infra/terraform/modules/comply-stack/db-bootstrap.sh platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
git commit -m "Add the read-only demo-locators bootstrap step"
```

---

### Task 3: Runbook and full checks

**Files:**
- Modify: `docs/runbooks/operations.md` (insert before the line `## Custom domains`)

- [ ] **Step 1: Add the runbook section**

Insert immediately before `## Custom domains`:

```markdown
## Demo drafts

Dev only. The crawler makes a draft only when a watched document changes, so dev can have nothing to review. The
bootstrap job's `demo-draft` step makes a `DRAFT_PARSED` draft from one HIPAA unit and its descendants, on demand.
Every demo draft shares the request key `demo`, so publishing one replaces the previous demo run in the live catalog
(spec `docs/superpowers/specs/2026-12-22-demo-draft-design.md`). Both steps need `COMPLY_ALLOW_SAMPLE_DRAFT=true`,
which only dev sets. Each run needs the user's approval.

1. **Pick a locator.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT
   --args='demo-locators,ecfr:45/164/C' --wait`, then read the execution's log. Each line is
   `locator|<locator>|<units>|<routed>|<demo status>|<heading>`, and every locator listed holds 1 to 4 `REQUIREMENT`
   or `APPLICABILITY` units. Demo status `open` means a demo draft for it is waiting, `published` that the newest one
   was published, and `-` that none is open. No lines means no crawler run holds a unit under the prefix.
2. **Make the draft.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT
   --args='demo-draft,<locator>' --wait`. Keep the single quotes: HIPAA locators hold parentheses, which zsh would read
   as a glob. The log line `demo|<draftId>|DRAFT_PARSED|<units>|<routed>|<locator>` names the draft. The step refuses
   a locator whose demo draft is still open.
3. **AI proposals (optional).** With AI on in dev, `python3 -I ops/rgw5/ai_run.py <config> <draftId>` stages
   proposals for review, as in "RGW-5: comply-web and the dev AI run". Without it, the draft goes straight to
   validate.
4. **Review and publish** as for any draft. Publish demo drafts in the order they were made: once a newer demo draft
   is published, an older one can no longer be published, though it can still be rejected.

Demo drafts stay in the database; they cannot be deleted.

```

- [ ] **Step 2: Run the full Maven build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml verify`
Expected: `BUILD SUCCESS`; `DatabaseBootstrapIT` 7 tests, 0 failures; the traceability check (including `InfraPolicyTest`) 0 failures.

- [ ] **Step 3: Terraform format and validate, offline, in a scratch copy**

```bash
terraform fmt -recursive -check infra/terraform
S=$(mktemp -d); cp -R infra/terraform "$S/"
for e in dev prod; do
  terraform -chdir="$S/terraform/env/$e" init -backend=false -input=false >/dev/null && terraform -chdir="$S/terraform/env/$e" validate
done
rm -rf "$S"
```

Expected: `fmt` prints nothing (exit 0); `Success! The configuration is valid.` twice.

- [ ] **Step 4: Commit**

```bash
git add docs/runbooks/operations.md
git commit -m "Document making demo drafts in the operations runbook"
```

---

## After the plan (each step needs the user's approval; not part of execution)

1. Push `demo-draft` and open a PR into `platform`.
2. After merge and green CI: dev plan with `-target=module.stack.module.bootstrap_job` and current image digests in dev tfvars; the plan must change only the bootstrap job's script; apply.
3. `demo-locators,ecfr:45/164/C`, then one `demo-draft,<locator>` run, leaving one draft waiting for review.
