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
-- RKG-23: the backfill labels a version legacy when it predates V15's install. The publisher gets that one fact through
-- a definer function, not a grant on Flyway's history table (a grant would leave a residue R16 cannot revoke cleanly).
CREATE FUNCTION comply.v15_installed_on() RETURNS timestamptz
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, comply, pg_temp
AS $$
DECLARE
    at timestamptz;
BEGIN
    SELECT installed_on INTO at FROM comply.flyway_schema_history WHERE version = '15';
    IF at IS NULL THEN
        -- Failing open would label pre-V15 history RETIRED instead of NOT_CARRIED (RKG-20).
        RAISE EXCEPTION 'flyway_schema_history has no V15 row' USING ERRCODE = 'data_exception';
    END IF;
    RETURN at;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.v15_installed_on() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION comply.v15_installed_on() TO publisher;

ALTER TABLE comply.review_decision DROP CONSTRAINT review_decision_findings_known;
ALTER TABLE comply.review_decision ADD CONSTRAINT review_decision_findings_known
    CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID', 'LOCATOR_MISSING', 'DUPLICATE_CITATION',
        'CURRENT_CONFLICT', 'STALE_DRAFT', 'PROPOSAL_UNDECIDED', 'PREDICATE_INVALID', 'FACT_UNDEFINED',
        'CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS', 'STALE_COPY', 'RETIRED_RULE_RESURRECTION']::text[]);
