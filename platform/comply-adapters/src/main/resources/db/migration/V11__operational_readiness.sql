-- implements: GCP-12, DATA-42
-- P5a: the trace context of the request that wrote an outbox row, and read access to catalog freshness for the
-- derived-state check. Both additive; rolled back by db/rollback/R11__operational_readiness.sql.

ALTER TABLE comply.outbox_event
    ADD COLUMN traceparent text NULL
        CONSTRAINT outbox_event_traceparent_format
        CHECK (traceparent ~ '^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$');

GRANT SELECT (source_id, outcome, finished_at) ON comply.source_check TO api_rw;
