-- implements: ING-04, ING-05, ING-16, REL-01, DATA-06, DEC-REGISTRY, DEC-TIME
-- Global platform run state for ingestion: no tenant column, no RLS. The registry itself is code (DEC-REGISTRY);
-- only the outcome of each check is stored here. One finished outcome per source, request and scheduled date.
CREATE TABLE comply.source_check (
    id               uuid                PRIMARY KEY,
    source_id        text                NOT NULL CHECK (source_id ~ '^[a-z0-9][a-z0-9-]{1,62}$'),
    request_key      text                NOT NULL CHECK (request_key ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    scheduled_date   date                NOT NULL,
    request_uri      text                NOT NULL CHECK (length(request_uri) BETWEEN 1 AND 2048),
    outcome          text                NOT NULL CHECK (outcome IN ('UNCHANGED', 'CHANGED_STORED', 'FAILED')),
    failure_class    text                CHECK (failure_class IN
                         ('TRANSIENT', 'POLICY_REJECTED', 'LIMIT_EXCEEDED', 'UPSTREAM_ERROR', 'STORAGE_ERROR')),
    failure_detail   text                CHECK (length(failure_detail) BETWEEN 1 AND 500
                                                AND failure_detail !~ '[\r\n]'),
    sha256           comply.content_hash,
    bytes            bigint              CHECK (bytes >= 0),
    http_status      integer             CHECK (http_status BETWEEN 100 AND 599),
    etag             text                CHECK (length(etag) <= 512),
    last_modified    text                CHECK (length(last_modified) <= 512),
    attempts         integer             NOT NULL CHECK (attempts BETWEEN 0 AND 10),
    registry_hash    comply.content_hash NOT NULL,
    retrieved_at     timestamptz         NOT NULL,
    -- From the source only (eCFR amendment date, OSCAL last-modified); NULL when the source states none.
    source_stated_at timestamptz,
    started_at       timestamptz         NOT NULL,
    finished_at      timestamptz         NOT NULL,
    CONSTRAINT source_check_one_outcome_per_day UNIQUE (source_id, request_key, scheduled_date),
    CONSTRAINT source_check_failure_iff_failed CHECK ((outcome = 'FAILED') = (failure_class IS NOT NULL)),
    CONSTRAINT source_check_detail_only_when_failed CHECK (outcome = 'FAILED' OR failure_detail IS NULL),
    CONSTRAINT source_check_stored_has_content CHECK (
        outcome <> 'CHANGED_STORED' OR (sha256 IS NOT NULL AND bytes IS NOT NULL)),
    CONSTRAINT source_check_finished_after_started CHECK (finished_at >= started_at)
);

CREATE INDEX source_check_by_request ON comply.source_check (source_id, request_key, scheduled_date DESC);

-- Insert-only, as for the audit tables: plain UPDATE, DELETE and TRUNCATE are rejected even for the owner.
CREATE TRIGGER source_check_append_only
    BEFORE UPDATE OR DELETE ON comply.source_check
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER source_check_no_truncate
    BEFORE TRUNCATE ON comply.source_check
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

GRANT SELECT, INSERT ON comply.source_check TO ingestion_rw;
