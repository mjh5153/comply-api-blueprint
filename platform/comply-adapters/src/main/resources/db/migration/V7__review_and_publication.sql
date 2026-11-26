-- implements: DATA-18, DATA-11, INV-01, AGT-29, ING-19, NORM-19, NORM-17, AGT-22
-- Review decisions (insert-only) and the published shared catalog: immutable catalog and ruleset versions, their
-- members, an append-only status history and a single current pointer advanced by compare-and-set (spec §7).
-- Triggers fire for every role, the superuser included (DATA-11, INV-01).

CREATE TABLE comply.review_decision (
    decision_id uuid        PRIMARY KEY,
    draft_id    uuid        NOT NULL REFERENCES comply.catalog_draft (draft_id),
    action      text        NOT NULL CHECK (action IN ('VALIDATE', 'APPROVE', 'REJECT', 'PUBLISH')),
    outcome     text        NOT NULL CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    subject_ref text        NOT NULL CHECK (length(subject_ref) BETWEEN 1 AND 200),
    role        text        NOT NULL CHECK (role IN ('CATALOG_REVIEWER', 'CATALOG_PUBLISHER')),
    decided_at  timestamptz NOT NULL,
    reason      text        CHECK (reason IN ('SOURCE_DEFECT', 'PARSER_DEFECT', 'SUPERSEDED_BY_NEWER_DRAFT',
                                'OUT_OF_SCOPE', 'OTHER')),
    findings    text[]      NOT NULL,
    CONSTRAINT review_decision_reason_iff_reject CHECK ((action = 'REJECT') = (reason IS NOT NULL)),
    CONSTRAINT review_decision_findings_iff_failed CHECK ((outcome = 'FAILED') = (cardinality(findings) > 0)),
    CONSTRAINT review_decision_findings_known CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID',
        'LOCATOR_MISSING', 'DUPLICATE_CITATION', 'CURRENT_CONFLICT']::text[])
);
CREATE INDEX review_decision_by_draft ON comply.review_decision (draft_id, action);

CREATE TABLE comply.catalog_version (
    catalog_version_id text        PRIMARY KEY
        CHECK (length(catalog_version_id) <= 64 AND catalog_version_id ~ '^catalog_\d{4}_\d{2}_\d{2}_[1-9]\d*$'),
    draft_id           uuid        NOT NULL UNIQUE REFERENCES comply.catalog_draft (draft_id),
    previous_id        text        REFERENCES comply.catalog_version (catalog_version_id),
    published_by       text        NOT NULL CHECK (length(published_by) BETWEEN 1 AND 200),
    published_at       timestamptz NOT NULL
);

-- Members are runs; a run's units are already immutable (decision 1).
CREATE TABLE comply.catalog_version_member (
    catalog_version_id text NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    run_id             uuid NOT NULL REFERENCES comply.normalization_run (run_id),
    PRIMARY KEY (catalog_version_id, run_id)
);

CREATE TABLE comply.ruleset_version (
    ruleset_version_id text    PRIMARY KEY
        CHECK (length(ruleset_version_id) <= 64 AND ruleset_version_id ~ '^ruleset_\d{4}_\d{2}_\d{2}_[1-9]\d*$'),
    catalog_version_id text    NOT NULL UNIQUE REFERENCES comply.catalog_version (catalog_version_id),
    -- P3a rulesets are empty by design until rules exist (spec §11).
    rule_count         integer NOT NULL CHECK (rule_count = 0),
    CONSTRAINT ruleset_version_bound CHECK (substr(ruleset_version_id, 9) = substr(catalog_version_id, 9))
);

CREATE TABLE comply.catalog_version_status (
    catalog_version_id text        NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    status             text        NOT NULL CHECK (status IN ('PUBLISHED', 'SUPERSEDED')),
    recorded_at        timestamptz NOT NULL,
    PRIMARY KEY (catalog_version_id, status)
);

CREATE TABLE comply.current_published (
    singleton          boolean PRIMARY KEY CHECK (singleton),
    catalog_version_id text    REFERENCES comply.catalog_version (catalog_version_id),
    ruleset_version_id text    REFERENCES comply.ruleset_version (ruleset_version_id),
    version            bigint  NOT NULL CHECK (version >= 0),
    CONSTRAINT current_published_both_or_neither CHECK ((catalog_version_id IS NULL) = (ruleset_version_id IS NULL))
);
INSERT INTO comply.current_published (singleton, catalog_version_id, ruleset_version_id, version)
VALUES (true, NULL, NULL, 0);

-- The pointer moves forward one version at a time; the row itself is never replaced or removed.
CREATE FUNCTION comply.check_current_published_advance() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.singleton IS DISTINCT FROM OLD.singleton OR NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'current_published only advances by one version' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_current_published_advance() FROM PUBLIC;

CREATE TRIGGER review_decision_append_only BEFORE UPDATE OR DELETE ON comply.review_decision
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER review_decision_no_truncate BEFORE TRUNCATE ON comply.review_decision
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_append_only BEFORE UPDATE OR DELETE ON comply.catalog_version
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_no_truncate BEFORE TRUNCATE ON comply.catalog_version
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_member_append_only BEFORE UPDATE OR DELETE ON comply.catalog_version_member
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_member_no_truncate BEFORE TRUNCATE ON comply.catalog_version_member
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER ruleset_version_append_only BEFORE UPDATE OR DELETE ON comply.ruleset_version
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER ruleset_version_no_truncate BEFORE TRUNCATE ON comply.ruleset_version
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_status_append_only BEFORE UPDATE OR DELETE ON comply.catalog_version_status
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_status_no_truncate BEFORE TRUNCATE ON comply.catalog_version_status
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER current_published_advance BEFORE UPDATE ON comply.current_published
    FOR EACH ROW EXECUTE FUNCTION comply.check_current_published_advance();
CREATE TRIGGER current_published_no_insert_or_delete BEFORE INSERT OR DELETE ON comply.current_published
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER current_published_no_truncate BEFORE TRUNCATE ON comply.current_published
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

-- AGT-29: publisher is the only role that writes published tables or moves the pointer.
GRANT SELECT ON comply.review_decision, comply.catalog_version, comply.catalog_version_member, comply.ruleset_version,
    comply.catalog_version_status, comply.current_published TO api_rw, publisher;
GRANT INSERT ON comply.catalog_version, comply.catalog_version_member, comply.ruleset_version,
    comply.catalog_version_status TO publisher;
GRANT UPDATE (catalog_version_id, ruleset_version_id, version) ON comply.current_published TO publisher;
-- Reviewers (API pool) and the publisher both read drafts and record decisions; ingestion_rw keeps its P2b grants.
GRANT SELECT ON comply.normalization_run, comply.normalized_unit, comply.catalog_draft TO api_rw, publisher;
GRANT UPDATE (state, version) ON comply.catalog_draft TO api_rw, publisher;
GRANT INSERT ON comply.review_decision TO api_rw, publisher;
