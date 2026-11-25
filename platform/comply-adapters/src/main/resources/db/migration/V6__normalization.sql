-- implements: INV-11, INV-12, REL-07, DATA-40, DATA-10, NORM-03, DATA-23, NORM-02, INV-15, FR-05
-- Shared-catalog normalization output: no tenant column, no RLS. Runs and units are immutable once written; a
-- different parser or schema version writes new rows and leaves the old ones (INV-12). Workflow state lives only in
-- catalog_draft, never on content (DATA-10, NORM-03).
CREATE TABLE comply.normalization_run (
    run_id                   uuid                PRIMARY KEY,
    source_id                text                NOT NULL CHECK (source_id ~ '^[a-z0-9][a-z0-9-]{1,62}$'),
    request_key              text                NOT NULL CHECK (request_key ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    -- Lineage to the raw artifact: (source_id, request_key, content_hash) (DATA-23).
    content_hash             comply.content_hash NOT NULL,
    parser_id                text                NOT NULL CHECK (parser_id IN ('oscal-catalog-json', 'ecfr-full-xml')),
    parser_version           integer             NOT NULL CHECK (parser_version >= 1),
    canonical_schema_version text                NOT NULL CHECK (canonical_schema_version ~ '^canonical/[1-9][0-9]{0,3}$'),
    registry_hash            comply.content_hash NOT NULL,
    status                   text                NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    failure_reason           text                CHECK (failure_reason IN ('SCHEMA_INVALID', 'PARSE_ERROR',
                                 'XML_FORBIDDEN_CONSTRUCT', 'ARTIFACT_UNREADABLE', 'UNIT_INVALID', 'INPUT_TOO_LARGE',
                                 'INTERNAL_ERROR')),
    unit_count               integer             NOT NULL CHECK (unit_count >= 0),
    -- From the source only; NULL when the source states none (NORM-02, INV-15).
    source_published         timestamptz,
    source_effective         timestamptz,
    edition_note             text                CHECK (length(edition_note) BETWEEN 1 AND 200),
    processed_at             timestamptz         NOT NULL,
    CONSTRAINT normalization_run_reason_iff_failed CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    CONSTRAINT normalization_run_units_match_status CHECK (
        (status = 'FAILED' AND unit_count = 0) OR (status = 'SUCCEEDED' AND unit_count >= 1))
);

-- One SUCCEEDED run per reuse key; failed attempts may repeat (INV-11, REL-07, DATA-40).
CREATE UNIQUE INDEX normalization_run_reuse_key ON comply.normalization_run
    (content_hash, parser_id, parser_version, canonical_schema_version) WHERE status = 'SUCCEEDED';

CREATE TABLE comply.normalized_unit (
    run_id         uuid    NOT NULL REFERENCES comply.normalization_run (run_id),
    locator        text    NOT NULL CHECK (length(locator) BETWEEN 1 AND 512),
    parent_locator text    CHECK (length(parent_locator) BETWEEN 1 AND 512),
    ordinal        integer NOT NULL CHECK (ordinal >= 1),
    kind           text    NOT NULL CHECK (kind IN ('CONTROL', 'CONTROL_ENHANCEMENT', 'PARAMETER', 'PART', 'SUBPART',
                               'SECTION', 'DEFINITION', 'APPLICABILITY', 'REQUIREMENT', 'EXCEPTION', 'NOTE')),
    body           jsonb   NOT NULL CHECK (jsonb_typeof(body) = 'object'),
    PRIMARY KEY (run_id, locator),
    CONSTRAINT normalized_unit_not_own_parent CHECK (parent_locator IS DISTINCT FROM locator)
);

CREATE TABLE comply.catalog_draft (
    draft_id   uuid        PRIMARY KEY,
    run_id     uuid        NOT NULL UNIQUE REFERENCES comply.normalization_run (run_id),
    state      text        NOT NULL CHECK (state IN ('DRAFT_PARSED', 'DRAFT_AI_PROPOSED', 'VALIDATED',
                               'HUMAN_APPROVED', 'PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED')),
    version    bigint      NOT NULL CHECK (version >= 0),
    created_at timestamptz NOT NULL
);

CREATE TRIGGER normalization_run_append_only
    BEFORE UPDATE OR DELETE ON comply.normalization_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER normalization_run_no_truncate
    BEFORE TRUNCATE ON comply.normalization_run
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER normalized_unit_append_only
    BEFORE UPDATE OR DELETE ON comply.normalized_unit
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER normalized_unit_no_truncate
    BEFORE TRUNCATE ON comply.normalized_unit
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

-- A draft's state and version may change; what it points at and when it was made may not.
CREATE FUNCTION comply.reject_draft_identity_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.draft_id IS DISTINCT FROM OLD.draft_id OR NEW.run_id IS DISTINCT FROM OLD.run_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'catalog_draft identity is immutable';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.reject_draft_identity_change() FROM PUBLIC;

CREATE TRIGGER catalog_draft_identity
    BEFORE UPDATE ON comply.catalog_draft
    FOR EACH ROW EXECUTE FUNCTION comply.reject_draft_identity_change();
CREATE TRIGGER catalog_draft_no_delete
    BEFORE DELETE ON comply.catalog_draft
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_draft_no_truncate
    BEFORE TRUNCATE ON comply.catalog_draft
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

GRANT SELECT, INSERT ON comply.normalization_run, comply.normalized_unit TO ingestion_rw;
GRANT SELECT, INSERT ON comply.catalog_draft TO ingestion_rw;
GRANT UPDATE (state, version) ON comply.catalog_draft TO ingestion_rw;
