-- implements: DATA-16, DATA-17, DATA-32, AGT-21, ARCH-18, NORM-13, AGT-32, INV-17, AC-05, FR-07, NORM-16, INV-01
-- Agent proposals (spec P3b §7). Agent records hold hashes, counts, codes and versions only: there is no column for
-- a prompt, a model response, hidden reasoning or a tenant reference (DATA-16, DATA-32). Proposal decisions are
-- review_decision rows (DATA-17). The draft state machine is enforced here for every role (P3a decision 3).
-- Triggers fire for every role, the superuser included, unless a superuser disables them (see runbook).

CREATE TABLE comply.agent_run (
    agent_run_id        uuid        PRIMARY KEY,
    draft_id            uuid        NOT NULL REFERENCES comply.catalog_draft (draft_id),
    scope_type          text        NOT NULL CHECK (scope_type = 'SHARED_CATALOG'),
    agent_type          text        NOT NULL CHECK (agent_type = 'RULE_PROPOSAL_WORKFLOW'),
    agent_version       integer     NOT NULL CHECK (agent_version >= 1),
    tool_policy_version text        NOT NULL CHECK (tool_policy_version ~ '^tool-policy/[1-9][0-9]*$'),
    state               text        NOT NULL CHECK (state IN ('STARTED', 'IMPACT_DONE', 'PROPOSED', 'VERIFIED',
                                        'CORRECTING', 'STAGED', 'FAILED_CLOSED')),
    reason              text        CHECK (reason IN ('SCHEMA_INVALID', 'OPERATION_NOT_ALLOWED', 'COUNT_EXCEEDED',
                                        'CITATION_UNKNOWN', 'LEAK_DETECTED', 'SIZE_EXCEEDED', 'TRANSITION_NOT_ALLOWED',
                                        'MODEL_ERROR', 'MODEL_TIMEOUT', 'BUDGET_UNITS', 'BUDGET_CALLS', 'BUDGET_TOKENS',
                                        'BUDGET_TIME', 'BUDGET_COST', 'SOURCE_UNREADABLE', 'VERIFIER_INVALID',
                                        'ROUTE_UNKNOWN', 'TOOL_DENIED', 'ABANDONED')),
    iterations          integer     NOT NULL DEFAULT 0 CHECK (iterations BETWEEN 0 AND 2),
    budget_outcome      text        CHECK (budget_outcome IN ('WITHIN', 'EXCEEDED')),
    started_at          timestamptz NOT NULL,
    ended_at            timestamptz,
    CONSTRAINT agent_run_terminal_iff_ended CHECK ((state IN ('STAGED', 'FAILED_CLOSED')) = (ended_at IS NOT NULL)),
    CONSTRAINT agent_run_reason_iff_failed CHECK ((state = 'FAILED_CLOSED') = (reason IS NOT NULL))
);
CREATE UNIQUE INDEX agent_run_one_active_per_draft ON comply.agent_run (draft_id)
    WHERE state NOT IN ('STAGED', 'FAILED_CLOSED');

CREATE TABLE comply.inference_run (
    inference_id   uuid        PRIMARY KEY,
    agent_run_id   uuid        NOT NULL REFERENCES comply.agent_run (agent_run_id),
    scope_type     text        NOT NULL CHECK (scope_type = 'SHARED_CATALOG'),
    stage          text        NOT NULL CHECK (stage IN ('CHANGE_IMPACT', 'RULE_PROPOSAL', 'VERIFIER')),
    unit_locator   text        CHECK (length(unit_locator) <= 512),
    model_id       text        NOT NULL CHECK (length(model_id) BETWEEN 1 AND 200),
    prompt_version text        NOT NULL CHECK (prompt_version ~ '^[a-z-]+\.v[1-9][0-9]*$'),
    input_hash     text        NOT NULL CHECK (input_hash ~ '^sha256:[0-9a-f]{64}$'),
    output_hash    text        CHECK (output_hash ~ '^sha256:[0-9a-f]{64}$'),
    schema_name    text        NOT NULL CHECK (schema_name ~ '^[a-z-]+/[1-9][0-9]*$'),
    validation     text        NOT NULL CHECK (validation IN ('VALID', 'INVALID', 'NOT_RUN')),
    status         text        NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    failure        text        CHECK (failure IN ('SCHEMA_INVALID', 'OPERATION_NOT_ALLOWED', 'COUNT_EXCEEDED',
                                   'CITATION_UNKNOWN', 'LEAK_DETECTED', 'SIZE_EXCEEDED', 'MODEL_ERROR',
                                   'MODEL_TIMEOUT', 'VERIFIER_INVALID')),
    input_tokens   integer     NOT NULL CHECK (input_tokens >= 0),
    output_tokens  integer     NOT NULL CHECK (output_tokens >= 0),
    latency_ms     integer     NOT NULL CHECK (latency_ms >= 0),
    cost_micros    bigint      NOT NULL CHECK (cost_micros >= 0),
    recorded_at    timestamptz NOT NULL,
    CONSTRAINT inference_run_failure_iff_failed CHECK ((status = 'FAILED') = (failure IS NOT NULL))
);
CREATE INDEX inference_run_by_run ON comply.inference_run (agent_run_id);

CREATE TABLE comply.agent_tool_invocation (
    invocation_id  uuid        PRIMARY KEY,
    agent_run_id   uuid        NOT NULL REFERENCES comply.agent_run (agent_run_id),
    tool           text        NOT NULL CHECK (tool IN ('READ_NORMALIZED_RECORD', 'READ_EVIDENCE_EXCERPT',
                                   'READ_DEFINED_TERMS', 'SEARCH_PUBLISHED_CATALOG', 'STAGE_RULE_PROPOSAL')),
    argument_hash  text        NOT NULL CHECK (argument_hash ~ '^sha256:[0-9a-f]{64}$'),
    decision       text        NOT NULL CHECK (decision IN ('ALLOWED', 'DENIED')),
    result_count   integer     NOT NULL CHECK (result_count >= 0),
    recorded_at    timestamptz NOT NULL
);
CREATE INDEX agent_tool_invocation_by_run ON comply.agent_tool_invocation (agent_run_id);

CREATE TABLE comply.rule_proposal (
    proposal_id   uuid        PRIMARY KEY,
    draft_id      uuid        NOT NULL REFERENCES comply.catalog_draft (draft_id),
    agent_run_id  uuid        NOT NULL REFERENCES comply.agent_run (agent_run_id),
    unit_locator  text        NOT NULL CHECK (length(unit_locator) BETWEEN 1 AND 512),
    status        text        NOT NULL CHECK (status IN ('AI_PROPOSED', 'VERIFIER_FAILED', 'ACCEPTED', 'REJECTED')),
    version       bigint      NOT NULL CHECK (version >= 0),
    body          jsonb       NOT NULL,
    body_hash     text        NOT NULL CHECK (body_hash ~ '^sha256:[0-9a-f]{64}$'),
    findings      jsonb       NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(findings) = 'array'),
    inference_ids uuid[]      NOT NULL CHECK (cardinality(inference_ids) >= 1),
    staged_at     timestamptz NOT NULL,
    CONSTRAINT rule_proposal_one_per_unit UNIQUE (draft_id, agent_run_id, unit_locator)
);

CREATE TABLE comply.fact_definition (
    fact_id        text    NOT NULL CHECK (fact_id ~ '^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$' AND length(fact_id) <= 100),
    version        integer NOT NULL CHECK (version >= 1),
    fact_type      text    NOT NULL CHECK (fact_type IN ('BOOLEAN', 'ENUM', 'NUMBER', 'STRING')),
    allowed_values jsonb   NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(allowed_values) = 'array'),
    status         text    NOT NULL CHECK (status IN ('PROVISIONAL', 'CONFIRMED')),
    PRIMARY KEY (fact_id, version),
    CONSTRAINT fact_definition_enum_has_values
        CHECK ((fact_type = 'ENUM') = (jsonb_array_length(allowed_values) > 0))
);
INSERT INTO comply.fact_definition (fact_id, version, fact_type, allowed_values, status) VALUES
    ('hipaa.covered_entity', 1, 'BOOLEAN', '[]', 'PROVISIONAL'),
    ('hipaa.business_associate', 1, 'BOOLEAN', '[]', 'PROVISIONAL'),
    ('hipaa.entity_type', 1, 'ENUM', '["HEALTH_PLAN", "HEALTH_CARE_CLEARINGHOUSE", "HEALTH_CARE_PROVIDER"]', 'PROVISIONAL'),
    ('hipaa.workforce_size', 1, 'NUMBER', '[]', 'PROVISIONAL'),
    ('nist.control_baseline', 1, 'ENUM', '["LOW", "MODERATE", "HIGH"]', 'PROVISIONAL'),
    ('nist.system_in_scope', 1, 'BOOLEAN', '[]', 'PROVISIONAL');

CREATE TABLE comply.catalog_rule (
    rule_id             uuid        PRIMARY KEY,
    ruleset_version_id  text        NOT NULL REFERENCES comply.ruleset_version (ruleset_version_id)
                                        DEFERRABLE INITIALLY DEFERRED,
    proposal_id         uuid        NOT NULL UNIQUE REFERENCES comply.rule_proposal (proposal_id),
    unit_locator        text        NOT NULL CHECK (length(unit_locator) BETWEEN 1 AND 512),
    predicate           jsonb       NOT NULL,
    predicate_hash      text        NOT NULL CHECK (predicate_hash ~ '^sha256:[0-9a-f]{64}$'),
    supporting_locators text[]      NOT NULL CHECK (cardinality(supporting_locators) >= 1),
    created_at          timestamptz NOT NULL
);
CREATE INDEX catalog_rule_by_ruleset ON comply.catalog_rule (ruleset_version_id);

-- ruleset_version may now carry rules; its count must equal its catalog_rule rows at commit.
ALTER TABLE comply.ruleset_version DROP CONSTRAINT ruleset_version_rule_count_check;
ALTER TABLE comply.ruleset_version ADD CONSTRAINT ruleset_version_rule_count_check CHECK (rule_count >= 0);

-- Proposal decisions are review decisions (DATA-17).
ALTER TABLE comply.review_decision
    ADD COLUMN artifact_type text NOT NULL DEFAULT 'DRAFT' CHECK (artifact_type IN ('DRAFT', 'RULE_PROPOSAL')),
    ADD COLUMN proposal_id   uuid REFERENCES comply.rule_proposal (proposal_id);
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_proposal_iff_artifact
    CHECK ((artifact_type = 'RULE_PROPOSAL') = (proposal_id IS NOT NULL));
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_proposal_actions
    CHECK ((artifact_type = 'RULE_PROPOSAL') = (action IN ('ACCEPT_PROPOSAL', 'REJECT_PROPOSAL')));
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_action_check;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_action_check
    CHECK (action IN ('VALIDATE', 'APPROVE', 'REJECT', 'PUBLISH', 'ACCEPT_PROPOSAL', 'REJECT_PROPOSAL'));
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_reason_check;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_check
    CHECK (reason IN ('SOURCE_DEFECT', 'PARSER_DEFECT', 'SUPERSEDED_BY_NEWER_DRAFT', 'OUT_OF_SCOPE', 'OTHER',
                      'NOT_ENTAILED', 'CITATION_WRONG', 'LOGIC_ERROR'));
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_reason_iff_reject;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_reason_iff_reject
    CHECK ((action IN ('REJECT', 'REJECT_PROPOSAL')) = (reason IS NOT NULL));
ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED']::text[]);
CREATE INDEX review_decision_by_proposal ON comply.review_decision (proposal_id) WHERE proposal_id IS NOT NULL;

-- A finished run never changes; identity columns never change (AGT-21, INV-19).
CREATE FUNCTION comply.check_agent_run_update() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.state IN ('STAGED', 'FAILED_CLOSED') THEN
        RAISE EXCEPTION 'agent_run is finished' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.agent_run_id IS DISTINCT FROM OLD.agent_run_id OR NEW.draft_id IS DISTINCT FROM OLD.draft_id
            OR NEW.scope_type IS DISTINCT FROM OLD.scope_type OR NEW.agent_type IS DISTINCT FROM OLD.agent_type
            OR NEW.agent_version IS DISTINCT FROM OLD.agent_version
            OR NEW.tool_policy_version IS DISTINCT FROM OLD.tool_policy_version
            OR NEW.started_at IS DISTINCT FROM OLD.started_at THEN
        RAISE EXCEPTION 'agent_run identity is immutable' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_agent_run_update() FROM PUBLIC;

-- Only status and version change, only along AI_PROPOSED -> ACCEPTED|REJECTED and VERIFIER_FAILED -> REJECTED
-- (ARCH-18, AC-05).
CREATE FUNCTION comply.check_rule_proposal_update() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF (to_jsonb(NEW) - 'status' - 'version') IS DISTINCT FROM (to_jsonb(OLD) - 'status' - 'version') THEN
        RAISE EXCEPTION 'rule_proposal content is immutable' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NOT ((OLD.status = 'AI_PROPOSED' AND NEW.status IN ('ACCEPTED', 'REJECTED'))
            OR (OLD.status = 'VERIFIER_FAILED' AND NEW.status = 'REJECTED'))
            OR NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'rule_proposal transition not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_rule_proposal_update() FROM PUBLIC;

-- A proposal is staged only undecided: AI_PROPOSED or VERIFIER_FAILED at version 0 (P3b decision 21; ARCH-18, AC-05).
CREATE FUNCTION comply.check_rule_proposal_insert() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.status NOT IN ('AI_PROPOSED', 'VERIFIER_FAILED') OR NEW.version <> 0 THEN
        RAISE EXCEPTION 'rule_proposal must be staged undecided' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_rule_proposal_insert() FROM PUBLIC;

-- A decided proposal has its matching successful review decision at commit, in either statement order
-- (P3b decision 21; DATA-17, AC-05).
CREATE FUNCTION comply.check_rule_proposal_decided() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.status IN ('ACCEPTED', 'REJECTED') AND NOT EXISTS (
            SELECT 1 FROM comply.review_decision d
            WHERE d.proposal_id = NEW.proposal_id AND d.draft_id = NEW.draft_id AND d.outcome = 'SUCCEEDED'
              AND d.action = CASE NEW.status WHEN 'ACCEPTED' THEN 'ACCEPT_PROPOSAL' ELSE 'REJECT_PROPOSAL' END) THEN
        RAISE EXCEPTION 'rule_proposal decision has no matching review_decision' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_rule_proposal_decided() FROM PUBLIC;

-- The draft state machine (DraftState.canMoveTo) for every role; PUBLISHED needs its catalog version
-- (P3a decision 3; INV-01, FR-07, AC-05). Fires after catalog_draft_identity (triggers run in name order).
CREATE FUNCTION comply.check_catalog_draft_transition() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.state = OLD.state THEN
        RETURN NEW;
    END IF;
    IF NOT ((OLD.state = 'DRAFT_PARSED' AND NEW.state IN ('DRAFT_AI_PROPOSED', 'VALIDATED', 'REJECTED'))
            OR (OLD.state = 'DRAFT_AI_PROPOSED' AND NEW.state IN ('VALIDATED', 'REJECTED'))
            OR (OLD.state = 'VALIDATED' AND NEW.state IN ('HUMAN_APPROVED', 'REJECTED'))
            OR (OLD.state = 'HUMAN_APPROVED' AND NEW.state IN ('PUBLISHED', 'REJECTED'))
            OR (OLD.state = 'PUBLISHED' AND NEW.state IN ('SUPERSEDED', 'WITHDRAWN'))) THEN
        RAISE EXCEPTION 'catalog_draft transition not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.state = 'PUBLISHED'
            AND NOT EXISTS (SELECT 1 FROM comply.catalog_version v WHERE v.draft_id = NEW.draft_id) THEN
        RAISE EXCEPTION 'catalog_draft has no catalog version' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_catalog_draft_transition() FROM PUBLIC;

-- A rule is published only from an ACCEPTED proposal of the ruleset's own draft (AC-05, NORM-13).
CREATE FUNCTION comply.check_catalog_rule_insert() RETURNS trigger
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

-- rule_count equals the catalog_rule rows of the ruleset at commit.
CREATE FUNCTION comply.check_ruleset_rule_count() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    rid text := NEW.ruleset_version_id;
BEGIN
    IF (SELECT r.rule_count FROM comply.ruleset_version r WHERE r.ruleset_version_id = rid)
            IS DISTINCT FROM (SELECT count(*)::integer FROM comply.catalog_rule c WHERE c.ruleset_version_id = rid) THEN
        RAISE EXCEPTION 'ruleset_version rule_count does not match its rules' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_ruleset_rule_count() FROM PUBLIC;

CREATE TRIGGER agent_run_update_guard BEFORE UPDATE ON comply.agent_run
    FOR EACH ROW EXECUTE FUNCTION comply.check_agent_run_update();
CREATE TRIGGER agent_run_no_delete BEFORE DELETE ON comply.agent_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER agent_run_no_truncate BEFORE TRUNCATE ON comply.agent_run
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER inference_run_append_only BEFORE UPDATE OR DELETE ON comply.inference_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER inference_run_no_truncate BEFORE TRUNCATE ON comply.inference_run
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER agent_tool_invocation_append_only BEFORE UPDATE OR DELETE ON comply.agent_tool_invocation
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER agent_tool_invocation_no_truncate BEFORE TRUNCATE ON comply.agent_tool_invocation
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER rule_proposal_update_guard BEFORE UPDATE ON comply.rule_proposal
    FOR EACH ROW EXECUTE FUNCTION comply.check_rule_proposal_update();
CREATE TRIGGER rule_proposal_insert_guard BEFORE INSERT ON comply.rule_proposal
    FOR EACH ROW EXECUTE FUNCTION comply.check_rule_proposal_insert();
CREATE CONSTRAINT TRIGGER rule_proposal_decided AFTER UPDATE OF status ON comply.rule_proposal
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION comply.check_rule_proposal_decided();
CREATE TRIGGER rule_proposal_no_delete BEFORE DELETE ON comply.rule_proposal
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER rule_proposal_no_truncate BEFORE TRUNCATE ON comply.rule_proposal
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER fact_definition_append_only BEFORE UPDATE OR DELETE ON comply.fact_definition
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER fact_definition_no_truncate BEFORE TRUNCATE ON comply.fact_definition
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_rule_insert_guard BEFORE INSERT ON comply.catalog_rule
    FOR EACH ROW EXECUTE FUNCTION comply.check_catalog_rule_insert();
CREATE TRIGGER catalog_rule_append_only BEFORE UPDATE OR DELETE ON comply.catalog_rule
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_rule_no_truncate BEFORE TRUNCATE ON comply.catalog_rule
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE CONSTRAINT TRIGGER ruleset_version_rule_count AFTER INSERT ON comply.ruleset_version
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION comply.check_ruleset_rule_count();
CREATE CONSTRAINT TRIGGER catalog_rule_rule_count AFTER INSERT ON comply.catalog_rule
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION comply.check_ruleset_rule_count();
CREATE TRIGGER catalog_draft_transition BEFORE UPDATE ON comply.catalog_draft
    FOR EACH ROW EXECUTE FUNCTION comply.check_catalog_draft_transition();

-- The API role runs agents and stages proposals; it can never write rules, versions or the pointer (INV-17).
GRANT SELECT, INSERT ON comply.agent_run, comply.inference_run, comply.agent_tool_invocation, comply.rule_proposal
    TO api_rw;
GRANT UPDATE (state, iterations, reason, budget_outcome, ended_at) ON comply.agent_run TO api_rw;
GRANT UPDATE (status, version) ON comply.rule_proposal TO api_rw;
GRANT SELECT ON comply.fact_definition, comply.catalog_rule TO api_rw;
GRANT SELECT ON comply.rule_proposal, comply.fact_definition TO publisher;
GRANT SELECT, INSERT ON comply.catalog_rule TO publisher;
