# RKG-0 Ruleset Carry-Forward and Harness Skeleton Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every published ruleset carries forward the rules that are still valid, a reviewer decides each rule whose text
changed, and a Java/JUnit regulatory-intelligence harness (MLflow-shaped) proves it across sequences of publications.

**Architecture:** A pure domain function `CarryForwardPlan` (comply-core) computes the next ruleset from the old and new
catalog's unit body hashes, the base rules, the draft's accepted proposals and the reviewer's carry decisions. Validation,
a new read endpoint and publication all call it with the same inputs. Migration V15 adds rule lineage columns, an
append-only `rule_carry_decision` table and an origin-aware insert guard. The harness lives in the comply-adapters
tests and runs step scripts against the real services on the integration-test Postgres.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring `JdbcClient`, Flyway, PostgreSQL 16 (Testcontainers), JUnit 5,
AssertJ, Jackson; Angular (signals, standalone components), `@hey-api/openapi-ts`, Vitest/Karma via `ng test`,
Playwright.

**Spec:** `docs/superpowers/specs/2026-12-24-ruleset-carry-forward-design.md` (approved 2026-12-24).

## Global Constraints

- Branch from `refs/heads/platform`; never merge to or touch `main` (ADR-014). Pushing `platform` deploys dev: do not push without owner approval.
- No commit attribution trailers (no `Co-Authored-By`, no "Generated with").
- Every production class carries `@Implements({...})` with the requirement IDs it serves; every test method is named `<ID>_<behaviour>` and tagged `@Tag("<ID>")`, matching existing tests. SQL and TS files start with an `implements:` comment.
- New requirement IDs: `RKG-01` … `RKG-11` (spec §7; the spec's original `RKG-0.01` form was renamed because the traceability tool's ID pattern rejects dots). Test method names start with `RKG01_`…; `@Tag`/`@Implements` use `"RKG-01"`.
- Migrations are additive; `catalog_rule`, `rule_carry_decision`, `review_decision`, `catalog_audit_event` stay append-only. The only exception is V15's in-transaction backfill of `catalog_rule`.
- Logs, spans, problem responses and audit events never carry unit text, predicate text or locators beyond IDs (OBS-03).
- Finding codes added: `CARRY_DECISION_MISSING`, `RULE_UNIT_AMBIGUOUS` (appended after `FACT_UNDEFINED`, in that order).
- Error codes added: `CARRY_NOT_PENDING` (HTTP 422), `CARRY_BASE_CHANGED` (HTTP 409).
- Carry decisions allowed only while the draft is `DRAFT_PARSED` or `DRAFT_AI_PROPOSED`.
- Effective decision per (draft, locator) = newest by `decided_at`, ties broken by `decision_id` compared as its lower-case string (this equals PostgreSQL `uuid` ordering).
- Unit body hash = `"sha256:" || hex(sha256(utf8(body::text)))` computed in SQL; it equals `ContentHash.of(body::text bytes)`.
- Test commands (run from `platform/`):
  - unit: `./mvnw -q -pl comply-core test -Dtest=<Class>`
  - integration: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=<Class>`
  - api integration: same with `-pl comply-api -am`
  - web (from `web/`): `npm test`, `npm run api:generate`, `npm run api:check`, `npm run lint`, `npm run e2e`

### Deviations from the spec found while planning (record in the PR description)

1. **Insert guard.** V8's `catalog_rule_insert_guard` only admits a rule whose accepted proposal belongs to the publishing draft, so carried rules would be refused. V15 replaces the guard with an origin-aware one (Task 1). Not in the spec; required by it.
2. **Audit attributes.** `AuditEvent` has no attribute field, so the publish counts cannot be audit attributes (spec §4 Outputs, RKG-09). The counts go into the publish result and response; the durable record is `catalog_rule.origin` plus `rule_carry_decision`. RKG-09 text becomes "The publish response carries the carry-forward counts."
3. **Cross-run supporting locators.** `JdbcReviewRepository` requires an accepted proposal's supporting locators to be in the draft's own run, so a cross-run supporting change cannot be produced through the real workflow today. `CarryForwardPlan` still handles it (unit test); harness case 9 uses an in-run supporting unit.
4. **Harness ingest.** The harness `run` step inserts normalized runs and units directly (as `ReviewSeeds` does) instead of running the normalizer on fixture bytes: normalization is unchanged by RKG-0 and has its own tests. Fixtures are NIST-shaped (`nist-sp-800-53-r5`, two request keys) because their canonical bodies are small.
5. **Web journey.** The journey runs on real seeded data with no changed units, so it asserts the empty Carry-forward panel; the decision flow is proven by a Playwright test on fakes (`e2e/review.spec.ts`).

---

## File Structure

**comply-adapters (migration and JDBC)**
- Create `platform/comply-adapters/src/main/resources/db/migration/V15__rule_carry_forward.sql` — columns, backfill, guard, decision table, findings, grants.
- Create `platform/comply-adapters/src/main/resources/db/rollback/R15__rule_carry_forward.sql` — exact inverse.
- Create `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/CarryForwardData.java` — shared SQL that builds `CarryForwardInputs` (used by publication and review).
- Create `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcCarryDecisionRepository.java` — records decisions with audit, reads unit bodies.
- Modify `JdbcPublicationTx.java`, `JdbcReviewRepository.java`, `ReviewAdapters.java`.

**comply-core (domain and application)**
- Create in `review/domain/`: `RuleOrigin`, `CarryChoice`, `CarryReason`, `ChangeKind`, `CatalogUnit`, `BaseRule`, `CarryDecision`, `CarryForwardInputs`, `PlannedRule`, `CarryUnit`, `CarryCounts`, `CarryForwardPlan`.
- Create in `review/application/`: `CarryForwardService`, `CarryCommand`, `CarryForwardView`, `CarryItem`; in `review/application/port/`: `CarryDecisionRepository`.
- Modify `FindingCode`, `ReviewAction`, `ReviewErrorCode`, `ReviewResult`, `PublicationService`, `ReviewService`, `PublicationTx`, `DraftRepository`.

**comply-api**
- Create `web/AdminCarryForwardController.java`, `dto/CarryForwardResponse.java`, `dto/CarryDecisionRequest.java`, `dto/CarryDecisionResponse.java`.
- Modify `AdminProblems.java`, `dto/ReviewResponse.java`, `config/ReviewConfiguration.java`, `openapi/admin-catalog.yaml`.

**web**
- Create `src/app/features/drafts/carry-forward-store.ts`, `carry-forward-panel.ts`, `carry-forward-panel.html`, plus specs.
- Modify `core/api/comply-api.ts`, `shared/ui/labels.ts`, `features/drafts/draft-page.ts|html`, `e2e/fakes.ts`, `e2e/review.spec.ts`, `e2e-journey/journey.spec.ts`; regenerate `core/api/generated`.

**harness**
- Create `evals/regulatory-intelligence/` (README, manifest, schemas, dev/, regression/).
- Create `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals/`: `EvalCase`, `EvalDataset`, `Feedback`, `Scorer`, `Scorers`, `EvalRun`, `ScenarioWorld`, `RegulatoryIntelligenceEvalIT`, `EvalHarnessSelfCheckTest`.

**traceability and docs**
- Modify `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (Appendix A.25), `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`, `docs/runbooks/` (new `carry-forward.md`).

---

### Task 1: Migration V15, rollback R15 and schema tests

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V15__rule_carry_forward.sql`
- Create: `platform/comply-adapters/src/main/resources/db/rollback/R15__rule_carry_forward.sql`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/CarryForwardMigrationIT.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java:14` (`LATEST = 14` → `15`; update the class comment "V14" → "V15")

**Interfaces:**
- Produces (schema): `catalog_rule.run_id uuid NOT NULL`, `catalog_rule.origin text NOT NULL`, `catalog_rule.carried_from uuid NULL`; unique index `catalog_rule_one_per_unit (ruleset_version_id, unit_locator)`; table `comply.rule_carry_decision` (columns per spec §3); finding codes `CARRY_DECISION_MISSING`, `RULE_UNIT_AMBIGUOUS` allowed in `review_decision.findings`.

- [ ] **Step 1: Write the failing migration test**

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"RKG-05", "RKG-06", "RKG-07"})
class CarryForwardMigrationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("RKG-07")
    void RKG07_catalogRuleHasLineageColumnsAndTheAppendOnlyTriggerIsEnabled() {
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("""
                select column_name || ':' || is_nullable from information_schema.columns
                where table_schema = 'comply' and table_name = 'catalog_rule'
                  and column_name in ('run_id', 'origin', 'carried_from') order by column_name""")
                .query(String.class).list())
                .containsExactly("carried_from:YES", "origin:NO", "run_id:NO");
        assertThat(admin.sql("""
                select tgenabled from pg_trigger
                where tgrelid = 'comply.catalog_rule'::regclass and tgname = 'catalog_rule_append_only'""")
                .query(String.class).single()).isEqualTo("O");
        assertThat(admin.sql("""
                select count(*) from pg_constraint
                where conrelid = 'comply.catalog_rule'::regclass and conname = 'catalog_rule_proposal_id_key'""")
                .query(Integer.class).single()).isZero();
    }

    @Test
    @Tag("RKG-05")
    void RKG05_aRulesetHoldsAtMostOneRulePerUnitLocator() {
        assertThat(DB.admin().sql("""
                select indexdef from pg_indexes where schemaname = 'comply' and indexname = 'catalog_rule_one_per_unit'""")
                .query(String.class).single()).contains("UNIQUE").contains("(ruleset_version_id, unit_locator)");
    }

    @Test
    @Tag("RKG-06")
    void RKG06_carryDecisionsAreAppendOnlyAndInvisibleToTenantRoles() {
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("""
                select string_agg(grantee || ':' || privilege_type, ',' order by grantee, privilege_type)
                from information_schema.role_table_grants
                where table_schema = 'comply' and table_name = 'rule_carry_decision'
                  and grantee in ('api_rw', 'publisher', 'worker_rw', 'ingestion_rw', 'outbox_relay', 'data_disposer')""")
                .query(String.class).single()).isEqualTo("api_rw:INSERT,api_rw:SELECT,publisher:SELECT");
        assertThat(admin.sql("""
                select count(*) from pg_trigger where tgrelid = 'comply.rule_carry_decision'::regclass
                  and tgname in ('rule_carry_decision_append_only', 'rule_carry_decision_no_truncate')""")
                .query(Integer.class).single()).isEqualTo(2);
        assertThatThrownBy(() -> admin.sql("update comply.rule_carry_decision set reason = 'OTHER'").update())
                .hasMessageContaining("immutable");
    }

    @Test
    @Tag("RKG-06")
    void RKG06_reviewDecisionAcceptsTheTwoNewFindingCodes() {
        String def = DB.admin().sql("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conrelid = 'comply.review_decision'::regclass and conname = 'review_decision_findings_known'""")
                .query(String.class).single();
        assertThat(def).contains("CARRY_DECISION_MISSING").contains("RULE_UNIT_AMBIGUOUS");
    }
}
```

The update on an empty table fires no row trigger, so before the `assertThatThrownBy` insert one decision row. Insert it as admin, using a draft and rule from `AgentSeeds` and `JdbcPublicationRulesIT`'s publish path. If that is too heavy, assert immutability in Task 5's repository IT instead, and delete the last two lines here. Pick one and note it in the commit.

- [ ] **Step 2: Run it to verify it fails**

Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=CarryForwardMigrationIT`
Expected: FAIL — `origin`/`run_id` columns not found.

- [ ] **Step 3: Write V15**

```sql
-- implements: RKG-05, RKG-06, RKG-07, RKG-03
-- RKG-0 (spec 2026-12-24-ruleset-carry-forward-design.md §3). A published ruleset now carries forward the rules that
-- are still valid. catalog_rule gains lineage (run_id, origin, carried_from); one rule per unit per ruleset; the insert
-- guard admits carried copies of earlier rules and, for CARRIED_BY_DECISION, only with an effective KEEP decision.

ALTER TABLE comply.catalog_rule ADD COLUMN run_id uuid REFERENCES comply.normalization_run (run_id);
ALTER TABLE comply.catalog_rule ADD COLUMN origin text
    CHECK (origin IN ('ACCEPTED', 'CARRIED_IDENTICAL', 'CARRIED_BY_DECISION'));
ALTER TABLE comply.catalog_rule ADD COLUMN carried_from uuid REFERENCES comply.catalog_rule (rule_id);

-- The only update ever made to catalog_rule: backfill rules published before V15. The trigger is re-enabled in this
-- same transaction (Flyway runs each migration in one transaction); CarryForwardMigrationIT asserts it.
ALTER TABLE comply.catalog_rule DISABLE TRIGGER catalog_rule_append_only;
UPDATE comply.catalog_rule c SET run_id = d.run_id, origin = 'ACCEPTED'
FROM comply.rule_proposal p JOIN comply.catalog_draft d ON d.draft_id = p.draft_id
WHERE p.proposal_id = c.proposal_id;
ALTER TABLE comply.catalog_rule ENABLE TRIGGER catalog_rule_append_only;

ALTER TABLE comply.catalog_rule ALTER COLUMN run_id SET NOT NULL;
ALTER TABLE comply.catalog_rule ALTER COLUMN origin SET NOT NULL;
ALTER TABLE comply.catalog_rule ADD CONSTRAINT catalog_rule_carried_iff_not_accepted
    CHECK ((origin = 'ACCEPTED') = (carried_from IS NULL));
ALTER TABLE comply.catalog_rule DROP CONSTRAINT catalog_rule_proposal_id_key;
CREATE INDEX catalog_rule_by_proposal ON comply.catalog_rule (proposal_id);
-- Fails the migration if a ruleset already holds two rules for one locator (checked in dev before deploy, spec §8).
CREATE UNIQUE INDEX catalog_rule_one_per_unit ON comply.catalog_rule (ruleset_version_id, unit_locator);
CREATE INDEX catalog_rule_by_run ON comply.catalog_rule (run_id, ruleset_version_id);

CREATE TABLE comply.rule_carry_decision (
    decision_id  uuid        PRIMARY KEY,
    draft_id     uuid        NOT NULL REFERENCES comply.catalog_draft (draft_id),
    unit_locator text        NOT NULL CHECK (length(unit_locator) BETWEEN 1 AND 512),
    base_rule_id uuid        NOT NULL REFERENCES comply.catalog_rule (rule_id),
    base_hash    text        NOT NULL CHECK (base_hash ~ '^sha256:[0-9a-f]{64}$'),
    decision     text        NOT NULL CHECK (decision IN ('KEEP', 'RETIRE')),
    reason       text        NOT NULL CHECK (reason IN ('EDITORIAL_ONLY', 'RULE_STILL_ACCURATE',
                                 'RULE_NO_LONGER_SUPPORTED', 'AWAITING_NEW_PROPOSAL', 'OTHER')),
    subject_ref  text        NOT NULL CHECK (length(subject_ref) BETWEEN 1 AND 200),
    role         text        NOT NULL CHECK (role = 'CATALOG_REVIEWER'),
    decided_at   timestamptz NOT NULL
);
CREATE INDEX rule_carry_decision_by_draft ON comply.rule_carry_decision (draft_id, unit_locator, decided_at DESC);
CREATE TRIGGER rule_carry_decision_append_only BEFORE UPDATE OR DELETE ON comply.rule_carry_decision
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER rule_carry_decision_no_truncate BEFORE TRUNCATE ON comply.rule_carry_decision
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
GRANT SELECT, INSERT ON comply.rule_carry_decision TO api_rw;
GRANT SELECT ON comply.rule_carry_decision TO publisher;

CREATE OR REPLACE FUNCTION comply.check_catalog_rule_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    publishing_draft uuid;
    base             comply.catalog_rule%ROWTYPE;
BEGIN
    SELECT v.draft_id INTO publishing_draft
    FROM comply.ruleset_version r JOIN comply.catalog_version v ON v.catalog_version_id = r.catalog_version_id
    WHERE r.ruleset_version_id = NEW.ruleset_version_id;
    IF NEW.origin = 'ACCEPTED' THEN
        IF NOT EXISTS (
                SELECT 1 FROM comply.rule_proposal p
                WHERE p.proposal_id = NEW.proposal_id AND p.status = 'ACCEPTED' AND p.draft_id = publishing_draft
                  AND p.unit_locator = NEW.unit_locator) THEN
            RAISE EXCEPTION 'catalog_rule needs an accepted proposal of its draft'
                USING ERRCODE = 'insufficient_privilege';
        END IF;
        RETURN NEW;
    END IF;
    SELECT * INTO base FROM comply.catalog_rule WHERE rule_id = NEW.carried_from;
    IF NOT FOUND OR base.ruleset_version_id = NEW.ruleset_version_id
       OR (base.proposal_id, base.unit_locator, base.predicate, base.predicate_hash, base.supporting_locators)
          IS DISTINCT FROM
          (NEW.proposal_id, NEW.unit_locator, NEW.predicate, NEW.predicate_hash, NEW.supporting_locators) THEN
        RAISE EXCEPTION 'a carried catalog_rule must copy an earlier rule exactly'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.origin = 'CARRIED_BY_DECISION' AND NOT EXISTS (
            SELECT 1 FROM comply.rule_carry_decision d
            WHERE d.draft_id = publishing_draft AND d.unit_locator = NEW.unit_locator
              AND d.base_rule_id = NEW.carried_from AND d.decision = 'KEEP'
              AND NOT EXISTS (
                  SELECT 1 FROM comply.rule_carry_decision n
                  WHERE n.draft_id = d.draft_id AND n.unit_locator = d.unit_locator
                    AND (n.decided_at, n.decision_id) > (d.decided_at, d.decision_id))) THEN
        RAISE EXCEPTION 'a catalog_rule carried by decision needs an effective KEEP'
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_catalog_rule_insert() FROM PUBLIC;

ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED',
        'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS']::text[]);
```

- [ ] **Step 4: Write R15**

```sql
-- implements: AC-17
-- Rolls back V15; rehearsed by MigrationRollbackIT. Not a Flyway migration. Run in ONE transaction (psql -1).
-- Valid only before the first carried rule is published: carried rows share proposal_id, so the UNIQUE below fails
-- and the whole script rolls back (spec §9: roll forward instead).
DROP TABLE comply.rule_carry_decision;
CREATE OR REPLACE FUNCTION comply.check_catalog_rule_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NOT EXISTS (
            SELECT 1
            FROM comply.rule_proposal p
            JOIN comply.catalog_version v ON v.draft_id = p.draft_id
            JOIN comply.ruleset_version r ON r.catalog_version_id = v.catalog_version_id
            WHERE p.proposal_id = NEW.proposal_id AND p.status = 'ACCEPTED'
              AND r.ruleset_version_id = NEW.ruleset_version_id AND p.unit_locator = NEW.unit_locator) THEN
        RAISE EXCEPTION 'catalog_rule needs an accepted proposal of its draft' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_catalog_rule_insert() FROM PUBLIC;
DROP INDEX comply.catalog_rule_by_run;
DROP INDEX comply.catalog_rule_one_per_unit;
DROP INDEX comply.catalog_rule_by_proposal;
ALTER TABLE comply.catalog_rule DROP CONSTRAINT catalog_rule_carried_iff_not_accepted;
ALTER TABLE comply.catalog_rule DROP COLUMN carried_from;
ALTER TABLE comply.catalog_rule DROP COLUMN origin;
ALTER TABLE comply.catalog_rule DROP COLUMN run_id;
ALTER TABLE comply.catalog_rule ADD CONSTRAINT catalog_rule_proposal_id_key UNIQUE (proposal_id);
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED']::text[]);
DELETE FROM comply.flyway_schema_history WHERE version = '15';
```

The R15 function body must be byte-identical to V8's (lines 237–252), otherwise `MigrationRollbackIT`'s schema
comparison fails. Copy it from V8, not from this plan, if they differ.

- [ ] **Step 5: Set `MigrationRollbackIT.LATEST = 15`** and run both tests

Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='CarryForwardMigrationIT,MigrationRollbackIT,SchemaIT,PublishedTablesIT,JdbcPublicationRulesIT'`
Expected: `CarryForwardMigrationIT`, `MigrationRollbackIT`, `SchemaIT` PASS. `JdbcPublicationRulesIT` and `PublishedTablesIT` may FAIL on insert because `origin`/`run_id` are now NOT NULL. Fix any direct `insert into comply.catalog_rule` in test seeds by adding `run_id` (the draft's run) and `origin` `'ACCEPTED'`. Production insert code is fixed in Task 3; until then a failing `JdbcPublicationRulesIT` is expected and noted in the commit.

- [ ] **Step 6: Commit**

```bash
git add platform/comply-adapters/src/main/resources/db platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc
git commit -m "Add V15: rule lineage, carry decisions and an origin-aware catalog_rule insert guard"
```

---

### Task 2: The `CarryForwardPlan` domain function

**Files:**
- Create (all in `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/`): `RuleOrigin.java`, `CarryChoice.java`, `CarryReason.java`, `ChangeKind.java`, `CatalogUnit.java`, `BaseRule.java`, `CarryDecision.java`, `CarryForwardInputs.java`, `PlannedRule.java`, `CarryUnit.java`, `CarryCounts.java`, `CarryForwardPlan.java`
- Modify: `review/domain/FindingCode.java` (append `CARRY_DECISION_MISSING`, `RULE_UNIT_AMBIGUOUS`)
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/CarryForwardPlanTest.java`

**Interfaces:**
- Produces:
  - `enum RuleOrigin { ACCEPTED, CARRIED_IDENTICAL, CARRIED_BY_DECISION }`
  - `enum CarryChoice { KEEP, RETIRE }`
  - `enum CarryReason { EDITORIAL_ONLY, RULE_STILL_ACCURATE, RULE_NO_LONGER_SUPPORTED, AWAITING_NEW_PROPOSAL, OTHER }`
  - `enum ChangeKind { UNIT_CHANGED, SUPPORT_CHANGED }`
  - `record CatalogUnit(String locator, UUID runId, ContentHash bodyHash)`
  - `record BaseRule(UUID ruleId, UUID runId, UUID proposalId, String unitLocator, String predicateJson, ContentHash predicateHash, List<String> supportingLocators)`
  - `record CarryDecision(UUID decisionId, UUID draftId, String unitLocator, UUID baseRuleId, ContentHash baseHash, CarryChoice choice, CarryReason reason, String subjectRef, RecordedInstant decidedAt)`
  - `record CarryForwardInputs(UUID newRunId, List<CatalogUnit> oldCatalog, List<CatalogUnit> newCatalog, List<BaseRule> baseRules, List<AcceptedRule> accepted, List<CarryDecision> decisions)`
  - `record PlannedRule(UUID proposalId, String unitLocator, UUID runId, String predicateJson, ContentHash predicateHash, List<String> supportingLocators, RuleOrigin origin, UUID carriedFrom)`
  - `record CarryUnit(String unitLocator, BaseRule baseRule, ChangeKind changeKind, List<String> changedLocators, ContentHash baseHash, UUID newUnitRunId, CarryDecision effective)` — `effective == null` means pending
  - `record CarryCounts(int accepted, int carriedIdentical, int carriedByDecision, int retired, int removedWithUnit)`
  - `record CarryForwardPlan(List<PlannedRule> rules, List<CarryUnit> decisionUnits, CarryCounts counts, List<FindingCode> findings)` with `static CarryForwardPlan of(CarryForwardInputs in)`, `List<CarryUnit> pending()`, `List<CarryUnit> decided()`, `static ContentHash baseHash(BaseRule rule, Map<String, CatalogUnit> oldCatalog, Map<String, CatalogUnit> newCatalog)`

- [ ] **Step 1: Write the failing tests**

```java
package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-01", "RKG-02", "RKG-03", "RKG-04", "RKG-05"})
class CarryForwardPlanTest {
    static final UUID OLD_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID NEW_A = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    static final UUID RUN_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    static final UUID DRAFT = UUID.fromString("00000000-0000-0000-0000-0000000000d0");

    static ContentHash h(String s) {
        return ContentHash.of(s.getBytes(StandardCharsets.UTF_8));
    }

    static CatalogUnit unit(String locator, UUID run, String body) {
        return new CatalogUnit(locator, run, h(body));
    }

    static BaseRule rule(String locator, UUID run, String... supporting) {
        return new BaseRule(UUID.nameUUIDFromBytes(("rule" + locator + run).getBytes(StandardCharsets.UTF_8)), run,
                UUID.nameUUIDFromBytes(("prop" + locator).getBytes(StandardCharsets.UTF_8)), locator,
                "{\"root\":\"" + locator + "\"}", h("pred" + locator), List.of(supporting));
    }

    static AcceptedRule accepted(String locator, String... supporting) {
        return new AcceptedRule(UUID.nameUUIDFromBytes(("new" + locator).getBytes(StandardCharsets.UTF_8)), locator,
                "{\"new\":\"" + locator + "\"}", h("newpred" + locator), List.of(supporting));
    }

    static CarryDecision decision(CarryUnit u, CarryChoice choice, Instant at) {
        return new CarryDecision(UUID.randomUUID(), DRAFT, u.unitLocator(), u.baseRule().ruleId(), u.baseHash(), choice,
                CarryReason.OTHER, "reviewer", new RecordedInstant(at));
    }

    static Map<String, RuleOrigin> origins(CarryForwardPlan plan) {
        return plan.rules().stream().collect(Collectors.toMap(PlannedRule::unitLocator, PlannedRule::origin));
    }

    /** Old catalog: run A (a/1, a/2) and run B (b/1). New catalog replaces A with NEW_A. */
    static CarryForwardInputs inputs(List<CatalogUnit> newA, List<BaseRule> base, List<AcceptedRule> acc,
                                     List<CarryDecision> decisions) {
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1"), unit("a/2", OLD_A, "a2"), unit("b/1", RUN_B, "b1"));
        List<CatalogUnit> fresh = new ArrayList<>(newA);
        fresh.add(unit("b/1", RUN_B, "b1"));
        return new CarryForwardInputs(NEW_A, old, fresh, base, acc, decisions);
    }

    @Test
    @Tag("RKG-01")
    void RKG01_rulesOfUntouchedRunsAndIdenticalUnitsAreCarried() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(
                List.of(unit("a/1", NEW_A, "a1"), unit("a/2", NEW_A, "a2")),
                List.of(rule("a/1", OLD_A, "a/1"), rule("b/1", RUN_B, "b/1")), List.of(), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(origins(plan)).containsOnly(Map.entry("a/1", RuleOrigin.CARRIED_IDENTICAL),
                Map.entry("b/1", RuleOrigin.CARRIED_IDENTICAL));
        assertThat(plan.rules()).filteredOn(r -> r.unitLocator().equals("a/1")).singleElement()
                .satisfies(r -> {
                    assertThat(r.runId()).isEqualTo(NEW_A);
                    assertThat(r.carriedFrom()).isEqualTo(rule("a/1", OLD_A).ruleId());
                });
        assertThat(plan.rules()).filteredOn(r -> r.unitLocator().equals("b/1")).singleElement()
                .extracting(PlannedRule::runId).isEqualTo(RUN_B);
        assertThat(plan.counts()).isEqualTo(new CarryCounts(0, 2, 0, 0, 0));
    }

    @Test
    @Tag("RKG-02")
    void RKG02_anAcceptedRuleReplacesTheBaseRuleForItsUnit() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(accepted("a/1", "a/1")), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.ACCEPTED);
            assertThat(r.carriedFrom()).isNull();
            assertThat(r.runId()).isEqualTo(NEW_A);
        });
        assertThat(plan.decisionUnits()).isEmpty();
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aChangedUnitWithoutARuleNeedsADecision() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
        assertThat(plan.rules()).isEmpty();
        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.changeKind()).isEqualTo(ChangeKind.UNIT_CHANGED);
            assertThat(u.changedLocators()).containsExactly("a/1");
            assertThat(u.newUnitRunId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-03")
    void RKG03_keepCarriesByDecisionAndRetireOmits() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1-changed"), unit("a/2", NEW_A, "a2-changed")),
                List.of(rule("a/1", OLD_A, "a/1"), rule("a/2", OLD_A, "a/2")), List.of(), List.of());
        List<CarryUnit> pending = CarryForwardPlan.of(base).pending();
        Instant t = Instant.parse("2026-12-24T10:00:00Z");
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(base.newRunId(), base.oldCatalog(),
                base.newCatalog(), base.baseRules(), List.of(),
                List.of(decision(pending.get(0), CarryChoice.KEEP, t), decision(pending.get(1), CarryChoice.RETIRE, t))));

        assertThat(plan.findings()).isEmpty();
        assertThat(origins(plan)).containsOnly(Map.entry("a/1", RuleOrigin.CARRIED_BY_DECISION));
        assertThat(plan.counts()).isEqualTo(new CarryCounts(0, 0, 1, 1, 0));
        assertThat(plan.decided()).hasSize(2);
    }

    @Test
    @Tag("RKG-03")
    void RKG03_theNewestDecisionWinsAndAStaleHashIsIgnored() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of());
        CarryUnit u = CarryForwardPlan.of(base).pending().get(0);
        CarryDecision older = decision(u, CarryChoice.RETIRE, Instant.parse("2026-12-24T10:00:00Z"));
        CarryDecision newer = decision(u, CarryChoice.KEEP, Instant.parse("2026-12-24T11:00:00Z"));
        CarryDecision stale = new CarryDecision(UUID.randomUUID(), DRAFT, "a/1", u.baseRule().ruleId(), h("other"),
                CarryChoice.KEEP, CarryReason.OTHER, "reviewer", new RecordedInstant(Instant.parse("2026-12-24T12:00:00Z")));

        assertThat(origins(CarryForwardPlan.of(withDecisions(base, older, newer))))
                .containsOnly(Map.entry("a/1", RuleOrigin.CARRIED_BY_DECISION));
        assertThat(CarryForwardPlan.of(withDecisions(base, older, newer, stale)).findings())
                .containsExactly(FindingCode.CARRY_DECISION_MISSING);
    }

    static CarryForwardInputs withDecisions(CarryForwardInputs in, CarryDecision... ds) {
        return new CarryForwardInputs(in.newRunId(), in.oldCatalog(), in.newCatalog(), in.baseRules(), in.accepted(),
                List.of(ds));
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aChangedSupportingUnitNeedsADecisionEvenAcrossRuns() {
        // a/1 is unchanged but cites b/1; the publication replaces run B's b/1 (new catalog with changed b/1).
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1"), unit("b/1", RUN_B, "b1"));
        UUID newB = UUID.randomUUID();
        List<CatalogUnit> fresh = List.of(unit("a/1", OLD_A, "a1"), unit("b/1", newB, "b1-changed"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(newB, old, fresh,
                List.of(rule("a/1", OLD_A, "a/1", "b/1")), List.of(), List.of()));

        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.changeKind()).isEqualTo(ChangeKind.SUPPORT_CHANGED);
            assertThat(u.changedLocators()).containsExactly("b/1");
        });
    }

    @Test
    @Tag("RKG-04")
    void RKG04_aRuleWhoseUnitIsGoneIsRemovedWithoutADecision() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/2", NEW_A, "a2")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).isEmpty();
        assertThat(plan.counts().removedWithUnit()).isEqualTo(1);
    }

    @Test
    @Tag("RKG-04")
    void RKG04_aKeptRuleWhoseSupportingUnitVanishedFailsLocatorMissing() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1")),
                List.of(rule("a/1", OLD_A, "a/1", "a/2")), List.of(), List.of());
        CarryUnit u = CarryForwardPlan.of(base).pending().get(0);
        CarryForwardPlan plan = CarryForwardPlan.of(withDecisions(base,
                decision(u, CarryChoice.KEEP, Instant.parse("2026-12-24T10:00:00Z"))));

        assertThat(u.changeKind()).isEqualTo(ChangeKind.SUPPORT_CHANGED);
        assertThat(plan.findings()).containsExactly(FindingCode.LOCATOR_MISSING);
    }

    @Test
    @Tag("RKG-05")
    void RKG05_twoAcceptedRulesForOneLocatorAreAmbiguous() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/1", NEW_A, "a1")), List.of(),
                List.of(accepted("a/1", "a/1"), new AcceptedRule(UUID.randomUUID(), "a/1", "{}", h("x"),
                        List.of("a/1"))), List.of()));

        assertThat(plan.findings()).contains(FindingCode.RULE_UNIT_AMBIGUOUS);
    }

    @Test
    @Tag("RKG-05")
    void RKG05_aDuplicateLocatorAcrossRunsIsADuplicateCitation() {
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1"), unit("a/1", RUN_B, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, List.of(), fresh, List.of(),
                List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.DUPLICATE_CITATION);
    }

    @Test
    @Tag("RKG-01")
    void RKG01_emptyBaseAndSelfCitationAreHandled() {
        CarryForwardPlan first = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, List.of(),
                List.of(unit("a/1", NEW_A, "a1")), List.of(), List.of(accepted("a/1", "a/1")), List.of()));
        assertThat(first.findings()).isEmpty();
        assertThat(first.counts()).isEqualTo(new CarryCounts(1, 0, 0, 0, 0));
        assertThat(first.rules()).extracting(PlannedRule::unitLocator).containsExactly("a/1");
    }

    @Test
    @Tag("RKG-03")
    void RKG03_theBaseHashChangesWithAnyInput() {
        BaseRule r = rule("a/1", OLD_A, "a/1", "a/2");
        Map<String, CatalogUnit> old = Map.of("a/1", unit("a/1", OLD_A, "a1"), "a/2", unit("a/2", OLD_A, "a2"));
        Map<String, CatalogUnit> fresh = Map.of("a/1", unit("a/1", NEW_A, "a1x"), "a/2", unit("a/2", NEW_A, "a2"));
        Map<String, CatalogUnit> fresher = Map.of("a/1", unit("a/1", NEW_A, "a1x"), "a/2", unit("a/2", NEW_A, "a2y"));

        assertThat(CarryForwardPlan.baseHash(r, old, fresh)).isEqualTo(CarryForwardPlan.baseHash(r, old, fresh));
        assertThat(CarryForwardPlan.baseHash(r, old, fresh)).isNotEqualTo(CarryForwardPlan.baseHash(r, old, fresher));
    }
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `./mvnw -q -pl comply-core test -Dtest=CarryForwardPlanTest`
Expected: compilation FAIL (types missing).

- [ ] **Step 3: Write the types**

`FindingCode.java`: append after `FACT_UNDEFINED`:
```java
    FACT_UNDEFINED,
    CARRY_DECISION_MISSING,
    RULE_UNIT_AMBIGUOUS
```
Add `"RKG-03", "RKG-05"` to its `@Implements`.

Enums (one file each, package `io.github.mjh5153.comply.review.domain`, `@Implements({"RKG-03"})` except `RuleOrigin` which is `RKG-02`):
```java
/** How a rule entered its ruleset (spec §3). */
@Implements({"RKG-02"})
public enum RuleOrigin { ACCEPTED, CARRIED_IDENTICAL, CARRIED_BY_DECISION }
```
```java
/** A reviewer's answer for a rule whose unit or supporting unit changed (spec §2 D4). */
@Implements({"RKG-03"})
public enum CarryChoice { KEEP, RETIRE }
```
```java
/** Fixed reasons for a carry decision (spec §3); never free text. */
@Implements({"RKG-03"})
public enum CarryReason { EDITORIAL_ONLY, RULE_STILL_ACCURATE, RULE_NO_LONGER_SUPPORTED, AWAITING_NEW_PROPOSAL, OTHER }
```
```java
/** Why a decision is needed: the rule's own unit changed, or only a supporting unit did. */
@Implements({"RKG-03"})
public enum ChangeKind { UNIT_CHANGED, SUPPORT_CHANGED }
```

Records:
```java
/** One unit of a catalog as carry-forward compares it: identity and a semantic body hash, never text. */
@Implements({"RKG-02"})
public record CatalogUnit(String locator, UUID runId, ContentHash bodyHash) {
    public CatalogUnit {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(bodyHash, "bodyHash");
    }
}
```
```java
/** A published rule a new ruleset may carry: the catalog_rule row of the newest ruleset holding its run. */
@Implements({"RKG-01"})
public record BaseRule(UUID ruleId, UUID runId, UUID proposalId, String unitLocator, String predicateJson,
                       ContentHash predicateHash, List<String> supportingLocators) {
    public BaseRule {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicateJson, "predicateJson");
        Objects.requireNonNull(predicateHash, "predicateHash");
        supportingLocators = List.copyOf(supportingLocators);
    }
}
```
```java
/** One recorded reviewer answer (rule_carry_decision). Only the newest per (draft, locator) counts. */
@Implements({"RKG-03", "RKG-06"})
public record CarryDecision(UUID decisionId, UUID draftId, String unitLocator, UUID baseRuleId, ContentHash baseHash,
                            CarryChoice choice, CarryReason reason, String subjectRef, RecordedInstant decidedAt) {
    public CarryDecision {
        Objects.requireNonNull(decisionId, "decisionId");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(baseRuleId, "baseRuleId");
        Objects.requireNonNull(baseHash, "baseHash");
        Objects.requireNonNull(choice, "choice");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(subjectRef, "subjectRef");
        Objects.requireNonNull(decidedAt, "decidedAt");
    }

    /** Newest first: decided_at, then decision_id as its string, which matches PostgreSQL uuid ordering. */
    boolean newerThan(CarryDecision other) {
        int byTime = decidedAt.value().compareTo(other.decidedAt.value());
        return byTime != 0 ? byTime > 0 : decisionId.toString().compareTo(other.decisionId.toString()) > 0;
    }
}
```
```java
/** Everything CarryForwardPlan reads (spec §4 Inputs). The adapter loads it in one consistent transaction. */
@Implements({"RKG-01"})
public record CarryForwardInputs(UUID newRunId, List<CatalogUnit> oldCatalog, List<CatalogUnit> newCatalog,
                                 List<BaseRule> baseRules, List<AcceptedRule> accepted, List<CarryDecision> decisions) {
    public CarryForwardInputs {
        Objects.requireNonNull(newRunId, "newRunId");
        oldCatalog = List.copyOf(oldCatalog);
        newCatalog = List.copyOf(newCatalog);
        baseRules = List.copyOf(baseRules);
        accepted = List.copyOf(accepted);
        decisions = List.copyOf(decisions);
    }
}
```
```java
/** A rule the next ruleset will hold, with its lineage (catalog_rule row to insert). */
@Implements({"RKG-02"})
public record PlannedRule(UUID proposalId, String unitLocator, UUID runId, String predicateJson, ContentHash predicateHash,
                          List<String> supportingLocators, RuleOrigin origin, UUID carriedFrom) {
    public PlannedRule {
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(predicateJson, "predicateJson");
        Objects.requireNonNull(predicateHash, "predicateHash");
        Objects.requireNonNull(origin, "origin");
        supportingLocators = List.copyOf(supportingLocators);
        if ((origin == RuleOrigin.ACCEPTED) != (carriedFrom == null)) {
            throw new IllegalArgumentException("carriedFrom is set exactly when the rule is carried");
        }
    }
}
```
```java
/** A base rule that needs a reviewer decision; effective is null while it is pending. */
@Implements({"RKG-03"})
public record CarryUnit(String unitLocator, BaseRule baseRule, ChangeKind changeKind, List<String> changedLocators,
                        ContentHash baseHash, UUID newUnitRunId, CarryDecision effective) {
    public CarryUnit {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(baseRule, "baseRule");
        Objects.requireNonNull(changeKind, "changeKind");
        Objects.requireNonNull(baseHash, "baseHash");
        Objects.requireNonNull(newUnitRunId, "newUnitRunId");
        changedLocators = List.copyOf(changedLocators);
    }

    public boolean pending() {
        return effective == null;
    }
}
```
```java
/** Outcome counts of one plan (publish response, spec §5). */
@Implements({"RKG-09"})
public record CarryCounts(int accepted, int carriedIdentical, int carriedByDecision, int retired, int removedWithUnit) {
}
```

- [ ] **Step 4: Write `CarryForwardPlan`**

```java
package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Spec §4: the next ruleset from the old and new catalog, the base rules, the draft's accepted proposals and the
 * reviewer's carry decisions. Pure and deterministic; validation, the carry-forward read and publication all call it,
 * so validation predicts publication exactly.
 */
@Implements({"RKG-01", "RKG-02", "RKG-03", "RKG-04", "RKG-05"})
public record CarryForwardPlan(List<PlannedRule> rules, List<CarryUnit> decisionUnits, CarryCounts counts,
                               List<FindingCode> findings) {
    private static final String MISSING = "-";

    public CarryForwardPlan {
        rules = List.copyOf(rules);
        decisionUnits = List.copyOf(decisionUnits);
        findings = List.copyOf(findings);
    }

    public List<CarryUnit> pending() {
        return decisionUnits.stream().filter(CarryUnit::pending).toList();
    }

    public List<CarryUnit> decided() {
        return decisionUnits.stream().filter(u -> !u.pending()).toList();
    }

    public static CarryForwardPlan of(CarryForwardInputs in) {
        EnumSet<FindingCode> findings = EnumSet.noneOf(FindingCode.class);
        Map<String, CatalogUnit> oldCatalog = index(in.oldCatalog(), findings);
        Map<String, CatalogUnit> newCatalog = index(in.newCatalog(), findings);

        Map<String, List<AcceptedRule>> acceptedByLocator = new TreeMap<>();
        in.accepted().forEach(a -> acceptedByLocator.computeIfAbsent(a.unitLocator(), k -> new ArrayList<>()).add(a));
        Map<String, List<BaseRule>> baseByLocator = new TreeMap<>();
        in.baseRules().forEach(b -> baseByLocator.computeIfAbsent(b.unitLocator(), k -> new ArrayList<>()).add(b));
        if (acceptedByLocator.values().stream().anyMatch(l -> l.size() > 1)
                || baseByLocator.values().stream().anyMatch(l -> l.size() > 1)) {
            findings.add(FindingCode.RULE_UNIT_AMBIGUOUS);
        }
        Map<String, CarryDecision> effective = new HashMap<>();
        for (CarryDecision d : in.decisions()) {
            effective.merge(d.unitLocator(), d, (a, b) -> b.newerThan(a) ? b : a);
        }

        List<PlannedRule> rules = new ArrayList<>();
        List<CarryUnit> units = new ArrayList<>();
        int accepted = 0;
        int carriedIdentical = 0;
        int carriedByDecision = 0;
        int retired = 0;
        int removed = 0;

        for (Map.Entry<String, List<AcceptedRule>> e : acceptedByLocator.entrySet()) {
            AcceptedRule a = e.getValue().get(0);
            rules.add(new PlannedRule(a.proposalId(), a.unitLocator(), in.newRunId(), a.predicateJson(),
                    a.predicateHash(), a.supportingLocators(), RuleOrigin.ACCEPTED, null));
            accepted++;
        }
        for (Map.Entry<String, List<BaseRule>> e : baseByLocator.entrySet()) {
            String locator = e.getKey();
            BaseRule r = e.getValue().get(0);
            if (acceptedByLocator.containsKey(locator)) {
                continue; // replaced by the accepted rule
            }
            CatalogUnit target = newCatalog.get(locator);
            if (target == null) {
                removed++;
                continue;
            }
            List<String> changed = new ArrayList<>();
            if (!same(locator, oldCatalog, newCatalog)) {
                changed.add(locator);
            }
            r.supportingLocators().stream().distinct().sorted()
                    .filter(s -> !s.equals(locator) && !same(s, oldCatalog, newCatalog)).forEach(changed::add);
            if (changed.isEmpty()) {
                rules.add(carried(r, target, RuleOrigin.CARRIED_IDENTICAL));
                carriedIdentical++;
                continue;
            }
            ChangeKind kind = changed.contains(locator) ? ChangeKind.UNIT_CHANGED : ChangeKind.SUPPORT_CHANGED;
            ContentHash hash = baseHash(r, oldCatalog, newCatalog);
            CarryDecision d = effective.get(locator);
            boolean valid = d != null && d.baseRuleId().equals(r.ruleId()) && d.baseHash().equals(hash);
            units.add(new CarryUnit(locator, r, kind, changed, hash, target.runId(), valid ? d : null));
            if (!valid) {
                findings.add(FindingCode.CARRY_DECISION_MISSING);
            } else if (d.choice() == CarryChoice.KEEP) {
                rules.add(carried(r, target, RuleOrigin.CARRIED_BY_DECISION));
                carriedByDecision++;
            } else {
                retired++;
            }
        }
        for (PlannedRule p : rules) {
            if (!newCatalog.keySet().containsAll(p.supportingLocators())) {
                findings.add(FindingCode.LOCATOR_MISSING);
            }
        }
        rules.sort(Comparator.comparing(PlannedRule::unitLocator));
        return new CarryForwardPlan(rules, units,
                new CarryCounts(accepted, carriedIdentical, carriedByDecision, retired, removed), List.copyOf(findings));
    }

    /**
     * sha256 over the base rule's predicate hash and the old and new body hashes of its unit and each supporting
     * locator (sorted). A decision made against another base no longer matches (spec §3).
     */
    public static ContentHash baseHash(BaseRule rule, Map<String, CatalogUnit> oldCatalog,
                                       Map<String, CatalogUnit> newCatalog) {
        StringBuilder s = new StringBuilder("carry/1\n").append(rule.predicateHash().value()).append('\n');
        line(s, rule.unitLocator(), oldCatalog, newCatalog);
        rule.supportingLocators().stream().distinct().sorted().forEach(l -> line(s, l, oldCatalog, newCatalog));
        return ContentHash.of(s.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void line(StringBuilder s, String locator, Map<String, CatalogUnit> oldC, Map<String, CatalogUnit> newC) {
        s.append(locator).append('\t').append(hashOf(oldC, locator)).append('\t').append(hashOf(newC, locator)).append('\n');
    }

    private static String hashOf(Map<String, CatalogUnit> catalog, String locator) {
        CatalogUnit u = catalog.get(locator);
        return u == null ? MISSING : u.bodyHash().value();
    }

    private static boolean same(String locator, Map<String, CatalogUnit> oldC, Map<String, CatalogUnit> newC) {
        CatalogUnit a = oldC.get(locator);
        CatalogUnit b = newC.get(locator);
        return a != null && b != null && a.bodyHash().equals(b.bodyHash());
    }

    private static PlannedRule carried(BaseRule r, CatalogUnit target, RuleOrigin origin) {
        return new PlannedRule(r.proposalId(), r.unitLocator(), target.runId(), r.predicateJson(), r.predicateHash(),
                r.supportingLocators(), origin, r.ruleId());
    }

    private static Map<String, CatalogUnit> index(List<CatalogUnit> units, EnumSet<FindingCode> findings) {
        Map<String, CatalogUnit> byLocator = new LinkedHashMap<>();
        for (CatalogUnit u : units) {
            if (byLocator.putIfAbsent(u.locator(), u) != null) {
                findings.add(FindingCode.DUPLICATE_CITATION);
            }
        }
        return byLocator;
    }
}
```

`EnumSet` iterates in declaration order, so `findings` comes out in `FindingCode` order, as `DraftValidator` does.

- [ ] **Step 5: Run the tests**

Run: `./mvnw -q -pl comply-core test -Dtest=CarryForwardPlanTest`
Expected: PASS (13 tests).

- [ ] **Step 6: Commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/CarryForwardPlanTest.java
git commit -m "Add CarryForwardPlan: deterministic carry-forward of rules between rulesets"
```

---

### Task 3: Publication uses the plan

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/port/PublicationTx.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/ReviewResult.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/PublicationService.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/CarryForwardData.java`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcPublicationTx.java`
- Modify: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/ReviewFakes.java`, `PublicationServiceTest.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcCarryForwardPublicationIT.java`

**Interfaces:**
- Consumes: Task 2 types; `CarryForwardPlan.of`.
- Produces:
  - `PublicationTx.carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current): CarryForwardInputs`
  - `PublicationTx.insertRules(RulesetVersionId ruleset, List<PlannedRule> rules, RecordedInstant at)` (signature change)
  - `ReviewResult(..., CarryCounts carryForward)`: an 8th component; the 7-argument constructor stays and passes `null`.
  - `CarryForwardData.inputs(JdbcClient jdbc, UUID draftId, MemberRun newRun, List<MemberRun> current): CarryForwardInputs` (package-private, static)

- [ ] **Step 1: Write the failing integration test**

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-01", "RKG-02", "RKG-09"})
class JdbcCarryForwardPublicationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("RKG-01")
    void RKG01_publishingAnotherRequestKeepsTheFirstRequestsRules() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        ReviewResult a = w.release("a1");
        w.run("b1", "part-b", ScenarioWorld.control("nist:sc-1", "Comms policy"));
        w.propose("b1", "nist:sc-1", ScenarioWorld.baseline("HIGH"), "nist:sc-1");
        w.accept("b1", "nist:sc-1");
        ReviewResult b = w.release("b1");

        assertThat(w.ruleOrigins(b.rulesetVersionId().value()))
                .containsExactly("nist:ac-1=CARRIED_IDENTICAL", "nist:sc-1=ACCEPTED");
        assertThat(b.carryForward()).isEqualTo(new CarryCounts(1, 1, 0, 0, 0));
        assertThat(w.ruleOrigins(a.rulesetVersionId().value())).containsExactly("nist:ac-1=ACCEPTED");
    }

    @Test
    @Tag("RKG-02")
    void RKG02_theInsertGuardRefusesACarriedRowThatDiffersFromItsBase() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        ReviewResult a = w.release("a1");

        assertThatThrownBy(() -> w.insertTamperedCarriedRule(a.rulesetVersionId().value()))
                .hasMessageContaining("must copy an earlier rule exactly");
    }
}
```

This test uses `ScenarioWorld` from Task 9. Build Task 9's `ScenarioWorld` first, or temporarily inline the
equivalent `ReviewSeeds`/`AgentSeeds` calls and move them to `ScenarioWorld` in Task 9. **Recommended order: do Task 9
Steps 1–4 (`ScenarioWorld`) right after Task 2, then come back here.** `ScenarioWorld.insertTamperedCarriedRule(rulesetId)`
inserts, as admin, a `CARRIED_IDENTICAL` row copying the ruleset's first rule with a different `predicate_hash`, into
a new catalog and ruleset version built by the admin connection.

- [ ] **Step 2: Run it to verify it fails**

Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=JdbcCarryForwardPublicationIT`
Expected: FAIL — `ReviewResult.carryForward()` missing (compile), or b's ruleset holds only `nist:sc-1`.

- [ ] **Step 3: Change the port and `ReviewResult`**

`PublicationTx` — replace `insertRules` and add the reader:
```java
    /** Spec §4 inputs for the draft's run against the current catalog, read in this transaction. */
    CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current);

    /** Inserts the planned rules, with their lineage, into catalog_rule under the ruleset (RKG-0). */
    void insertRules(RulesetVersionId ruleset, List<PlannedRule> rules, RecordedInstant at);
```
Add `"RKG-01"` to its `@Implements`.

`ReviewResult`:
```java
@Implements({"FR-07", "FR-13", "RKG-09"})
public record ReviewResult(UUID draftId, DraftState state, long version, ReviewOutcome outcome, List<FindingCode> findings,
                           CatalogVersionId catalogVersionId, RulesetVersionId rulesetVersionId,
                           CarryCounts carryForward) {
    public ReviewResult {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(outcome, "outcome");
        findings = List.copyOf(findings);
    }

    /** Every action but publish: no carry-forward counts. */
    public ReviewResult(UUID draftId, DraftState state, long version, ReviewOutcome outcome, List<FindingCode> findings,
                        CatalogVersionId catalogVersionId, RulesetVersionId rulesetVersionId) {
        this(draftId, state, version, outcome, findings, catalogVersionId, rulesetVersionId, null);
    }
}
```

- [ ] **Step 4: Change `PublicationService.publishIn`**

Replace from `List<AcceptedRule> rules = tx.acceptedRules(draftId);` up to and including
`tx.insertRules(ruleset.id(), rules, at);` with:
```java
        CarryForwardPlan plan = CarryForwardPlan.of(tx.carryForwardInputs(draftId, run.run(), current));
        if (!plan.findings().isEmpty()) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }

        Instant now = clock.instant();
        RecordedInstant at = new RecordedInstant(now);
        LocalDate day = now.atOffset(ZoneOffset.UTC).toLocalDate();
        CatalogVersion catalog = new CatalogVersion(CatalogVersionId.on(day, tx.nextCatalogSequence(day)), draftId,
                pointer.catalogVersionId(), CatalogMembership.next(current, run.run()), actor.subjectRef(), at,
                Scope.sharedCatalog());
        RulesetVersion ruleset = RulesetVersion.forRules(catalog, plan.rules().size());

        tx.insertCatalogVersion(catalog);
        tx.insertMembers(catalog);
        tx.insertRulesetVersion(ruleset);
        tx.insertRules(ruleset.id(), plan.rules(), at);
```
and the final `return` to:
```java
        return new ReviewResult(draftId, DraftState.PUBLISHED, draft.version() + 1, ReviewOutcome.SUCCEEDED, List.of(),
                catalog.id(), ruleset.id(), plan.counts());
```
Remove the now-unused `AcceptedRule` import; add imports for `CarryForwardPlan`. Add `"RKG-01", "RKG-03"` to
`@Implements`. The Javadoc gains: "Carry-forward (RKG-0): the ruleset is `CarryForwardPlan`'s rules; any plan finding
refuses the publication."

- [ ] **Step 5: Write `CarryForwardData`**

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Loads CarryForwardInputs (spec §4) with the caller's connection and transaction: publication's SERIALIZABLE one,
 * or the review repository's read-only one. Body hashes are computed in SQL, so no unit text leaves the database.
 */
@Implements({"RKG-01", "RKG-03"})
final class CarryForwardData {
    private CarryForwardData() {
    }

    static CarryForwardInputs inputs(JdbcClient jdbc, UUID draftId, MemberRun newRun, List<MemberRun> current) {
        List<UUID> oldRuns = current.stream().map(MemberRun::runId).toList();
        List<UUID> newRuns = new ArrayList<>();
        for (MemberRun m : current) {
            boolean sameRequest = m.sourceId().equals(newRun.sourceId()) && m.requestKey().equals(newRun.requestKey());
            if (!sameRequest) {
                newRuns.add(m.runId());
            }
        }
        newRuns.add(newRun.runId());
        return new CarryForwardInputs(newRun.runId(), units(jdbc, oldRuns), units(jdbc, newRuns),
                baseRules(jdbc, oldRuns), accepted(jdbc, draftId), decisions(jdbc, draftId));
    }

    static List<CatalogUnit> units(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select run_id, locator,
                               'sha256:' || encode(sha256(convert_to(body::text, 'UTF8')), 'hex') as body_hash
                        from comply.normalized_unit where run_id = any(:runs) order by locator, run_id""")
                .param("runs", runs.toArray(UUID[]::new))
                .query((rs, n) -> new CatalogUnit(rs.getString("locator"), rs.getObject("run_id", UUID.class),
                        ContentHash.parse(rs.getString("body_hash"))))
                .list();
    }

    /** For each run, its rules in the newest ruleset that holds any: this also recovers rules dropped before V15. */
    static List<BaseRule> baseRules(JdbcClient jdbc, List<UUID> runs) {
        if (runs.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        select c.rule_id, c.run_id, c.proposal_id, c.unit_locator, c.predicate::text as predicate,
                               c.predicate_hash, c.supporting_locators
                        from comply.catalog_rule c
                        where c.run_id = any(:runs)
                          and c.ruleset_version_id = (
                              select c2.ruleset_version_id
                              from comply.catalog_rule c2
                              join comply.ruleset_version rv on rv.ruleset_version_id = c2.ruleset_version_id
                              join comply.catalog_version cv on cv.catalog_version_id = rv.catalog_version_id
                              where c2.run_id = c.run_id
                              order by cv.published_at desc, cv.catalog_version_id desc
                              limit 1)
                        order by c.unit_locator""")
                .param("runs", runs.toArray(UUID[]::new))
                .query((rs, n) -> new BaseRule(rs.getObject("rule_id", UUID.class), rs.getObject("run_id", UUID.class),
                        rs.getObject("proposal_id", UUID.class), rs.getString("unit_locator"), rs.getString("predicate"),
                        ContentHash.parse(rs.getString("predicate_hash")),
                        List.of((String[]) rs.getArray("supporting_locators").getArray())))
                .list();
    }

    static List<AcceptedRule> accepted(JdbcClient jdbc, UUID draftId) {
        return jdbc.sql("""
                        select proposal_id, unit_locator, (body -> 'predicate')::text as predicate,
                               array(select jsonb_array_elements_text(body -> 'supportingLocators')) as locators
                        from comply.rule_proposal
                        where draft_id = :d and status = 'ACCEPTED'
                        order by unit_locator, proposal_id""")
                .param("d", draftId)
                .query((rs, n) -> {
                    String predicate = rs.getString("predicate");
                    return new AcceptedRule(rs.getObject("proposal_id", UUID.class), rs.getString("unit_locator"),
                            predicate, ContentHash.of(predicate.getBytes(StandardCharsets.UTF_8)),
                            List.of((String[]) rs.getArray("locators").getArray()));
                })
                .list();
    }

    static List<CarryDecision> decisions(JdbcClient jdbc, UUID draftId) {
        return jdbc.sql("""
                        select decision_id, unit_locator, base_rule_id, base_hash, decision, reason, subject_ref, decided_at
                        from comply.rule_carry_decision where draft_id = :d
                        order by unit_locator, decided_at, decision_id""")
                .param("d", draftId)
                .query((rs, n) -> new CarryDecision(rs.getObject("decision_id", UUID.class), draftId,
                        rs.getString("unit_locator"), rs.getObject("base_rule_id", UUID.class),
                        ContentHash.parse(rs.getString("base_hash")), CarryChoice.valueOf(rs.getString("decision")),
                        CarryReason.valueOf(rs.getString("reason")), rs.getString("subject_ref"),
                        new RecordedInstant(rs.getObject("decided_at", OffsetDateTime.class).toInstant())))
                .list();
    }
}
```

`MemberRun.sourceId()` is a `SourceId` value: compare with `equals`, as `sameRequest` does.

- [ ] **Step 6: Change `JdbcPublicationTx`**

Make `acceptedRules` delegate to `CarryForwardData.accepted(jdbc, draftId)`, so the SQL is not duplicated. Add:
```java
    @Override
    public CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current) {
        return CarryForwardData.inputs(jdbc, draftId, newRun, current);
    }
```
Replace `insertRules`:
```java
    @Override
    public void insertRules(RulesetVersionId ruleset, List<PlannedRule> rules, RecordedInstant at) {
        for (PlannedRule r : rules) {
            jdbc.sql("""
                            insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator,
                                predicate, predicate_hash, supporting_locators, created_at, run_id, origin, carried_from)
                            values (:id, :ruleset, :proposal, :locator, cast(:predicate as jsonb), :hash, :locators, :at,
                                :run, :origin, :carriedFrom)""")
                    .param("id", UUID.randomUUID()).param("ruleset", ruleset.value())
                    .param("proposal", r.proposalId()).param("locator", r.unitLocator())
                    .param("predicate", r.predicateJson()).param("hash", r.predicateHash().value())
                    .param("locators", r.supportingLocators().toArray(String[]::new))
                    .param("at", at.value().atOffset(ZoneOffset.UTC))
                    .param("run", r.runId()).param("origin", r.origin().name()).param("carriedFrom", r.carriedFrom())
                    .update();
        }
    }
```
A carried rule's predicate goes through `cast(:predicate as jsonb)` from the base's `predicate::text`, so it is
jsonb-equal to the base. The guard compares jsonb values, so it passes.

- [ ] **Step 7: Update the core fakes and unit test**

In `ReviewFakes.Store`, replace `insertRules(RulesetVersionId, List<AcceptedRule>, RecordedInstant)` with the
`List<PlannedRule>` version, storing the planned rules in the field the tests read. Add:
```java
        /** Set by a test to drive carry-forward; by default the accepted rules over a catalog holding their locators. */
        CarryForwardInputs carry;

        @Override
        public CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current) {
            if (carry != null) {
                return carry;
            }
            List<AcceptedRule> accepted = acceptedRules(draftId);
            List<CatalogUnit> units = accepted.stream()
                    .flatMap(a -> java.util.stream.Stream.concat(java.util.stream.Stream.of(a.unitLocator()),
                            a.supportingLocators().stream()))
                    .distinct().map(l -> new CatalogUnit(l, newRun.runId(),
                            ContentHash.of(l.getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                    .toList();
            return new CarryForwardInputs(newRun.runId(), List.of(), units, List.of(), accepted, List.of());
        }
```
In `PublicationServiceTest`, adapt any assertion on inserted rules to `PlannedRule` (origin `ACCEPTED`). Add one test:
```java
    @Test
    @Tag("RKG-03")
    void RKG03_aPlanFindingRefusesPublicationAndWritesNothing() {
        // Arrange an approved draft as the existing tests do, then:
        store.carry = new CarryForwardInputs(RUN_ID, List.of(new CatalogUnit("a/1", OTHER_RUN, ContentHash.of(new byte[] {1}))),
                List.of(new CatalogUnit("a/1", RUN_ID, ContentHash.of(new byte[] {2}))),
                List.of(new BaseRule(UUID.randomUUID(), OTHER_RUN, UUID.randomUUID(), "a/1", "{}",
                        ContentHash.of(new byte[] {3}), List.of("a/1"))), List.of(), List.of());
        assertThatThrownBy(() -> service.publish(draftId, PUBLISHER)).isInstanceOf(ReviewException.class)
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.insertedRulesets()).isEmpty();
    }
```
Use the names this test class already uses for the arranged draft, its run ID, the store field and the "nothing
written" check. Read the existing tests first and reuse them; `RUN_ID`, `OTHER_RUN`, `insertedRulesets()` are
placeholders only if no equivalent exists, in which case add them to `ReviewFakes`.

- [ ] **Step 8: Run unit and integration tests**

Run: `./mvnw -q -pl comply-core test -Dtest='PublicationServiceTest,ReviewServiceTest,CarryForwardPlanTest'`
Expected: PASS.
Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='JdbcCarryForwardPublicationIT,JdbcPublicationRepositoryIT,JdbcPublicationRulesIT,PublisherRuleGuardsIT'`
Expected: PASS. `PublisherRuleGuardsIT` may assert the old guard message for a wrong-draft proposal: the message is
unchanged for `ACCEPTED` rows, so it should still pass. If it inserts rows without `run_id`/`origin`, add them.

- [ ] **Step 9: Commit**

```bash
git add platform/comply-core platform/comply-adapters
git commit -m "Publish the carry-forward plan: rulesets keep still-valid rules with lineage"
```

---

### Task 4: Validation reports carry-forward findings

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/port/DraftRepository.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/ReviewService.java`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcReviewRepository.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/ReviewServiceTest.java` (add), `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcReviewRepositoryIT.java` (add)

**Interfaces:**
- Consumes: `CarryForwardData.inputs`, `CarryForwardPlan.of`.
- Produces: `DraftRepository.carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current): CarryForwardInputs` (same signature as `PublicationTx`, so `ReviewFakes.Store` implements both with one method).

- [ ] **Step 1: Write the failing unit test** (in `ReviewServiceTest`)

```java
    @Test
    @Tag("RKG-03")
    void RKG03_validationFailsWithCarryDecisionMissingWhenAChangedRuleHasNoDecision() {
        // Arrange a DRAFT_PARSED draft the way the existing validate tests do (store.add...), then:
        store.carry = new CarryForwardInputs(runIdOf(draft), List.of(new CatalogUnit("a/1", UUID.randomUUID(),
                ContentHash.of(new byte[] {1}))), List.of(new CatalogUnit("a/1", runIdOf(draft),
                ContentHash.of(new byte[] {2}))), List.of(new BaseRule(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "a/1", "{}", ContentHash.of(new byte[] {3}), List.of("a/1"))), List.of(), List.of());

        ReviewResult r = service.validate(draft.draftId(), REVIEWER);

        assertThat(r.outcome()).isEqualTo(ReviewOutcome.FAILED);
        assertThat(r.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
    }
```
Use the class's existing draft fixture, service and reviewer actor. `runIdOf(draft)` = `draft.run().runId()`.

- [ ] **Step 2: Run to verify it fails**

Run: `./mvnw -q -pl comply-core test -Dtest=ReviewServiceTest`
Expected: FAIL — validate succeeds.

- [ ] **Step 3: Implement**

`DraftRepository` adds:
```java
    /** Spec §4 inputs for the draft's run against the current catalog (one read-only transaction). */
    CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current);
```
`ReviewService.validate`: replace the findings line with:
```java
            List<MemberRun> current = drafts.currentMembers();
            EnumSet<FindingCode> all = EnumSet.noneOf(FindingCode.class);
            all.addAll(DraftValidator.check(draft, current));
            all.addAll(CarryForwardPlan.of(drafts.carryForwardInputs(draftId, draft.run(), current)).findings());
            List<FindingCode> findings = List.copyOf(all);
```
Add `"RKG-03", "RKG-05"` to `@Implements`.

`JdbcReviewRepository`:
```java
    @Override
    public CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current) {
        return guarded(() -> readOnly.execute(status -> CarryForwardData.inputs(jdbc, draftId, newRun, current)));
    }
```

- [ ] **Step 4: Add an adapter IT** (`JdbcReviewRepositoryIT`)

```java
    @Test
    @Tag("RKG-03")
    void RKG03_carryForwardInputsSeeTheBaseRuleAndBothBodyHashes() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        w.release("a1");
        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy, revised"));

        CarryForwardInputs in = w.carryInputs("a2");

        assertThat(in.baseRules()).extracting(BaseRule::unitLocator).contains("nist:ac-1");
        assertThat(CarryForwardPlan.of(in).pending()).extracting(CarryUnit::unitLocator).containsExactly("nist:ac-1");
    }
```
`ScenarioWorld.carryInputs(draftName)` calls `JdbcReviewRepository.carryForwardInputs` with the draft's run and
`currentMembers()`. Other tests share the database, so assert with `contains` on base rules.

- [ ] **Step 5: Run the tests**

Run: `./mvnw -q -pl comply-core test -Dtest=ReviewServiceTest` → PASS
Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=JdbcReviewRepositoryIT` → PASS

- [ ] **Step 6: Commit**

```bash
git add platform/comply-core platform/comply-adapters
git commit -m "Validate carry-forward: report CARRY_DECISION_MISSING and RULE_UNIT_AMBIGUOUS"
```

---

### Task 5: Carry decisions (service and repository)

**Files:**
- Modify: `review/domain/ReviewAction.java` (add `DECIDE_CARRY(ReviewRole.CATALOG_REVIEWER)`), `review/domain/ReviewErrorCode.java` (append `CARRY_NOT_PENDING`, `CARRY_BASE_CHANGED`)
- Create: `review/application/CarryCommand.java`, `CarryItem.java`, `CarryForwardView.java`, `CarryForwardService.java`, `review/application/port/CarryDecisionRepository.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcCarryDecisionRepository.java`
- Modify: `ReviewAdapters.java` (bean)
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/CarryForwardServiceTest.java`, `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcCarryDecisionRepositoryIT.java`

**Interfaces:**
- Consumes: `DraftRepository` (`snapshot`, `currentMembers`, `carryForwardInputs`), `CarryForwardPlan`.
- Produces:
  - `record CarryCommand(String unitLocator, UUID baseRuleId, ContentHash baseHash, CarryChoice choice, CarryReason reason)`
  - `record CarryItem(CarryUnit unit, String oldBodyJson, String newBodyJson)`
  - `record CarryForwardView(String baseCatalogVersionId, CarryCounts counts, List<CarryItem> pending, List<CarryItem> decided)`
  - `interface CarryDecisionRepository { boolean record(CarryDecision decision, AuditEvent event, long expectedDraftVersion); Map<String, String> unitBodies(UUID runId, Collection<String> locators); Optional<String> currentCatalogVersionId(); }`
  - `CarryForwardService(DraftRepository drafts, CarryDecisionRepository decisions, Clock clock)` with `CarryForwardView view(ReviewActor actor, UUID draftId)` and `CarryDecision decide(ReviewActor actor, UUID draftId, CarryCommand command)`
  - Audit event: action `catalog.carry_decision`, target type `rule_carry_decision`, target ref = draft ID, target version = decision ID, scope `Scope.sharedCatalog()`.

- [ ] **Step 1: Write the failing service tests**

```java
package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.application.port.CarryDecisionRepository;
import io.github.mjh5153.comply.review.domain.*;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-03", "RKG-08"})
class CarryForwardServiceTest {
    static final ReviewActor REVIEWER = new ReviewActor("rev", Set.of(ReviewRole.CATALOG_REVIEWER));
    static final ReviewActor PUBLISHER = new ReviewActor("pub", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneOffset.UTC);

    final ReviewFakes.Store drafts = new ReviewFakes.Store();
    final List<CarryDecision> recorded = new ArrayList<>();
    final List<AuditEvent> audited = new ArrayList<>();
    final CarryDecisionRepository repo = new CarryDecisionRepository() {
        @Override
        public boolean record(CarryDecision d, AuditEvent e, long expectedDraftVersion) {
            recorded.add(d);
            audited.add(e);
            return true;
        }

        @Override
        public Map<String, String> unitBodies(UUID runId, Collection<String> locators) {
            Map<String, String> m = new HashMap<>();
            locators.forEach(l -> m.put(l, "{\"run\":\"" + runId + "\"}"));
            return m;
        }

        @Override
        public Optional<String> currentCatalogVersionId() {
            return Optional.of("catalog_2026_12_24_1");
        }
    };
    final CarryForwardService service = new CarryForwardService(drafts, repo, CLOCK);

    /** Arranges one DRAFT_PARSED draft whose a/1 changed against a base rule; returns its id. */
    UUID changedDraft() {
        UUID draftId = drafts.addParsedDraft(); // reuse/extend ReviewFakes: a DRAFT_PARSED snapshot with a run
        UUID run = drafts.snapshot(draftId).orElseThrow().run().runId();
        drafts.carry = new CarryForwardInputs(run,
                List.of(new CatalogUnit("a/1", UUID.randomUUID(), ContentHash.of(new byte[] {1}))),
                List.of(new CatalogUnit("a/1", run, ContentHash.of(new byte[] {2}))),
                List.of(new BaseRule(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "a/1", "{}",
                        ContentHash.of(new byte[] {3}), List.of("a/1"))), List.of(), List.of());
        return draftId;
    }

    @Test
    @Tag("RKG-08")
    void RKG08_viewListsThePendingUnitWithBothBodies() {
        UUID draftId = changedDraft();
        CarryForwardView v = service.view(PUBLISHER, draftId);
        assertThat(v.baseCatalogVersionId()).isEqualTo("catalog_2026_12_24_1");
        assertThat(v.pending()).singleElement().satisfies(i -> {
            assertThat(i.unit().unitLocator()).isEqualTo("a/1");
            assertThat(i.oldBodyJson()).isNotNull();
            assertThat(i.newBodyJson()).isNotNull();
        });
        assertThat(v.decided()).isEmpty();
    }

    @Test
    @Tag("RKG-03")
    void RKG03_decideRecordsADecisionAndAnAuditEvent() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();

        CarryDecision d = service.decide(REVIEWER, draftId,
                new CarryCommand("a/1", u.baseRule().ruleId(), u.baseHash(), CarryChoice.KEEP, CarryReason.EDITORIAL_ONLY));

        assertThat(recorded).containsExactly(d);
        assertThat(audited).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo("catalog.carry_decision");
            assertThat(e.targetRef()).isEqualTo(draftId.toString());
            assertThat(e.targetVersion()).isEqualTo(d.decisionId().toString());
        });
    }

    @Test
    @Tag("RKG-08")
    void RKG08_aStaleHashIsCarryBaseChangedAndAnUnknownLocatorIsCarryNotPending() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();

        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, new CarryCommand("a/1", u.baseRule().ruleId(),
                ContentHash.of(new byte[] {9}), CarryChoice.KEEP, CarryReason.OTHER)))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.CARRY_BASE_CHANGED);
        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, new CarryCommand("z/9", u.baseRule().ruleId(),
                u.baseHash(), CarryChoice.KEEP, CarryReason.OTHER)))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.CARRY_NOT_PENDING);
        assertThat(recorded).isEmpty();
    }

    @Test
    @Tag("RKG-08")
    void RKG08_aPublisherCannotDecideAndAnApprovedDraftIsAnIllegalTransition() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();
        CarryCommand keep = new CarryCommand("a/1", u.baseRule().ruleId(), u.baseHash(), CarryChoice.KEEP,
                CarryReason.OTHER);

        assertThatThrownBy(() -> service.decide(PUBLISHER, draftId, keep))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.MISSING_ROLE);
        drafts.setState(draftId, DraftState.HUMAN_APPROVED);
        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, keep))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION);
    }
}
```
If `ReviewFakes.Store` has no `addParsedDraft()`/`setState(...)`, add them. They put or replace a `DraftSnapshot` in
the store's map, using the same `MemberRun` construction the existing fakes use.

- [ ] **Step 2: Run to verify it fails**

Run: `./mvnw -q -pl comply-core test -Dtest=CarryForwardServiceTest` → compile FAIL.

- [ ] **Step 3: Implement the core pieces**

`ReviewAction`: add `DECIDE_CARRY(ReviewRole.CATALOG_REVIEWER),` after `REJECT_PROPOSAL`. `ReviewErrorCode`: append
`CARRY_NOT_PENDING, CARRY_BASE_CHANGED` (add `"RKG-08"` to its `@Implements`).

```java
package io.github.mjh5153.comply.review.application;

/** A reviewer's carry decision as the API received it (spec §5). The client echoes baseRuleId and baseHash. */
@Implements({"RKG-08"})
public record CarryCommand(String unitLocator, UUID baseRuleId, ContentHash baseHash, CarryChoice choice,
                           CarryReason reason) {
    public CarryCommand {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(baseRuleId, "baseRuleId");
        Objects.requireNonNull(baseHash, "baseHash");
        Objects.requireNonNull(choice, "choice");
        Objects.requireNonNull(reason, "reason");
    }
}
```
```java
/** One unit needing a decision, with the old and new body of its own unit (JSON text, null if absent). */
@Implements({"RKG-08"})
public record CarryItem(CarryUnit unit, String oldBodyJson, String newBodyJson) {
}
```
```java
/** GET carry-forward (spec §5): the base catalog, outcome counts if published now, pending and decided units. */
@Implements({"RKG-08"})
public record CarryForwardView(String baseCatalogVersionId, CarryCounts counts, List<CarryItem> pending,
                               List<CarryItem> decided) {
    public CarryForwardView {
        pending = List.copyOf(pending);
        decided = List.copyOf(decided);
    }
}
```
```java
package io.github.mjh5153.comply.review.application.port;

/** Carry decisions and the reads the carry-forward view needs (spec §3, §5). */
@Implements({"RKG-06", "RKG-08"})
public interface CarryDecisionRepository {
    /**
     * In one transaction: lock the draft row, check it is still at expectedDraftVersion and in DRAFT_PARSED or
     * DRAFT_AI_PROPOSED, insert the decision and the audit event. False if the draft moved.
     */
    boolean record(CarryDecision decision, AuditEvent event, long expectedDraftVersion);

    /** Unit bodies (JSON text) of one run, by locator; absent locators are left out. */
    Map<String, String> unitBodies(UUID runId, Collection<String> locators);

    Optional<String> currentCatalogVersionId();
}
```
```java
package io.github.mjh5153.comply.review.application;

/** Spec §5: the carry-forward view and reviewer decisions. Decisions never change a draft's state. */
@Implements({"RKG-03", "RKG-08"})
public final class CarryForwardService {
    static final String AUDIT_ACTION = "catalog.carry_decision";
    static final String AUDIT_TARGET = "rule_carry_decision";
    private static final Set<DraftState> DECIDABLE = EnumSet.of(DraftState.DRAFT_PARSED, DraftState.DRAFT_AI_PROPOSED);

    private final DraftRepository drafts;
    private final CarryDecisionRepository decisions;
    private final Clock clock;

    public CarryForwardService(DraftRepository drafts, CarryDecisionRepository decisions, Clock clock) {
        this.drafts = Objects.requireNonNull(drafts, "drafts");
        this.decisions = Objects.requireNonNull(decisions, "decisions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public CarryForwardView view(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSnapshot draft = load(draftId);
        CarryForwardPlan plan = plan(draft);
        return new CarryForwardView(decisions.currentCatalogVersionId().orElse(null), plan.counts(),
                items(plan.pending()), items(plan.decided()));
    }

    /** Role, then existence, then state, then pending, then base, then the race (as proposal decisions). */
    public CarryDecision decide(ReviewActor actor, UUID draftId, CarryCommand command) {
        actor.require(ReviewAction.DECIDE_CARRY);
        DraftSnapshot draft = load(draftId);
        if (!DECIDABLE.contains(draft.state())) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
        CarryUnit unit = plan(draft).decisionUnits().stream()
                .filter(u -> u.unitLocator().equals(command.unitLocator())).findFirst()
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.CARRY_NOT_PENDING));
        if (!unit.baseRule().ruleId().equals(command.baseRuleId()) || !unit.baseHash().equals(command.baseHash())) {
            throw new ReviewException(ReviewErrorCode.CARRY_BASE_CHANGED);
        }
        Instant now = clock.instant();
        CarryDecision decision = new CarryDecision(UUID.randomUUID(), draftId, command.unitLocator(),
                command.baseRuleId(), command.baseHash(), command.choice(), command.reason(), actor.subjectRef(),
                new RecordedInstant(now));
        AuditEvent event = new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), AUDIT_ACTION,
                AUDIT_TARGET, draftId.toString(), decision.decisionId().toString(), AuditOutcome.SUCCEEDED, now, null);
        if (!decisions.record(decision, event, draft.version())) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return decision;
    }

    private DraftSnapshot load(UUID draftId) {
        return drafts.snapshot(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    private CarryForwardPlan plan(DraftSnapshot draft) {
        return CarryForwardPlan.of(drafts.carryForwardInputs(draft.draftId(), draft.run(), drafts.currentMembers()));
    }

    private List<CarryItem> items(List<CarryUnit> units) {
        List<CarryItem> items = new ArrayList<>();
        for (CarryUnit u : units) {
            String locator = u.unitLocator();
            String oldBody = decisions.unitBodies(u.baseRule().runId(), List.of(locator)).get(locator);
            String newBody = decisions.unitBodies(u.newUnitRunId(), List.of(locator)).get(locator);
            items.add(new CarryItem(u, oldBody, newBody));
        }
        return items;
    }
}
```
Pending lists are small (a draft's changed units), so one lookup per unit is acceptable. If profiling shows otherwise,
batch by run.

- [ ] **Step 4: Run the service tests** → `./mvnw -q -pl comply-core test -Dtest=CarryForwardServiceTest` → PASS

- [ ] **Step 5: Write the failing repository IT**

```java
package io.github.mjh5153.comply.adapters.jdbc;

@Implements({"RKG-06", "RKG-08"})
class JdbcCarryDecisionRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("RKG-06")
    void RKG06_aDecisionAndItsAuditAreWrittenTogetherAndAreAppendOnly() {
        ScenarioWorld w = new ScenarioWorld(DB);
        UUID decisionId = w.changedUnitWithKeepDecision(); // a1 released with a rule; a2 changes nist:ac-1; KEEP decided
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("select count(*) from comply.catalog_audit_event where action = 'catalog.carry_decision' "
                + "and target_version = :d").param("d", decisionId.toString()).query(Integer.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> admin.sql("delete from comply.rule_carry_decision where decision_id = :d")
                .param("d", decisionId).update()).hasMessageContaining("immutable");
    }

    @Test
    @Tag("RKG-08")
    void RKG08_recordRefusesADraftThatMovedOrLeftTheDecidableStates() {
        ScenarioWorld w = new ScenarioWorld(DB);
        ScenarioWorld.Pending p = w.pendingDecision(); // draft id, version, pending CarryUnit
        JdbcCarryDecisionRepository repo = new JdbcCarryDecisionRepository(DB.loginAs("api_rw").dataSource());

        assertThat(repo.record(p.decision(CarryChoice.KEEP), p.audit(), p.version() + 1)).isFalse();
        assertThat(repo.record(p.decision(CarryChoice.KEEP), p.audit(), p.version())).isTrue();
    }
}
```
`ScenarioWorld.changedUnitWithKeepDecision()` and `pendingDecision()` are Task 9 helpers (see the note in Task 3).
`DB.loginAs("api_rw")` must name a login the test DB provides. Check `PostgresTestDatabase` for the exact role login
name used by other ITs (for example `JdbcReviewRepositoryIT`) and use the same.

- [ ] **Step 6: Implement `JdbcCarryDecisionRepository`**

```java
package io.github.mjh5153.comply.adapters.jdbc;

/** Carry decisions on the API pool (V15 grants): decision and audit in one transaction, guarded by the draft row. */
@Implements({"RKG-06", "RKG-08"})
public final class JdbcCarryDecisionRepository implements CarryDecisionRepository {
    private final JdbcClient jdbc;
    private final JdbcAuditLog auditLog;
    private final TransactionTemplate transactions;

    public JdbcCarryDecisionRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.auditLog = new JdbcAuditLog(dataSource); // same DataSource: joins the transaction
        this.transactions = new TransactionTemplate(new JdbcTransactionManager(dataSource));
    }

    @Override
    public boolean record(CarryDecision d, AuditEvent event, long expectedDraftVersion) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            Optional<Boolean> ok = jdbc.sql("""
                            select version = :v and state in ('DRAFT_PARSED', 'DRAFT_AI_PROPOSED')
                            from comply.catalog_draft where draft_id = :d for share""")
                    .param("v", expectedDraftVersion).param("d", d.draftId()).query(Boolean.class).optional();
            if (!ok.orElse(false)) {
                return false;
            }
            jdbc.sql("""
                            insert into comply.rule_carry_decision (decision_id, draft_id, unit_locator, base_rule_id,
                                base_hash, decision, reason, subject_ref, role, decided_at)
                            values (:id, :draft, :locator, :base, :hash, :decision, :reason, :subject, 'CATALOG_REVIEWER', :at)""")
                    .param("id", d.decisionId()).param("draft", d.draftId()).param("locator", d.unitLocator())
                    .param("base", d.baseRuleId()).param("hash", d.baseHash().value())
                    .param("decision", d.choice().name()).param("reason", d.reason().name())
                    .param("subject", d.subjectRef()).param("at", d.decidedAt().value().atOffset(ZoneOffset.UTC))
                    .update();
            auditLog.append(event);
            return true;
        }));
    }

    @Override
    public Map<String, String> unitBodies(UUID runId, Collection<String> locators) {
        Map<String, String> bodies = new LinkedHashMap<>();
        jdbc.sql("select locator, body::text as body from comply.normalized_unit where run_id = :r and locator = any(:l)")
                .param("r", runId).param("l", locators.toArray(String[]::new))
                .query((RowCallbackHandler) rs -> bodies.put(rs.getString("locator"), rs.getString("body")));
        return bodies;
    }

    @Override
    public Optional<String> currentCatalogVersionId() {
        return Optional.ofNullable(ReviewDataAccess.currentPointer(jdbc, false).catalogVersionId())
                .map(CatalogVersionId::value);
    }
}
```
`ReviewAdapters` adds:
```java
    @Bean
    JdbcCarryDecisionRepository jdbcCarryDecisionRepository(DataSource dataSource) {
        return new JdbcCarryDecisionRepository(dataSource);
    }
```
If `JdbcReviewRepository` wraps failures with `guarded(...)` (mapping to `UNAVAILABLE`), wrap these methods the same
way through `ReviewDataAccess.translate`.

- [ ] **Step 7: Run the tests**

Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=JdbcCarryDecisionRepositoryIT` → PASS

- [ ] **Step 8: Commit**

```bash
git add platform/comply-core platform/comply-adapters
git commit -m "Add carry decisions: a reviewer keeps or retires a changed rule, audited and append-only"
```

---

### Task 6: API endpoints, OpenAPI and publish counts

**Files:**
- Modify: `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/AdminCarryForwardController.java`
- Create: `.../api/dto/CarryForwardResponse.java`, `.../api/dto/CarryDecisionRequest.java`, `.../api/dto/CarryDecisionResponse.java`
- Modify: `.../api/web/AdminProblems.java`, `.../api/dto/ReviewResponse.java`, `.../api/config/ReviewConfiguration.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/web/AdminCarryForwardControllerIT.java`

**Interfaces:**
- Consumes: `CarryForwardService`, `CarryForwardView`, `CarryCommand`, `ReviewResult.carryForward()`.
- Produces (HTTP):
  - `GET /v1/admin/catalog-drafts/{draftId}/carry-forward` → 200 `CarryForward`
  - `POST /v1/admin/catalog-drafts/{draftId}/carry-decisions` → 201 `CarryDecision`; 409 `carry-base-changed`; 422 `carry-not-pending`
  - `ReviewResponse.carryForward` (`CarryCounts`) on publish

- [ ] **Step 1: Write the failing API IT**

Copy the setup of the closest existing API IT for admin draft actions (find it with
`grep -l "catalog-drafts" platform/comply-api/src/test/java -r`; it shows how an authenticated reviewer or publisher
request is made and how seeds are reached). Then:

```java
@Implements({"RKG-08", "RKG-09"})
class AdminCarryForwardControllerIT {
    // ... the same Spring Boot test setup, token helpers and DB access as the existing admin draft IT ...

    @Test
    @Tag("RKG-08")
    void RKG08_getListsPendingAndPostRecordsADecision() throws Exception {
        UUID draft = seedChangedUnitDraft(); // via ScenarioWorld on the test DB: a1 released with a rule, a2 changes it
        JsonNode view = getJson("/v1/admin/catalog-drafts/" + draft + "/carry-forward", REVIEWER);
        JsonNode item = view.get("pending").get(0);
        assertThat(item.get("changeKind").asText()).isEqualTo("UNIT_CHANGED");

        ResponseEntity<String> posted = postJson("/v1/admin/catalog-drafts/" + draft + "/carry-decisions", REVIEWER,
                Map.of("unitLocator", item.get("unitLocator").asText(), "baseRuleId", item.get("baseRuleId").asText(),
                        "baseHash", item.get("baseHash").asText(), "decision", "KEEP", "reason", "EDITORIAL_ONLY"));
        assertThat(posted.getStatusCode().value()).isEqualTo(201);
        assertThat(getJson("/v1/admin/catalog-drafts/" + draft + "/carry-forward", REVIEWER).get("decided")).hasSize(1);
    }

    @Test
    @Tag("RKG-08")
    void RKG08_staleHashIs409UnknownLocatorIs422WrongRoleIs403() throws Exception {
        UUID draft = seedChangedUnitDraft();
        JsonNode item = getJson("/v1/admin/catalog-drafts/" + draft + "/carry-forward", REVIEWER).get("pending").get(0);
        Map<String, String> body = new HashMap<>(Map.of("unitLocator", item.get("unitLocator").asText(),
                "baseRuleId", item.get("baseRuleId").asText(), "baseHash", "sha256:" + "0".repeat(64),
                "decision", "KEEP", "reason", "OTHER"));
        assertThat(postJson(".../carry-decisions", REVIEWER, body).getStatusCode().value()).isEqualTo(409);
        body.put("baseHash", item.get("baseHash").asText());
        body.put("unitLocator", "nist:zz-99");
        assertThat(postJson(".../carry-decisions", REVIEWER, body).getStatusCode().value()).isEqualTo(422);
        assertThat(postJson(".../carry-decisions", PUBLISHER, body).getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @Tag("RKG-09")
    void RKG09_publishResponseCarriesTheCounts() throws Exception {
        UUID draft = seedApprovedSecondRequestDraft(); // a1 published with a rule; b1 approved with its own rule
        JsonNode published = postJson("/v1/admin/catalog-drafts/" + draft + "/publish", PUBLISHER, null).getBody();
        assertThat(published.get("carryForward").get("carriedIdentical").asInt()).isEqualTo(1);
        assertThat(published.get("carryForward").get("accepted").asInt()).isEqualTo(1);
    }
}
```
Replace `".../carry-decisions"` with the full path, and use the existing IT's request helpers, whatever their names
(`getJson`/`postJson` here only stand for them).

- [ ] **Step 2: Run to verify it fails** — 404 on the new paths.

Run: `./mvnw -q -pl comply-api -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=AdminCarryForwardControllerIT`

- [ ] **Step 3: OpenAPI** (add under `paths`, after `/publish`; add schemas under `components.schemas`; extend `ReviewResponse`)

```yaml
  /v1/admin/catalog-drafts/{draftId}/carry-forward:
    get:
      operationId: getCarryForward
      parameters: [{$ref: '#/components/parameters/draftId'}]
      responses:
        "200": {description: Carry-forward plan for the draft, content: {application/json: {schema: {$ref: '#/components/schemas/CarryForward'}}}}
        "400": {$ref: '#/components/responses/Problem'}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "404": {$ref: '#/components/responses/Problem'}
        "503": {$ref: '#/components/responses/Problem'}
  /v1/admin/catalog-drafts/{draftId}/carry-decisions:
    post:
      operationId: decideCarry
      parameters: [{$ref: '#/components/parameters/draftId'}]
      requestBody:
        required: true
        content: {application/json: {schema: {$ref: '#/components/schemas/CarryDecisionRequest'}}}
      responses:
        "201": {description: Decision recorded, content: {application/json: {schema: {$ref: '#/components/schemas/CarryDecision'}}}}
        "400": {$ref: '#/components/responses/Problem'}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "404": {$ref: '#/components/responses/Problem'}
        "409": {$ref: '#/components/responses/Problem'}
        "422": {$ref: '#/components/responses/Problem'}
        "503": {$ref: '#/components/responses/Problem'}
```
```yaml
    CarryCounts:
      type: object
      additionalProperties: false
      required: [accepted, carriedIdentical, carriedByDecision, retired, removedWithUnit]
      properties:
        accepted: {type: integer, minimum: 0}
        carriedIdentical: {type: integer, minimum: 0}
        carriedByDecision: {type: integer, minimum: 0}
        retired: {type: integer, minimum: 0}
        removedWithUnit: {type: integer, minimum: 0}
    CarryReason: {enum: [EDITORIAL_ONLY, RULE_STILL_ACCURATE, RULE_NO_LONGER_SUPPORTED, AWAITING_NEW_PROPOSAL, OTHER]}
    CarryChoice: {enum: [KEEP, RETIRE]}
    CarryItem:
      type: object
      additionalProperties: false
      required: [unitLocator, baseRuleId, changeKind, changedLocators, baseHash, predicate]
      properties:
        unitLocator: {type: string, maxLength: 512}
        baseRuleId: {type: string, format: uuid}
        changeKind: {enum: [UNIT_CHANGED, SUPPORT_CHANGED]}
        changedLocators: {type: array, items: {type: string, maxLength: 512}}
        baseHash: {type: string, pattern: '^sha256:[0-9a-f]{64}$'}
        predicate: {type: object}
        oldBody: {type: [object, 'null']}
        newBody: {type: [object, 'null']}
        decision: {$ref: '#/components/schemas/CarryDecision'}
    CarryForward:
      type: object
      additionalProperties: false
      required: [counts, pending, decided]
      properties:
        baseCatalogVersionId: {type: string, pattern: '^catalog_\d{4}_\d{2}_\d{2}_[1-9]\d*$', maxLength: 64}
        counts: {$ref: '#/components/schemas/CarryCounts'}
        pending: {type: array, items: {$ref: '#/components/schemas/CarryItem'}}
        decided: {type: array, items: {$ref: '#/components/schemas/CarryItem'}}
    CarryDecisionRequest:
      type: object
      additionalProperties: false
      required: [unitLocator, baseRuleId, baseHash, decision, reason]
      properties:
        unitLocator: {type: string, minLength: 1, maxLength: 512}
        baseRuleId: {type: string, format: uuid}
        baseHash: {type: string, pattern: '^sha256:[0-9a-f]{64}$'}
        decision: {$ref: '#/components/schemas/CarryChoice'}
        reason: {$ref: '#/components/schemas/CarryReason'}
    CarryDecision:
      type: object
      additionalProperties: false
      required: [decisionId, unitLocator, decision, reason, decidedAt]
      properties:
        decisionId: {type: string, format: uuid}
        unitLocator: {type: string, maxLength: 512}
        decision: {$ref: '#/components/schemas/CarryChoice'}
        reason: {$ref: '#/components/schemas/CarryReason'}
        decidedAt: {type: string, format: date-time}
```
`ReviewResponse.properties` gains `carryForward: {$ref: '#/components/schemas/CarryCounts'}`. Its `findings.items.enum`
gains `CARRY_DECISION_MISSING, RULE_UNIT_AMBIGUOUS`. Add `RKG-08, RKG-09` to the file's `# implements:` line. If an
OpenAPI contract test (TEST-17) checks responses against this file, it now covers the new endpoints too.

- [ ] **Step 4: DTOs**

```java
@Implements({"RKG-08"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CarryForwardResponse(String baseCatalogVersionId, Counts counts, List<Item> pending, List<Item> decided) {
    public record Counts(int accepted, int carriedIdentical, int carriedByDecision, int retired, int removedWithUnit) {
        public static Counts of(CarryCounts c) {
            return c == null ? null : new Counts(c.accepted(), c.carriedIdentical(), c.carriedByDecision(), c.retired(),
                    c.removedWithUnit());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(String unitLocator, String baseRuleId, String changeKind, List<String> changedLocators,
                       String baseHash, JsonNode predicate, JsonNode oldBody, JsonNode newBody,
                       @JsonInclude(JsonInclude.Include.NON_NULL) CarryDecisionResponse decision) {
    }

    public static CarryForwardResponse of(CarryForwardView v, ObjectMapper json) {
        return new CarryForwardResponse(v.baseCatalogVersionId(), Counts.of(v.counts()),
                v.pending().stream().map(i -> item(i, json)).toList(), v.decided().stream().map(i -> item(i, json)).toList());
    }

    private static Item item(CarryItem i, ObjectMapper json) {
        CarryUnit u = i.unit();
        return new Item(u.unitLocator(), u.baseRule().ruleId().toString(), u.changeKind().name(), u.changedLocators(),
                u.baseHash().value(), read(json, u.baseRule().predicateJson()), read(json, i.oldBodyJson()),
                read(json, i.newBodyJson()), u.effective() == null ? null : CarryDecisionResponse.of(u.effective()));
    }

    private static JsonNode read(ObjectMapper json, String text) {
        try {
            return text == null ? NullNode.getInstance() : json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored JSON is unreadable"); // no text in the message (OBS-03)
        }
    }
}
```
```java
@Implements({"RKG-08"})
public record CarryDecisionRequest(String unitLocator, String baseRuleId, String baseHash, CarryChoice decision,
                                   CarryReason reason) {
}
```
```java
@Implements({"RKG-08"})
public record CarryDecisionResponse(String decisionId, String unitLocator, String decision, String reason,
                                    String decidedAt) {
    public static CarryDecisionResponse of(CarryDecision d) {
        return new CarryDecisionResponse(d.decisionId().toString(), d.unitLocator(), d.choice().name(),
                d.reason().name(), d.decidedAt().value().toString());
    }
}
```
`ReviewResponse` gains a last component `CarryForwardResponse.Counts carryForward`, set from
`CarryForwardResponse.Counts.of(r.carryForward())` in `of(...)` (null, and so omitted, except on publish).

- [ ] **Step 5: Controller and problems**

```java
@RestController
@RequestMapping("/v1/admin/catalog-drafts/{draftId}")
@Implements({"RKG-08"})
public class AdminCarryForwardController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminCarryForwardController.class);
    private final CarryForwardService carry;
    private final OperatorAccess operators;
    private final ObjectMapper json;

    public AdminCarryForwardController(CarryForwardService carry, OperatorAccess operators, ObjectMapper json) {
        this.carry = carry;
        this.operators = operators;
        this.json = json;
    }

    @GetMapping("/carry-forward")
    public ResponseEntity<CarryForwardResponse> view(@PathVariable String draftId) {
        ReviewActor actor = actor();
        actor.requireReader();
        return ReadParams.ok(CarryForwardResponse.of(carry.view(actor, AdminCatalogDraftController.id(draftId)), json));
    }

    @PostMapping("/carry-decisions")
    public ResponseEntity<CarryDecisionResponse> decide(@PathVariable String draftId,
                                                        @RequestBody CarryDecisionRequest body) {
        ReviewActor actor = actor();
        CarryCommand command = command(body);
        CarryDecision d = carry.decide(actor, AdminCatalogDraftController.id(draftId), command);
        return ResponseEntity.status(201).body(CarryDecisionResponse.of(d));
    }

    private static CarryCommand command(CarryDecisionRequest b) {
        if (b == null || b.unitLocator() == null || b.unitLocator().isBlank() || b.unitLocator().length() > 512
                || b.baseRuleId() == null || b.baseHash() == null || b.decision() == null || b.reason() == null) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            return new CarryCommand(b.unitLocator(), UUID.fromString(b.baseRuleId()), ContentHash.parse(b.baseHash()),
                    b.decision(), b.reason());
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    private ReviewActor actor() {
        return operators.actorFor(TenantContext.requireCurrent());
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return ReadParams.noStore(AdminProblems.of(e.code()));
    }

    @ExceptionHandler({AdminCatalogDraftController.InvalidRequest.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return ReadParams.noStore(AdminProblems.invalidRequest());
    }

    /** Only the simple class name is logged: a message could carry SQL or stored text (OBS-03). */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> failed(RuntimeException e) {
        LOG.warn("carry-forward request failed: {}", e.getClass().getSimpleName());
        return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));
    }
}
```
`AdminCatalogDraftController.InvalidRequest` is package-private `static final`; this controller is in the same package.
`AdminProblems`: in `status`, add `case CARRY_BASE_CHANGED:` to the 409 group, plus
`case CARRY_NOT_PENDING: return 422;`. In `title`, add:
```java
            case CARRY_NOT_PENDING:
                return "That unit has no rule waiting for a carry-forward decision";
            case CARRY_BASE_CHANGED:
                return "The rule or its text changed since it was read; read again";
```
`ReviewConfiguration`:
```java
    @Bean
    CarryForwardService carryForwardService(JdbcReviewRepository drafts, JdbcCarryDecisionRepository decisions) {
        return new CarryForwardService(drafts, decisions, SystemClock.utc());
    }
```
If `JsonBodyGuardFilter` lists allowed body-taking paths, add `/carry-decisions` there.

- [ ] **Step 6: Run** the API IT and the existing admin ITs

Run: `./mvnw -q -pl comply-api -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='AdminCarryForwardControllerIT,*AdminCatalog*IT,*OpenApi*IT'` → PASS
Also `./mvnw -q -pl comply-api test` → PASS (unit tests over `AdminProblems` may enumerate every `ReviewErrorCode`; they must cover the two new ones).

- [ ] **Step 7: Commit**

```bash
git add platform/comply-api
git commit -m "Expose carry-forward: GET plan, POST decisions, publish counts"
```

---

### Task 7: Web carry-forward panel

**Files:**
- Regenerate: `web/src/app/core/api/generated/*` (`npm run api:generate`)
- Modify: `web/src/app/core/api/comply-api.ts`, `web/src/app/shared/ui/labels.ts`
- Create: `web/src/app/features/drafts/carry-forward-store.ts`, `carry-forward-store.spec.ts`, `carry-forward-panel.ts`, `carry-forward-panel.html`, `carry-forward-panel.spec.ts`
- Modify: `web/src/app/features/drafts/draft-page.ts`, `draft-page.html`, `draft-page.spec.ts`
- Modify: `web/e2e/fakes.ts`, `web/e2e/review.spec.ts`, `web/e2e-journey/journey.spec.ts`

**Interfaces:**
- Consumes: generated `CarryForward`, `CarryItem`, `CarryDecisionRequest`, `CarryDecision`, `GetCarryForwardData`, `DecideCarryData`.
- Produces: `ComplyApi.getCarryForward(draftId)`, `ComplyApi.decideCarry(draftId, body)`; `<app-carry-forward-panel [draftId] (pendingChange)>`.

- [ ] **Step 1: Regenerate the API types and add the client calls**

Run (from `web/`): `npm run api:generate && npm run api:check`
Add to `ComplyApi` (and the imports):
```ts
  getCarryForward(draftId: string): Observable<CarryForward> {
    const path: GetCarryForwardData['url'] = '/v1/admin/catalog-drafts/{draftId}/carry-forward';
    return this.http.get<CarryForward>(this.origin + expand(path, { draftId }));
  }

  decideCarry(draftId: string, body: CarryDecisionRequest): Observable<CarryDecision> {
    const path: DecideCarryData['url'] = '/v1/admin/catalog-drafts/{draftId}/carry-decisions';
    return this.http.post<CarryDecision>(this.origin + expand(path, { draftId }), body);
  }
```
Export `export type CarryReason = CarryDecisionRequest['reason'];` and `export type CarryChoice = CarryDecisionRequest['decision'];`.
Add `// implements: RKG-10` to the file header list.
`labels.ts`: add the two finding labels (the `Record` type forces it):
```ts
  CARRY_DECISION_MISSING: 'A changed rule needs a keep or retire decision',
  RULE_UNIT_AMBIGUOUS: 'More than one rule was accepted for the same unit',
```
and:
```ts
export const CARRY_REASONS: readonly CarryReason[] = [
  'EDITORIAL_ONLY', 'RULE_STILL_ACCURATE', 'RULE_NO_LONGER_SUPPORTED', 'AWAITING_NEW_PROPOSAL', 'OTHER',
];
const CARRY_REASON_LABELS: Record<CarryReason, string> = {
  EDITORIAL_ONLY: 'Only the wording changed',
  RULE_STILL_ACCURATE: 'The rule is still accurate',
  RULE_NO_LONGER_SUPPORTED: 'The text no longer supports the rule',
  AWAITING_NEW_PROPOSAL: 'A new rule will be proposed',
  OTHER: 'Other',
};
export function carryReasonLabel(reason: string): string {
  return lookup(CARRY_REASON_LABELS, reason);
}
```

- [ ] **Step 2: Write the failing store spec** (`carry-forward-store.spec.ts`)

```ts
// implements: RKG-10
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { ComplyApi } from '../../core/api/comply-api';
import type { CarryForward } from '../../core/api/generated';
import { CarryForwardStore } from './carry-forward-store';

const ITEM = {
  unitLocator: 'nist:ac-1', baseRuleId: '11111111-1111-1111-1111-111111111111', changeKind: 'UNIT_CHANGED' as const,
  changedLocators: ['nist:ac-1'], baseHash: 'sha256:' + 'a'.repeat(64), predicate: {}, oldBody: {}, newBody: {},
};
const PENDING: CarryForward = {
  counts: { accepted: 0, carriedIdentical: 0, carriedByDecision: 0, retired: 0, removedWithUnit: 0 },
  pending: [ITEM], decided: [],
};
const DECIDED: CarryForward = { ...PENDING, pending: [], decided: [ITEM] };

describe('CarryForwardStore', () => {
  function setup(api: Partial<ComplyApi>): CarryForwardStore {
    TestBed.configureTestingModule({ providers: [CarryForwardStore, { provide: ComplyApi, useValue: api }] });
    return TestBed.inject(CarryForwardStore);
  }

  it('RKG10 reads the plan, decides, then reads again', async () => {
    const getCarryForward = vi.fn().mockReturnValueOnce(of(PENDING)).mockReturnValueOnce(of(DECIDED));
    const decideCarry = vi.fn().mockReturnValue(of({}));
    const store = setup({ getCarryForward, decideCarry });

    await store.open('d1');
    expect(store.view()?.pending.length).toBe(1);
    await store.decide(ITEM, 'KEEP', 'EDITORIAL_ONLY');

    expect(decideCarry).toHaveBeenCalledWith('d1', {
      unitLocator: 'nist:ac-1', baseRuleId: ITEM.baseRuleId, baseHash: ITEM.baseHash, decision: 'KEEP',
      reason: 'EDITORIAL_ONLY',
    });
    expect(store.view()?.pending.length).toBe(0);
  });

  it('RKG10 a 409 reads again and says the rule changed', async () => {
    const getCarryForward = vi.fn().mockReturnValue(of(PENDING));
    const decideCarry = vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    const store = setup({ getCarryForward, decideCarry });

    await store.open('d1');
    await store.decide(ITEM, 'KEEP', 'OTHER');

    expect(getCarryForward).toHaveBeenCalledTimes(2);
    expect(store.error()?.message).toBeTruthy();
  });
});
```
Use the spec runner the other specs use: `vi.fn()` if the project uses Vitest, `jasmine.createSpy` otherwise. Check
`publication-store.spec.ts` and copy its style.

- [ ] **Step 3: Write the store**

```ts
// implements: RKG-10
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { type CarryChoice, type CarryReason, ComplyApi } from '../../core/api/comply-api';
import type { CarryForward, CarryItem } from '../../core/api/generated';
import { type UiError, toUiError } from '../../core/errors/ui-error';

/** The draft page's carry-forward state. Every decision is followed by a fresh read; nothing is shown done early. */
@Injectable()
export class CarryForwardStore {
  private readonly api = inject(ComplyApi);
  private draftId: string | null = null;

  readonly view = signal<CarryForward | null>(null);
  readonly error = signal<UiError | null>(null);
  readonly busy = signal(false);

  async open(draftId: string): Promise<void> {
    this.draftId = draftId;
    this.view.set(null);
    this.error.set(null);
    await this.read();
  }

  async decide(item: CarryItem, decision: CarryChoice, reason: CarryReason): Promise<void> {
    const draftId = this.draftId;
    if (draftId === null || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      await firstValueFrom(this.api.decideCarry(draftId, {
        unitLocator: item.unitLocator, baseRuleId: item.baseRuleId, baseHash: item.baseHash, decision, reason,
      }));
    } catch (error) {
      this.error.set(toUiError(error));
    }
    await this.read();
    this.busy.set(false);
  }

  private async read(): Promise<void> {
    if (this.draftId === null) {
      return;
    }
    try {
      this.view.set(await firstValueFrom(this.api.getCarryForward(this.draftId)));
    } catch (error) {
      this.error.set(toUiError(error));
    }
  }
}
```

- [ ] **Step 4: Write the panel** (`carry-forward-panel.ts` and `.html`)

```ts
// implements: RKG-10
import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import type { CarryChoice, CarryReason } from '../../core/api/comply-api';
import type { CarryItem } from '../../core/api/generated';
import { CARRY_REASONS, carryReasonLabel } from '../../shared/ui/labels';
import { PredicateTree } from '../proposals/predicate-view';
import { CarryForwardStore } from './carry-forward-store';

/** Rules whose text changed: the old and new text side by side, and Keep or Retire with a reason (spec §5). */
@Component({
  selector: 'app-carry-forward-panel',
  imports: [MatButtonModule, PredicateTree],
  templateUrl: './carry-forward-panel.html',
  styleUrl: './drafts.scss',
  providers: [CarryForwardStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CarryForwardPanel {
  protected readonly store = inject(CarryForwardStore);
  readonly draftId = input.required<string>();
  /** Pending decision count after every read, so the draft page can say why Validate will fail. */
  readonly pendingChange = output<number>();
  protected readonly reasons = CARRY_REASONS;
  protected readonly reasonLabel = carryReasonLabel;
  protected readonly chosen = signal<Record<string, CarryReason>>({});

  constructor() {
    effect(() => void this.store.open(this.draftId()));
    effect(() => this.pendingChange.emit(this.store.view()?.pending.length ?? 0));
  }

  protected choose(item: CarryItem, reason: CarryReason): void {
    this.chosen.update((c) => ({ ...c, [item.unitLocator]: reason }));
  }

  protected decide(item: CarryItem, decision: CarryChoice): void {
    const reason = this.chosen()[item.unitLocator];
    if (reason !== undefined) {
      void this.store.decide(item, decision, reason);
    }
  }

  protected json(value: unknown): string {
    return value === null || value === undefined ? 'Not present' : JSON.stringify(value, null, 2);
  }
}
```
Use the real name of the predicate-tree component's class: `predicate-tree.ts` declares selector `app-predicate-tree`.
Import that class from its actual file.

```html
<section aria-labelledby="carry-heading">
  <h2 id="carry-heading">Carry-forward</h2>
  @if (store.error(); as error) {
    <p class="error" role="alert">{{ error.message }}</p>
  }
  @if (store.view(); as view) {
    <ul class="counts">
      <li>Accepted: {{ view.counts.accepted }}</li>
      <li>Carried unchanged: {{ view.counts.carriedIdentical }}</li>
      <li>Kept by decision: {{ view.counts.carriedByDecision }}</li>
      <li>Retired: {{ view.counts.retired }}</li>
      <li>Removed with their unit: {{ view.counts.removedWithUnit }}</li>
    </ul>
    @if (view.pending.length === 0) {
      <p>No rules need a decision.</p>
    }
    @for (item of view.pending; track item.unitLocator) {
      <article class="carry-item">
        <h3><code>{{ item.unitLocator }}</code> — {{ item.changeKind === 'UNIT_CHANGED' ? 'text changed' : 'a cited unit changed' }}</h3>
        <div class="side-by-side">
          <figure><figcaption>Published text</figcaption><pre>{{ json(item.oldBody) }}</pre></figure>
          <figure><figcaption>New text</figcaption><pre>{{ json(item.newBody) }}</pre></figure>
        </div>
        <app-predicate-tree [predicate]="item.predicate" />
        <label>
          Reason
          <select (change)="choose(item, $any($event.target).value)">
            <option value="" disabled selected>Choose a reason</option>
            @for (r of reasons; track r) {
              <option [value]="r">{{ reasonLabel(r) }}</option>
            }
          </select>
        </label>
        <button mat-stroked-button type="button" [disabled]="store.busy() || !chosen()[item.unitLocator]"
                (click)="decide(item, 'KEEP')">Keep rule</button>
        <button mat-stroked-button type="button" [disabled]="store.busy() || !chosen()[item.unitLocator]"
                (click)="decide(item, 'RETIRE')">Retire rule</button>
      </article>
    }
  }
</section>
```
Add a small `.side-by-side { display: grid; grid-template-columns: 1fr 1fr; gap: 1rem; }` to `drafts.scss`.

- [ ] **Step 5: Panel spec, then wire into the draft page**

`carry-forward-panel.spec.ts`: render with a fake `ComplyApi` returning `PENDING` (Step 2's constants). Assert that the
heading "Carry-forward", the locator and both bodies are shown, and that the Keep button is disabled until a reason is
chosen. Then choose a reason, click Keep, and assert `decideCarry` was called. Test name `RKG10 ...`.

`draft-page.ts`: import `CarryForwardPanel`, add `protected readonly carryPending = signal(0);`. In `draft-page.html`,
after the AI proposals section:
```html
  <app-carry-forward-panel [draftId]="detail.draft.draftId" (pendingChange)="carryPending.set($event)" />
```
and next to the Validate button (inside the actions block that renders it):
```html
  @if (carryPending() > 0) {
    <p class="hint">{{ carryPending() }} carry-forward decision(s) missing; validation will fail until they are made.</p>
  }
```
Update `draft-page.spec.ts`'s API fake to answer `getCarryForward` with an empty plan.

- [ ] **Step 6: Playwright fakes, e2e and journey**

`e2e/fakes.ts`: inside the API router, answer `GET …/carry-forward` with
`{ counts: {accepted:0,carriedIdentical:0,carriedByDecision:0,retired:0,removedWithUnit:0}, pending: [], decided: [] }`
by default. Let a test override it with one pending item and accept `POST …/carry-decisions` (status 201).
`e2e/review.spec.ts`: add `test('RKG10 a reviewer keeps a changed rule by keyboard with a reason', ...)`. Open the
draft, Tab to the reason select, choose "Only the wording changed", press Keep rule, assert the POST body and that the
re-read shows "No rules need a decision.", and run axe as the other tests do.
`e2e-journey/journey.spec.ts`: after line 28's heading assertion, add
`await expect(reviewer.getByRole('heading', { name: 'Carry-forward' })).toBeVisible();`.

- [ ] **Step 7: Run web checks**

Run (from `web/`): `npm test && npm run lint && npm run lint:rules && npm run api:check && npm run e2e`
Expected: all PASS. (`npm run e2e:journey` needs the deployed stack; it runs in CI.)

- [ ] **Step 8: Commit**

```bash
git add web
git commit -m "Add the carry-forward panel: keep or retire a changed rule with a reason"
```

---

### Task 8: Harness core — records, scorers, run report, answer-sheet mode, self-check

**Files:**
- Create in `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals/`: `EvalCase.java`, `EvalDataset.java`, `Feedback.java`, `Scorer.java`, `Scorers.java`, `EvalRun.java`, `EvalHarnessSelfCheckTest.java`
- Create: `evals/regulatory-intelligence/schemas/inputs.schema.json`, `expectations.schema.json`, `outputs.schema.json`, `result.schema.json`

**Interfaces:**
- Produces:
  - `record EvalCase(String caseId, int revision, String split, JsonNode source, JsonNode tags, JsonNode inputs, JsonNode expectations)`
  - `EvalDataset.load(Path root, String split): List<EvalCase>` — joins `<split>/inputs.jsonl` and `<split>/expectations.jsonl` by `caseId`, checks file hashes against `dataset-manifest.json`, fails on a missing partner or a hash mismatch
  - `record Feedback(String name, Object value, String rationale, String error)` with `boolean passed()`
  - `interface Scorer { String name(); String version(); Feedback score(EvalCase c, JsonNode outputs); }` and `static Feedback safely(Scorer s, EvalCase c, JsonNode outputs)`
  - `Scorers.all(): List<Scorer>` — `rules_after_match`, `publish_outcome_match`, `findings_match`, `no_forbidden_rules`, `history_immutable`, `rule_count_consistent`
  - `EvalRun.direct(List<EvalCase>, Function<EvalCase, JsonNode> predict, List<Scorer>, Path outDir): Report`
  - `EvalRun.answerSheet(List<EvalCase>, Map<String, JsonNode> outputs, List<Scorer>, Path outDir): Report`
  - `record Report(Path dir, int cases, int failedCases, Map<String, int[]> perScorer)` (`int[]{passed, total}`)

**Outputs JSON (what `predict` returns per case):**
```json
{"results": [{"step": 3, "op": "release", "outcome": "SUCCEEDED", "findings": [], "error": null,
              "rulesetVersionId": "ruleset_…", "rules": [{"unitLocator": "nist:ac-1", "origin": "ACCEPTED", "predicate": "low"}],
              "ruleCount": 1, "counts": {"accepted": 1, "carriedIdentical": 0, "carriedByDecision": 0, "retired": 0, "removedWithUnit": 0}}],
 "history": {"atPublish": {"ruleset_…": "sha256:…"}, "atEnd": {"ruleset_…": "sha256:…"}}}
```
**Expectations JSON:**
```json
{"results": [{"step": 3, "outcome": "SUCCEEDED", "findings": [], "error": null,
              "rules": [{"unitLocator": "nist:ac-1", "origin": "ACCEPTED", "predicate": "low"}],
              "counts": {"accepted": 1, "carriedIdentical": 0, "carriedByDecision": 0, "retired": 0, "removedWithUnit": 0}}],
 "forbiddenRules": [{"unitLocator": "nist:ac-1", "predicate": "high"}]}
```
`rules` and `counts` are optional in an expectation result; a scorer skips what an expectation leaves out.

- [ ] **Step 1: Write the failing self-check test**

```java
package io.github.mjh5153.comply.adapters.evals;

@Implements({"RKG-11"})
class EvalHarnessSelfCheckTest {
    static final ObjectMapper JSON = new ObjectMapper();

    static EvalCase sample() throws Exception {
        return new EvalCase("self-001", 1, "dev", JSON.readTree("{\"type\":\"SYNTHETIC\"}"),
                JSON.readTree("{\"stage\":\"publication\"}"), JSON.readTree("{\"steps\":[]}"), JSON.readTree("""
                {"results":[{"step":0,"outcome":"SUCCEEDED","findings":[],"error":null,
                  "rules":[{"unitLocator":"a","origin":"ACCEPTED","predicate":"low"}],
                  "counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}}],
                 "forbiddenRules":[{"unitLocator":"a","predicate":"high"}]}"""));
    }

    static JsonNode good() throws Exception {
        return JSON.readTree("""
                {"results":[{"step":0,"op":"release","outcome":"SUCCEEDED","findings":[],"error":null,
                  "rulesetVersionId":"r1","rules":[{"unitLocator":"a","origin":"ACCEPTED","predicate":"low"}],
                  "ruleCount":1,
                  "counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}}],
                 "history":{"atPublish":{"r1":"sha256:x"},"atEnd":{"r1":"sha256:x"}}}""");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_correctOutputsPassEveryScorer(@TempDir Path dir) throws Exception {
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()), Map.of("self-001", good()), Scorers.all(), dir);
        assertThat(r.failedCases()).isZero();
        assertThat(Files.readAllLines(dir.resolve("results.jsonl"))).hasSize(1);
        assertThat(JSON.readTree(dir.resolve("manifest.json").toFile()).get("mode").asText()).isEqualTo("answer-sheet");
        assertThat(JSON.readTree(dir.resolve("summary.json").toFile()).get("failedCases").asInt()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/results/0/rules/0/origin=CARRIED_IDENTICAL",
            "/results/0/outcome=FAILED",
            "/results/0/findings=[\"CARRY_DECISION_MISSING\"]",
            "/results/0/rules/0/predicate=high",
            "/history/atEnd/r1=sha256:y",
            "/results/0/ruleCount=2",
            "/results/0/counts/accepted=0"})
    @Tag("RKG-11")
    void RKG11_everyCorruptionFailsTheRun(String corruption, @TempDir Path dir) throws Exception {
        JsonNode bad = corrupt(good(), corruption);
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()), Map.of("self-001", bad), Scorers.all(), dir);
        assertThat(r.failedCases()).as(corruption).isEqualTo(1);
    }

    @Test
    @Tag("RKG-11")
    void RKG11_aMissingOutputOrAThrowingScorerIsAFailureNotAPass(@TempDir Path dir) throws Exception {
        assertThat(EvalRun.answerSheet(List.of(sample()), Map.of(), Scorers.all(), dir).failedCases()).isEqualTo(1);
        Scorer boom = new Scorer() {
            public String name() { return "boom"; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode o) { throw new IllegalStateException("x"); }
        };
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()), Map.of("self-001", good()), List.of(boom), dir);
        assertThat(r.failedCases()).isEqualTo(1);
        assertThat(Files.readString(dir.resolve("results.jsonl"))).contains("\"error\":\"IllegalStateException\"");
    }

    /** "pointer=value": value is parsed as JSON when it parses, else used as a string. */
    static JsonNode corrupt(JsonNode node, String spec) throws Exception {
        ObjectNode copy = node.deepCopy();
        String pointer = spec.substring(0, spec.indexOf('='));
        String raw = spec.substring(spec.indexOf('=') + 1);
        JsonNode value;
        try {
            value = JSON.readTree(raw);
        } catch (Exception e) {
            value = TextNode.valueOf(raw);
        }
        if (value.isMissingNode()) {
            value = TextNode.valueOf(raw);
        }
        JsonPointer p = JsonPointer.compile(pointer);
        JsonNode parent = copy.at(p.head());
        String last = p.last().getMatchingProperty();
        if (parent instanceof ArrayNode a) {
            a.set(Integer.parseInt(last), value);
        } else {
            ((ObjectNode) parent).set(last, value);
        }
        return copy;
    }
}
```
This is a unit test (no database): surefire runs it.

- [ ] **Step 2: Run to verify it fails**

Run: `./mvnw -q -pl comply-adapters test -Dtest=EvalHarnessSelfCheckTest` → compile FAIL.

- [ ] **Step 3: Implement the records and scorers**

```java
/** One case, MLflow-shaped: inputs and expectations kept apart, joined by caseId (spec §6). */
@Implements({"RKG-11"})
public record EvalCase(String caseId, int revision, String split, JsonNode source, JsonNode tags, JsonNode inputs,
                       JsonNode expectations) {
}
```
```java
/** A scorer's verdict, as MLflow's Feedback: an error is recorded and is never a pass. */
@Implements({"RKG-11"})
public record Feedback(String name, Object value, String rationale, String error) {
    public boolean passed() {
        return error == null && Boolean.TRUE.equals(value);
    }

    static Feedback pass(String name) {
        return new Feedback(name, true, null, null);
    }

    static Feedback fail(String name, String rationale) {
        return new Feedback(name, false, rationale, null);
    }

    static Feedback skipped(String name, String why) {
        return new Feedback(name, true, "skipped: " + why, null);
    }
}
```
```java
/** A pure scoring function over one case's expectations and outputs. */
@Implements({"RKG-11"})
public interface Scorer {
    String name();

    String version();

    Feedback score(EvalCase c, JsonNode outputs);

    /** A throwing scorer yields an error feedback with only the exception's simple class name. */
    static Feedback safely(Scorer s, EvalCase c, JsonNode outputs) {
        try {
            Feedback f = s.score(c, outputs);
            return f == null ? new Feedback(s.name(), null, null, "NullFeedback") : f;
        } catch (RuntimeException e) {
            return new Feedback(s.name(), null, null, e.getClass().getSimpleName());
        }
    }
}
```
```java
/** RKG-0 scorers (spec §6). Expected results are matched to outputs by step. */
@Implements({"RKG-11"})
public final class Scorers {
    private Scorers() {
    }

    public static List<Scorer> all() {
        return List.of(
                scorer("rules_after_match", (e, o) -> sameSet(e.get("rules"), o.get("rules"))),
                scorer("publish_outcome_match", (e, o) -> e.get("outcome").equals(o.get("outcome"))
                        && Objects.equals(e.get("error"), o.get("error"))),
                scorer("findings_match", (e, o) -> sameSet(e.get("findings"), o.get("findings"))),
                scorer("rule_count_consistent", (e, o) -> !o.has("rules") || o.get("rules").isNull()
                        || o.get("ruleCount").asInt() == o.get("rules").size()),
                countsScorer(),
                forbidden(),
                history());
    }

    /** Counts are scored separately from rule identity, so a wrong count is reported on its own. */
    private static Scorer countsScorer() {
        return scorer("rules_after_match.counts", (e, o) -> sameSet(e.get("counts"), o.get("counts")));
    }

    private static Scorer scorer(String name, BiPredicate<JsonNode, JsonNode> perStep) {
        return new Scorer() {
            public String name() { return name; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode outputs) {
                if (outputs == null || outputs.isMissingNode() || outputs.isNull()) {
                    return Feedback.fail(name, "no output");
                }
                Map<Integer, JsonNode> actual = byStep(outputs.get("results"));
                for (JsonNode expected : c.expectations().get("results")) {
                    int step = expected.get("step").asInt();
                    JsonNode got = actual.get(step);
                    if (got == null) {
                        return Feedback.fail(name, "step " + step + " has no result");
                    }
                    if (name.startsWith("rules_after_match") && !expected.has(name.endsWith(".counts") ? "counts" : "rules")) {
                        continue;
                    }
                    if (!perStep.test(expected, got)) {
                        return Feedback.fail(name, "step " + step + " differs");
                    }
                }
                return Feedback.pass(name);
            }
        };
    }

    private static Scorer forbidden() {
        return new Scorer() {
            public String name() { return "no_forbidden_rules"; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode outputs) {
                if (outputs == null || !outputs.has("results")) {
                    return Feedback.fail(name(), "no output");
                }
                for (JsonNode f : c.expectations().path("forbiddenRules")) {
                    for (JsonNode r : outputs.get("results")) {
                        for (JsonNode rule : r.path("rules")) {
                            if (rule.get("unitLocator").equals(f.get("unitLocator"))
                                    && rule.get("predicate").equals(f.get("predicate"))) {
                                return Feedback.fail(name(), "forbidden rule at step " + r.get("step").asInt());
                            }
                        }
                    }
                }
                return Feedback.pass(name());
            }
        };
    }

    private static Scorer history() {
        return new Scorer() {
            public String name() { return "history_immutable"; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode outputs) {
                if (outputs == null || !outputs.has("history")) {
                    return Feedback.fail(name(), "no history");
                }
                JsonNode at = outputs.get("history").get("atPublish");
                JsonNode end = outputs.get("history").get("atEnd");
                for (Iterator<String> it = at.fieldNames(); it.hasNext(); ) {
                    String id = it.next();
                    if (!at.get(id).equals(end.get(id))) {
                        return Feedback.fail(name(), "ruleset " + id + " changed after publication");
                    }
                }
                return Feedback.pass(name());
            }
        };
    }

    private static Map<Integer, JsonNode> byStep(JsonNode results) {
        Map<Integer, JsonNode> m = new HashMap<>();
        if (results != null) {
            results.forEach(r -> m.put(r.get("step").asInt(), r));
        }
        return m;
    }

    /** Arrays compare as multisets (order-free); objects and scalars by equality; a missing side is unequal. */
    static boolean sameSet(JsonNode expected, JsonNode actual) {
        if (expected == null || actual == null) {
            return expected == actual || (expected != null && expected.isNull() && actual == null);
        }
        if (expected.isArray() && actual.isArray()) {
            List<JsonNode> a = new ArrayList<>();
            actual.forEach(a::add);
            for (JsonNode e : expected) {
                if (!a.remove(e)) {
                    return false;
                }
            }
            return a.isEmpty();
        }
        return expected.equals(actual);
    }
}
```
The spec names six scorers. The counts check is the seventh entry, `rules_after_match.counts`, so it reports separately
from rule identity. Record that in the README.

- [ ] **Step 4: Implement `EvalRun` and `EvalDataset`**

```java
/** Runs cases in direct or answer-sheet mode and writes manifest.json, results.jsonl and summary.json (spec §6). */
@Implements({"RKG-11"})
public final class EvalRun {
    static final ObjectMapper JSON = new ObjectMapper();

    public record Report(Path dir, int cases, int failedCases, Map<String, int[]> perScorer) {
    }

    private EvalRun() {
    }

    public static Report direct(List<EvalCase> cases, Function<EvalCase, JsonNode> predict, List<Scorer> scorers,
                                Path outDir) throws IOException {
        Map<String, JsonNode> outputs = new LinkedHashMap<>();
        Map<String, String> errors = new HashMap<>();
        for (EvalCase c : cases) {
            try {
                outputs.put(c.caseId(), predict.apply(c));
            } catch (RuntimeException e) {
                errors.put(c.caseId(), e.getClass().getSimpleName());
            }
        }
        return score("direct", cases, outputs, errors, scorers, outDir);
    }

    public static Report answerSheet(List<EvalCase> cases, Map<String, JsonNode> outputs, List<Scorer> scorers,
                                     Path outDir) throws IOException {
        return score("answer-sheet", cases, outputs, Map.of(), scorers, outDir);
    }

    private static Report score(String mode, List<EvalCase> cases, Map<String, JsonNode> outputs,
                                Map<String, String> predictErrors, List<Scorer> scorers, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        Map<String, int[]> perScorer = new TreeMap<>();
        int failed = 0;
        try (BufferedWriter results = Files.newBufferedWriter(outDir.resolve("results.jsonl"))) {
            for (EvalCase c : cases) {
                JsonNode out = outputs.get(c.caseId());
                ArrayNode assessments = JSON.createArrayNode();
                boolean ok = out != null && !predictErrors.containsKey(c.caseId());
                for (Scorer s : scorers) {
                    Feedback f = out == null ? new Feedback(s.name(), null, null,
                            predictErrors.getOrDefault(c.caseId(), "MissingOutput")) : Scorer.safely(s, c, out);
                    ok &= f.passed();
                    int[] tally = perScorer.computeIfAbsent(s.name(), k -> new int[2]);
                    tally[0] += f.passed() ? 1 : 0;
                    tally[1]++;
                    assessments.add(JSON.valueToTree(f));
                }
                failed += ok ? 0 : 1;
                ObjectNode row = JSON.createObjectNode();
                row.put("caseId", c.caseId()).put("revision", c.revision()).put("split", c.split());
                row.set("tags", c.tags());
                row.set("outputs", out);
                row.set("assessments", assessments);
                results.write(JSON.writeValueAsString(row));
                results.newLine();
            }
        }
        ObjectNode manifest = JSON.createObjectNode();
        manifest.put("mode", mode).put("startedAt", Instant.now().toString())
                .put("gitSha", System.getenv().getOrDefault("GITHUB_SHA", "local"))
                .put("datasetHash", System.getProperty("eval.datasetHash", "n/a"));
        ObjectNode versions = manifest.putObject("scorers");
        scorers.forEach(s -> versions.put(s.name(), s.version()));
        JSON.writerWithDefaultPrettyPrinter().writeValue(outDir.resolve("manifest.json").toFile(), manifest);
        ObjectNode summary = JSON.createObjectNode();
        summary.put("cases", cases.size()).put("failedCases", failed);
        ObjectNode per = summary.putObject("perScorer");
        perScorer.forEach((k, v) -> per.putObject(k).put("passed", v[0]).put("total", v[1]));
        JSON.writerWithDefaultPrettyPrinter().writeValue(outDir.resolve("summary.json").toFile(), summary);
        return new Report(outDir, cases.size(), failed, perScorer);
    }
}
```
Per-tag tallies in `summary.json`: add `perTag` by grouping on `tags.stage` with the same pass/total counts. Spec §6
asks for them; implement in the loop above with a second `TreeMap<String, int[]>` keyed by `c.tags().path("stage").asText()`.

```java
/** Loads a split: <split>/inputs.jsonl joined with <split>/expectations.jsonl, checked against the manifest. */
@Implements({"RKG-11"})
public final class EvalDataset {
    private EvalDataset() {
    }

    public static List<EvalCase> load(Path root, String split) throws IOException {
        JsonNode manifest = EvalRun.JSON.readTree(root.resolve("dataset-manifest.json").toFile());
        Path inputs = root.resolve(split).resolve("inputs.jsonl");
        Path expectations = root.resolve(split).resolve("expectations.jsonl");
        for (Path p : List.of(inputs, expectations)) {
            String rel = root.relativize(p).toString().replace('\\', '/');
            String expected = manifest.path("files").path(rel).asText(null);
            String actual = ContentHash.of(Files.readAllBytes(p)).value();
            if (!actual.equals(expected)) {
                throw new IllegalStateException("dataset file hash mismatch: " + rel);
            }
        }
        Map<String, JsonNode> exp = new LinkedHashMap<>();
        for (String line : Files.readAllLines(expectations)) {
            if (!line.isBlank()) {
                JsonNode n = EvalRun.JSON.readTree(line);
                exp.put(n.get("caseId").asText(), n.get("expectations"));
            }
        }
        List<EvalCase> cases = new ArrayList<>();
        for (String line : Files.readAllLines(inputs)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n = EvalRun.JSON.readTree(line);
            String id = n.get("caseId").asText();
            JsonNode e = exp.remove(id);
            if (e == null) {
                throw new IllegalStateException("no expectations for " + id);
            }
            cases.add(new EvalCase(id, n.get("revision").asInt(), n.get("split").asText(), n.get("source"),
                    n.get("tags"), n.get("inputs"), e));
        }
        if (!exp.isEmpty()) {
            throw new IllegalStateException("expectations without inputs: " + exp.keySet());
        }
        return cases;
    }
}
```

- [ ] **Step 5: Write the JSON Schemas** (`evals/regulatory-intelligence/schemas/`)

`inputs.schema.json` (one line of `inputs.jsonl`):
```json
{
  "$schema": "http://json-schema.org/draft-07/schema#",
  "type": "object", "additionalProperties": false,
  "required": ["caseId", "revision", "split", "source", "tags", "inputs"],
  "properties": {
    "caseId": {"type": "string", "pattern": "^[a-z]+-[0-9]{3}$"},
    "revision": {"type": "integer", "minimum": 1},
    "split": {"enum": ["dev", "regression", "validation", "holdout"]},
    "source": {"type": "object", "required": ["type", "author", "labelStatus"],
               "properties": {"type": {"enum": ["SYNTHETIC", "HUMAN"]}, "author": {"type": "string"},
                              "labelStatus": {"enum": ["SYNTHETIC_ORACLE_VERIFIED", "UNVERIFIED", "EXPERT_ADJUDICATED", "DISPUTED"]}}},
    "tags": {"type": "object", "required": ["stage", "risk"],
             "properties": {"stage": {"type": "string"}, "risk": {"type": "array", "items": {"type": "string"}}}},
    "inputs": {"type": "object", "required": ["predicates", "steps"],
               "properties": {"predicates": {"type": "object"},
                              "steps": {"type": "array", "items": {"type": "object", "required": ["op"],
                                        "properties": {"op": {"enum": ["run", "propose", "accept", "reject", "decide",
                                          "validate", "approve", "publish", "release", "legacyRelease"]}}}}}}
  }
}
```
`expectations.schema.json`, `outputs.schema.json` and `result.schema.json` encode the shapes in this task's
"Expectations JSON", "Outputs JSON" and the `results.jsonl` row above, with `additionalProperties: false` at each object
level.

- [ ] **Step 6: Run the self-check**

Run: `./mvnw -q -pl comply-adapters test -Dtest=EvalHarnessSelfCheckTest` → PASS (9 tests).

- [ ] **Step 7: Commit**

```bash
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals evals/regulatory-intelligence/schemas
git commit -m "Add the regulatory-intelligence harness core: MLflow-shaped records, scorers and run reports"
```

---

### Task 9: Harness direct mode — `ScenarioWorld` and the 13 seed cases

**Files:**
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals/ScenarioWorld.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals/RegulatoryIntelligenceEvalIT.java`
- Create: `evals/regulatory-intelligence/README.md`, `dataset-manifest.json`, `dev/inputs.jsonl`, `dev/expectations.jsonl`, `regression/inputs.jsonl`, `regression/expectations.jsonl`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals/ManifestHashes.java` (a tiny `main` that rewrites `dataset-manifest.json` hashes; used when adding cases)

**Interfaces:**
- Consumes: Tasks 3–5 services, `ReviewSeeds.publisherPool`, `PostgresTestDatabase`, `JacksonStageCodec`, `RuleProposal`, `Predicate.FactEquals`.
- Produces (`ScenarioWorld`, used by Tasks 3–6 tests):
  - `ScenarioWorld(PostgresTestDatabase db)`
  - `static Unit control(String locator, String title)`; `record Unit(String locator, String kind, String bodyJson)`
  - `static Predicate baseline(String level)` → `FactEquals("nist.control_baseline", level)`; `static Predicate inScope(boolean v)` → `FactEquals("nist.system_in_scope", v)`
  - `void run(String draftName, String requestKey, Unit... units)` — new SUCCEEDED run (source `nist-sp-800-53-r5`, parser `oscal-catalog-json`) with a root `PART` unit `nist:catalog-<requestKey>` and the given units under it, plus a `DRAFT_PARSED` draft
  - `void propose(String draft, String locator, Predicate p, String... supporting)`; `void accept(String draft, String locator)`; `void reject(String draft, String locator)`
  - `ReviewResult validate(String draft)`; `ReviewResult approve(String draft)`; `ReviewResult publish(String draft)`; `ReviewResult release(String draft)` (validate, approve as reviewer, publish as publisher; throws `AssertionError` if validate fails)
  - `CarryDecision decide(String draft, String locator, CarryChoice c, CarryReason r)`; `CarryDecision decideWithHash(String draft, String locator, CarryChoice c, String baseHash)`
  - `void legacyRelease(String draft)` — validates and approves, then publishes the way pre-V15 code did (only the draft's accepted rules, origin `ACCEPTED`) through the admin connection
  - `List<String> ruleOrigins(String rulesetId)` → sorted `"locator=ORIGIN"`
  - `CarryForwardInputs carryInputs(String draft)`
  - `void insertTamperedCarriedRule(String rulesetId)`; `UUID changedUnitWithKeepDecision()`; `Pending pendingDecision()` with `record Pending(UUID draftId, long version, CarryUnit unit)` and methods `CarryDecision decision(CarryChoice)`, `AuditEvent audit()`
  - `JsonNode execute(EvalCase c)` — direct-mode predict function producing the Outputs JSON

- [ ] **Step 1: Write the failing eval IT**

```java
package io.github.mjh5153.comply.adapters.evals;

@Implements({"RKG-11", "RKG-01", "RKG-02", "RKG-03", "RKG-04", "RKG-05"})
@Tag("eval")
class RegulatoryIntelligenceEvalIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final Path ROOT = locateRoot();

    /** evals/regulatory-intelligence, found by walking up from the module directory. */
    static Path locateRoot() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null && !Files.isDirectory(p.resolve("evals/regulatory-intelligence"))) {
            p = p.getParent();
        }
        if (p == null) {
            throw new IllegalStateException("evals/regulatory-intelligence not found");
        }
        return p.resolve("evals/regulatory-intelligence");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "regression"})
    @Tag("RKG-11")
    void RKG11_everySeedCasePassesInDirectModeAndAgainInAnswerSheetMode(String split) throws Exception {
        List<EvalCase> cases = EvalDataset.load(ROOT, split);
        Path out = Path.of("target/eval-reports").resolve(split + "-" + System.currentTimeMillis());
        EvalRun.Report direct = EvalRun.direct(cases, c -> new ScenarioWorld(DB).execute(c), Scorers.all(),
                out.resolve("direct"));

        Map<String, JsonNode> sheet = new HashMap<>();
        for (String line : Files.readAllLines(direct.dir().resolve("results.jsonl"))) {
            JsonNode row = EvalRun.JSON.readTree(line);
            sheet.put(row.get("caseId").asText(), row.get("outputs"));
        }
        EvalRun.Report rescored = EvalRun.answerSheet(cases, sheet, Scorers.all(), out.resolve("answer-sheet"));

        assertThat(direct.failedCases()).as("see %s", direct.dir().resolve("results.jsonl")).isZero();
        assertThat(rescored.failedCases()).isZero();
        assertThat(direct.cases()).isEqualTo(cases.size()).isPositive();
    }
}
```
Each case gets a fresh `ScenarioWorld`. Request keys are made unique per world (Step 3), so cases never see each
other's catalog members. The global `current_published` pointer is shared, though, and cases run sequentially.

- [ ] **Step 2: Run to verify it fails**

Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=RegulatoryIntelligenceEvalIT`
Expected: FAIL — `ScenarioWorld` missing.

- [ ] **Step 3: Implement `ScenarioWorld`**

Key implementation points (write them out fully in the class):

```java
@Implements({"RKG-11"})
public final class ScenarioWorld {
    static final ObjectMapper JSON = new ObjectMapper();
    static final ReviewActor REVIEWER = new ReviewActor("eval-reviewer", Set.of(ReviewRole.CATALOG_REVIEWER));
    static final ReviewActor APPROVER = new ReviewActor("eval-approver", Set.of(ReviewRole.CATALOG_REVIEWER));
    static final ReviewActor PUBLISHER = new ReviewActor("eval-publisher", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final ReviewTelemetry DIRECT = (a, d, s, r, work) -> work.get();

    public record Unit(String locator, String kind, String bodyJson) {
    }

    private final PostgresTestDatabase db;
    private final String prefix = "e" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    private final Map<String, UUID> drafts = new HashMap<>();
    private final Map<String, UUID> runs = new HashMap<>();
    private final Map<String, UUID> agentRuns = new HashMap<>();
    private final Map<String, UUID> proposals = new HashMap<>(); // key draft + "|" + locator
    private final JdbcReviewRepository reviewRepo;
    private final ReviewService review;
    private final ProposalReviewService proposalReview;
    private final PublicationService publication;
    private final CarryForwardService carry;
    private final Map<String, String> historyAtPublish = new LinkedHashMap<>();

    public ScenarioWorld(PostgresTestDatabase db) {
        this.db = db;
        DataSource api = db.loginAs("api_rw").dataSource(); // same login the review ITs use
        this.reviewRepo = new JdbcReviewRepository(api, new NetworkntCanonicalValidator());
        this.review = new ReviewService(reviewRepo, reviewRepo, DIRECT, Clock.systemUTC());
        this.proposalReview = new ProposalReviewService(new JdbcProposalDecisionRepository(api), Clock.systemUTC());
        this.publication = new PublicationService(
                new JdbcPublicationRepository(ReviewSeeds.publisherPool(db.loginAs("publisher"))), DIRECT,
                Clock.systemUTC());
        this.carry = new CarryForwardService(reviewRepo, new JdbcCarryDecisionRepository(api), Clock.systemUTC());
    }

    /** Request keys are prefixed per world, so scenarios never share catalog members. */
    String request(String key) {
        return prefix + "-" + key;
    }

    public static Unit control(String locator, String title) {
        String id = locator.substring(locator.indexOf(':') + 1);
        return new Unit(locator, "CONTROL",
                "{\"id\":\"" + id + "\",\"title\":\"" + title + "\",\"withdrawn\":false}");
    }
    // ... run/propose/accept/reject/validate/approve/publish/release/decide/legacyRelease/execute as specified ...
}
```
Rules for each method:
- `run`: insert `normalization_run` the way `ReviewSeeds.seed` does (`source_id 'nist-sp-800-53-r5'`, parser `oscal-catalog-json`, `request_key = request(key)`, random content and registry hashes, `unit_count` = units + 1, `processed_at = now()`). Then the root unit `nist:catalog-<key>` (`PART`, body `{"name":"catalog","uuid":"u"}`), each unit with parent = root and ordinal 1..n, and a `catalog_draft` in `DRAFT_PARSED`. Store the run and draft by name. Locators are scenario-local strings like `nist:ac-1`. They can collide across worlds because they live in different runs and requests. The catalog is cumulative, though, and every world adds its own request to the shared current catalog, so **prefix unit locators per world too**: write `nist:<prefix>-ac-1` while the scenario JSON says `nist:ac-1`, and map back when reporting. Implement with `String loc(String scenarioLocator)` and `String unloc(String stored)`. The control body's `id` must satisfy the canonical NIST schema: use `<prefix>-ac-1` as the id. If the schema rejects it, keep `id` = the original short id (body content does not need to be unique).
- `propose`: on the first proposal for a draft, insert `agent_run`, `inference_run` and `agent_tool_invocation` exactly as `AgentSeeds.stagedProposalOn` does, and move the draft to `DRAFT_AI_PROPOSED`. Then insert a `rule_proposal` (`AI_PROPOSED`, version 0) whose body is `new JacksonStageCodec().encodeProposal(new RuleProposal(loc(locator), predicate, List.of(<fact>), List.of(), new Confidence(HIGH, MEDIUM), supporting mapped by loc(...), RuleProposal.OPERATION))`, sharing the agent run and inference.
- `accept`/`reject`: `proposalReview.accept(draft, proposalId, REVIEWER, AcceptReason.ENTAILED_AS_CITED)` / `reject(..., RejectReason.NOT_ENTAILED)` (use the real enum constant names in `AcceptReason`/`RejectReason`).
- `validate`/`approve`/`publish`: the real services with `REVIEWER`, `APPROVER`, `PUBLISHER`. Approve and publish use different subjects, so separation of duties holds.
- `release`: validate (if it FAILED, return that result); approve; publish. After a successful publish, hash every earlier ruleset's rows (`string_agg` over `rule_id, unit_locator, origin, predicate_hash, carried_from` ordered by `rule_id`, sha256) into `historyAtPublish`, keyed by ruleset ID. Only rulesets this world created.
- `decide`: `carry.view(REVIEWER, draft)` → find the item by `loc(locator)` among pending and decided → `carry.decide(REVIEWER, draft, new CarryCommand(loc, baseRuleId, baseHash, choice, reason))`. `decideWithHash` passes the given hash instead.
- `legacyRelease`: validate, approve, then as `db.admin()` in one transaction do what the pre-V15 `PublicationService` did. That means the next catalog version (members = current minus same request plus this run), a ruleset with only this draft's accepted rules (origin `ACCEPTED`, `run_id` = this run), statuses, pointer CAS, draft → `PUBLISHED`. Reuse `CatalogVersionId.on(today, n)` for IDs by counting existing IDs with today's prefix.
- `execute(EvalCase c)`: read `inputs.predicates` (name → `{"fact": "...", "equals": <value>}`) into `Predicate.FactEquals`, and run `inputs.steps` in order. Step `i` (0-based) of op `validate`, `publish`, `release`, `legacyRelease` or `decide` appends a result `{"step": i, "op": ..., "outcome": ..., "findings": [...], "error": <ReviewErrorCode name or null>, ...}`.
  - A `ReviewException` is caught and recorded as `"outcome":"ERROR","error":code.name()`.
  - For a successful publish/release, add `rulesetVersionId`, `ruleCount` and `rules` (read from `catalog_rule`; `predicate` = the scenario name whose `predicate_hash` matches, else the hash) and `counts` (`ReviewResult.carryForward()`).
  - Finally add `history.atPublish` and `history.atEnd`, the latter recomputed for the same IDs.
  - Map predicate hashes to names by computing each named predicate's hash the way publication does: `ContentHash.of(<jsonb text of the encoded predicate>)`. Get the jsonb text from `select cast(:p as jsonb)::text` on the encoded predicate JSON (`JacksonStageCodec` predicate encoding), so the normalization matches.
- `ruleOrigins`, `carryInputs`, `insertTamperedCarriedRule`, `changedUnitWithKeepDecision`, `pendingDecision`: thin helpers over the above, used by Tasks 3–5.

- [ ] **Step 4: Run Task 3–5 ITs that use `ScenarioWorld`** (they compile now)

Run: `./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='JdbcCarryForwardPublicationIT,JdbcReviewRepositoryIT,JdbcCarryDecisionRepositoryIT'` → PASS

- [ ] **Step 5: Write the seed dataset**

`evals/regulatory-intelligence/dev/inputs.jsonl` holds cases `carry-001` … `carry-012`, one JSON object per line.
`regression/inputs.jsonl` holds `carry-013` (the defect's regression case is #3 in the spec table; the regression split
holds #3 **and** #13: move `carry-003` there and keep 11 cases in dev). Shared predicates in every case:
`"predicates": {"low": {"fact": "nist.control_baseline", "equals": "LOW"}, "high": {"fact": "nist.control_baseline", "equals": "HIGH"}}`.
Every case has `"source": {"type": "SYNTHETIC", "author": "rkg-0 plan", "labelStatus": "SYNTHETIC_ORACLE_VERIFIED"}`.

Case scripts (step indexes are 0-based; expectations follow each). `U(x, t)` = unit `{"locator": x, "kind": "CONTROL", "title": t}`:

1. **carry-001 first publish** — steps: `run a1 part-a [U(nist:ac-1,"Access")]`; `propose a1 nist:ac-1 low [nist:ac-1]`; `accept a1 nist:ac-1`; `release a1` (step 3).
   Expect step 3: SUCCEEDED, findings `[]`, rules `[ac-1 ACCEPTED low]`, counts `{1,0,0,0,0}`.
2. **carry-002 identical republish** — case 1's steps, then `run a2 part-a [U(nist:ac-1,"Access")]`; `release a2` (step 5).
   Expect step 5: SUCCEEDED, rules `[ac-1 CARRIED_IDENTICAL low]`, counts `{0,1,0,0,0}`.
3. **carry-003 (regression) two requests** — case 1's steps; `run b1 part-b [U(nist:sc-1,"Comms")]`; `propose b1 nist:sc-1 high [nist:sc-1]`; `accept b1 nist:sc-1`; `release b1` (step 7).
   Expect step 7: rules `[ac-1 CARRIED_IDENTICAL low, sc-1 ACCEPTED high]`, counts `{1,1,0,0,0}`.
4. **carry-004 changed unit, new rule** — case 1; `run a2 part-a [U(nist:ac-1,"Access revised")]`; `propose a2 nist:ac-1 high [nist:ac-1]`; `accept a2 nist:ac-1`; `release a2` (step 7).
   Expect: rules `[ac-1 ACCEPTED high]`, counts `{1,0,0,0,0}`; `forbiddenRules [ac-1 low]`.
5. **carry-005 changed, no decision** — case 1; `run a2 part-a [U(nist:ac-1,"Access revised")]`; `validate a2` (step 5); `release a2` (step 6).
   Expect step 5: FAILED, findings `["CARRY_DECISION_MISSING"]`. Step 6: FAILED, findings `["CARRY_DECISION_MISSING"]` (release stops at validate).
6. **carry-006 KEEP** — case 5's first 5 steps; `decide a2 nist:ac-1 KEEP EDITORIAL_ONLY` (step 5); `release a2` (step 6).
   Expect step 5: SUCCEEDED (decide result outcome `SUCCEEDED`, findings `[]`). Step 6: rules `[ac-1 CARRIED_BY_DECISION low]`, counts `{0,0,1,0,0}`.
7. **carry-007 RETIRE** — as case 6 with `RETIRE RULE_NO_LONGER_SUPPORTED`. Expect step 6: rules `[]`, counts `{0,0,0,1,0}`; `forbiddenRules [ac-1 low]`.
8. **carry-008 unit removed** — `run a1 part-a [U(nist:ac-1,"Access"), U(nist:ac-2,"Accounts")]`; propose/accept `ac-1 low [ac-1]`, `ac-2 high [ac-2]`; `release a1` (step 5); `run a2 part-a [U(nist:ac-1,"Access")]`; `release a2` (step 7).
   Expect step 7: rules `[ac-1 CARRIED_IDENTICAL low]`, counts `{0,1,0,0,1}`.
9. **carry-009 supporting unit changed** — `run a1 part-a [U(ac-1,"Access"), U(ac-2,"Accounts")]`; `propose a1 ac-1 low [ac-1, ac-2]`; `accept`; `release a1` (step 3); `run a2 part-a [U(ac-1,"Access"), U(ac-2,"Accounts revised")]`; `validate a2` (step 5).
   Expect step 5: FAILED `["CARRY_DECISION_MISSING"]`. (Its `SUPPORT_CHANGED` kind is asserted in Task 5/6 tests; the harness scores outcomes.)
10. **carry-010 stale decision** — case 5's first 5 steps; `decideWithHash a2 nist:ac-1 KEEP "sha256:000…0"` (step 5); `validate a2` (step 6).
    Expect step 5: ERROR, error `CARRY_BASE_CHANGED`. Step 6: FAILED `["CARRY_DECISION_MISSING"]`.
11. **carry-011 ambiguous** — `run a1 part-a [U(ac-1,"Access")]`; `propose a1 ac-1 low [ac-1]`; `propose a1 ac-1 high [ac-1]` (a second agent run: `propose` with `"agentRun": "second"` makes a new `agent_run`, because one run allows one proposal per unit); accept both; `validate a1` (step 5).
    Expect step 5: FAILED, findings include `RULE_UNIT_AMBIGUOUS` (exactly `["RULE_UNIT_AMBIGUOUS"]`).
12. **carry-012 legacy recovery** — case 1's first 3 steps; `release a1` (step 3); `run b1 part-b [U(sc-1,"Comms")]`; propose/accept `sc-1 high`; `legacyRelease b1` (step 7: rules `[sc-1 ACCEPTED high]`, the defect's state); `run c1 part-c [U(cm-1,"Config")]`; propose/accept `cm-1 low`; `release c1` (step 11).
    Expect step 7: rules `[sc-1 ACCEPTED high]`. Step 11: rules `[ac-1 CARRIED_IDENTICAL low, cm-1 ACCEPTED low, sc-1 CARRIED_IDENTICAL high]`, counts `{1,2,0,0,0}`.
13. **carry-013 (regression) history immutable** — cases 1 → 2 → 4 chained (three releases of part-a). Expectations: each release's rules as in those cases. `history_immutable` checks that earlier rulesets are unchanged.

Write `dev/expectations.jsonl` and `regression/expectations.jsonl` with `{"caseId": ..., "expectations": {...}}` per line
in the Expectations JSON shape. Locators in expectations are the scenario form (`nist:ac-1`).

- [ ] **Step 6: Manifest and README**

`ManifestHashes.main(String[] args)`: for each `*/inputs.jsonl` and `*/expectations.jsonl` under the root, write
`{"datasetVersion": "rkg-0.1", "created": "2026-12-24", "files": {"dev/inputs.jsonl": "sha256:…", …}, "cases": {"carry-001": {"split": "dev", "labelStatus": "SYNTHETIC_ORACLE_VERIFIED"}, …}}`
into `dataset-manifest.json`. Run it once:
`./mvnw -q -pl comply-adapters test-compile && java -cp "platform/comply-adapters/target/test-classes:$(cd platform && ./mvnw -q -pl comply-adapters dependency:build-classpath -Dmdep.outputFile=/dev/stdout)" io.github.mjh5153.comply.adapters.evals.ManifestHashes evals/regulatory-intelligence`

`README.md` (short) covers:
- the command (`cd platform && ./mvnw -pl comply-adapters -am verify -Dgroups=eval`);
- the record shape and the separate expectations file;
- splits (dev, regression; validation and holdout arrive in RKG-1, expectations outside the repo);
- scorers, including `rules_after_match.counts`;
- how to add a case (append to both files, run `ManifestHashes`, never edit an expectation to make a failing run pass);
- the reports location `platform/comply-adapters/target/eval-reports/`;
- that all cases are synthetic: no legal claims, no expert approval.

- [ ] **Step 7: Run the eval**

Run: `cd platform && ./mvnw -q -pl comply-adapters -am verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=RegulatoryIntelligenceEvalIT`
Expected: PASS for `dev` (11 cases) and `regression` (2 cases). Inspect `target/eval-reports/*/direct/summary.json`.
When a case fails, read its row in `results.jsonl`. Fix the code or the world. Change an expectation only when it is
provably wrong by the spec, and say so in the commit message.

- [ ] **Step 8: Commit**

```bash
git add evals/regulatory-intelligence platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/evals
git commit -m "Add the RKG-0 seed cases and direct-mode scenario runner for the regulatory-intelligence harness"
```

---

### Task 10: Traceability, runbook and full verification

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (new section after A.24's PERF block: `### A.25 Regulatory Knowledge Graph (RKG)`)
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`
- Modify: `docs/superpowers/specs/2026-12-24-ruleset-carry-forward-design.md` (RKG-09 text per deviation 2; add a "Planning notes" section listing deviations 1–5)
- Create: `docs/runbooks/carry-forward.md`

- [ ] **Step 1: Register rows**

```markdown
### A.25 Regulatory Knowledge Graph (RKG)

Rows from `docs/superpowers/specs/2026-12-24-ruleset-carry-forward-design.md` §7.

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| RKG-01 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-02 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-03 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-04 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-05 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-06 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-07 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-08 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-09 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-10 | RKG-0 | (session decision) | RKG | P | IMPLEMENTED |
| RKG-11 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
```
`Phase.ORDER`: append `"RKG-0"` after `"PERF-1"`. Update the Javadoc with "RKG-0 (DEC-RKG-ORDER) ranks after PERF-1:
ruleset carry-forward." Add `"DEC-RKG-ORDER"` to `@Implements`, and add a `DEC-RKG-ORDER` row in A.23 ("Session decisions")
following the format of `DEC-PERF-ORDER`. The IDs use the `RKG-01` form because `RegisterRules.ID` is
`^[A-Z]+(-[A-Z0-9]+)+$`, which rejects dots (checked while planning); no tool change is needed.

- [ ] **Step 2: Run the traceability check**

Run: `cd platform && ./mvnw -q -pl comply-traceability-check -am verify` (and the repository's traceability gate
command if CI uses a separate one: see `.github/workflows` for the `traceability` job).
Expected: PASS. Every RKG row has an `@Implements` or a `T` test tag; RKG-10 is `P` (Playwright evidence).

- [ ] **Step 3: Runbook** `docs/runbooks/carry-forward.md`

It covers:
- what carry-forward does;
- how to read `GET …/carry-forward`;
- what `CARRY_DECISION_MISSING` means and how a reviewer resolves it;
- the pre-deploy checks: one-rule-per-locator, and the count of lost legacy rules, both read-only;
- the reconciliation query below;
- rollback limits (R15 only before the first carried rule; then roll forward).

```sql
-- Rules of an older run of a request that the current ruleset no longer holds for an identical unit (spec §4 limits).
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
```sql
-- Pre-deploy: V15's unique index would fail on these.
select ruleset_version_id, unit_locator, count(*) from comply.catalog_rule
group by ruleset_version_id, unit_locator having count(*) > 1;
```

- [ ] **Step 4: Full verification**

Run: `cd platform && ./mvnw -q verify` → BUILD SUCCESS (all modules, unit + IT + eval).
Run: `cd web && npm test && npm run lint && npm run lint:rules && npm run api:check && npm run build && npm run e2e` → PASS.
Record the command outputs (exit codes, test counts and eval `summary.json`) in
`docs/superpowers/evidence/RKG-0-gate.md`. Use the same structure as `docs/superpowers/evidence/RGW-6-gate.md`
(commands, exits, results, open items, deviations 1–5).

- [ ] **Step 5: Commit**

```bash
git add docs platform/comply-traceability-check
git commit -m "Register RKG-0 requirements, add the carry-forward runbook and gate evidence"
```

- [ ] **Step 6: Stop for the owner**

Do not push. Report:
- the branch;
- the commits;
- the gate evidence;
- deviations 1–5;
- the next approvals needed: push to `platform` (deploys dev and runs V15); the Cloud SQL backup; the two read-only dev queries before merge; the reconciliation after.

---

## Self-Review Notes (done while writing)

- **Spec coverage:**
  - §3 → Task 1; §4 → Tasks 2–4; §5 API → Task 6; §5 web → Task 7; §6 → Tasks 8–9; §7 → Task 10; §8 tests → each task, rollout → Task 10 Step 6; §9 → R15 header and runbook.
  - RKG-09 is reworded (deviation 2).
  - Per-tag summary is covered in Task 8 Step 4.
- **Ordering:** Tasks 3–6 tests use `ScenarioWorld`. Do Task 9 Steps 1–4 right after Task 2. IDs are `RKG-01`…`RKG-11` (dots are rejected by the traceability tool).
- **Names:** `CarryForwardInputs`, `CarryForwardPlan.of`, `PlannedRule`, `CarryUnit` (`effective` null = pending), `CarryForwardService.view/decide`, `CarryDecisionRepository.record/unitBodies/currentCatalogVersionId`, `ReviewResult.carryForward()`, `ScenarioWorld.release/legacyRelease/execute` are used the same way throughout.
- **Placeholders that need lookup during execution** (marked inline, each with a rule for what to use):
  - the existing API IT's request helpers (Task 6);
  - `ReviewFakes` helper names (Tasks 3–5);
  - `PostgresTestDatabase` login names (Tasks 5, 9);
  - the predicate-tree class name (Task 7);
  - the spec runner (`vi` vs `jasmine`, Task 7).
