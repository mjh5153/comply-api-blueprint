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
DROP FUNCTION comply.v15_installed_on();
DELETE FROM comply.flyway_schema_history WHERE version = '16';
