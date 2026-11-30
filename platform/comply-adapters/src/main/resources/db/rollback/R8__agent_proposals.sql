-- implements: AC-17
-- Rolls back V8; rehearsed by MigrationRollbackIT. Not a Flyway migration.
DROP TRIGGER IF EXISTS catalog_draft_transition ON comply.catalog_draft;
DROP TRIGGER IF EXISTS ruleset_version_rule_count ON comply.ruleset_version;

-- Restore review_decision and ruleset_version as V7 left them.
DROP INDEX IF EXISTS comply.review_decision_by_proposal;
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT']::text[]);
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_reason_iff_reject;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_iff_reject
    CHECK ((action = 'REJECT') = (reason IS NOT NULL));
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_reason_check;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_check
    CHECK (reason IN ('SOURCE_DEFECT', 'PARSER_DEFECT', 'SUPERSEDED_BY_NEWER_DRAFT', 'OUT_OF_SCOPE', 'OTHER'));
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_action_check;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_action_check
    CHECK (action IN ('VALIDATE', 'APPROVE', 'REJECT', 'PUBLISH'));
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_proposal_actions;
ALTER TABLE comply.review_decision DROP CONSTRAINT IF EXISTS review_decision_proposal_iff_artifact;
ALTER TABLE comply.review_decision DROP COLUMN IF EXISTS proposal_id;
ALTER TABLE comply.review_decision DROP COLUMN IF EXISTS artifact_type;
ALTER TABLE comply.ruleset_version DROP CONSTRAINT IF EXISTS ruleset_version_rule_count_check;
ALTER TABLE comply.ruleset_version ADD CONSTRAINT ruleset_version_rule_count_check CHECK (rule_count = 0);

-- Dropping the tables removes their triggers, indexes and grants.
DROP TABLE IF EXISTS comply.catalog_rule;
DROP TABLE IF EXISTS comply.fact_definition;
DROP TABLE IF EXISTS comply.rule_proposal;
DROP TABLE IF EXISTS comply.agent_tool_invocation;
DROP TABLE IF EXISTS comply.inference_run;
DROP TABLE IF EXISTS comply.agent_run;

DROP FUNCTION IF EXISTS comply.check_ruleset_rule_count();
DROP FUNCTION IF EXISTS comply.check_catalog_rule_insert();
DROP FUNCTION IF EXISTS comply.check_catalog_draft_transition();
DROP FUNCTION IF EXISTS comply.check_rule_proposal_decided();
DROP FUNCTION IF EXISTS comply.check_rule_proposal_insert();
DROP FUNCTION IF EXISTS comply.check_rule_proposal_update();
DROP FUNCTION IF EXISTS comply.check_agent_run_update();
DELETE FROM comply.flyway_schema_history WHERE version = '8';
