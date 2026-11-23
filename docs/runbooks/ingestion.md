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
