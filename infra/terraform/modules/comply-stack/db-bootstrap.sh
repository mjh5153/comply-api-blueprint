#!/bin/sh
# implements: GCP-08, GCP-10, DEC-IDP
# comply-db-bootstrap: database logins and tenant rows, run inside the VPC as the Cloud Run job comply-db-bootstrap
# (spec 2026-12-02-phase-5b-deployment-design.md, 4.4). One step per execution:
#   pre-v1   as postgres:        comply_migrator LOGIN CREATEROLE, its password, CREATE on the database
#   post-v1  as comply_migrator: the six runtime logins, their passwords and group roles (after Flyway V1)
#   tenants  as comply_migrator: ACTIVE comply.tenant rows and comply.idp_tenant mappings from COMPLY_BOOTSTRAP_TENANTS
#   drafts   as comply_migrator, read-only: open catalog drafts with their source (review-publish runbook)
#   counts   as comply_migrator, read-only: row counts, checksums and latest scan time (DATA-43 restore drill)
# Passwords come only from Secret Manager env references. psql reads them with \getenv, so they never appear in
# this script, its arguments or its output. Every step can be rerun.
set -eu

step="${1:-}"
: "${COMPLY_DB_HOST:?COMPLY_DB_HOST is not set}"
export PGHOST="$COMPLY_DB_HOST"
export PGPORT="${PGPORT:-5432}"
export PGDATABASE="${PGDATABASE:-comply}"
export PGSSLMODE="${PGSSLMODE:-require}"
export PGCONNECT_TIMEOUT=10

UUID_RE='[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'

require() {
  for name in "$@"; do
    eval "value=\${$name:-}"
    if [ -z "$value" ]; then
      echo "db-bootstrap: $name is not set" >&2
      exit 1
    fi
  done
}

# sql_as <login> <credential env name> [psql -v args...]; the SQL is read from stdin.
sql_as() {
  login="$1"
  credential_env="$2"
  shift 2
  eval "PGPASSWORD=\${$credential_env}"
  export PGPASSWORD
  PGUSER="$login" psql -q -X -A -t -v ON_ERROR_STOP=1 -v VERBOSITY=terse -v SHOW_CONTEXT=never "$@"
  unset PGPASSWORD
}

tenant_entries() {
  entries="${COMPLY_BOOTSTRAP_TENANTS:-}"
  if [ -z "$(printf '%s' "$entries" | tr -d ' \t\n')" ]; then
    echo "db-bootstrap: COMPLY_BOOTSTRAP_TENANTS is empty" >&2
    exit 2
  fi
  for entry in $entries; do
    if ! printf '%s\n' "$entry" | grep -Eqx "$UUID_RE(:[A-Za-z0-9-]{1,128})?"; then
      echo "db-bootstrap: invalid tenant entry (expected <uuid> or <uuid>:<idp-tenant-id>)" >&2
      exit 2
    fi
  done
  printf '%s\n' $entries
}

case "$step" in
  pre-v1)
    require COMPLY_DB_ADMIN_PASSWORD COMPLY_MIGRATOR_PASSWORD
    sql_as postgres COMPLY_DB_ADMIN_PASSWORD <<'SQL'
SET client_min_messages = warning;
\getenv pw COMPLY_MIGRATOR_PASSWORD
SELECT 'CREATE ROLE comply_migrator LOGIN CREATEROLE'
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'comply_migrator')
\gexec
ALTER ROLE comply_migrator WITH LOGIN CREATEROLE PASSWORD :'pw';
SELECT format('GRANT CREATE ON DATABASE %I TO comply_migrator', current_database())
\gexec
SQL
    ;;
  post-v1)
    require COMPLY_MIGRATOR_PASSWORD COMPLY_API_DB_PASSWORD COMPLY_WORKER_DB_PASSWORD \
      COMPLY_INGESTION_DB_PASSWORD COMPLY_RELAY_DB_PASSWORD COMPLY_DISPOSER_DB_PASSWORD COMPLY_PUBLISHER_DB_PASSWORD
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD <<'SQL'
SET client_min_messages = warning;
-- A volatile raise: a constant failing cast would be folded, and so raised, at plan time even when no row matches.
CREATE FUNCTION pg_temp.fail(msg text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', msg; END $$;
SELECT pg_temp.fail('group role missing, run Flyway V1 first: ' || g)
  FROM unnest(ARRAY['api_rw', 'worker_rw', 'ingestion_rw', 'outbox_relay', 'data_disposer', 'publisher']) AS g
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = g);
SELECT format('CREATE ROLE %I LOGIN', r)
  FROM unnest(ARRAY['comply_api', 'comply_worker', 'comply_ingestion', 'comply_relay', 'comply_disposer',
                    'comply_publisher']) AS r
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r)
\gexec
\getenv pw_api COMPLY_API_DB_PASSWORD
\getenv pw_worker COMPLY_WORKER_DB_PASSWORD
\getenv pw_ingestion COMPLY_INGESTION_DB_PASSWORD
\getenv pw_relay COMPLY_RELAY_DB_PASSWORD
\getenv pw_disposer COMPLY_DISPOSER_DB_PASSWORD
\getenv pw_publisher COMPLY_PUBLISHER_DB_PASSWORD
ALTER ROLE comply_api WITH LOGIN PASSWORD :'pw_api';
ALTER ROLE comply_worker WITH LOGIN PASSWORD :'pw_worker';
ALTER ROLE comply_ingestion WITH LOGIN PASSWORD :'pw_ingestion';
ALTER ROLE comply_relay WITH LOGIN PASSWORD :'pw_relay';
ALTER ROLE comply_disposer WITH LOGIN PASSWORD :'pw_disposer';
ALTER ROLE comply_publisher WITH LOGIN PASSWORD :'pw_publisher';
GRANT api_rw TO comply_api;
GRANT worker_rw TO comply_worker;
GRANT ingestion_rw TO comply_ingestion;
GRANT outbox_relay TO comply_relay;
GRANT data_disposer TO comply_disposer;
GRANT publisher TO comply_publisher;
SQL
    ;;
  tenants)
    require COMPLY_MIGRATOR_PASSWORD
    entries="$(tenant_entries)"
    for entry in $entries; do
      tid="${entry%%:*}"
      idp=""
      case "$entry" in *:*) idp="${entry#*:}" ;; esac
      sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v tid="$tid" -v idp="$idp" <<'SQL'
SET client_min_messages = warning;
-- A volatile raise: a constant failing cast would be folded, and so raised, at plan time even when no row matches.
CREATE FUNCTION pg_temp.fail(msg text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', msg; END $$;
BEGIN;
SELECT set_config('app.tenant_id', :'tid', true) \g /dev/null
INSERT INTO comply.tenant (tenant_id, status) VALUES (:'tid'::uuid, 'ACTIVE') ON CONFLICT (tenant_id) DO NOTHING;
SELECT pg_temp.fail('tenant is not ACTIVE: ' || :'tid')
 WHERE NOT EXISTS (SELECT 1 FROM comply.tenant WHERE tenant_id = :'tid'::uuid AND status = 'ACTIVE');
SELECT :'idp' <> '' AS has_idp \gset
\if :has_idp
INSERT INTO comply.idp_tenant (idp_tenant_id, comply_tenant_id) VALUES (:'idp', :'tid'::uuid) ON CONFLICT DO NOTHING;
SELECT pg_temp.fail('mapping conflicts with an existing row for tenant ' || :'tid')
 WHERE NOT EXISTS (SELECT 1 FROM comply.idp_tenant WHERE idp_tenant_id = :'idp' AND comply_tenant_id = :'tid'::uuid);
\endif
COMMIT;
SQL
      echo "tenant|$tid|ok"
    done
    ;;
  drafts)
    require COMPLY_MIGRATOR_PASSWORD
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD <<'SQL'
SET default_transaction_read_only = on;
SELECT 'draft|' || d.draft_id || '|' || d.state || '|' || r.source_id || '|' || r.request_key || '|'
       || to_char(d.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
  FROM comply.catalog_draft d JOIN comply.normalization_run r ON r.run_id = d.run_id
 WHERE d.state IN ('DRAFT_PARSED', 'VALIDATED', 'HUMAN_APPROVED')
 ORDER BY d.created_at;
SQL
    ;;
  counts)
    require COMPLY_MIGRATOR_PASSWORD
    entries="$(tenant_entries)"
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD <<'SQL'
SET default_transaction_read_only = on;
SELECT format('SELECT %L || count(*) FROM comply.%I', 'count|-|' || c.relname || '|', c.relname)
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'comply' AND c.relkind IN ('r', 'p') AND NOT c.relispartition AND NOT c.relrowsecurity
 ORDER BY c.relname
\gexec
SELECT 'checksum|-|catalog_version|' || md5(coalesce(string_agg(t::text, E'\n' ORDER BY t.catalog_version_id), ''))
  FROM comply.catalog_version t;
SQL
    for entry in $entries; do
      tid="${entry%%:*}"
      sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v tid="$tid" <<'SQL'
SET default_transaction_read_only = on;
BEGIN;
SELECT set_config('app.tenant_id', :'tid', true) \g /dev/null
SELECT format('SELECT %L || count(*) FROM comply.%I', 'count|' || :'tid' || '|' || c.relname || '|', c.relname)
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'comply' AND c.relkind IN ('r', 'p') AND NOT c.relispartition AND c.relrowsecurity
 ORDER BY c.relname
\gexec
SELECT 'checksum|' || :'tid' || '|scan|' || md5(coalesce(string_agg(t::text, E'\n' ORDER BY t.scan_id), ''))
  FROM comply.scan t;
SELECT 'checksum|' || :'tid' || '|scan_result|'
       || md5(coalesce(string_agg(t::text, E'\n' ORDER BY t.scan_id), ''))
  FROM comply.scan_result t;
SELECT 'latest|' || :'tid' || '|scan|'
       || coalesce(to_char(max(greatest(t.status_changed_at, t.accepted_at)) AT TIME ZONE 'UTC',
                           'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), '-')
  FROM comply.scan t;
COMMIT;
SQL
    done
    ;;
  *)
    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts or counts)" >&2
    exit 2
    ;;
esac
