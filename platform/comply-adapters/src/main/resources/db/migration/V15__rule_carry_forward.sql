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
-- Unique because rule_id is; it is the target of rule_carry_decision's (base_rule_id, base_proposal_id) foreign key, so
-- a decision's proposal is always the proposal of the base row it names.
ALTER TABLE comply.catalog_rule ADD CONSTRAINT catalog_rule_rule_proposal_key UNIQUE (rule_id, proposal_id);

CREATE TABLE comply.rule_carry_decision (
    decision_id  uuid        PRIMARY KEY,
    draft_id     uuid        NOT NULL REFERENCES comply.catalog_draft (draft_id),
    unit_locator text        NOT NULL CHECK (length(unit_locator) BETWEEN 1 AND 512),
    base_rule_id uuid        NOT NULL,
    -- The proposal that originated the base rule. Carried rows keep it, so it stays the same when another source's
    -- publication copies the base rule into a new ruleset under a new rule_id; base_rule_id is the row the reviewer read.
    base_proposal_id uuid    NOT NULL,
    base_hash    text        NOT NULL CHECK (base_hash ~ '^sha256:[0-9a-f]{64}$'),
    decision     text        NOT NULL CHECK (decision IN ('KEEP', 'RETIRE')),
    reason       text        NOT NULL CHECK (reason IN ('EDITORIAL_ONLY', 'RULE_STILL_ACCURATE',
                                 'RULE_NO_LONGER_SUPPORTED', 'AWAITING_NEW_PROPOSAL', 'OTHER')),
    subject_ref  text        NOT NULL CHECK (length(subject_ref) BETWEEN 1 AND 200),
    role         text        NOT NULL CHECK (role = 'CATALOG_REVIEWER'),
    decided_at   timestamptz NOT NULL,
    CONSTRAINT rule_carry_decision_base_rule FOREIGN KEY (base_rule_id, base_proposal_id)
        REFERENCES comply.catalog_rule (rule_id, proposal_id)
);
CREATE INDEX rule_carry_decision_by_draft ON comply.rule_carry_decision (draft_id, unit_locator, decided_at DESC);
CREATE TRIGGER rule_carry_decision_append_only BEFORE UPDATE OR DELETE ON comply.rule_carry_decision
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER rule_carry_decision_no_truncate BEFORE TRUNCATE ON comply.rule_carry_decision
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
GRANT SELECT, INSERT ON comply.rule_carry_decision TO api_rw;
GRANT SELECT ON comply.rule_carry_decision TO publisher;
-- RKG-12: the published-ruleset reader orders crawler units before copy units, by request key.
GRANT SELECT (run_id, request_key) ON comply.normalization_run TO worker_rw;

-- RKG-06/RKG-08: each carry decision has a catalog audit event in its own transaction. api_rw may not write
-- catalog_audit_event (SEC-07), so this function writes exactly one decision's event, derived from the stored row:
-- api_rw can audit a decision that exists, and nothing else.
CREATE FUNCTION comply.audit_carry_decision(p_audit_id uuid, p_decision_id uuid, p_trace_ref text) RETURNS void
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, comply
AS $$
BEGIN
    INSERT INTO comply.catalog_audit_event (audit_id, actor_ref, action, target_type, target_ref, target_version,
        outcome, occurred_at, trace_ref)
    SELECT p_audit_id, d.subject_ref, 'catalog.carry_decision', 'rule_carry_decision', d.draft_id::text,
        d.decision_id::text, 'SUCCEEDED', d.decided_at, p_trace_ref
    FROM comply.rule_carry_decision d WHERE d.decision_id = p_decision_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'no carry decision to audit' USING ERRCODE = 'insufficient_privilege';
    END IF;
END
$$;
-- One event per decision (RKG-08): a second call for the same decision fails on this index.
CREATE UNIQUE INDEX catalog_audit_event_one_per_carry_decision ON comply.catalog_audit_event (target_version)
    WHERE action = 'catalog.carry_decision';
REVOKE EXECUTE ON FUNCTION comply.audit_carry_decision(uuid, uuid, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION comply.audit_carry_decision(uuid, uuid, text) TO api_rw;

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
                JOIN comply.catalog_draft d ON d.draft_id = p.draft_id
                WHERE p.proposal_id = NEW.proposal_id AND p.status = 'ACCEPTED' AND p.draft_id = publishing_draft
                  AND p.unit_locator = NEW.unit_locator AND d.run_id = NEW.run_id) THEN
            RAISE EXCEPTION 'catalog_rule needs an accepted proposal of its draft, in its run'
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
              AND d.base_proposal_id = NEW.proposal_id AND d.decision = 'KEEP'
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
        'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY']::text[]);
