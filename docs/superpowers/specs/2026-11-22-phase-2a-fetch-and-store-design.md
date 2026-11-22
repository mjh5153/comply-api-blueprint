# Phase 2a — Fetch and Store: Design Specification

- Date: 2026-11-22
- Status: Draft for Gate A
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec). This spec narrows it for slice P2a and does not override it. Where
  the two disagree, the umbrella spec governs and this spec is corrected.
- Decision: DEC-P2-SPLIT (2026-11-22, human). Phase 2 is delivered as P2a (fetch and
  store) then P2b (normalize), each with its own spec, plan and approval.

## 1. Goal and scope

Once a day, check the allow-listed NIST SP 800-53 and HIPAA (eCFR Title 45) sources. When
content has changed, keep an exact, immutable, content-addressed copy plus a retrieval
manifest, and record the outcome of every check. P2a does not parse content; normalizers,
canonical schemas, golden tests and drafts are P2b.

In scope: source registry, `SecureFetcher`, GCS raw store, `source_check` records, the
ingestion job, metrics, the freshness and failure alerts, the Terraform for bucket, job and
scheduler (fmt/validate only, PRE-05), and an ingestion runbook.

Out of scope: parsing (P2b), any API that accepts a URL (never, SEC-09), link discovery or
open-web crawling (FUT-04, DEC-CRAWL-SCOPE), change-impact rescans (FUT-01), HHS guidance
(ING-03, deferred), `terraform plan`/`apply` and any cloud provisioning.

## 2. Requirements in this slice

The 56 register rows with Phase `P2a` (55 moved from `P2` plus DEC-P2-SPLIT):

| Area | IDs |
|---|---|
| Registry | FR-01, ING-01, ING-02, SEC-10, DATA-06, ARCH-11, NG-04, DEC-REGISTRY |
| Fetcher | ING-06, ING-07, ING-08, ING-09, ING-10, ING-11, SEC-09, SEC-11, SEC-12, SEC-13, SEC-14, SEC-15, SEC-16, NG-01, NG-02, DEC-CRAWL-SCOPE, REL-03, REL-04, REL-05 |
| Store | FR-03, ING-13, ING-15, ING-16, ING-17, DATA-07, DATA-08, DATA-09, GCP-06, REL-08, AC-02 |
| Job | FR-02, ING-04, ING-05, ING-12, REL-01, ARCH-12, GCP-02, DEC-ACK, DEC-TIME, AC-01 |
| Observability | OBS-04, OBS-05, OBS-06, OBS-17, OBS-18 |
| Testing and process | TEST-16, PRE-06, DEC-P2-SPLIT |

The 31 `P2b` rows (DOM-01, FR-04, FR-05, DATA-10, DATA-23, DATA-40, ARCH-10, ING-14,
ING-18, NORM-01..NORM-10, AGT-02, SEC-17, REL-07, OBS-07, TEST-02, TEST-05, TEST-06,
TEST-15, AC-04, INV-11, INV-12, INV-15) are out of scope. Where a P2a test also exercises
a P2b row (for example the SSRF parts of TEST-06), it may carry that row's tag; the row
still reaches `verified` only at the P2b gate.

Gate: `./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a -Dcomply.gate=true`
passes with every P0, P1, P1+ and P2a row `verified`.

## 3. Components

Each part has one job and is tested on its own. Core stays free of I/O (§5.2 of the umbrella spec).

### 3.1 Source registry (core types, ingestion resources)

- Reviewed YAML at `platform/comply-ingestion/src/main/resources/sources/*.yaml`, one file
  per source. Fields: `sourceId`, `authority`, `enabled`, `owner`, `cadence` (ISO-8601
  duration, `P1D`), `freshnessPolicy` (`P2D`), `license` (allowed value:
  `PUBLIC_DOMAIN_US_GOV`; any other value fails startup, NG-04), `parser` (P2b reads it),
  `maxRequestsPerMinute`, `mimeTypes`, and `requests`: a list of fixed `https` URIs.
- Each URI must match the source's `allow` entry (`host`, `port: 443`, `pathPrefix`).
  Wildcard hosts, other ports, other schemes and unknown fields fail startup.
- Sources (umbrella §8.1):
  - `nist-sp-800-53-r5-oscal`: `raw.githubusercontent.com`, prefix
    `/usnistgov/oscal-content/<tag>/`, where `<tag>` is a release tag pinned in the YAML.
    The plan picks the tag and the exact catalog path, and verifies both against the
    official `usnistgov/oscal-content` repository before they are written down.
  - `ecfr-title45-hipaa`: `www.ecfr.gov`, prefix `/api/versioner/v1/`, Title 45 Parts 160,
    162 and 164 only (ING-02). The plan verifies the versions and full-content endpoint
    shapes against the eCFR API documentation.
- The registry hash is SHA-256 over a canonical form (sorted keys, normalized whitespace),
  so reformatting a file doesn't change the hash. Every run records it.
- There is no database copy of the registry (DEC-REGISTRY, DATA-06). The database holds
  only run state (`source_check`).
- No API reads, writes or accepts source URIs (SEC-09, NG-02). Adding a source is a
  reviewed code change (SEC-10).

### 3.2 `SecureFetcher` (adapters, OkHttp)

The only outbound HTTP path in the platform (umbrella §8.3).

- **Allow-list.** Before each request and after each redirect, the URI must be `https`, on
  port 443, on the exact host, and under the path prefix. Redirects are followed manually,
  at most 3 (SEC-11, SEC-12, ING-06).
- **Address checks.** A custom OkHttp `Dns` resolves the host and rejects private,
  loopback, link-local, CGNAT (`100.64/10`), reserved, multicast, unique-local and metadata
  addresses (`169.254.169.254`, `fd00:ec2::254`, `metadata.google.internal`). The connection
  goes to a validated address, and there is no second resolution (SEC-13, ING-07).
- **No ambient credentials.** No cookie jar, no authenticator, no proxy
  (`Proxy.NO_PROXY`), and no `Authorization` or `Cookie` header on any request or
  redirect (SEC-14). The `User-Agent` is `ComplyIngestion/<version> (+<repo URL>)`, with no
  personal contact data (ING-08).
- **Conditional requests.** `If-None-Match` and `If-Modified-Since` come from the last
  `CHANGED_STORED` check for that request (ING-08, ING-16).
- **Limits** (SEC-15, ING-10): connect 10 s, read 60 s, total 5 min. 50 MB compressed and
  200 MB decompressed, enforced while streaming. OkHttp's transparent gzip is turned off
  and decompression is done by the fetcher so both limits can be counted. `Content-Type`
  must be in the source's `mimeTypes`.
- **Streaming hash.** Bytes stream to a temp file while SHA-256 is computed (ING-11). The
  body is never rendered, executed or scanned for links (SEC-16, NG-01).
- **Rate and retry.** A per-host token bucket from `maxRequestsPerMinute` (ING-09).
  `TRANSIENT` failures are retried up to 3 attempts, with full-jitter exponential backoff
  that honors `Retry-After`, inside the 5-minute total budget (REL-03, REL-04, REL-05).
- **ArchUnit.** Only the fetcher package may depend on `okhttp3`, `java.net.http`,
  `java.net.HttpURLConnection` or `java.net.URL#openConnection`. The rule must match at
  least one class (§6).

### 3.3 Raw artifact store (adapters: GCS; tests: in-memory)

- Keys: `{authority}/{sourceId}/{sha256}/artifact` and `{authority}/{sourceId}/{sha256}/manifest.json`.
  The hash is the identity, not the retrieval time (ING-15, ADR-008).
- Both writes use `ifGenerationMatch=0`. A precondition failure on an existing object with
  the same key counts as success, so identical content is never stored twice (ING-13,
  ING-17, DATA-09, AC-02).
- The manifest holds: `sourceId`, request URI, final URI after redirects, HTTP status,
  `ETag`, `Last-Modified`, `Content-Type`, byte counts, `sha256`, `retrievedAt`, the
  source-stated date when one exists, registry hash and fetcher version. It never holds the
  response body, request headers, `Set-Cookie` or any credential (DATA-07). Object metadata
  is not used as a record; the database row is the run record (DATA-08).
- Port change: `RawArtifactStore.putIfAbsent(byte[], String)` is replaced by a method that
  takes a staged temp file with its precomputed hash and size, plus a manifest put. The
  in-memory fake and the shared contract tests change with it (umbrella §15.2).
- Bucket (Terraform): uniform bucket-level access, public access prevention enforced, no
  versioning (create-only writes make it unnecessary), and one lifecycle rule that moves
  objects older than 365 days to Nearline storage. No rule deletes objects: raw artifacts
  are evidence, and deletion is a reviewed human action. Only the ingestion service account
  can create objects, and no principal is granted delete (GCP-06).

### 3.4 Check records (adapters: Flyway `V5__source_check.sql`)

- `source_check` is global platform data. It has no `tenant_id` and no RLS. `ingestion_rw`
  may insert and select; `api_rw` and `worker_rw` get no grant.
- Columns: `id`, `source_id`, `request_key`, `scheduled_date`, `request_uri`, `outcome`
  (`UNCHANGED | CHANGED_STORED | FAILED`), `failure_class`, `failure_detail` (bounded, no
  body bytes), `sha256`, `bytes`, `http_status`, `etag`, `last_modified`, `attempts`,
  `registry_hash`, `retrieved_at`, `source_stated_at` (nullable), `started_at`,
  `finished_at`.
- A unique constraint on `(source_id, request_key, scheduled_date)` allows one finished
  outcome per request per UTC date (eCFR has one request per part). Rows are insert-only.
- `source_stated_at` comes from the source (the eCFR amendment date or the OSCAL
  `last-modified`). When the source states no date it stays `NULL` and is never filled
  from `retrieved_at` (DEC-TIME).

### 3.5 Ingestion job (`comply-ingestion` runtime)

Cloud Scheduler starts the Cloud Run Job every 8 hours (GCP-02); runs after the first on a
UTC date only pick up requests that are still due. The job fixes `scheduledDate`
(UTC) and, for each enabled source, runs the flow in §4.

## 4. Data flow

1. **Due?** The source is enabled and has no `source_check` row for `(sourceId,
   requestKey, scheduledDate)` (ING-04).
2. **Lock.** `pg_try_advisory_lock(key(sourceId, scheduledDate))` on a dedicated
   connection held for that source's work. If the lock is held elsewhere, skip the source
   and record nothing. The unique constraint backs the lock up (ING-05, REL-01, ARCH-12).
3. **Change check.** For eCFR, query the versions endpoint per part. If no part has an
   amendment date newer than the last stored one, record `UNCHANGED` without downloading
   the full XML (FR-02). Otherwise send a conditional request.
4. **Fetch** through `SecureFetcher` to a temp file, hashing while streaming.
5. **Decide.** A `304`, or the same hash as the last `CHANGED_STORED` check, records
   `UNCHANGED` (ING-12). Otherwise write `artifact`, then `manifest.json`, and record
   `CHANGED_STORED` (FR-03). If the manifest write fails after the artifact write
   succeeded, record `FAILED/STORAGE_ERROR`. The next run completes the pair; this is safe
   because both writes are create-only and keyed by hash (REL-08).
6. **Record** the `source_check` row, delete the temp file in `finally`, release the lock
   and emit metrics.

**Exit code (DEC-ACK).** The job exits 0 when every due source has a recorded outcome, and
`FAILED` counts as recorded and finished for the day. It exits non-zero only when an
outcome could not be recorded (for example, the database is unreachable). Cloud Run then
retries the job, at most 3 times, which is safe because of steps 1 and 2.

## 5. Failure classification

| Class | Examples | Retried in the run |
|---|---|---|
| `TRANSIENT` | connect/read timeout, 429, 502, 503, 504 | Yes (§3.2) |
| `POLICY_REJECTED` | host, path, scheme or port not allowed; bad redirect; blocked address | No |
| `LIMIT_EXCEEDED` | size or decompression limit, MIME type, total time | No |
| `UPSTREAM_ERROR` | any other 4xx or 5xx | No |
| `STORAGE_ERROR` | a GCS write failure other than "already exists" | No |

`POLICY_REJECTED` is also logged as a security event.

## 6. Observability

- **Metrics (Micrometer)**, each tagged with `source_id`:
  - OBS-04: `comply_source_checks_total{outcome}`
  - OBS-05: `comply_source_last_success_timestamp_seconds`
  - OBS-06: `comply_fetch_bytes_total`, `comply_fetch_duration_seconds`,
    `comply_fetch_retries_total`, `comply_fetch_rate_limited_total`
- **Run log.** The job is short-lived and isn't scraped, so every check also writes one
  structured log entry. The entry carries `source_id`, `outcome`, `failure_class`,
  `consecutive_failures` and `stale`, and `stale` and `consecutive_failures` are computed
  from `source_check` rows.
- **Alerts (Terraform, log-based):**
  - OBS-18: an entry with `consecutive_failures >= 2`.
  - OBS-17: an entry with `stale = true`, meaning the last non-failed check is older than
    `freshnessPolicy`.
  - A third alert fires when the run-completed entry is absent for 23.5 hours (`84600s`,
    the Cloud Monitoring maximum), covering a
    job that never ran.
- No response bodies, headers or credentials in logs or metrics.

## 7. Testing

- No test contacts a live authority (PRE-06, TEST-16). Upstreams are WireMock over HTTPS
  with a test CA. DNS is a stub resolver. Storage is the in-memory fake plus
  `fake-gcs-server` in Testcontainers. The database is PostgreSQL in Testcontainers.
- **Fixtures:** trimmed excerpts of the OSCAL catalog and of eCFR XML and versions JSON.
  Both are US government works; a README next to the fixtures records their origin and the
  retrieval date.
- **Unit tests (core):**
  - Registry validation and rejection cases, including NG-04 licensing.
  - The registry hash is stable across key order and whitespace.
  - Due selection and lock keys.
  - The failure classifier.
  - The retry policy, using a seeded random.
  - Time types: a source-stated time can't be made from `retrievedAt`.
- **Fetcher security tests:**
  - Redirect escape by host, path, scheme or port, and more than 3 redirects.
  - DNS answers for each blocked address class, and connection to the validated address
    only.
  - Compressed and decompressed size limits aborted mid-stream, a gzip bomb, the wrong MIME
    type, and a slow body that hits the total timeout.
  - No `Cookie` or `Authorization` header on any request or redirect, and the exact
    `User-Agent`.
  - Conditional headers are sent and a `304` gives `UNCHANGED`.
  - 429 with `Retry-After`, 503 then 200, and 404 not retried.
  - An HTML page full of links causes exactly one request.
  - The ArchUnit HTTP-client rule.
- **Store contract suite**, run against both the in-memory fake and the GCS adapter:
  - Create-only, and the same hash twice gives one object.
  - A new hash gets a new key.
  - The manifest contains no body or secret headers.
  - If the emulator doesn't enforce `ifGenerationMatch=0`, its run is marked as such, the
    in-memory run stays the gate, and the gap is recorded in the gate evidence.
- **Job integration tests:**
  - The first run stores, and a same-day rerun is a no-op.
  - Two concurrent runs produce one outcome per source.
  - A crash between the artifact and manifest writes is recovered on rerun.
  - Exit codes: `FAILED` exits 0, and the database being down exits non-zero.
  - The eCFR versions check skips the full download.
  - Metrics and run-log fields are present.
- **Infra policy tests** cover the bucket settings, the job and scheduler wiring, the
  ingestion service account's least-privilege grants, and the three alerts. Terraform is
  limited to `fmt`, `init -backend=false` and `validate`.

## 8. Infrastructure and operations

- New Terraform modules: `gcs-raw` (bucket), `cloudrun-job` (the `comply-ingestion` job: 1
  task, 3 retries, 30 min timeout, parallelism 1, service account `comply-ingestion`) and `scheduler`
  (every 8 hours, invoking the job with its own service account). Wired through `comply-stack` for
  dev and prod. No plan or apply (PRE-05).
- Egress: the job reaches only the public internet hosts in the registry; the allow-list is
  enforced in the application (§3.2), and Terraform adds no broader egress.
- Runbook `docs/runbooks/ingestion.md` covers:
  - reading `source_check` rows
  - what each failure class means
  - rerunning a day safely
  - adding a source by reviewed change
  - responding to OBS-17 and OBS-18

## 9. Phase 1 carry-overs handled first

These come before the P2a work so it builds on a sound base:

- **ArchUnit non-vacuity (final review I-2):** every rule must match at least one class.
- **Doc fixes from the final review:**
  - ADR-011 still says "Task 16".
  - The V1 SQL comment says Terraform grants role membership.
  - An ArchitectureTest comment contradicts `/v1/me`.
  - Spec line 594 has the "claim" wording.
  - The P1 gate run should be re-recorded at the gate commit.
- **Gitleaks fingerprints and the SEC-19 record.** This step needs one scan command run by
  the human.

Still open and not part of P2a: the three PENDING deviations in `P1-gate.md` (they need a
human decision) and credential rotation before first deployment (human-owned, DEC-CRED).

## 10. Risks

- **Emulator fidelity.** `fake-gcs-server` may not honor generation preconditions; the
  mitigation is in §7.
- **Upstream shape drift.** The NIST release tag and the eCFR endpoints are verified during
  planning and pinned. A change upstream later shows up as `UPSTREAM_ERROR` and an OBS-18
  alert, not as silent bad data.
- **DNS pinning with TLS.** Connecting to a validated IP must keep SNI and certificate
  checks on the hostname. OkHttp's `Dns` hook keeps both. A test proves that a certificate
  for the wrong host is rejected.
