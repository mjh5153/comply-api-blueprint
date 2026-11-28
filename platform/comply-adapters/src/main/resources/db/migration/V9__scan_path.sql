-- implements: DEC-RELAY-ROLE, DATA-13, CTX-03, CTX-05, FR-10, INV-02, SCAN-15, REL-11, NFR-07, ARCH-20, AC-15
-- Phase 4a scan path (P4a spec §7). Tenant tables: tenant_id leads every key, RLS ENABLE + FORCE, one canonical
-- tenant_isolation policy. Context, scope and result rows are insert-only.

-- DEC-RELAY-ROLE: reads every tenant's outbox and may only set published_at. Same attribute checks as V1.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'outbox_relay') THEN
        CREATE ROLE outbox_relay NOLOGIN;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'outbox_relay'
               AND (rolcanlogin OR rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolreplication
                    OR EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member = pg_roles.oid))) THEN
        RAISE EXCEPTION 'comply: role outbox_relay has unexpected attributes';
    END IF;
END
$$;

GRANT USAGE ON SCHEMA comply TO outbox_relay;
GRANT EXECUTE ON FUNCTION comply.current_tenant_id() TO outbox_relay;
GRANT SELECT, UPDATE (published_at) ON comply.outbox_event TO outbox_relay;
CREATE POLICY relay_read ON comply.outbox_event FOR SELECT TO outbox_relay USING (true);
CREATE POLICY relay_publish ON comply.outbox_event FOR UPDATE TO outbox_relay USING (true) WITH CHECK (true);
-- The acceptance fast path marks its own row published (P4a spec §5.1 step 9).
GRANT UPDATE (published_at) ON comply.outbox_event TO api_rw;

-- Decision 20: published_at goes from NULL to a timestamp once; nothing else in a row ever changes.
CREATE FUNCTION comply.check_outbox_publish() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.published_at IS NOT NULL OR NEW.published_at IS NULL
       OR (NEW.tenant_id, NEW.event_id, NEW.event_type, NEW.schema_version, NEW.payload, NEW.created_at)
          IS DISTINCT FROM (OLD.tenant_id, OLD.event_id, OLD.event_type, OLD.schema_version, OLD.payload, OLD.created_at)
    THEN
        RAISE EXCEPTION 'outbox_event may only be published once' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_outbox_publish() FROM PUBLIC;
CREATE TRIGGER outbox_event_publish_once BEFORE UPDATE ON comply.outbox_event
    FOR EACH ROW EXECUTE FUNCTION comply.check_outbox_publish();

-- DATA-13: a change is a new version; rows are never updated or deleted, not even by the owner.
CREATE FUNCTION comply.reject_record_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'comply: % on %.% rejected: the record is immutable', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END
$$;
REVOKE EXECUTE ON FUNCTION comply.reject_record_change() FROM PUBLIC;

CREATE TABLE comply.operating_context_version (
    tenant_id          uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    context_version_id uuid                NOT NULL,
    supersedes         uuid,
    content_hash       comply.content_hash NOT NULL,
    created_at         timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, context_version_id),
    FOREIGN KEY (tenant_id, supersedes) REFERENCES comply.operating_context_version (tenant_id, context_version_id)
);

CREATE TABLE comply.fact_assertion (
    tenant_id          uuid        NOT NULL,
    context_version_id uuid        NOT NULL,
    ordinal            integer     NOT NULL CHECK (ordinal BETWEEN 0 AND 199),
    fact_id            text        NOT NULL,
    fact_version       integer     NOT NULL,
    subject            text        NOT NULL CHECK (subject ~ '^[a-z][a-z0-9_.:-]{0,127}$'),
    value_state        text        NOT NULL CHECK (value_state IN ('KNOWN', 'UNKNOWN', 'ABSENT')),
    value              jsonb       CHECK (jsonb_typeof(value) IN ('boolean', 'string', 'number')
                                          AND octet_length(value::text) <= 1100),
    source             text        NOT NULL CHECK (source IN ('ORGANIZATION', 'THIRD_PARTY_ATTESTATION')),
    method             text        NOT NULL
                                   CHECK (method IN ('DECLARED', 'DOCUMENT_REVIEW', 'SYSTEM_INVENTORY', 'ATTESTATION')),
    observed_at        timestamptz NOT NULL,
    received_at        timestamptz NOT NULL,
    verification       text        NOT NULL CHECK (verification IN ('UNVERIFIED', 'SELF_ATTESTED', 'VERIFIED')),
    verifier_ref       text        CHECK (length(verifier_ref) BETWEEN 1 AND 128),
    evidence_ref       text        CHECK (evidence_ref ~ '^[a-z][a-z0-9+.-]*:[^[:space:]]{1,500}$'),
    late               boolean     NOT NULL,
    PRIMARY KEY (tenant_id, context_version_id, ordinal),
    UNIQUE (tenant_id, context_version_id, fact_id),
    FOREIGN KEY (tenant_id, context_version_id)
        REFERENCES comply.operating_context_version (tenant_id, context_version_id),
    FOREIGN KEY (fact_id, fact_version) REFERENCES comply.fact_definition (fact_id, version),
    CONSTRAINT fact_assertion_value_iff_known CHECK ((value_state = 'KNOWN') = (value IS NOT NULL))
);

CREATE TABLE comply.assessment_scope_version (
    tenant_id          uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    scope_version_id   uuid                NOT NULL,
    context_version_id uuid                NOT NULL,
    supersedes         uuid,
    content_hash       comply.content_hash NOT NULL,
    created_at         timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, scope_version_id),
    FOREIGN KEY (tenant_id, context_version_id)
        REFERENCES comply.operating_context_version (tenant_id, context_version_id),
    FOREIGN KEY (tenant_id, supersedes) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id)
);

CREATE TABLE comply.scope_regulation (
    tenant_id        uuid    NOT NULL,
    scope_version_id uuid    NOT NULL,
    prefix           text    NOT NULL CHECK (prefix ~ '^[a-z0-9][a-z0-9:._()-]{0,199}$'),
    included         boolean NOT NULL,
    PRIMARY KEY (tenant_id, scope_version_id, prefix),
    FOREIGN KEY (tenant_id, scope_version_id) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id)
);

CREATE TABLE comply.scope_item (
    tenant_id        uuid    NOT NULL,
    scope_version_id uuid    NOT NULL,
    ordinal          integer NOT NULL CHECK (ordinal BETWEEN 0 AND 199),
    kind             text    NOT NULL CHECK (kind IN ('ENTITY', 'SYSTEM', 'DATASET', 'PROCESS', 'LOCATION')),
    ref              text    NOT NULL CHECK (ref ~ '^[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}$'),
    included         boolean NOT NULL,
    reason           text    NOT NULL CHECK (length(reason) BETWEEN 1 AND 500),
    PRIMARY KEY (tenant_id, scope_version_id, ordinal),
    UNIQUE (tenant_id, scope_version_id, kind, ref),
    FOREIGN KEY (tenant_id, scope_version_id) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id)
);

CREATE TABLE comply.scan (
    tenant_id          uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    scan_id            uuid                NOT NULL,
    status             text                NOT NULL CHECK (status IN ('ACCEPTED', 'QUEUED', 'EVALUATING',
                           'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING', 'COMPLETED', 'CANCEL_REQUESTED',
                           'CANCELLED', 'FAILED_RETRYABLE', 'FAILED_PERMANENT', 'EXPIRED')),
    version            bigint              NOT NULL CHECK (version >= 0),
    resume_status      text                CHECK (resume_status IN ('ACCEPTED', 'QUEUED', 'EVALUATING',
                           'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING')),
    context_version_id uuid                NOT NULL,
    scope_version_id   uuid                NOT NULL,
    catalog_version_id text                NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    ruleset_version_id text                NOT NULL REFERENCES comply.ruleset_version (ruleset_version_id),
    engine_version     text                NOT NULL CHECK (engine_version ~ '^engine/[1-9][0-9]*$'),
    classifier_version text                CHECK (length(classifier_version) BETWEEN 1 AND 64),
    prompt_version     text                CHECK (length(prompt_version) BETWEEN 1 AND 64),
    model_version      text                CHECK (length(model_version) BETWEEN 1 AND 128),
    fingerprint        comply.content_hash NOT NULL,
    options_hash       comply.content_hash NOT NULL,
    accepted_at        timestamptz         NOT NULL,
    status_changed_at  timestamptz         NOT NULL,
    completed_at       timestamptz,
    failure_code       text                CHECK (failure_code ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    PRIMARY KEY (tenant_id, scan_id),
    FOREIGN KEY (tenant_id, context_version_id)
        REFERENCES comply.operating_context_version (tenant_id, context_version_id),
    FOREIGN KEY (tenant_id, scope_version_id) REFERENCES comply.assessment_scope_version (tenant_id, scope_version_id),
    CONSTRAINT scan_ruleset_bound CHECK (substr(ruleset_version_id, 9) = substr(catalog_version_id, 9)),
    CONSTRAINT scan_resume_iff_retryable CHECK ((status = 'FAILED_RETRYABLE') = (resume_status IS NOT NULL)),
    CONSTRAINT scan_completed_iff_completed_at CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL))
);
CREATE INDEX scan_by_fingerprint ON comply.scan (tenant_id, fingerprint);
CREATE INDEX scan_by_status ON comply.scan (tenant_id, status);

-- SCAN-15: only the umbrella §6.3 moves (decisions 11, 17, 21), a same-status lease takeover in a working state,
-- version + 1 on every update, and pinned columns never change.
CREATE FUNCTION comply.check_scan_update() RETURNS trigger
    LANGUAGE plpgsql
AS $$
DECLARE
    terminal constant text[] := ARRAY['COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED'];
    working  constant text[] := ARRAY['EVALUATING', 'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING'];
    allowed  boolean;
BEGIN
    IF (NEW.tenant_id, NEW.scan_id, NEW.context_version_id, NEW.scope_version_id, NEW.catalog_version_id,
        NEW.ruleset_version_id, NEW.engine_version, NEW.classifier_version, NEW.prompt_version, NEW.model_version,
        NEW.fingerprint, NEW.options_hash, NEW.accepted_at)
       IS DISTINCT FROM
       (OLD.tenant_id, OLD.scan_id, OLD.context_version_id, OLD.scope_version_id, OLD.catalog_version_id,
        OLD.ruleset_version_id, OLD.engine_version, OLD.classifier_version, OLD.prompt_version, OLD.model_version,
        OLD.fingerprint, OLD.options_hash, OLD.accepted_at) THEN
        RAISE EXCEPTION 'scan pinned columns are immutable' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'scan version must increase by one' USING ERRCODE = 'serialization_failure';
    END IF;
    IF OLD.status = ANY (terminal) THEN
        RAISE EXCEPTION 'scan is terminal' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF NEW.status = OLD.status THEN
        allowed := OLD.status = ANY (working);
    ELSE
        allowed := (OLD.status, NEW.status) IN (
                       ('ACCEPTED', 'QUEUED'), ('QUEUED', 'EVALUATING'), ('EVALUATING', 'RETRIEVING_EVIDENCE'),
                       ('RETRIEVING_EVIDENCE', 'EXPLAINING'), ('RETRIEVING_EVIDENCE', 'PERSISTING'),
                       ('EXPLAINING', 'PERSISTING'), ('PERSISTING', 'COMPLETED'), ('CANCEL_REQUESTED', 'CANCELLED'),
                       ('ACCEPTED', 'EXPIRED'), ('QUEUED', 'EXPIRED'), ('FAILED_RETRYABLE', 'EXPIRED'))
                   OR (OLD.status <> 'CANCEL_REQUESTED'
                       AND NEW.status IN ('FAILED_RETRYABLE', 'FAILED_PERMANENT', 'CANCEL_REQUESTED'))
                   OR (OLD.status = 'FAILED_RETRYABLE' AND NEW.status = OLD.resume_status);
        IF NEW.status = 'FAILED_RETRYABLE' AND NEW.resume_status IS DISTINCT FROM OLD.status THEN
            allowed := false;
        END IF;
    END IF;
    IF NOT allowed THEN
        RAISE EXCEPTION 'scan transition not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_scan_update() FROM PUBLIC;
CREATE TRIGGER scan_transition BEFORE UPDATE ON comply.scan
    FOR EACH ROW EXECUTE FUNCTION comply.check_scan_update();

-- REL-11 (decision 8): the global active count. Shared, no tenant data; only this trigger writes it.
CREATE TABLE comply.scan_admission (
    singleton    boolean PRIMARY KEY CHECK (singleton),
    active_count integer NOT NULL CHECK (active_count >= 0)
);
INSERT INTO comply.scan_admission (singleton, active_count) VALUES (true, 0);

CREATE FUNCTION comply.track_scan_admission() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = pg_catalog, comply
AS $$
DECLARE
    terminal constant text[] := ARRAY['COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED'];
    delta    integer := 0;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT NEW.status = ANY (terminal) THEN
            delta := 1;
        END IF;
    ELSIF NOT OLD.status = ANY (terminal) AND NEW.status = ANY (terminal) THEN
        delta := -1;
    END IF;
    IF delta <> 0 THEN
        UPDATE comply.scan_admission SET active_count = active_count + delta WHERE singleton;
    END IF;
    RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.track_scan_admission() FROM PUBLIC;
CREATE TRIGGER scan_admission_track AFTER INSERT OR UPDATE OF status ON comply.scan
    FOR EACH ROW EXECUTE FUNCTION comply.track_scan_admission();

CREATE TABLE comply.scan_idempotency_key (
    tenant_id       uuid                NOT NULL REFERENCES comply.tenant (tenant_id),
    idempotency_key text                NOT NULL CHECK (idempotency_key ~ '^[A-Za-z0-9._:-]{8,128}$'),
    request_hash    comply.content_hash NOT NULL,
    scan_id         uuid                NOT NULL,
    created_at      timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id)
);

CREATE TABLE comply.scan_result (
    tenant_id                       uuid                NOT NULL,
    scan_id                         uuid                NOT NULL,
    rule_count                      integer             NOT NULL CHECK (rule_count >= 0),
    applicable_count                integer             NOT NULL CHECK (applicable_count >= 0),
    not_applicable_count            integer             NOT NULL CHECK (not_applicable_count >= 0),
    exempt_count                    integer             NOT NULL CHECK (exempt_count >= 0),
    out_of_scope_count              integer             NOT NULL CHECK (out_of_scope_count >= 0),
    requires_more_information_count integer             NOT NULL CHECK (requires_more_information_count >= 0),
    potentially_applicable_count    integer             NOT NULL CHECK (potentially_applicable_count >= 0),
    content_hash                    comply.content_hash NOT NULL,
    evidence_bundle_hash            comply.content_hash NOT NULL,
    engine_version                  text                NOT NULL,
    evaluated_at                    timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, scan_id),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id),
    CONSTRAINT scan_result_counts_sum CHECK (applicable_count + not_applicable_count + exempt_count
        + out_of_scope_count + requires_more_information_count + potentially_applicable_count = rule_count)
);

CREATE TABLE comply.applicability_result (
    tenant_id      uuid                NOT NULL,
    scan_id        uuid                NOT NULL,
    rule_id        uuid                NOT NULL REFERENCES comply.catalog_rule (rule_id),
    predicate_hash comply.content_hash NOT NULL,
    result         text                NOT NULL CHECK (result IN ('APPLICABLE', 'NOT_APPLICABLE', 'EXEMPT',
                       'OUT_OF_SCOPE', 'REQUIRES_MORE_INFORMATION', 'POTENTIALLY_APPLICABLE')),
    value          text                NOT NULL CHECK (value IN ('TRUE', 'FALSE', 'UNKNOWN')),
    review_status  text                NOT NULL CHECK (review_status IN ('NOT_REQUIRED', 'HUMAN_REVIEW')),
    trace          jsonb               NOT NULL CHECK (jsonb_typeof(trace) = 'object'
                                                       AND octet_length(trace::text) <= 65536),
    matched        text[]              NOT NULL,
    unmatched      text[]              NOT NULL,
    facts_used     text[]              NOT NULL,
    missing_facts  text[]              NOT NULL,
    locators       text[]              NOT NULL CHECK (cardinality(locators) >= 1),
    engine_version text                NOT NULL,
    evaluated_at   timestamptz         NOT NULL,
    PRIMARY KEY (tenant_id, scan_id, rule_id),
    FOREIGN KEY (tenant_id, scan_id) REFERENCES comply.scan (tenant_id, scan_id)
);

-- NFR-07, ARCH-20, DEC-LOCALE: shared derived copy keyed by catalog version + hash of the ordered rule ids. Holds
-- catalog clause bodies only; no tenant column, context, scope or result ever enters it.
CREATE TABLE comply.evidence_bundle (
    catalog_version_id text                NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    rule_set_hash      comply.content_hash NOT NULL,
    bundle_hash        comply.content_hash NOT NULL,
    body               jsonb               NOT NULL CHECK (jsonb_typeof(body) = 'object'),
    created_at         timestamptz         NOT NULL,
    PRIMARY KEY (catalog_version_id, rule_set_hash)
);

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['operating_context_version', 'fact_assertion', 'assessment_scope_version',
                             'scope_regulation', 'scope_item', 'scan', 'scan_idempotency_key', 'scan_result',
                             'applicability_result'] LOOP
        EXECUTE format('ALTER TABLE comply.%I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE comply.%I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON comply.%I USING (tenant_id = comply.current_tenant_id()) '
                       'WITH CHECK (tenant_id = comply.current_tenant_id())', t);
    END LOOP;
    FOREACH t IN ARRAY ARRAY['operating_context_version', 'fact_assertion', 'assessment_scope_version',
                             'scope_regulation', 'scope_item'] LOOP
        EXECUTE format('CREATE TRIGGER %I BEFORE UPDATE OR DELETE ON comply.%I '
                       'FOR EACH ROW EXECUTE FUNCTION comply.reject_record_change()', t || '_immutable', t);
    END LOOP;
END
$$;

-- API pool: tenant writes, cancel, lazy expiry and the fast path.
GRANT SELECT, INSERT ON comply.operating_context_version, comply.fact_assertion, comply.assessment_scope_version,
    comply.scope_regulation, comply.scope_item, comply.scan, comply.scan_idempotency_key TO api_rw;
GRANT UPDATE (status, version, resume_status, status_changed_at, completed_at, failure_code) ON comply.scan
    TO api_rw, worker_rw;
GRANT SELECT ON comply.scan_admission TO api_rw, worker_rw;
GRANT SELECT ON comply.scan_result, comply.applicability_result, comply.evidence_bundle TO api_rw;
-- Worker pool: reads the pinned inputs and the published catalog, writes results and the shared bundle.
GRANT SELECT ON comply.operating_context_version, comply.fact_assertion, comply.assessment_scope_version,
    comply.scope_regulation, comply.scope_item, comply.scan TO worker_rw;
GRANT SELECT, INSERT ON comply.scan_result, comply.applicability_result TO worker_rw;
GRANT SELECT, INSERT, DELETE ON comply.evidence_bundle TO worker_rw;
GRANT SELECT ON comply.catalog_version, comply.ruleset_version, comply.current_published, comply.catalog_rule,
    comply.fact_definition, comply.catalog_version_member, comply.normalized_unit TO worker_rw;
