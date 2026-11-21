-- implements: ARCH-22, ARCH-23, SEC-04, DATA-36, OBS-25
-- Group roles are NOLOGIN; deployment users (Terraform, Task 16) are granted membership.
DO $$
DECLARE
    r text;
BEGIN
    FOREACH r IN ARRAY ARRAY['api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator'] LOOP
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('CREATE ROLE %I NOLOGIN', r);
        END IF;
        EXECUTE format('ALTER ROLE %I NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE', r);
    END LOOP;
END
$$;

REVOKE ALL ON SCHEMA comply FROM PUBLIC;
GRANT USAGE ON SCHEMA comply TO api_rw, worker_rw, ingestion_rw, publisher;

-- Transaction-local tenant context; NULL (fail closed) when unset or reset to ''.
CREATE FUNCTION comply.current_tenant_id() RETURNS uuid
    LANGUAGE sql STABLE
AS $$ SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid $$;

REVOKE EXECUTE ON FUNCTION comply.current_tenant_id() FROM PUBLIC;
-- RLS policies evaluate the function as the calling role, so every runtime role needs EXECUTE.
GRANT EXECUTE ON FUNCTION comply.current_tenant_id() TO api_rw, worker_rw, ingestion_rw, publisher;

CREATE DOMAIN comply.content_hash AS text
    CONSTRAINT content_hash_format CHECK (VALUE ~ '^sha256:[0-9a-f]{64}$');

CREATE FUNCTION comply.reject_mutation() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'comply: % on %.% rejected: audit tables are append-only', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME
        USING ERRCODE = 'insufficient_privilege';
END
$$;

-- Trigger functions are never called directly; only the table owner needs to attach them.
REVOKE EXECUTE ON FUNCTION comply.reject_mutation() FROM PUBLIC;
