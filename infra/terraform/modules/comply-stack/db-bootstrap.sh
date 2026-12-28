#!/bin/sh
# implements: GCP-08, GCP-10, DEC-IDP, RGW-OPS-01
# comply-db-bootstrap: database logins and tenant rows, run inside the VPC as the Cloud Run job comply-db-bootstrap
# (spec 2026-12-02-phase-5b-deployment-design.md, 4.4). One step per execution:
#   pre-v1   as postgres:        comply_migrator LOGIN CREATEROLE, its password, CREATE on the database
#   post-v1  as comply_migrator: the six runtime logins, their passwords and group roles (after Flyway V1)
#   tenants  as comply_migrator: ACTIVE comply.tenant rows and comply.idp_tenant mappings from COMPLY_BOOTSTRAP_TENANTS
#   drafts   as comply_migrator, read-only: open catalog drafts with their source (review-publish runbook)
#   counts   as comply_migrator, read-only: row counts, checksums and latest scan time (DATA-43 restore drill)
#   sample-draft <locator>  as comply_migrator, dev only (COMPLY_ALLOW_SAMPLE_DRAFT=true): copies one HIPAA unit and
#            its descendants from the newest crawler run holding it into a new run (request key rgw5-sample) and a
#            DRAFT_PARSED draft, for the one RGW-5 AI run. Runs once; a second run is refused.
#   demo-draft <locator>    as comply_migrator, dev only (same flag): the same copy under the shared request key demo,
#            for review demos (spec 2026-12-22-demo-draft-design.md). Refused while a demo draft for the locator is
#            open; each run makes a new draft.
#   demo-locators [prefix]  as comply_migrator, dev only (same flag), read-only: locators under the prefix (default
#            ecfr:45/164) whose subtree holds 1 to 4 REQUIREMENT or APPLICABILITY units, with their demo status
#   ai-usage <draft id>     as comply_migrator, read-only: the draft's agent runs, model calls, tokens, cost and
#            proposal counts (RGW-5 cost table)
#   carry-precheck          as comply_migrator, read-only: the pre-V15 checks plus copy-run status (RKG-0b)
#            (docs/runbooks/carry-forward.md): duplicate rules per locator in a ruleset, rules earlier publications
#            dropped for an identical unit, locators where the current catalog's crawler members disagree (more than
#            one distinct text), and each copy-run unit as same as or stale against the crawler text
# Passwords come only from Secret Manager env references. psql reads them with \getenv, so they never appear in
# this script, its arguments or its output. Every step except sample-draft can be rerun.
set -eu

step="${1:-}"
arg="${2:-}"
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

# copy_subtree <request key> <output label> <locator>: copies one HIPAA unit and its descendants from the newest
# crawler run holding the locator into a new SUCCEEDED run under the request key, plus a DRAFT_PARSED draft, in one
# transaction. rgw5-sample runs once; demo is refused while a demo draft for the same locator is open.
copy_subtree() {
  sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v key="$1" -v label="$2" -v root="$3" <<'SQL'
SET client_min_messages = warning;
-- A volatile raise: a constant failing cast would be folded, and so raised, at plan time even when no row matches.
CREATE FUNCTION pg_temp.fail(msg text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', msg; END $$;
BEGIN;
SELECT pg_temp.fail('a sample draft exists already')
 WHERE :'key' = 'rgw5-sample'
   AND EXISTS (SELECT 1 FROM comply.normalization_run
                WHERE source_id = 'ecfr-title45-hipaa' AND request_key = 'rgw5-sample');
SELECT pg_temp.fail('an open demo draft exists for this locator')
 WHERE :'key' = 'demo'
   AND EXISTS (SELECT 1 FROM comply.catalog_draft d
                 JOIN comply.normalization_run r ON r.run_id = d.run_id
                 JOIN comply.normalized_unit u ON u.run_id = r.run_id AND u.parent_locator IS NULL
                WHERE r.source_id = 'ecfr-title45-hipaa' AND r.request_key = 'demo' AND u.locator = :'root'
                  AND d.state NOT IN ('PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED'));
-- HIPAA arrives as one crawler run per part, so the source is the newest crawler run that holds the locator.
CREATE TEMP TABLE sample_source ON COMMIT DROP AS
SELECT r.* FROM comply.normalization_run r
 WHERE r.source_id = 'ecfr-title45-hipaa' AND r.status = 'SUCCEEDED' AND r.request_key NOT IN ('rgw5-sample', 'demo')
   AND EXISTS (SELECT 1 FROM comply.normalized_unit x WHERE x.run_id = r.run_id AND x.locator = :'root')
 ORDER BY r.processed_at DESC, r.run_id LIMIT 1;
SELECT pg_temp.fail('no SUCCEEDED ecfr-title45-hipaa run holds ' || :'root')
 WHERE NOT EXISTS (SELECT 1 FROM sample_source);
CREATE TEMP TABLE sample_unit ON COMMIT DROP AS
WITH RECURSIVE picked AS (
  SELECT u.* FROM comply.normalized_unit u JOIN sample_source s ON s.run_id = u.run_id WHERE u.locator = :'root'
  UNION ALL
  SELECT c.* FROM comply.normalized_unit c JOIN picked p ON c.run_id = p.run_id AND c.parent_locator = p.locator
)
SELECT * FROM picked;
SELECT count(*) AS units, count(*) FILTER (WHERE kind IN ('REQUIREMENT', 'APPLICABILITY')) AS routed
  FROM sample_unit \gset
-- 1 change-impact call plus at most 2 iterations x (proposal + verifier) per routed unit must fit RunBudget.DEFAULT
-- (80 calls, 120 s); 4 routed units is at most 17 calls.
SELECT pg_temp.fail('the locator must hold 1 to 4 REQUIREMENT or APPLICABILITY units, found ' || :routed)
 WHERE :routed NOT BETWEEN 1 AND 4;
SELECT gen_random_uuid() AS run_id, gen_random_uuid() AS draft_id \gset
-- A synthetic content hash: the copy has no raw artifact of its own (no DATA-23 lineage; RGW-5 evidence).
INSERT INTO comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id, parser_version,
       canonical_schema_version, registry_hash, status, failure_reason, unit_count, source_published,
       source_effective, edition_note, processed_at)
SELECT :'run_id'::uuid, s.source_id, :'key',
       'sha256:' || encode(sha256(convert_to(:'run_id', 'UTF8')), 'hex'), s.parser_id, s.parser_version,
       s.canonical_schema_version, s.registry_hash, 'SUCCEEDED', NULL, :units, s.source_published,
       s.source_effective, s.edition_note, now()
  FROM sample_source s;
INSERT INTO comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
SELECT :'run_id'::uuid, u.locator, CASE WHEN u.locator = :'root' THEN NULL ELSE u.parent_locator END, u.ordinal,
       u.kind, u.body
  FROM sample_unit u;
INSERT INTO comply.catalog_draft (draft_id, run_id, state, version, created_at)
VALUES (:'draft_id'::uuid, :'run_id'::uuid, 'DRAFT_PARSED', 0, now());
COMMIT;
SELECT :'label' || '|' || :'draft_id' || '|DRAFT_PARSED|' || :units || '|' || :routed
       || CASE WHEN :'key' = 'demo' THEN '|' || :'root' ELSE '' END;
SQL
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
 WHERE d.state IN ('DRAFT_PARSED', 'DRAFT_AI_PROPOSED', 'VALIDATED', 'HUMAN_APPROVED')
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
  sample-draft|demo-draft)
    require COMPLY_MIGRATOR_PASSWORD
    if [ "${COMPLY_ALLOW_SAMPLE_DRAFT:-}" != "true" ]; then
      echo "db-bootstrap: $step is for dev only and needs COMPLY_ALLOW_SAMPLE_DRAFT=true" >&2
      exit 3
    fi
    if ! printf '%s\n' "$arg" | grep -Eqx 'ecfr:45/164/[A-Za-z0-9.()/-]{1,200}'; then
      echo "db-bootstrap: $step needs a HIPAA locator argument (ecfr:45/164/...)" >&2
      exit 2
    fi
    if [ "$step" = sample-draft ]; then
      copy_subtree rgw5-sample sample "$arg"
    else
      copy_subtree demo demo "$arg"
    fi
    ;;
  demo-locators)
    require COMPLY_MIGRATOR_PASSWORD
    if [ "${COMPLY_ALLOW_SAMPLE_DRAFT:-}" != "true" ]; then
      echo "db-bootstrap: demo-locators is for dev only and needs COMPLY_ALLOW_SAMPLE_DRAFT=true" >&2
      exit 3
    fi
    prefix="${arg:-ecfr:45/164}"
    if ! printf '%s\n' "$prefix" | grep -Eqx 'ecfr:45/164[A-Za-z0-9.()/-]{0,200}'; then
      echo "db-bootstrap: demo-locators takes an optional HIPAA locator prefix (ecfr:45/164...)" >&2
      exit 2
    fi
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v prefix="$prefix" <<'SQL'
SET default_transaction_read_only = on;
WITH RECURSIVE source AS (
  SELECT r.run_id FROM comply.normalization_run r
   WHERE r.source_id = 'ecfr-title45-hipaa' AND r.status = 'SUCCEEDED' AND r.request_key NOT IN ('rgw5-sample', 'demo')
     AND EXISTS (SELECT 1 FROM comply.normalized_unit x
                  WHERE x.run_id = r.run_id AND starts_with(x.locator, :'prefix'))
   ORDER BY r.processed_at DESC, r.run_id LIMIT 1
), tree AS (
  SELECT u.locator AS root, u.run_id, u.locator, u.kind
    FROM comply.normalized_unit u JOIN source s ON s.run_id = u.run_id
   WHERE starts_with(u.locator, :'prefix')
  UNION ALL
  SELECT t.root, c.run_id, c.locator, c.kind
    FROM comply.normalized_unit c JOIN tree t ON c.run_id = t.run_id AND c.parent_locator = t.locator
), fits AS (
  SELECT root, count(*) AS units, count(*) FILTER (WHERE kind IN ('REQUIREMENT', 'APPLICABILITY')) AS routed
    FROM tree GROUP BY root
), latest_demo AS (
  SELECT DISTINCT ON (u.locator) u.locator, d.state
    FROM comply.catalog_draft d
    JOIN comply.normalization_run r ON r.run_id = d.run_id
    JOIN comply.normalized_unit u ON u.run_id = r.run_id AND u.parent_locator IS NULL
   WHERE r.source_id = 'ecfr-title45-hipaa' AND r.request_key = 'demo'
   ORDER BY u.locator, d.created_at DESC, d.draft_id
)
SELECT 'locator|' || f.root || '|' || f.units || '|' || f.routed || '|'
       || CASE WHEN l.state IS NULL OR l.state IN ('REJECTED', 'WITHDRAWN') THEN '-'
               WHEN l.state IN ('PUBLISHED', 'SUPERSEDED') THEN 'published'
               ELSE 'open' END
       || '|' || left(translate(coalesce(nullif(u.body ->> 'heading', ''), u.body ->> 'text', ''), E'|\r\n', ''), 60)
  FROM fits f
  JOIN source s ON true
  JOIN comply.normalized_unit u ON u.run_id = s.run_id AND u.locator = f.root
  LEFT JOIN latest_demo l ON l.locator = f.root
 WHERE f.routed BETWEEN 1 AND 4
 ORDER BY f.root COLLATE "C";
SQL
    ;;
  ai-usage)
    require COMPLY_MIGRATOR_PASSWORD
    if ! printf '%s\n' "$arg" | grep -Eqx "$UUID_RE"; then
      echo "db-bootstrap: ai-usage needs a draft id argument" >&2
      exit 2
    fi
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v draft="$arg" <<'SQL'
SET default_transaction_read_only = on;
SELECT 'draft|' || d.draft_id || '|' || d.state FROM comply.catalog_draft d WHERE d.draft_id = :'draft'::uuid;
SELECT 'run|' || a.agent_run_id || '|' || a.state || '|' || coalesce(a.reason, '-') || '|' || a.iterations || '|'
       || coalesce(a.budget_outcome, '-') || '|'
       || coalesce(extract(epoch FROM a.ended_at - a.started_at)::bigint::text, '-')
  FROM comply.agent_run a WHERE a.draft_id = :'draft'::uuid ORDER BY a.started_at;
SELECT 'usage|' || i.model_id || '|' || i.stage || '|' || count(*) || '|' || sum(i.input_tokens) || '|'
       || sum(i.output_tokens) || '|' || sum(i.cost_micros) || '|' || max(i.latency_ms)
  FROM comply.inference_run i JOIN comply.agent_run a ON a.agent_run_id = i.agent_run_id
 WHERE a.draft_id = :'draft'::uuid
 GROUP BY i.model_id, i.stage ORDER BY i.model_id, i.stage;
SELECT 'total|' || count(i.*) || '|' || coalesce(sum(i.input_tokens), 0) || '|'
       || coalesce(sum(i.output_tokens), 0) || '|' || coalesce(sum(i.cost_micros), 0)
  FROM comply.agent_run a LEFT JOIN comply.inference_run i ON i.agent_run_id = a.agent_run_id
 WHERE a.draft_id = :'draft'::uuid;
SELECT 'proposals|' || p.status || '|' || count(*)
  FROM comply.rule_proposal p WHERE p.draft_id = :'draft'::uuid GROUP BY p.status ORDER BY p.status;
SQL
    ;;
  carry-precheck)
    require COMPLY_MIGRATOR_PASSWORD
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD <<'SQL'
SET default_transaction_read_only = on;
WITH dup_rule AS (
  select ruleset_version_id::text as ruleset, unit_locator, count(*) as n from comply.catalog_rule
  group by ruleset_version_id, unit_locator having count(*) > 1
), dropped AS (
  select old.unit_locator, d.run_id::text as old_run, cur_member.run_id::text as current_run
  from comply.catalog_rule old
  join comply.rule_proposal p on p.proposal_id = old.proposal_id
  join comply.catalog_draft d on d.draft_id = p.draft_id
  join comply.normalization_run oldrun on oldrun.run_id = d.run_id
  join comply.current_published cp on true
  join comply.catalog_version_member cur_member on cur_member.catalog_version_id = cp.catalog_version_id
  join comply.normalization_run currun on currun.run_id = cur_member.run_id
       and currun.source_id = oldrun.source_id and currun.request_key = oldrun.request_key
       and currun.run_id <> oldrun.run_id
  join comply.normalized_unit nu_old on nu_old.run_id = d.run_id and nu_old.locator = old.unit_locator
  join comply.normalized_unit nu_cur on nu_cur.run_id = currun.run_id and nu_cur.locator = old.unit_locator
       and nu_cur.body = nu_old.body
  where not exists (select 1 from comply.catalog_rule c
                    where c.ruleset_version_id = cp.ruleset_version_id and c.unit_locator = old.unit_locator)
  group by old.unit_locator, d.run_id, cur_member.run_id
), members AS (
  select m.run_id, r.request_key IN ('rgw5-sample', 'demo') as copy from comply.current_published cp
  join comply.catalog_version_member m on m.catalog_version_id = cp.catalog_version_id
  join comply.normalization_run r on r.run_id = m.run_id
), crawler_unit AS (
  select nu.locator, nu.body from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id
  where not mm.copy
), dup_locator AS (
  select locator, count(distinct body) as n from crawler_unit group by locator having count(distinct body) > 1
), copy_unit AS (
  select nu.run_id::text as run, nu.locator,
         exists (select 1 from crawler_unit c where c.locator = nu.locator and c.body = nu.body) as same
  from members mm join comply.normalized_unit nu on nu.run_id = mm.run_id where mm.copy
), lines AS (
  select 0 as grp, '' as k, 'current|' || coalesce((select cp.catalog_version_id::text || '|' || cp.ruleset_version_id::text
                                                    from comply.current_published cp), '-|-') as line
  union all select 1, ruleset || unit_locator, 'dup-rule|' || ruleset || '|' || unit_locator || '|' || n from dup_rule
  union all select 2, unit_locator || old_run, 'dropped|' || unit_locator || '|' || old_run || '|' || current_run
              from dropped
  union all select 3, locator, 'dup-locator|' || locator || '|' || n from dup_locator
  union all select 4, run || locator, 'same-copy|' || run || '|' || locator from copy_unit where same
  union all select 5, run || locator, 'stale-copy|' || run || '|' || locator from copy_unit where not same
  union all select 6, '', 'summary|dup-rule|' || (select count(*) from dup_rule) || '|dropped|'
                          || (select count(*) from dropped) || '|dup-locator|' || (select count(*) from dup_locator)
                          || '|same-copy|' || (select count(*) from copy_unit where same)
                          || '|stale-copy|' || (select count(*) from copy_unit where not same)
)
SELECT line FROM lines ORDER BY grp, k COLLATE "C";
SQL
    ;;
  *)
    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts, counts, sample-draft, demo-draft, demo-locators, ai-usage or carry-precheck)" >&2
    exit 2
    ;;
esac
