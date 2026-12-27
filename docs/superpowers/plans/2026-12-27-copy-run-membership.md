# Copy-run catalog membership (RKG-0b) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A copy run (request key `rgw5-sample` or `demo`) may sit in a catalog version beside the crawler run only while
its text matches the crawler's. The crawler unit is canonical. A stale copy draft is refused, and any other stale copy
member is dropped and audited.

**Architecture:** A pure `MembershipCheck` in comply-core reduces a catalog's units. `CarryForwardPlan` calls it for the
old and new catalogs, so validation, the carry-forward view and publication see one answer.
`PublicationService` takes the plan's `droppedCopyRuns()` out of the next membership and audits each one. The adapters
flag copy units, read the crawler unit first, and stop the look-back from returning a rule whose locator already has a
rule in the current ruleset. db-bootstrap's `carry-precheck` reports same and stale copies separately.

**Tech Stack:** Java 21, Spring Boot 3.5.16 multi-module Maven (`platform/`), PostgreSQL 16 via Testcontainers, Flyway
(V15 is edited in place; it has not run on any deployed database), bash + psql (`db-bootstrap.sh`).

**Spec:** `docs/superpowers/specs/2026-12-27-copy-run-membership-design.md` (approved 2026-12-27; §8 lists the
amendments this plan makes).

## Global Constraints

- Branch `rkg-0b-copy-membership` in worktree `/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/rkg-0`. Never push. Never touch `main`. No GCP or deployed-database action.
- Commit messages carry no Co-Authored-By or "Generated with" trailers.
- Copy request keys are exactly `rgw5-sample` and `demo`, in that order, defined once in `CopyRun.REQUEST_KEYS`.
- Finding code `STALE_COPY` is appended last to `FindingCode` and to the V15 `review_decision_findings_known` array.
- Audit action for a dropped copy run: `catalog.copy_dropped`, target_type `run`, target_ref = run id, target_version = new catalog version id, outcome `SUCCEEDED`.
- Precheck line formats: `dup-locator|<locator>|<distinct crawler bodies>`, `same-copy|<run>|<locator>`, `stale-copy|<run>|<locator>`, `summary|dup-rule|N|dropped|N|dup-locator|N|same-copy|N|stale-copy|N`. Deploy only when dup-rule and dup-locator are 0.
- New requirement IDs are RKG-12…RKG-15, phase `RKG-0`, quote `(session decision)`, spec § `RKG`, verification `T`.
- Test method names follow `RKGnn_camelCaseSentence` with `@Tag("RKG-nn")`; test classes carry `@Implements({...})`.
- Commands run from `platform/`: `./mvnw -q -pl <module> -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false` for unit tests. For ITs, use `./mvnw -q -pl comply-adapters -am verify -Dit.test=<Class> -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`. If a command shape fails, read `platform/pom.xml` for the failsafe and surefire setup and adapt it, without changing the pom.

---

## File structure

| File | Change | Responsibility |
|---|---|---|
| `platform/comply-core/.../review/domain/CopyRun.java` | create | the copy request keys |
| `platform/comply-core/.../review/domain/CatalogUnit.java` | modify | `boolean copy` component |
| `platform/comply-core/.../review/domain/FindingCode.java` | modify | `STALE_COPY` |
| `platform/comply-core/.../review/domain/MembershipCheck.java` | create | reduce a catalog's units; stale citations |
| `platform/comply-core/.../review/domain/CarryForwardPlan.java` | modify | use MembershipCheck; canonical index; own-unit view; `droppedCopyRuns` |
| `platform/comply-core/.../review/application/PublicationService.java` | modify | drop and audit copy runs |
| `platform/comply-adapters/src/main/resources/db/migration/V15__rule_carry_forward.sql` | modify | `STALE_COPY` in the findings list |
| `platform/comply-adapters/src/main/resources/db/rollback/R15__rule_carry_forward.sql` | modify | `STALE_COPY` in the validate check |
| `platform/comply-adapters/.../adapters/jdbc/CarryForwardData.java` | modify | copy flag; look-back filter |
| `platform/comply-adapters/.../adapters/jdbc/JdbcPublishedRulesetReader.java` | modify | crawler body first |
| `platform/comply-adapters/src/test/.../adapters/evals/ScenarioWorld.java` | modify | `copyRun`, `copy` op, public `runId` |
| `infra/terraform/modules/comply-stack/db-bootstrap.sh` | modify | precheck copy lines |
| `evals/regulatory-intelligence/...` | modify | 3 cases, `copy` op, manifest |
| `docs/runbooks/carry-forward.md`, `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` | modify | runbook; register rows |

`...` is `src/main/java/io/github/mjh5153/comply` (tests: `src/test/java/io/github/mjh5153/comply`).

---

### Task 1: Copy keys, the copy flag, `STALE_COPY` and the register rows

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/CopyRun.java`
- Create: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/CopyRunTest.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/CopyRunKeysScriptTest.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/CatalogUnit.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/FindingCode.java`
- Modify: `platform/comply-adapters/src/main/resources/db/migration/V15__rule_carry_forward.sql:128-132`
- Modify: `platform/comply-adapters/src/main/resources/db/rollback/R15__rule_carry_forward.sql:7,49`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/CarryForwardMigrationIT.java:60-68`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java` (new method)
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md:1625` (rows after RKG-11)

**Interfaces:**
- Produces: `CopyRun.REQUEST_KEYS : List<String>`, `CopyRun.isCopy(String) : boolean`;
  `CatalogUnit(String locator, UUID runId, ContentHash bodyHash, boolean copy)` plus the existing 3-argument constructor
  (copy = false); `FindingCode.STALE_COPY`.

- [ ] **Step 1: Write the failing tests**

`CopyRunTest.java`:

```java
package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-12"})
class CopyRunTest {
    @Test
    @Tag("RKG-12")
    void RKG12_onlyTheSampleAndDemoRequestKeysAreCopies() {
        assertThat(CopyRun.REQUEST_KEYS).containsExactly("rgw5-sample", "demo");
        assertThat(CopyRun.isCopy("rgw5-sample")).isTrue();
        assertThat(CopyRun.isCopy("demo")).isTrue();
        assertThat(CopyRun.isCopy("part-164")).isFalse();
        assertThat(CopyRun.isCopy("demo-2")).isFalse();
    }

    @Test
    @Tag("RKG-12")
    void RKG12_aCatalogUnitIsACrawlerUnitUnlessMarked() {
        ContentHash h = ContentHash.of(new byte[] {1});
        UUID run = UUID.randomUUID();
        assertThat(new CatalogUnit("a/1", run, h).copy()).isFalse();
        assertThat(new CatalogUnit("a/1", run, h, true).copy()).isTrue();
    }
}
```

`CopyRunKeysScriptTest.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CopyRun;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** db-bootstrap.sh names the copy request keys in SQL; every such list must equal CopyRun's. */
@Implements({"RKG-15"})
class CopyRunKeysScriptTest {
    static final Path SCRIPT = Path.of("../../infra/terraform/modules/comply-stack/db-bootstrap.sh");
    static final Pattern KEY_LIST = Pattern.compile("(?i)request_key\\s+(?:NOT\\s+)?IN\\s*\\(([^)]*)\\)");

    @Test
    @Tag("RKG-15")
    void RKG15_everyRequestKeyListInTheBootstrapScriptEqualsTheCopyKeys() throws Exception {
        String script = Files.readString(SCRIPT, StandardCharsets.UTF_8);
        Matcher m = KEY_LIST.matcher(script);
        List<List<String>> lists = new ArrayList<>();
        while (m.find()) {
            lists.add(Arrays.stream(m.group(1).split(","))
                    .map(s -> s.trim().replaceAll("^'|'$", "")).toList());
        }
        assertThat(lists).as("request_key IN lists in db-bootstrap.sh").hasSizeGreaterThanOrEqualTo(2)
                .allSatisfy(l -> assertThat(l).containsExactlyElementsOf(CopyRun.REQUEST_KEYS));
    }
}
```

(Task 6 adds a third list and raises the bound to 3.)

In `CarryForwardMigrationIT`, replace the method at lines 60-68 with:

```java
    @Test
    @Tag("RKG-06")
    @Tag("RKG-13")
    void RKG06_RKG13_reviewDecisionAcceptsTheNewFindingCodes() {
        String def = DB.admin().sql("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conrelid = 'comply.review_decision'::regclass and conname = 'review_decision_findings_known'""")
                .query(String.class).single();
        assertThat(def).contains("CARRY_DECISION_MISSING").contains("RULE_UNIT_AMBIGUOUS").contains("STALE_COPY");
    }
```

Add `"RKG-13"` to that class's `@Implements`.

In `MigrationRollbackIT`, add this method after `AC17_r15SucceedsAfterValidationsRecordedTheV15FindingCodes`:

```java
    /** R15 treats STALE_COPY as a V15 code: a stored row holding only it keeps the V14 list NOT VALID. */
    @Test
    @Tag("AC-17")
    void AC17_r15LeavesTheV14ListNotValidWhenOnlyStaleCopyWasRecorded() throws Exception {
        Login login = scratchDatabase("rb_stale_copy");
        migrate(login, LATEST);
        JdbcClient su = JdbcClient.create(
                new Login(login.url(), DB.superuser().username(), DB.superuser().password()).dataSource());
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    processed_at)
                values (:run, 'nist-sp-800-53-r5', 'rb-stale-copy', :hash, 'oscal-catalog-json', 1, 'canonical/1',
                    :hash, 'SUCCEEDED', null, 1, now())""")
                .param("run", run).param("hash", "sha256:" + "2".repeat(64)).update();
        su.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", run).update();
        su.sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (gen_random_uuid(), :d, 'VALIDATE', 'FAILED', 'reviewer', 'CATALOG_REVIEWER', now(),
                    array['STALE_COPY'])""")
                .param("d", draft).update();

        rollBack(login, LATEST);
        assertThat(constraintValidated(su)).as("V14 findings list after R15").isFalse();

        migrate(login, LATEST);
        assertThat(constraintValidated(su)).as("V15 findings list after forward again").isTrue();
    }
```

- [ ] **Step 2: Run the tests and confirm they fail**

Run: `./mvnw -q -pl comply-core -am test -Dtest=CopyRunTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, because `CopyRun` and the 4-argument `CatalogUnit` don't exist yet.

- [ ] **Step 3: Implement**

`CopyRun.java`:

```java
package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/**
 * Copy runs (RKG-0b): db-bootstrap's sample-draft and demo-draft steps copy a citation subtree verbatim from the newest
 * crawler run into a run with one of these request keys. Every other run is a crawler run. db-bootstrap.sh lists the
 * same keys; CopyRunKeysScriptTest keeps the two in step.
 */
@Implements({"RKG-12"})
public final class CopyRun {
    /** In the order db-bootstrap.sh lists them. */
    public static final List<String> REQUEST_KEYS = List.of("rgw5-sample", "demo");

    private CopyRun() {
    }

    public static boolean isCopy(String requestKey) {
        return REQUEST_KEYS.contains(requestKey);
    }
}
```

`CatalogUnit.java` (whole file):

```java
package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/**
 * One unit of a catalog as carry-forward compares it: identity and a semantic body hash, never text. {@code copy}
 * marks a unit of a copy run (CopyRun); the crawler unit of the same text is canonical.
 */
@Implements({"RKG-02", "RKG-12"})
public record CatalogUnit(String locator, UUID runId, ContentHash bodyHash, boolean copy) {
    public CatalogUnit {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(bodyHash, "bodyHash");
    }

    /** A crawler unit. */
    public CatalogUnit(String locator, UUID runId, ContentHash bodyHash) {
        this(locator, runId, bodyHash, false);
    }
}
```

`FindingCode.java`: append `STALE_COPY` after `RULE_UNIT_AMBIGUOUS` (with a comma after `RULE_UNIT_AMBIGUOUS`). Add
`"RKG-13"` to its `@Implements`.

`V15__rule_carry_forward.sql`, the `review_decision_findings_known` constraint near line 130: change
`'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS']::text[]);` to
`'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY']::text[]);`.

`R15__rule_carry_forward.sql`:
- line 7: change the comment to `-- Validations recorded under V15 may hold CARRY_DECISION_MISSING, RULE_UNIT_AMBIGUOUS or STALE_COPY; see the end of the script.`
- line 49: change `WHERE findings && ARRAY['CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS']::text[]) THEN` to `WHERE findings && ARRAY['CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY']::text[]) THEN`.

Register (`docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`): after the `| RKG-11 |` row,
add:

```
| RKG-12 | RKG-0 | (session decision) | RKG | T | PLANNED |
| RKG-13 | RKG-0 | (session decision) | RKG | T | PLANNED |
| RKG-14 | RKG-0 | (session decision) | RKG | T | PLANNED |
| RKG-15 | RKG-0 | (session decision) | RKG | T | PLANNED |
```

- [ ] **Step 4: Run the tests and confirm they pass**

Run: `./mvnw -q -pl comply-core -am test -Dtest='CopyRunTest' -Dsurefire.failIfNoSpecifiedTests=false`
Run: `./mvnw -q -pl comply-adapters -am test -Dtest=CopyRunKeysScriptTest -Dsurefire.failIfNoSpecifiedTests=false`
Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test='CarryForwardMigrationIT,MigrationRollbackIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: all pass. MigrationRollbackIT compares the schema snapshot after R15 with a fresh V14, and V15 with a fresh
V15, so it also proves the edited V15/R15 are consistent.

- [ ] **Step 5: Commit**

```bash
git add -A platform/comply-core platform/comply-adapters docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Add copy request keys, the copy unit flag and the STALE_COPY finding code"
```

---

### Task 2: `MembershipCheck`

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/MembershipCheck.java`
- Create: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/MembershipCheckTest.java`

**Interfaces:**
- Consumes: `CatalogUnit.copy()` (Task 1).
- Produces:
  - `MembershipCheck.check(List<CatalogUnit> units, UUID draftRunId) : MembershipCheck.Result`. `draftRunId` may be
    null, which means nothing is refused and every stale copy is dropped.
  - `MembershipCheck.Result(List<CatalogUnit> units, List<UUID> droppedCopyRuns, List<StaleCitation> staleCitations)`
    with `boolean refused()`.
  - `MembershipCheck.StaleCitation(UUID runId, String locator, ContentHash copyHash, ContentHash crawlerHash)`, where
    `crawlerHash` is null when the crawler lacks the locator.

Rules:
- A copy run is stale when any of its units has no crawler unit with the same locator and hash.
- A stale copy run that is the draft's own run is refused: its stale citations are listed, sorted by locator.
- Any other stale copy run is dropped: listed in `droppedCopyRuns` in ascending UUID order.
- `units` is the input minus every unit of a refused or dropped run, in input order.
- Crawler units are never removed.

- [ ] **Step 1: Write the failing test**

```java
package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-12", "RKG-13", "RKG-14"})
class MembershipCheckTest {
    static final UUID CRAWLER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    static final UUID COPY_1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    static final UUID COPY_2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    static ContentHash h(String s) {
        return ContentHash.of(s.getBytes(StandardCharsets.UTF_8));
    }

    static CatalogUnit crawler(String locator, String body) {
        return new CatalogUnit(locator, CRAWLER, h(body));
    }

    static CatalogUnit copy(UUID run, String locator, String body) {
        return new CatalogUnit(locator, run, h(body), true);
    }

    @Test
    @Tag("RKG-12")
    void RKG12_aCopyIdenticalToTheCrawlerStays() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1"), crawler("x/2", "x2"), copy(COPY_1, "x/1", "x1"));

        MembershipCheck.Result r = MembershipCheck.check(units, CRAWLER);

        assertThat(r.refused()).isFalse();
        assertThat(r.droppedCopyRuns()).isEmpty();
        assertThat(r.units()).containsExactlyElementsOf(units);
    }

    @Test
    @Tag("RKG-12")
    void RKG12_aCrawlerOnlyCatalogIsUnchanged() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1"), new CatalogUnit("x/1", COPY_1, h("other")));

        MembershipCheck.Result r = MembershipCheck.check(units, null);

        assertThat(r.units()).containsExactlyElementsOf(units);
        assertThat(r.droppedCopyRuns()).isEmpty();
    }

    @Test
    @Tag("RKG-13")
    void RKG13_theDraftsOwnStaleCopyIsRefusedWithEachStaleCitation() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1-new"), copy(COPY_1, "x/2", "x2"),
                copy(COPY_1, "x/1", "x1"));

        MembershipCheck.Result r = MembershipCheck.check(units, COPY_1);

        assertThat(r.refused()).isTrue();
        assertThat(r.staleCitations()).containsExactly(
                new MembershipCheck.StaleCitation(COPY_1, "x/1", h("x1"), h("x1-new")),
                new MembershipCheck.StaleCitation(COPY_1, "x/2", h("x2"), null));
        assertThat(r.droppedCopyRuns()).isEmpty();
        assertThat(r.units()).containsExactly(crawler("x/1", "x1-new"));
    }

    @Test
    @Tag("RKG-14")
    void RKG14_anotherStaleCopyIsDroppedInRunIdOrder() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1-new"), copy(COPY_2, "x/1", "x1"),
                copy(COPY_1, "x/1", "x1"), crawler("x/3", "x3"));

        MembershipCheck.Result r = MembershipCheck.check(units, CRAWLER);

        assertThat(r.refused()).isFalse();
        assertThat(r.droppedCopyRuns()).containsExactly(COPY_1, COPY_2);
        assertThat(r.units()).containsExactly(crawler("x/1", "x1-new"), crawler("x/3", "x3"));
    }

    @Test
    @Tag("RKG-14")
    void RKG14_withNoDraftRunEveryStaleCopyIsDropped() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1"), copy(COPY_1, "x/9", "x9"));

        MembershipCheck.Result r = MembershipCheck.check(units, null);

        assertThat(r.refused()).isFalse();
        assertThat(r.droppedCopyRuns()).containsExactly(COPY_1);
        assertThat(r.units()).containsExactly(crawler("x/1", "x1"));
    }
}
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `./mvnw -q -pl comply-core -am test -Dtest=MembershipCheckTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, because `MembershipCheck` doesn't exist yet.

- [ ] **Step 3: Implement**

```java
package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * RKG-0b: a copy run may stay in a catalog only while every unit it holds matches, by body hash, a crawler unit of the
 * same locator in that catalog. The draft's own stale copy is refused; any other stale copy is dropped. Pure.
 */
@Implements({"RKG-12", "RKG-13", "RKG-14"})
public final class MembershipCheck {
    private MembershipCheck() {
    }

    /** A copy unit with no matching crawler text; {@code crawlerHash} is null when the crawler lacks the locator. */
    public record StaleCitation(UUID runId, String locator, ContentHash copyHash, ContentHash crawlerHash) {
    }

    public record Result(List<CatalogUnit> units, List<UUID> droppedCopyRuns, List<StaleCitation> staleCitations) {
        public Result {
            units = List.copyOf(units);
            droppedCopyRuns = List.copyOf(droppedCopyRuns);
            staleCitations = List.copyOf(staleCitations);
        }

        public boolean refused() {
            return !staleCitations.isEmpty();
        }
    }

    /** {@code draftRunId} null: nothing is refused and every stale copy is dropped (the old catalog's view). */
    public static Result check(List<CatalogUnit> units, UUID draftRunId) {
        Map<String, List<ContentHash>> crawler = new HashMap<>();
        Map<UUID, List<CatalogUnit>> copies = new TreeMap<>();
        for (CatalogUnit u : units) {
            if (u.copy()) {
                copies.computeIfAbsent(u.runId(), k -> new ArrayList<>()).add(u);
            } else {
                crawler.computeIfAbsent(u.locator(), k -> new ArrayList<>()).add(u.bodyHash());
            }
        }
        Set<UUID> excluded = new HashSet<>();
        List<UUID> dropped = new ArrayList<>();
        List<StaleCitation> refused = new ArrayList<>();
        for (Map.Entry<UUID, List<CatalogUnit>> e : copies.entrySet()) {
            List<StaleCitation> stale = new ArrayList<>();
            for (CatalogUnit u : e.getValue()) {
                List<ContentHash> hashes = crawler.getOrDefault(u.locator(), List.of());
                if (!hashes.contains(u.bodyHash())) {
                    stale.add(new StaleCitation(e.getKey(), u.locator(), u.bodyHash(),
                            hashes.isEmpty() ? null : hashes.get(0)));
                }
            }
            if (stale.isEmpty()) {
                continue;
            }
            excluded.add(e.getKey());
            if (e.getKey().equals(draftRunId)) {
                refused.addAll(stale);
            } else {
                dropped.add(e.getKey());
            }
        }
        refused.sort(Comparator.comparing(StaleCitation::locator));
        List<CatalogUnit> kept = units.stream().filter(u -> !excluded.contains(u.runId())).toList();
        return new Result(kept, dropped, refused);
    }
}
```

- [ ] **Step 4: Run it and confirm it passes**

Run: `./mvnw -q -pl comply-core -am test -Dtest=MembershipCheckTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: 5 tests pass.

- [ ] **Step 5: Commit**

```bash
git add platform/comply-core
git commit -m "Add MembershipCheck: copy runs stay only while they match the crawler text"
```

---

### Task 3: `CarryForwardPlan` uses the canonical catalogs

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/CarryForwardPlan.java`
- Modify: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/CarryForwardPlanTest.java`

**Interfaces:**
- Consumes: `MembershipCheck.check`, `Result.units()/droppedCopyRuns()/refused()` (Task 2), `CatalogUnit.copy()`,
  `FindingCode.STALE_COPY` (Task 1).
- Produces: the record gains a fifth component `List<UUID> droppedCopyRuns` (after `findings`), immutable. Only `of`
  constructs it.

Behaviour:
1. The old catalog's canonical view is `index(MembershipCheck.check(in.oldCatalog(), null).units())`. Stale copies
   leave it silently.
2. The new catalog is `MembershipCheck.check(in.newCatalog(), in.newRunId())`. If it is refused, add `STALE_COPY`.
   Index its `units()`.
3. `index`: on a second unit for a locator:
   - different hash: `DUPLICATE_CITATION`;
   - same hash: keep the crawler unit (replace the indexed unit only when it is a copy and the new one is not);
     no finding.
4. For each base rule, compare against an old view in which the rule's own unit locator holds the unit from the rule's
   own run (`r.runId()`), if that run holds the locator with a different hash from the canonical one. Supporting
   locators use the canonical view. Use this view for `same(...)` and `baseHash(...)`.
5. `droppedCopyRuns` = the new catalog check's `droppedCopyRuns()`.

- [ ] **Step 1: Write the failing tests**

In `CarryForwardPlanTest`:
- Replace `RKG05_aDuplicateLocatorAcrossRunsIsADuplicateCitation` with the two tests below.
- Add the copy helper and the other tests. Add `"RKG-12", "RKG-13", "RKG-14"` to the class `@Implements`.

```java
    static final UUID COPY = UUID.fromString("00000000-0000-0000-0000-0000000000c0");

    static CatalogUnit copyUnit(String locator, UUID run, String body) {
        return new CatalogUnit(locator, run, h(body), true);
    }

    @Test
    @Tag("RKG-05")
    void RKG05_aLocatorWithDifferentTextInTwoRunsIsADuplicateCitation() {
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1"), unit("a/1", RUN_B, "a1-other"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, List.of(), fresh, List.of(),
                List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.DUPLICATE_CITATION);
    }

    @Test
    @Tag("RKG-12")
    void RKG12_anIdenticalCopyIsNoDuplicateAndRulesBindToTheCrawlerUnit() {
        // The copy is listed first, as a run-id order could list it; the crawler unit still wins.
        List<CatalogUnit> old = List.of(copyUnit("a/1", COPY, "a1"), unit("a/1", OLD_A, "a1"));
        List<CatalogUnit> fresh = List.of(copyUnit("a/1", COPY, "a1"), unit("a/1", NEW_A, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh,
                List.of(rule("a/1", COPY, "a/1")), List.of(), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.droppedCopyRuns()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.CARRIED_IDENTICAL);
            assertThat(r.runId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-13")
    void RKG13_publishingAStaleCopyDraftIsAStaleCopyFinding() {
        List<CatalogUnit> fresh = List.of(unit("a/1", OLD_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(COPY, List.of(unit("a/1", OLD_A, "a1-new")),
                fresh, List.of(), List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.STALE_COPY);
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aStaleCopyIsDroppedAndItsRuleNeedsADecisionAgainstItsOwnText() {
        // The copy's a/1 text "a1" no longer matches the crawler's: the copy leaves both catalogs' canonical view,
        // and the copy's rule compares its own old text with the new crawler text, so a decision is required.
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh,
                List.of(rule("a/1", COPY, "a/1")), List.of(), List.of()));

        assertThat(plan.droppedCopyRuns()).containsExactly(COPY);
        assertThat(plan.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.kind()).isEqualTo(ChangeKind.UNIT_CHANGED);
            assertThat(u.targetRunId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aKeptRuleOfADroppedCopyIsCarriedOntoTheCrawlerRun() {
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        BaseRule base = rule("a/1", COPY, "a/1");
        CarryForwardInputs first = new CarryForwardInputs(NEW_A, old, fresh, List.of(base), List.of(), List.of());
        CarryUnit pending = CarryForwardPlan.of(first).pending().get(0);
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh, List.of(base), List.of(),
                List.of(decision(pending, CarryChoice.KEEP, Instant.parse("2026-12-27T00:00:00Z")))));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.CARRIED_BY_DECISION);
            assertThat(r.runId()).isEqualTo(NEW_A);
        });
    }
```

Before writing these, check the `CarryUnit` accessor names (`kind()`, `targetRunId()`) in
`platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/CarryUnit.java`. If they differ, use the
real names in the tests; don't rename the record's components.

- [ ] **Step 2: Run them and confirm they fail**

Run: `./mvnw -q -pl comply-core -am test -Dtest=CarryForwardPlanTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, because `droppedCopyRuns()` doesn't exist yet.

- [ ] **Step 3: Implement**

In `CarryForwardPlan.java`:

Record header and compact constructor:

```java
public record CarryForwardPlan(List<PlannedRule> rules, List<CarryUnit> decisionUnits, CarryCounts counts,
                               List<FindingCode> findings, List<UUID> droppedCopyRuns) {
    private static final String MISSING = "-";

    public CarryForwardPlan {
        rules = List.copyOf(rules);
        decisionUnits = List.copyOf(decisionUnits);
        findings = List.copyOf(findings);
        droppedCopyRuns = List.copyOf(droppedCopyRuns);
    }
```

Replace the first three lines of `of` (`EnumSet<FindingCode> findings = …`, `Map<String, CatalogUnit> oldCatalog = …`,
`Map<String, CatalogUnit> newCatalog = …`) with:

```java
        EnumSet<FindingCode> findings = EnumSet.noneOf(FindingCode.class);
        // RKG-0b: stale copies leave the old catalog's canonical view silently; a base rule still compares the text of
        // its own run's unit (ownView). The draft's own stale copy refuses the plan; other stale copies are dropped.
        Map<UUID, Map<String, CatalogUnit>> oldByRun = byRun(in.oldCatalog());
        Map<String, CatalogUnit> oldCatalog = index(MembershipCheck.check(in.oldCatalog(), null).units(), findings);
        MembershipCheck.Result membership = MembershipCheck.check(in.newCatalog(), in.newRunId());
        if (membership.refused()) {
            findings.add(FindingCode.STALE_COPY);
        }
        Map<String, CatalogUnit> newCatalog = index(membership.units(), findings);
```

In the base-rule loop, from `List<String> changed = new ArrayList<>();` up to the `ContentHash hash = …` line, use
`old` in place of `oldCatalog`:

```java
            Map<String, CatalogUnit> old = ownView(r, oldCatalog, oldByRun);
            List<String> changed = new ArrayList<>();
            if (!same(locator, old, newCatalog)) {
                changed.add(locator);
            }
            r.supportingLocators().stream().distinct().sorted()
                    .filter(s -> !s.equals(locator) && !same(s, old, newCatalog)).forEach(changed::add);
            if (changed.isEmpty()) {
                rules.add(carried(r, target, RuleOrigin.CARRIED_IDENTICAL));
                carriedIdentical++;
                continue;
            }
            ChangeKind kind = changed.contains(locator) ? ChangeKind.UNIT_CHANGED : ChangeKind.SUPPORT_CHANGED;
            ContentHash hash = baseHash(r, old, newCatalog);
```

The return statement:

```java
        return new CarryForwardPlan(rules, units,
                new CarryCounts(accepted, carriedIdentical, carriedByDecision, retired, removed), List.copyOf(findings),
                membership.droppedCopyRuns());
```

Replace `index` and add `byRun` and `ownView`:

```java
    /** One unit per locator. Same text twice: the crawler unit is kept. Different text: DUPLICATE_CITATION. */
    private static Map<String, CatalogUnit> index(List<CatalogUnit> units, EnumSet<FindingCode> findings) {
        Map<String, CatalogUnit> byLocator = new LinkedHashMap<>();
        for (CatalogUnit u : units) {
            CatalogUnit prior = byLocator.get(u.locator());
            if (prior == null) {
                byLocator.put(u.locator(), u);
            } else if (!prior.bodyHash().equals(u.bodyHash())) {
                findings.add(FindingCode.DUPLICATE_CITATION);
            } else if (prior.copy() && !u.copy()) {
                byLocator.put(u.locator(), u);
            }
        }
        return byLocator;
    }

    private static Map<UUID, Map<String, CatalogUnit>> byRun(List<CatalogUnit> units) {
        Map<UUID, Map<String, CatalogUnit>> byRun = new HashMap<>();
        units.forEach(u -> byRun.computeIfAbsent(u.runId(), k -> new HashMap<>()).putIfAbsent(u.locator(), u));
        return byRun;
    }

    /** The canonical old catalog, with the rule's own unit taken from the rule's own run when its text differs. */
    private static Map<String, CatalogUnit> ownView(BaseRule r, Map<String, CatalogUnit> canonical,
                                                    Map<UUID, Map<String, CatalogUnit>> byRun) {
        CatalogUnit own = byRun.getOrDefault(r.runId(), Map.of()).get(r.unitLocator());
        CatalogUnit shown = canonical.get(r.unitLocator());
        if (own == null || (shown != null && shown.bodyHash().equals(own.bodyHash()))) {
            return canonical;
        }
        Map<String, CatalogUnit> view = new HashMap<>(canonical);
        view.put(r.unitLocator(), own);
        return view;
    }
```

Add `import java.util.UUID;`. Add `"RKG-12", "RKG-13", "RKG-14"` to the class `@Implements`. Update the class Javadoc
with one sentence: "RKG-0b: both catalogs pass MembershipCheck first; the crawler unit is canonical."

- [ ] **Step 4: Run the core module tests**

Run: `./mvnw -q -pl comply-core -am test`
Expected: all pass. That includes `ReviewServiceTest`, `PublicationServiceTest` and `CarryForwardServiceTest`, whose
3-argument `CatalogUnit`s are crawler units.

- [ ] **Step 5: Commit**

```bash
git add platform/comply-core
git commit -m "Carry forward over canonical catalogs: identical copies coexist, stale copies refuse or drop"
```

---

### Task 4: Publication drops and audits stale copy members

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/PublicationService.java`
- Modify: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/PublicationServiceTest.java`

**Interfaces:**
- Consumes: `CarryForwardPlan.droppedCopyRuns()` (Task 3).
- Produces: `PublicationService.COPY_DROPPED_ACTION = "catalog.copy_dropped"` and
  `PublicationService.COPY_DROPPED_TARGET = "run"` (package-private constants, like `AUDIT_ACTION`).

- [ ] **Step 1: Write the failing test**

Add to `PublicationServiceTest` (and `"RKG-14"` to its `@Implements`):

```java
    @Test
    @Tag("RKG-14")
    void RKG14_publicationDropsAStaleCopyMemberAndAuditsIt() {
        MemberRun copy = ReviewFakes.run("hipaa-45-cfr", "demo", 'c');
        publication.publish(approved(copy), publisher);
        MemberRun crawler = ReviewFakes.run("hipaa-45-cfr", "part-164", 'd');
        store.carry = new CarryForwardInputs(crawler.runId(), List.of(),
                List.of(new CatalogUnit("a/1", copy.runId(), ContentHash.of(new byte[] {1}), true),
                        new CatalogUnit("a/1", crawler.runId(), ContentHash.of(new byte[] {2}))),
                List.of(), List.of(), List.of());
        UUID draft = approved(crawler);

        ReviewResult result = publication.publish(draft, publisher);

        assertThat(result.state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(store.catalogs.get(0).memberRunIds()).as("history keeps the copy").containsExactly(copy.runId());
        assertThat(store.catalogs.get(1).memberRunIds()).containsExactly(crawler.runId());
        assertThat(store.audits).filteredOn(a -> a.action().equals("catalog.copy_dropped")).singleElement()
                .satisfies(a -> {
                    assertThat(a.targetType()).isEqualTo("run");
                    assertThat(a.targetRef()).isEqualTo(copy.runId().toString());
                    assertThat(a.targetVersion()).isEqualTo(store.catalogs.get(1).id().value());
                    assertThat(a.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
                    assertThat(a.scope()).isEqualTo(Scope.sharedCatalog());
                });
    }
```

- [ ] **Step 2: Run it and confirm it fails**

Run: `./mvnw -q -pl comply-core -am test -Dtest=PublicationServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. The second catalog still lists the copy run, and there is no `catalog.copy_dropped` event.

- [ ] **Step 3: Implement**

In `PublicationService`:

```java
    static final String COPY_DROPPED_ACTION = "catalog.copy_dropped";
    static final String COPY_DROPPED_TARGET = "run";
```

Replace the `CatalogVersion catalog = new CatalogVersion(…)` statement with:

```java
        // RKG-0b: a stale copy member (not this draft's run; that would be STALE_COPY above) leaves the new version.
        List<UUID> members = CatalogMembership.next(current, run.run()).stream()
                .filter(id -> !plan.droppedCopyRuns().contains(id)).toList();
        CatalogVersion catalog = new CatalogVersion(CatalogVersionId.on(day, tx.nextCatalogSequence(day)), draftId,
                pointer.catalogVersionId(), members, actor.subjectRef(), at, Scope.sharedCatalog());
```

Right after the existing `tx.audit(new AuditEvent(… AUDIT_ACTION …))` statement, add:

```java
        for (UUID dropped : plan.droppedCopyRuns()) {
            tx.audit(new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), COPY_DROPPED_ACTION,
                    COPY_DROPPED_TARGET, dropped.toString(), catalog.id().value(), AuditOutcome.SUCCEEDED, now, null));
        }
```

Add `"RKG-14"` to the class `@Implements`. Add one sentence to the Javadoc: "A stale copy member is dropped from the new
version, with one catalog.copy_dropped audit event each (RKG-0b)."

- [ ] **Step 4: Run the core tests**

Run: `./mvnw -q -pl comply-core -am test`
Expected: all pass.

- [ ] **Step 5: Commit**

```bash
git add platform/comply-core
git commit -m "Drop stale copy members at publication and audit each one"
```

---

### Task 5: Adapters: copy flag, crawler-first reader, look-back filter, ITs

**Files:**
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/CarryForwardData.java` (`units`, `baseRules`)
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcPublishedRulesetReader.java:96-110`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals/ScenarioWorld.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcCopyRunPublicationIT.java`

**Interfaces:**
- Consumes: `CopyRun.REQUEST_KEYS`, `CatalogUnit(…, boolean copy)` (Task 1); publication behaviour (Tasks 3–4).
- Produces:
  - `ScenarioWorld.copyRun(String draftName, String copyKey, String fromDraft, String scenarioRoot)`;
  - `ScenarioWorld.runId(String draft)` becomes `public`;
  - the eval op `copy` with fields `draft`, `request` (the copy key), `from` (source draft) and `root` (scenario
    locator), used by Task 7.

- [ ] **Step 1: Add `copyRun` to ScenarioWorld**

Make `UUID runId(String draft)` `public`. Add after `run(...)`:

```java
    /**
     * A copy run as db-bootstrap's sample-draft and demo-draft steps make one: the subtree at the scenario locator,
     * copied verbatim from the draft's run (the root's parent cleared), into a run with a copy request key, and its
     * DRAFT_PARSED draft. The source id is per world ({@code copy-<prefix>}), so worlds never share a copy member.
     */
    public void copyRun(String draftName, String copyKey, String fromDraft, String scenarioRoot) {
        if (!CopyRun.isCopy(copyKey)) {
            throw new IllegalArgumentException("not a copy request key: " + copyKey);
        }
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        UUID from = runId(fromDraft);
        String root = loc(scenarioRoot);
        String picked = """
                with recursive picked as (
                    select u.* from comply.normalized_unit u where u.run_id = :from and u.locator = :root
                    union all
                    select c.* from comply.normalized_unit c
                    join picked p on c.run_id = p.run_id and c.parent_locator = p.locator)
                """;
        JdbcClient admin = db.admin();
        int count = admin.sql(picked + "select count(*) from picked").param("from", from).param("root", root)
                .query(Integer.class).single();
        if (count == 0) {
            throw new IllegalArgumentException("no unit " + scenarioRoot + " in " + fromDraft);
        }
        admin.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, :source, :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    'SUCCEEDED', null, :count, now())""")
                .param("run", run).param("source", "copy-" + prefix).param("request", copyKey)
                .param("hash", randomHash()).param("registry", randomHash()).param("count", count).update();
        admin.sql(picked + """
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                select :run, locator, case when locator = :root then null else parent_locator end, ordinal, kind, body
                from picked""")
                .param("from", from).param("root", root).param("run", run).update();
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                        + "values (:d, :r, 'DRAFT_PARSED', 0, now())")
                .param("d", draft).param("r", run).update();
        runs.put(draftName, run);
        drafts.put(draftName, draft);
    }
```

Import `io.github.mjh5153.comply.review.domain.CopyRun`. In `execute`, add a case before `propose`:

```java
                case "copy" -> copyRun(draft, s.get("request").asText(), s.get("from").asText(),
                        s.get("root").asText());
```

- [ ] **Step 2: Write the failing IT**

`JdbcCopyRunPublicationIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** RKG-0b through the real services and the shared test database (ScenarioWorld isolates each world). */
@Implements({"RKG-12", "RKG-13", "RKG-14"})
class JdbcCopyRunPublicationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    static List<UUID> members(ReviewResult r) {
        return DB.admin().sql("select run_id from comply.catalog_version_member where catalog_version_id = :c")
                .param("c", r.catalogVersionId().value()).query(UUID.class).list();
    }

    static UUID ruleRun(ReviewResult r, String storedLocator) {
        return DB.admin().sql("""
                        select run_id from comply.catalog_rule
                        where ruleset_version_id = :r and unit_locator = :l""")
                .param("r", r.rulesetVersionId().value()).param("l", storedLocator).query(UUID.class).single();
    }

    @Test
    @Tag("RKG-12")
    void RKG12_anIdenticalCopyStaysAMemberAndItsRuleMovesToTheCrawlerRun() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.released("a1");
        w.copyRun("c1", "demo", "a1", "nist:ac-1");
        w.propose("c1", "nist:ac-1", ScenarioWorld.baseline("HIGH"), "nist:ac-1");
        w.accept("c1", "nist:ac-1");
        ReviewResult c = w.released("c1");

        assertThat(w.ruleOrigins(c.rulesetVersionId().value())).containsExactly("nist:ac-1=ACCEPTED");
        assertThat(ruleRun(c, w.loc("nist:ac-1"))).as("V15: ACCEPTED binds to the draft's run").isEqualTo(w.runId("c1"));
        assertThat(members(c)).contains(w.runId("a1"), w.runId("c1"));

        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        ReviewResult a2 = w.released("a2");

        assertThat(w.ruleOrigins(a2.rulesetVersionId().value())).containsExactly("nist:ac-1=CARRIED_IDENTICAL");
        assertThat(ruleRun(a2, w.loc("nist:ac-1"))).isEqualTo(w.runId("a2"));
        assertThat(members(a2)).contains(w.runId("a2"), w.runId("c1")).doesNotContain(w.runId("a1"));

        // The look-back must not offer c1's or a1's older rule beside the carried one (no RULE_UNIT_AMBIGUOUS).
        w.run("b1", "part-b", ScenarioWorld.control("nist:sc-1", "Comms policy"));
        ReviewResult b = w.released("b1");

        assertThat(w.ruleOrigins(b.rulesetVersionId().value())).containsExactly("nist:ac-1=CARRIED_IDENTICAL");
        assertThat(ruleRun(b, w.loc("nist:ac-1"))).isEqualTo(w.runId("a2"));
    }

    @Test
    @Tag("RKG-13")
    void RKG13_aStaleCopyDraftFailsValidationAndIsRefusedAtPublication() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.released("a1");
        w.copyRun("c1", "demo", "a1", "nist:ac-1");
        assertThat(w.validate("c1").outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);
        w.approve("c1");
        w.copyRun("c2", "rgw5-sample", "a1", "nist:ac-1");

        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy revised"));
        ReviewResult a2 = w.released("a2");

        assertThatThrownBy(() -> w.publish("c1")).isInstanceOfSatisfying(ReviewException.class,
                e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.PUBLICATION_CONFLICT));
        String current = DB.admin().sql("select catalog_version_id from comply.current_published")
                .query(String.class).single();
        assertThat(current).as("nothing published").isEqualTo(a2.catalogVersionId().value());

        ReviewResult v = w.validate("c2");
        assertThat(v.outcome()).isEqualTo(ReviewOutcome.FAILED);
        assertThat(v.findings()).containsExactly(FindingCode.STALE_COPY);
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aCrawlerPublicationDropsAStaleCopyAndAuditsIt() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.released("a1");
        w.copyRun("c1", "demo", "a1", "nist:ac-1");
        ReviewResult c = w.released("c1");
        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy revised"));
        ReviewResult a2 = w.released("a2");

        assertThat(members(c)).as("history keeps the copy").contains(w.runId("c1"));
        assertThat(members(a2)).contains(w.runId("a2")).doesNotContain(w.runId("c1"));
        List<Map<String, Object>> events = DB.admin().sql("""
                        select target_type, target_version, outcome from comply.catalog_audit_event
                        where action = 'catalog.copy_dropped' and target_ref = :run""")
                .param("run", w.runId("c1").toString()).query().listOfRows();
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.get("target_type")).isEqualTo("run");
            assertThat(e.get("target_version")).isEqualTo(a2.catalogVersionId().value());
            assertThat(e.get("outcome")).isEqualTo("SUCCEEDED");
        });
    }

    /** A pre-RKG-0b catalog version can hold a stale copy: the scan reader must return the crawler's text. */
    @Test
    @Tag("RKG-12")
    void RKG12_theRulesetReaderReturnsTheCrawlerTextWhenACopyDiffers() {
        JdbcClient su = JdbcClient.create(DB.superuser().dataSource());
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String locator = "nist:rdr-" + tag;
        UUID crawler = seededRun(su, "nist-sp-800-53-r5", "rdr-" + tag, locator, "{\"title\": \"crawler\"}");
        UUID copy = seededRun(su, "copy-rdr" + tag, "demo", locator, "{\"title\": \"copy\"}");
        UUID draft = UUID.randomUUID();
        su.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", crawler).update();
        for (String state : List.of("VALIDATED", "HUMAN_APPROVED")) {
            su.sql("update comply.catalog_draft set state = :s, version = version + 1 where draft_id = :d")
                    .param("s", state).param("d", draft).update();
        }
        String catalog = "catalog_2001_01_01_" + (1 + Math.floorMod(tag.hashCode(), 1_000_000_000));
        su.sql("""
                insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                values (:c, :d, null, 'reader-test', timestamptz '2001-01-01 00:00:00+00')""")
                .param("c", catalog).param("d", draft).update();
        for (UUID member : List.of(copy, crawler)) {
            su.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:c, :r)")
                    .param("c", catalog).param("r", member).update();
        }
        su.sql("update comply.catalog_draft set state = 'PUBLISHED', version = version + 1 where draft_id = :d")
                .param("d", draft).update();

        Map<String, String> bodies = new JdbcPublishedRulesetReader(DB.loginAs("worker_rw").dataSource())
                .unitBodies(CatalogVersionId.of(catalog), List.of(locator));

        assertThat(bodies).containsOnlyKeys(locator);
        assertThat(bodies.get(locator)).contains("crawler");
    }

    static UUID seededRun(JdbcClient su, String source, String request, String locator, String body) {
        UUID run = UUID.randomUUID();
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, :source, :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :hash, 'SUCCEEDED',
                    null, 1, now())""")
                .param("run", run).param("source", source).param("request", request)
                .param("hash", "sha256:" + run.toString().replace("-", "").repeat(2)).update();
        su.sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (:run, :locator, null, 1, 'CONTROL', cast(:body as jsonb))""")
                .param("run", run).param("locator", locator).param("body", body).update();
        return run;
    }
}
```

Check `ScenarioWorld.validate`, `approve`, `publish`, `loc` and `ruleOrigins` are public (`loc` and `ruleOrigins` are,
as seen above). If `approve` or `validate` isn't public, make it public. If the catalog_version insert in the reader
test is refused by a guard (for example a draft-state trigger), mirror the sequence that `DatabaseBootstrapIT`'s RKG07
test uses (it passes there as `postgres`), without weakening any guard.

- [ ] **Step 3: Run the IT and confirm it fails**

Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test=JdbcCopyRunPublicationIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected failures:
- RKG13: `STALE_COPY` isn't reported yet, because units aren't flagged as copies.
- RKG14: c1 is still a member.
- RKG12 (reader): it returns one of the two bodies arbitrarily.
- RKG12 (first test): it may also fail with `RULE_UNIT_AMBIGUOUS` at the `b1` release.

- [ ] **Step 4: Implement the adapters**

`CarryForwardData.units`:

```java
    static List<CatalogUnit> units(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select u.run_id, u.locator, r.request_key = any(:copyKeys) as copy,
                               'sha256:' || encode(sha256(convert_to(u.body::text, 'UTF8')), 'hex') as body_hash
                        from comply.normalized_unit u join comply.normalization_run r on r.run_id = u.run_id
                        where u.run_id = any(:runs) order by u.locator, copy, u.run_id""")
                .param("runs", runs.toArray(UUID[]::new))
                .param("copyKeys", CopyRun.REQUEST_KEYS.toArray(String[]::new))
                .query((rs, n) -> new CatalogUnit(rs.getString("locator"), rs.getObject("run_id", UUID.class),
                        ContentHash.parse(rs.getString("body_hash")), rs.getBoolean("copy")))
                .list();
    }
```

`CarryForwardData.baseRules`: add one condition after the `and c.ruleset_version_id = (…)` subquery, before
`order by c.unit_locator`:

```sql
                          and (c.ruleset_version_id = (select ruleset_version_id from comply.current_published)
                               or not exists (
                                   select 1 from comply.catalog_rule cur
                                   where cur.ruleset_version_id = (select ruleset_version_id from comply.current_published)
                                     and cur.unit_locator = c.unit_locator))
```

Replace its Javadoc with: "For each run, its rules in the newest ruleset that holds any. This also recovers rules
dropped before V15. A rule from an older ruleset is not offered when the current ruleset already has a rule at its
locator: RKG-0b, a copy's rule replaced the run's, or a copy's own rule moved to the crawler run."

Import `io.github.mjh5153.comply.review.domain.CopyRun`. Add `"RKG-12", "RKG-14"` to the class `@Implements`.

`JdbcPublishedRulesetReader.unitBodies`: change the query and the row handler:

```java
            jdbc.sql("""
                    select u.locator, u.body::text as body from comply.normalized_unit u
                    join comply.catalog_version_member m on m.run_id = u.run_id
                    join comply.normalization_run r on r.run_id = u.run_id
                    where m.catalog_version_id = :catalog and u.locator in (:locators)
                    order by u.locator, r.request_key = any(:copyKeys), u.run_id""")
                    .param("catalog", catalog.value())
                    .param("locators", chunk)
                    .param("copyKeys", CopyRun.REQUEST_KEYS.toArray(String[]::new))
                    .query((RowCallbackHandler) rs -> bodies.putIfAbsent(rs.getString("locator"), rs.getString("body")));
```

Add a comment above it: "// The crawler unit first (RKG-0b): a catalog published before RKG-0b can hold a stale copy."
Import `CopyRun`. Add `"RKG-12"` to the class's `@Implements` (create the annotation if the class has none, following
the other readers).

- [ ] **Step 5: Run the adapter tests**

Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test='JdbcCopyRunPublicationIT,JdbcCarryForwardPublicationIT,JdbcPublicationRepositoryIT,JdbcReviewRepositoryIT,DerivedCopyRebuildIT,RegulatoryIntelligenceEvalIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: all pass. The 13 existing eval cases are unchanged.

- [ ] **Step 6: Commit**

```bash
git add platform/comply-adapters
git commit -m "Flag copy units, read the crawler text first and keep replaced rules out of the look-back"
```

---

### Task 6: `carry-precheck` reports same and stale copies

**Files:**
- Modify: `infra/terraform/modules/comply-stack/db-bootstrap.sh` (the `carry-precheck)` case, line 20 header comment)
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java:600-648`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/CopyRunKeysScriptTest.java` (bound 2 → 3)
- Modify: `docs/runbooks/carry-forward.md:72-76`

- [ ] **Step 1: Update the IT first**

Replace the RKG07 precheck test in `DatabaseBootstrapIT` with the following. Add `"RKG-15"` to the class
`@Implements`.

```java
    /** The read-only pre-V15 checks of docs/runbooks/carry-forward.md, as the job runs them before the deploy. */
    @Test
    @Order(8)
    @Tag("RKG-07")
    @Tag("RKG-15")
    void RKG07_RKG15_theCarryPrecheckStepReportsCrawlerConflictsAndCopiesReadOnly() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));

        Container.ExecResult before = run("carry-precheck", Map.of());
        assertThat(before.getExitCode()).as(before.getStderr()).isZero();
        assertThat(before.getStdout().lines().filter(l -> !l.isBlank())).as("nothing published yet").containsExactly(
                "current|-|-", "summary|dup-rule|0|dropped|0|dup-locator|0|same-copy|0|stale-copy|0");

        String same = "ecfr:45/164/C/164.312(z)";
        String stale = "ecfr:45/164/C/164.312(y)";
        String conflict = "ecfr:45/164/C/164.312(x)";
        UUID a = hipaaRun(admin, "precheck-a", "2026-12-25T00:00:00Z", List.of(
                unitWithBody(same, null, "REQUIREMENT", "{\"text\": \"z\"}"),
                unitWithBody(stale, null, "REQUIREMENT", "{\"text\": \"y\"}"),
                unitWithBody(conflict, null, "REQUIREMENT", "{\"text\": \"x\"}")));
        UUID b = hipaaRun(admin, "precheck-b", "2026-12-25T00:00:01Z", List.<String[]>of(
                unitWithBody(conflict, null, "REQUIREMENT", "{\"text\": \"x2\"}")));
        UUID demo = hipaaRun(admin, "demo", "2026-12-25T00:00:02Z", List.<String[]>of(
                unitWithBody(same, null, "REQUIREMENT", "{\"text\": \"z\"}")));
        UUID sample = hipaaRun(admin, "rgw5-sample", "2026-12-25T00:00:03Z", List.<String[]>of(
                unitWithBody(stale, null, "REQUIREMENT", "{\"text\": \"y-old\"}")));
        UUID draft = UUID.randomUUID();
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", a).update();
        for (String state : List.of("VALIDATED", "HUMAN_APPROVED")) {
            admin.sql("update comply.catalog_draft set state = :s, version = version + 1 where draft_id = :d")
                    .param("s", state).param("d", draft).update();
        }
        admin.sql("""
                insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                values ('catalog_2026_12_25_1', :d, null, 'precheck-test', now())""").param("d", draft).update();
        for (UUID member : List.of(a, b, demo, sample)) {
            admin.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) "
                    + "values ('catalog_2026_12_25_1', :r)").param("r", member).update();
        }
        admin.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values ('ruleset_2026_12_25_1', 'catalog_2026_12_25_1', 0)").update();
        admin.sql("update comply.catalog_draft set state = 'PUBLISHED', version = version + 1 where draft_id = :d")
                .param("d", draft).update();
        admin.sql("update comply.current_published set catalog_version_id = 'catalog_2026_12_25_1', "
                + "ruleset_version_id = 'ruleset_2026_12_25_1', version = version + 1").update();
        long drafts = count(admin, "catalog_draft");
        long rules = count(admin, "catalog_rule");

        Container.ExecResult found = run("carry-precheck", Map.of());

        assertThat(found.getExitCode()).as(found.getStderr()).isZero();
        assertThat(found.getStdout().lines().filter(l -> !l.isBlank())).containsExactly(
                "current|catalog_2026_12_25_1|ruleset_2026_12_25_1",
                "dup-locator|" + conflict + "|2",
                "same-copy|" + demo + "|" + same,
                "stale-copy|" + sample + "|" + stale,
                "summary|dup-rule|0|dropped|0|dup-locator|1|same-copy|1|stale-copy|1");
        assertThat(count(admin, "catalog_draft")).as("read-only").isEqualTo(drafts);
        assertThat(count(admin, "catalog_rule")).as("read-only").isEqualTo(rules);
    }
```

In `CopyRunKeysScriptTest`, change `hasSizeGreaterThanOrEqualTo(2)` to `hasSizeGreaterThanOrEqualTo(3)` and remove the
note about Task 6, if you copied one.

- [ ] **Step 2: Run it and confirm it fails**

Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test=DatabaseBootstrapIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: RKG07_RKG15 fails because the summary line has the old format. `CopyRunKeysScriptTest` fails with 2 < 3.

- [ ] **Step 3: Replace the precheck SQL**

In `db-bootstrap.sh`, replace the `dup_locator AS (…)` CTE and the `lines AS (…)` CTE of the `carry-precheck)` case
with the following. `dup_rule` and `dropped` stay unchanged.

```sql
), members AS (
  select m.run_id, r.request_key IN ('rgw5-sample', 'demo') as copy from comply.current_published cp
  join comply.catalog_version_member m on m.catalog_version_id = cp.catalog_version_id
  join comply.normalization_run r on r.run_id = m.run_id
), crawler_unit AS (
  select nu.locator, nu.body from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id
  where not mm.copy
), dup_locator AS (
  select locator, count(distinct body) as n from crawler_unit group by locator having count(distinct body) > 1
), copy_unit AS (
  select nu.run_id::text as run, nu.locator,
         exists (select 1 from crawler_unit c where c.locator = nu.locator and c.body = nu.body) as same
  from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id where mm.copy
), lines AS (
  select 0 as grp, '' as k, 'current|' || coalesce((select cp.catalog_version_id::text || '|' || cp.ruleset_version_id::text
                                                    from comply.current_published cp), '-|-') as line
  union all select 1, ruleset || unit_locator, 'dup-rule|' || ruleset || '|' || unit_locator || '|' || n from dup_rule
  union all select 2, unit_locator || old_run, 'dropped|' || unit_locator || '|' || old_run || '|' || current_run
              from dropped
  union all select 3, locator, 'dup-locator|' || locator || '|' || n from dup_locator
  union all select 4, run || locator, 'same-copy|' || run || '|' || locator from copy_unit where same
  union all select 5, run || locator, 'stale-copy|' || run || '|' || locator from copy_unit where not same
  union all select 6, '', 'summary|dup-rule|' || (select count(*) from dup_rule) || '|dropped|'
                          || (select count(*) from dropped) || '|dup-locator|' || (select count(*) from dup_locator)
                          || '|same-copy|' || (select count(*) from copy_unit where same)
                          || '|stale-copy|' || (select count(*) from copy_unit where not same)
)
SELECT line FROM lines ORDER BY grp, k COLLATE "C";
```

Change the line-20 header comment to:
`#   carry-precheck          as comply_migrator, read-only: the pre-V15 checks plus copy-run status (RKG-0b)`.

- [ ] **Step 4: Update the runbook**

In `docs/runbooks/carry-forward.md`, replace lines 74-76 (from "It prints" to the `DatabaseBootstrapIT` sentence) with:

```markdown
It prints `current|<catalog>|<ruleset>`, then one line per finding:
- `dup-rule|…` and `dropped|…` for queries 1–2;
- `dup-locator|<locator>|<n>` when crawler members hold `<n>` different texts for one locator;
- `same-copy|<run>|<locator>` for a copy unit (request key `rgw5-sample` or `demo`) identical to the crawler text;
- `stale-copy|<run>|<locator>` for a copy unit missing from the crawler text or differing from it.

It ends with `summary|dup-rule|<n>|dropped|<n>|dup-locator|<n>|same-copy|<n>|stale-copy|<n>`.

Deploy only when both `dup-rule` and `dup-locator` are 0. `same-copy` and `stale-copy` are information only:
- an identical copy stays a member beside the crawler run, and the crawler unit is canonical;
- the next publication of any other draft drops a stale copy from the new catalog version, with one
  `catalog.copy_dropped` audit event (target the run, version the new catalog);
- a stale copy draft fails validation with `STALE_COPY` and is refused at publication (409 `PUBLICATION_CONFLICT`).

`DatabaseBootstrapIT.RKG07_RKG15_…` runs the step against seeded data.
```

- [ ] **Step 5: Run the tests**

Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test=DatabaseBootstrapIT -Dtest=CopyRunKeysScriptTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: DatabaseBootstrapIT passes all its tests, including the earlier sample-draft and demo-draft steps whose
`NOT IN` lists are unchanged. CopyRunKeysScriptTest passes with 3 lists.

- [ ] **Step 6: Commit**

```bash
git add infra/terraform/modules/comply-stack/db-bootstrap.sh platform/comply-adapters docs/runbooks/carry-forward.md
git commit -m "carry-precheck: count only crawler conflicts and list same and stale copies"
```

---

### Task 7: Eval cases, register flip, full verify

**Files:**
- Modify: `evals/regulatory-intelligence/schemas/inputs.schema.json:17-18` (`copy` op)
- Modify: `evals/regulatory-intelligence/dev/inputs.jsonl`, `evals/regulatory-intelligence/dev/expectations.jsonl` (append 3 lines each)
- Modify: `evals/regulatory-intelligence/dataset-manifest.json` (regenerated)
- Modify: `evals/regulatory-intelligence/README.md` (case count/list, if it lists cases)
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (RKG-12…15 → IMPLEMENTED)

- [ ] **Step 1: Add the `copy` op to the input schema**

In `inputs.schema.json`, add `"copy"` to the `op` enum after `"run"`:
`"op": {"enum": ["run", "copy", "propose", "accept", "reject", "decide", …`.

- [ ] **Step 2: Append the cases**

Append these three lines to `dev/inputs.jsonl`:

```json
{"caseId":"carry-014","revision":1,"split":"dev","source":{"type":"SYNTHETIC","author":"rkg-0b plan","labelStatus":"SYNTHETIC_ORACLE_VERIFIED"},"tags":{"stage":"carry-forward","risk":["copy-run","rebind"]},"inputs":{"predicates":{"low":{"fact":"nist.control_baseline","equals":"LOW"},"high":{"fact":"nist.control_baseline","equals":"HIGH"}},"steps":[{"op":"run","draft":"a1","request":"part-a","units":[{"locator":"nist:ac-1","kind":"CONTROL","title":"Access"}]},{"op":"propose","draft":"a1","locator":"nist:ac-1","predicate":"low","supporting":["nist:ac-1"]},{"op":"accept","draft":"a1","locator":"nist:ac-1"},{"op":"release","draft":"a1"},{"op":"copy","draft":"c1","request":"demo","from":"a1","root":"nist:ac-1"},{"op":"propose","draft":"c1","locator":"nist:ac-1","predicate":"high","supporting":["nist:ac-1"]},{"op":"accept","draft":"c1","locator":"nist:ac-1"},{"op":"release","draft":"c1"},{"op":"run","draft":"a2","request":"part-a","units":[{"locator":"nist:ac-1","kind":"CONTROL","title":"Access"}]},{"op":"release","draft":"a2"},{"op":"run","draft":"b1","request":"part-b","units":[{"locator":"nist:sc-1","kind":"CONTROL","title":"Comms"}]},{"op":"release","draft":"b1"}]}}
{"caseId":"carry-015","revision":1,"split":"dev","source":{"type":"SYNTHETIC","author":"rkg-0b plan","labelStatus":"SYNTHETIC_ORACLE_VERIFIED"},"tags":{"stage":"carry-forward","risk":["copy-run","stale-copy","silent-carry"]},"inputs":{"predicates":{"low":{"fact":"nist.control_baseline","equals":"LOW"},"high":{"fact":"nist.control_baseline","equals":"HIGH"}},"steps":[{"op":"run","draft":"a1","request":"part-a","units":[{"locator":"nist:ac-1","kind":"CONTROL","title":"Access"}]},{"op":"release","draft":"a1"},{"op":"copy","draft":"c1","request":"demo","from":"a1","root":"nist:ac-1"},{"op":"propose","draft":"c1","locator":"nist:ac-1","predicate":"low","supporting":["nist:ac-1"]},{"op":"accept","draft":"c1","locator":"nist:ac-1"},{"op":"release","draft":"c1"},{"op":"run","draft":"a2","request":"part-a","units":[{"locator":"nist:ac-1","kind":"CONTROL","title":"Access revised"}]},{"op":"validate","draft":"a2"},{"op":"decide","draft":"a2","locator":"nist:ac-1","choice":"KEEP","reason":"EDITORIAL_ONLY"},{"op":"release","draft":"a2"}]}}
{"caseId":"carry-016","revision":1,"split":"dev","source":{"type":"SYNTHETIC","author":"rkg-0b plan","labelStatus":"SYNTHETIC_ORACLE_VERIFIED"},"tags":{"stage":"validation","risk":["copy-run","stale-copy"]},"inputs":{"predicates":{"low":{"fact":"nist.control_baseline","equals":"LOW"}},"steps":[{"op":"run","draft":"a1","request":"part-a","units":[{"locator":"nist:ac-1","kind":"CONTROL","title":"Access"}]},{"op":"release","draft":"a1"},{"op":"copy","draft":"c1","request":"rgw5-sample","from":"a1","root":"nist:ac-1"},{"op":"run","draft":"a2","request":"part-a","units":[{"locator":"nist:ac-1","kind":"CONTROL","title":"Access revised"}]},{"op":"release","draft":"a2"},{"op":"validate","draft":"c1"}]}}
```

Append these three lines to `dev/expectations.jsonl`:

```json
{"caseId":"carry-014","revision":1,"expectations":{"results":[{"step":3,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[{"unitLocator":"nist:ac-1","origin":"ACCEPTED","predicate":"low"}],"counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":7,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[{"unitLocator":"nist:ac-1","origin":"ACCEPTED","predicate":"high"}],"counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":9,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[{"unitLocator":"nist:ac-1","origin":"CARRIED_IDENTICAL","predicate":"high"}],"counts":{"accepted":0,"carriedIdentical":1,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":11,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[{"unitLocator":"nist:ac-1","origin":"CARRIED_IDENTICAL","predicate":"high"}],"counts":{"accepted":0,"carriedIdentical":1,"carriedByDecision":0,"retired":0,"removedWithUnit":0}}]}}
{"caseId":"carry-015","revision":1,"expectations":{"results":[{"step":1,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[],"counts":{"accepted":0,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":5,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[{"unitLocator":"nist:ac-1","origin":"ACCEPTED","predicate":"low"}],"counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":7,"outcome":"FAILED","findings":["CARRY_DECISION_MISSING"],"error":null},{"step":8,"outcome":"SUCCEEDED","findings":[],"error":null},{"step":9,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[{"unitLocator":"nist:ac-1","origin":"CARRIED_BY_DECISION","predicate":"low"}],"counts":{"accepted":0,"carriedIdentical":0,"carriedByDecision":1,"retired":0,"removedWithUnit":0}}]}}
{"caseId":"carry-016","revision":1,"expectations":{"results":[{"step":1,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[],"counts":{"accepted":0,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":4,"outcome":"SUCCEEDED","findings":[],"error":null,"rules":[],"counts":{"accepted":0,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}},{"step":5,"outcome":"FAILED","findings":["STALE_COPY"],"error":null}]}}
```

Compare the shape with the existing cases before running (for example `carry-005` has a validate step, and the
existing decide cases have a decide step). If the scorer requires a field these lines lack, add it in the same shape
the existing lines use. Don't change what a step's outcome, findings, rules or counts assert. Counts exclude other
worlds' identical carries (`published()` subtracts them).

- [ ] **Step 3: Regenerate the manifest**

Run: `./mvnw -q -pl comply-adapters -am test -Dtest=ManifestHashesTest -Deval.rewriteManifest=true -Dsurefire.failIfNoSpecifiedTests=false`
Then check that `dataset-manifest.json` lists `carry-014`, `carry-015` and `carry-016` as `dev`,
`SYNTHETIC_ORACLE_VERIFIED`. If `datasetVersion` is a version the README documents, bump it from `rkg-0.1` to `rkg-0.2`
and rerun the command. If `README.md` lists the cases or their count, add the three cases (16 cases: dev 14,
regression 2).

- [ ] **Step 4: Run the eval IT**

Run: `./mvnw -q -pl comply-adapters -am verify -Dit.test=RegulatoryIntelligenceEvalIT -Dtest=ManifestHashesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: all 16 cases pass in direct and answer-sheet modes.

- [ ] **Step 5: Flip the register rows**

In the register, change RKG-12, RKG-13, RKG-14 and RKG-15 from `PLANNED` to `IMPLEMENTED`.

- [ ] **Step 6: Full verify**

Run: `./mvnw -q verify` (from `platform/`)
Expected: exit 0, including `comply-traceability-check`, which needs every IMPLEMENTED T row to have a passing tagged
test. If the traceability module reports a rule failure for RKG-12…15, fix the tags or rows, not the checker.

- [ ] **Step 7: Commit**

```bash
git add evals docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Add copy-run eval cases and mark RKG-12 to RKG-15 implemented"
```

---

## Requirements covered

| ID | Requirement | Tasks |
|---|---|---|
| RKG-12 | A copy run whose units all match crawler text in the same catalog version stays a member; carry-forward and the scan reader use the crawler unit, and its rules move to the crawler run when carried. | 1, 2, 3, 5, 7 |
| RKG-13 | Validating a copy draft any of whose units is missing from the crawler text or differs from it yields `STALE_COPY`, and its publication is refused with 409 `PUBLICATION_CONFLICT`. | 1, 2, 3, 5, 7 |
| RKG-14 | Publishing any other draft drops each stale copy member from the new catalog version (earlier versions keep it) and writes one `catalog.copy_dropped` audit event per dropped run; a rule of a dropped copy needs a carry decision when the crawler text differs. | 2, 3, 4, 5, 7 |
| RKG-15 | `carry-precheck` reports `dup-locator` only for crawler disagreement plus `same-copy` and `stale-copy` lines; every request-key list in `db-bootstrap.sh` equals `CopyRun.REQUEST_KEYS`. | 1, 6 |
