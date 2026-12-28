-- implements: AC-17
-- Rolls back V15; rehearsed by MigrationRollbackIT. Not a Flyway migration. Run in ONE transaction (psql -1).
-- Valid only before the first carried rule is published: carried rows share proposal_id, so the UNIQUE below fails
-- and the whole script rolls back (spec §9: roll forward instead).
-- It DROPS rule_carry_decision, the whole carry decision history; export the table first. The catalog.carry_decision
-- audit events stay (catalog_audit_event is append-only) and then name decisions that no longer exist.
-- Validations recorded under V15 may hold CARRY_DECISION_MISSING, RULE_UNIT_AMBIGUOUS or STALE_COPY; see the end of the script.
-- normalization_run survives the rollback, so its V15 column grant is revoked explicitly.
REVOKE SELECT (run_id, request_key) ON comply.normalization_run FROM worker_rw;
DROP FUNCTION comply.audit_carry_decision(uuid, uuid, text);
DROP INDEX comply.catalog_audit_event_one_per_carry_decision;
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
ALTER TABLE comply.catalog_rule DROP CONSTRAINT catalog_rule_rule_proposal_key;
DROP INDEX comply.catalog_rule_by_run;
DROP INDEX comply.catalog_rule_one_per_unit;
DROP INDEX comply.catalog_rule_by_proposal;
ALTER TABLE comply.catalog_rule DROP CONSTRAINT catalog_rule_carried_iff_not_accepted;
ALTER TABLE comply.catalog_rule DROP COLUMN carried_from;
ALTER TABLE comply.catalog_rule DROP COLUMN origin;
ALTER TABLE comply.catalog_rule DROP COLUMN run_id;
ALTER TABLE comply.catalog_rule ADD CONSTRAINT catalog_rule_proposal_id_key UNIQUE (proposal_id);
-- review_decision is append-only, so failed validations that recorded a V15 finding code keep it. The V14 list comes
-- back NOT VALID: every new row is checked against it (V14 code never writes the V15 codes), the stored rows are not.
-- It is validated, which makes the schema identical to a fresh V14, only when no stored row holds a V15 code.
-- Otherwise it stays NOT VALID, as V14's own review_decision_reason_by_action does for the rows before it.
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED']::text[])
    NOT VALID;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM comply.review_decision
                   WHERE findings && ARRAY['CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY']::text[]) THEN
        ALTER TABLE comply.review_decision VALIDATE CONSTRAINT review_decision_findings_known;
    END IF;
END
$$;
DELETE FROM comply.flyway_schema_history WHERE version = '15';
