# Ingestion runbook

The `comply-ingestion` Cloud Run job checks every enabled source in the registry
(`platform/comply-ingestion/src/main/resources/sources/*.yaml`) every 8 hours (Cloud Scheduler,
`0 */8 * * *` UTC). Each check of one request on one UTC date ends in exactly one row in
`comply.source_check`. New content is stored in the raw bucket (`<project>-comply-raw`) as
`<authority>/<sourceId>/<sha256>/artifact` plus `manifest.json`.

## Reading check rows

Connect as a member of `ingestion_rw` (the only role with access to the table). Last 20 checks
of a source:

```sql
select scheduled_date, request_key, outcome, failure_class, http_status, attempts,
       sha256, bytes, source_stated_at, finished_at
from comply.source_check
where source_id = 'ecfr-title45-hipaa'
order by scheduled_date desc, request_key
limit 20;
```

Every source whose latest row failed, with how many failures in a row:

```sql
with ranked as (
  select source_id, request_key, scheduled_date, outcome, failure_class,
         row_number() over (partition by source_id, request_key order by scheduled_date desc) as n
  from comply.source_check
)
select source_id, request_key, failure_class,
       count(*) filter (where outcome = 'FAILED') as recent_failures
from ranked
where n <= 3
group by source_id, request_key, failure_class
having bool_or(n = 1 and outcome = 'FAILED');
```

`failure_detail` holds a short, sanitized reason. It never holds response bodies, headers or
credentials, and the run log never holds `failure_detail`.

| Outcome | Meaning |
|---|---|
| `UNCHANGED` | The source answered 304, the content hash matched the last stored hash, or (eCFR) the amendment date did not move, so nothing was downloaded (`attempts = 0`). |
| `CHANGED_STORED` | New content was stored; `sha256` names the artifact. |
| `FAILED` | The check ran and could not store new content. `failure_class` says why. |

## Failure classes

| `failure_class` | What it means | What to do |
|---|---|---|
| `TRANSIENT` | 5xx, 429, timeout or connection reset after all retries (at most 3 attempts in 5 minutes). | Usually nothing: the next run retries. Act if OBS-18 fires. |
| `UPSTREAM_ERROR` | A 4xx other than 429, or a response the job could not read (for example, the eCFR versions JSON changed shape). | Open the URL in a browser from your own machine and compare it with the registry entry and the fixtures. A moved resource needs a reviewed registry change. |
| `POLICY_REJECTED` | The fetch policy refused it: a redirect off the allow list or too many redirects, a non-public address, a disallowed MIME type, or a certificate that did not validate for the host. | Treat it as suspicious. Do not widen the allow list or relax TLS checks to make it pass. Find out why the source changed before you change anything. |
| `LIMIT_EXCEEDED` | The response was over a size limit (50 MB compressed, 200 MB decompressed) or the 5-minute budget ran out. | Check whether the publisher's file really grew. Raising a limit is a reviewed code change. |
| `STORAGE_ERROR` | The artifact or its manifest could not be written to the bucket. | Check the job's service account grant on the bucket (`roles/storage.objectCreator`). The next run stores the missing object; create-only writes make that safe. |

## Exit status and retries

- Exit 0: every due check has a row, `FAILED` included.
- Exit 1: at least one outcome could not be recorded (the log has `ingestion_run_incomplete`
  and one `source_check_unrecorded` entry per check). Cloud Run reruns the task up to 3 times.
  This is usually the database: check Cloud SQL and the `comply-db-ingestion-credential` secret.

## Rerunning a day safely

A run only checks requests that have no row for today's UTC date, so rerunning is always safe:

```
gcloud run jobs execute comply-ingestion --region <region> --wait
```

That rerun skips everything already recorded today. To check a request again on the same date
you would have to delete its row. Don't: rows are the audit record, and the table is
append-only. Wait for the next UTC date instead.

Two runs at once (a scheduler retry overlapping a manual run) are safe: a per-source,
per-date database lock and the table's unique key leave one row per request.

## Alerts

| Alert | Fires when | Response |
|---|---|---|
| `comply: source check failed twice in a row` (OBS-18) | A `source_check_recorded` entry has `consecutive_failures >= 2`. | Read the rows (above), find the failure class, follow its row in the failure-class table. |
| `comply: source data is stale` (OBS-17) | A `source_check_recorded` entry has `stale = true`: the last non-failed check is older than the source's `freshnessPolicy` (or there has never been one). | The source has been failing for longer than its policy allows. Do the OBS-18 response, then tell the content owners that this source's data may be out of date. |
| `comply: fetch rejected by security policy` (OBS-28) | A `fetch_policy_rejected` entry with `security = true` is logged. The event carries `source_id`, `request_key` and `scheduled_date` only, never the URL. | Treat it as suspicious, with the same guidance as the `POLICY_REJECTED` failure class: find out why the source changed before you change anything. Do not widen the allow list. |
| `comply: no completed ingestion run for 23.5 hours` | No `ingestion_run_completed` entry for 84600 s (about three scheduled runs). | Check the scheduler job (`comply-ingestion-schedule`) and the job's executions in the console, then the exit status section above. |

Note on the absence alert: a Cloud Monitoring metric-absence condition has no time series until
the first `ingestion_run_completed` entry exists, so a job that has never completed a single run
after deployment does not trigger it. After the first deployment, confirm that one run completed.

## Normalization

After the source checks, the same job normalizes the latest stored artifact of each enabled
request: the NIST SP 800-53 catalog (`oscal-catalog-json`) and each HIPAA part
(`ecfr-full-xml`). An artifact that was already normalized with the same parser version and
canonical schema version is reused, not parsed again. The reuse key is the artifact's SHA-256,
the parser ID, the parser version and the canonical schema version (`canonical/1`).

Each new result writes one `comply.normalization_run` row. A `SUCCEEDED` run also writes its
units (`comply.normalized_unit`, one row per control, part, section or paragraph) and one
catalog draft in `DRAFT_PARSED` (`comply.catalog_draft`). Runs and units are append-only.
Normalization never publishes anything. A draft waits for the review workflow (P3).

The job's exit status depends only on the source checks. A normalization failure is recorded
and logged; it never makes the job exit 1, and Cloud Run does not rerun the task for it.

### Reading normalization rows

Connect as a member of `ingestion_rw`. The latest runs of a source:

```sql
select processed_at, request_key, status, failure_reason, parser_id, parser_version,
       canonical_schema_version, unit_count, source_published, source_effective, content_hash
from comply.normalization_run
where source_id = 'ecfr-title45-hipaa'
order by processed_at desc
limit 20;
```

`source_published` and `source_effective` come from the document itself (OSCAL
`metadata.published` and `metadata.last-modified`; for eCFR, the amendment date as the
effective time). Null means the document did not say. They are never filled from the
retrieval or processing time. SUCCEEDED eCFR runs carry an `edition_note` that says the text is the
unofficial eCFR edition, not the official CFR.

Units of one run, in document order:

```sql
select locator, parent_locator, kind
from comply.normalized_unit
where run_id = '<run_id>'
order by ordinal;
```

Drafts waiting for review:

```sql
select d.draft_id, d.state, d.created_at, r.source_id, r.request_key, r.unit_count
from comply.catalog_draft d
join comply.normalization_run r on r.run_id = d.run_id
where d.state = 'DRAFT_PARSED'
order by d.created_at desc;
```

### The run log

| Event | Level | Meaning |
|---|---|---|
| `normalization_result` | INFO, or WARN when `status` is `FAILED` | One per artifact. `status` is `SUCCEEDED`, `REUSED`, `LOCKED_ELSEWHERE` or `FAILED`; `failure_reason` is set only for `FAILED`. Also carries `source_id`, `request_key`, `artifact_hash` (a 19-character prefix), `parser_id`, `parser_version`, `unit_count`, `duration_ms`, and `error_type` for `INTERNAL_ERROR`. |
| `normalization_unrecorded` | ERROR | The outcome could not be written (usually the database), or the last stored check could not be read. Nothing was written for that artifact; the next run tries again. |
| `normalization_run_failed` | ERROR | Normalization as a whole stopped with an unexpected error (`error_type` names the exception class). The source checks were already recorded. |
| `normalization_telemetry_failed` | WARN | A span or meter could not be recorded. The normalization itself was not affected. |

The log never holds document text, response bodies or credentials.

### Failure reasons

| `failure_reason` | What it means | What to do |
|---|---|---|
| `SCHEMA_INVALID` | The OSCAL catalog does not conform to the vendored OSCAL 1.2.3 catalog schema, or names another `oscal-version`. | Compare the upstream release with the pinned one. Supporting a new OSCAL version is a reviewed code change (new vendored schema, new parser version). |
| `PARSE_ERROR` | The document is not well-formed JSON or XML, or the stream broke while it was read. | Check the stored artifact's `manifest.json` and size. A truncated object is a storage problem; malformed upstream content needs a look at the source. |
| `XML_FORBIDDEN_CONSTRUCT` | The eCFR XML contained a DTD or an entity reference. | Treat it as suspicious. Never relax the XML settings. Find out why the source changed. |
| `INPUT_TOO_LARGE` | The document is over a size, depth, string-length, attribute-count or entity limit. | Check whether the publisher's file really grew. Raising a limit is a reviewed code change. |
| `UNIT_INVALID` | A built unit broke the canonical schema, or a parser emitted a kind it may not emit. | A code defect or an upstream structure change. Compare the document with the pinned fixtures. |
| `ARTIFACT_UNREADABLE` | The stored object is missing or could not be opened. | Check the job's read grant on the raw bucket and that the object exists. |
| `INTERNAL_ERROR` | Any other error; `error_type` names the exception class. | Read the job's error log around the same time. |

A `FAILED` artifact is tried again on every run until it succeeds or new content arrives, and
each try writes another `FAILED` row. A failure that keeps repeating therefore shows up as a
growing run of `FAILED` rows for the same `content_hash`:

```sql
select source_id, request_key, content_hash, failure_reason, count(*) as failed_runs,
       max(processed_at) as last_try
from comply.normalization_run r
where status = 'FAILED'
  and not exists (select 1 from comply.normalization_run s
                  where s.content_hash = r.content_hash and s.parser_id = r.parser_id
                    and s.parser_version = r.parser_version
                    and s.canonical_schema_version = r.canonical_schema_version
                    and s.status = 'SUCCEEDED')
group by source_id, request_key, content_hash, failure_reason
order by last_try desc;
```

No alert fires on a `FAILED` normalization yet. Check this query after each deployment and
when a source changes.

### Changing a parser

A parser or builder change that alters its output must raise its parser version, and a
canonical schema change must raise the schema version. Either one changes the reuse key, so
the next run normalizes every stored artifact again and writes new runs and drafts. Earlier
runs and drafts stay as they are.

### Traces and metrics

Each artifact gets one `comply.normalize` span and each source check one `comply.source.check`
span. The meters are `comply.normalization.runs` (by `source_id`, `status`, `reason`),
`comply.normalization.units` (by `source_id`, `kind`) and `comply.normalization.duration`
(by `source_id`). Nothing is exported unless `COMPLY_METRICS_EXPORT=otlp` and
`OTEL_EXPORTER_OTLP_ENDPOINT` are set; with the endpoint unset, the job still starts and
records nothing remotely.

## Adding or changing a source

Sources change only by a reviewed pull request, never at run time (the job ignores its
command-line arguments):

1. Add `sources/<sourceId>.yaml` with the exact hosts and path prefixes, the MIME types, the
   freshness policy, the rate limit and the license decision. The file name must equal
   `<sourceId>.yaml`.
2. Add synthetic fixtures and tests that use them. No test may reach the real host.
3. The reviewer checks the allow list against the publisher's own documentation and its terms.
4. After merge, the next scheduled run picks it up. The registry hash in each row shows which
   registry version produced it.

To stop checking a source, set `enabled: false` in a reviewed change. Never delete its rows or
its stored objects.
