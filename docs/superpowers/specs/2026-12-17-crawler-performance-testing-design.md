# Crawler performance, load and stress testing: design

Date: 2026-12-17. Branch: `worktree-comply-crawler-normalizer-scan`, base `186ee1b` (= `origin/platform`).

## Goal

Measure the comply-ingestion crawler's performance, load capacity and breaking point, and keep a history of every
run so regressions show up week over week. CI runs synthetic load against a fake origin. The live crawler, resumed in
dev every 8 hours, is the soak test against the real sources.

## Context

- The crawler checks every enabled source in the registry (`platform/comply-ingestion/src/main/resources/sources/*.yaml`,
  loaded by `SourceRegistryLoader.fromClasspath()`), one source after another. Today there are two sources: eCFR
  Title 45 Parts 160, 162 and 164 (`ecfr-title45-hipaa`) and the NIST SP 800-53 Rev. 5 OSCAL catalog pinned to
  oscal-content v1.6.0 (`nist-sp-800-53-r5-oscal`).
- Politeness: `HostRateLimiter` spaces requests to one host by 60 s / `maxRequestsPerMinute` (6 for both sources, so
  10 s). Fetch limits come from `FetchLimits` (10 s, 60 s, 5 min). `SecureFetcher` refuses private addresses and
  untrusted certificates (SSRF protection).
- Tests reach local servers through the `FetcherNetwork` seam with the `TlsUpstreams` stub; every test JVM resolves
  only localhost (`platform/test-hosts.txt`, `-Djdk.net.hosts.file`).
- The crawler records Micrometer meters (`comply.fetch.duration`, `comply.fetch.bytes`, `comply.fetch.retries`,
  `comply.fetch.rate.limited`, `comply.source.checks`, `comply.normalization.*`) and one `comply.source_check` row
  per check. Dev exports no custom metrics yet (the paused observability design).
- The Cloud Run job runs with 1 vCPU, 1 GiB, a 1800 s timeout and 3 retries. The three dev runs on 2026-12-03 took
  60–100 s for the two sources.
- The repository is public, so GitHub Actions minutes are free.

### Metrics from the crawler literature

From the references of ByteByteGo's "Design a Web Crawler": Heydon and Najork, *Mercator* (1999); Olston and Najork,
*Web Crawling* (survey); Lee et al., *IRLbot* (WWW 2008); Rabin, *Fingerprinting by random polynomials* (1981);
Bloom (1970); and the chapter itself (throughput/QPS, politeness, robustness, freshness, duplicate content, DNS
latency, short timeouts). The design notes (`docs/source/Comply_Crawler_Architecture_and_Claude_CLI_Prompt.md` §4)
already map these to Comply in reduced form: politeness as per-host rate limits, content deduplication as SHA-256
plus ETag/Last-Modified, freshness as last-success metrics. The measures in "Measures" below follow that mapping.

## Decisions

| # | Decision |
|---|----------|
| D1 | Scale target about 50 sources, tested at 1× (50), 2× (100) and 10× (500), plus a stress ramp to the breaking point (human, 2026-12-17, "A with C's stress test"). |
| D2 | Runs on GitHub Actions, manual (workflow_dispatch) for now; weekly automation decided at rollout (GitHub schedules only from the default branch) (human, 2026-12-17, "A"). |
| D3 | Run history in Bencher (bencher.dev); the live crawler's trends in Grafana through the observability work (human, 2026-12-17, "A"). |
| D4 | Product targets at 50 sources on 1 vCPU / 1 GiB: run under 600 s, peak RSS under 768 MiB, zero politeness violations, a bad host cannot fail the run, fetch p95 within +20% of the previous run (human, 2026-12-17, "A"). |
| D5 | Approach 1: a separate harness module runs the real crawler code with only `FetcherNetwork` swapped; the shipped image and its SSRF protection do not change (human, 2026-12-17, "1"). |
| D6 | No faked clock: real politeness waits and real timeouts, so run times mean what they say. |
| D7 | Load and stress never touch eCFR, GitHub or GCP. Only the live dev crawler talks to the real sources, at its normal schedule. |

## Architecture

```
GitHub Actions: crawler-perf.yml (manual for now; weekly automation decided at rollout)
 ├─ fake origin: WireMock container (own CPU)
 │    N synthetic hosts, eCFR-like and OSCAL-like replies, injected latency/429/5xx/hangs/large bodies
 ├─ Postgres + fake GCS (Testcontainers, as in the existing ITs)
 └─ comply-crawler-perf harness container (--cpus=1 --memory=1g)
      real IngestionRun → SecureFetcher → HostRateLimiter → normalizer
      swapped: FetcherNetwork (test seam), source registry (generated)
      → results.json (Bencher Metric Format) → bencher run → thresholds
```

### Units

| Unit | Responsibility | Depends on |
|------|----------------|------------|
| Scenario file | YAML in `platform/comply-crawler-perf/src/test/resources/scenarios/`: source count, mix, host count, changed ratio, faults, targets, time cap | nothing |
| Registry generator | Writes N source YAML files that the real `SourceRegistryLoader` accepts; hosts are `src-NNN.perf.invalid` | scenario |
| Fake-origin mappings | WireMock stubs for every generated request; bodies are the existing eCFR and NIST test fixtures, scaled for big-artifact | scenario, generator output |
| Harness runner | Builds the ingestion Spring context in a `perf` profile with the generated registry and the swapped network, runs one `IngestionRun`, samples heap, RSS and GC every second | crawler modules (test scope only) |
| Politeness auditor | From the WireMock request journal: per host, the gap between request starts is at least 60 s / `maxRequestsPerMinute`, and no two requests overlap | journal |
| Reporter | Builds `results.json` in Bencher Metric Format from meters, `source_check` rows, the sampler and the auditor | all of the above |

The registry loader gets a second entry point (load from a directory) for the harness. Production keeps
`fromClasspath()`; the directory loader is not wired into any production configuration.

### Expected first result

A cold eCFR-like source (three version lists plus three full texts, 10 s apart) takes about 50 s. At 50 sources with
40% eCFR-like and 60% single-document sources, a cold run takes about 17 minutes: over the 600 s target, under the
1800 s job timeout. The first cold baseline is therefore expected to fail D4's run-time target. Fetching from
different hosts in parallel while keeping per-host politeness is the likely fix, in its own spec.

## Scenarios

| Scenario | Content | Sources | Pass rule |
|----------|---------|---------|-----------|
| load-warm-1x | 5% of sources changed; the rest answer 304 or an unchanged amendment date | 50 | D4 targets; exit 0 |
| load-cold-1x | Every source changed: full downloads and normalization | 50 | D4 targets (expected to fail on time at first) |
| load-warm-2x, load-warm-10x | As load-warm-1x | 100, 500 | Recorded and trended; no pass/fail |
| stress-ramp | Cold, 50 → 100 → 200 → 400 → 800 | ramp | Reports the first limit broken and the size: memory (768 MiB / OOM), 1800 s job timeout, or a run failure |
| fault-mix | Warm; 10% of hosts slow (8 s to first byte), 5% 429 with `Retry-After`, 5% 5xx, 2% hang past the timeout, one redirect off the allow list | 50 | Exit 0; each bad source has the right failure class; all healthy sources succeed; the redirect is `POLICY_REJECTED` |
| big-artifact | One OSCAL-like source at 50 MB; one over the `FetchLimits` size limit | 2 | 50 MB stays under 768 MiB; the oversized one is refused; exit 0 |
| smoke | Warm, 5 sources | 5 | Exit 0, zero politeness violations; not reported to Bencher |

Default mix: 40% eCFR-like (three parts), 60% single-document OSCAL-like, two sources per host, `maxRequestsPerMinute`
6. Each scenario file can override these.

### Schedule

- Manual for now (weekly automation decided at rollout; GitHub schedules only from the default branch): load-warm-1x, -2x, -10x, load-cold-1x, fault-mix, big-artifact (about 2.5 hours, each scenario run once).
- On demand (`workflow_dispatch`): any one scenario, with an optional source count; stress-ramp runs only this way.
- Every push and PR: smoke, inside the existing CI, so a broken harness shows the day it breaks.
- Soak: the live crawler in dev every 8 hours (its trends reach Grafana when the observability work lands).

## Measures

One Bencher benchmark per scenario; each measure below is a Bencher measure.

| Measure | Unit | Source | Literature |
|---------|------|--------|------------|
| run_duration | s | harness wall clock | throughput |
| sources_per_minute | 1/min | sources ÷ run_duration | throughput (QPS) |
| fetch_p50, fetch_p95, fetch_p99 | ms | `comply.fetch.duration` | fetch latency |
| time_to_first_byte_p95 | ms | WireMock journal timing | connect and wait latency |
| politeness_wait_total | s | sum of `HostRateLimiter.acquire` waits | politeness cost |
| politeness_violations | count | auditor | politeness |
| peak_heap, peak_rss | MiB | 1 s sampler | resource cost |
| gc_pause_total | ms | GC MXBeans | resource cost |
| bytes_fetched | MiB | `comply.fetch.bytes` | bandwidth and storage |
| unchanged_ratio | % | `source_check` outcomes | duplicate and unchanged content |
| failures_<class> | count | `source_check` rows, one measure per failure class | robustness |
| retries, rate_limited | count | `comply.fetch.retries`, `comply.fetch.rate.limited` | robustness, politeness |
| normalize_p95 | ms | `comply.normalization.duration` | (Comply-specific) |

The harness reads existing meters and rows. If no existing meter records the politeness wait, the harness sums the
`Duration` that `HostRateLimiter.acquire` returns through the swapped wiring; production code gains no new meter for
this work.

### Thresholds (Bencher)

- Static, 50-source scenarios: run_duration < 600 s, peak_rss < 768 MiB, politeness_violations = 0.
- Percentage: fetch_p95 at most +20% against the previous run on `platform`.
- A breached threshold fails the workflow and raises a Bencher alert; GitHub's failed-workflow email is the
  notification.

Results carry branch `platform` (or the PR branch for manual runs), the commit SHA and testbed
`gha-ubuntu-1cpu-1g`. `results.json` is also uploaded as an Actions artifact, kept 90 days.

## Safety

- The harness JVM runs with the test hosts file: only localhost resolves. Synthetic hosts use the reserved `.invalid`
  domain.
- `crawler-perf.yml` has no GCP access: no workload identity step and no `id-token: write`.
- `comply-crawler-perf` is never a dependency of a production module: a new `ArchitectureTest` rule enforces it, and
  CI checks that the comply-ingestion image contains no `comply-crawler-perf` classes.
- `BENCHER_API_TOKEN` is a repository secret the human creates; only the reporting step reads it, and only on
  `platform` pushes, the schedule and manual runs, never on pull requests from forks.

## Failure handling

| Case | Behaviour |
|------|-----------|
| Crawler crashes or runs out of memory | The reporter still writes `results.json` with `exit_status` and `oom = 1`; stress-ramp records it as the first limit broken |
| Scenario passes its time cap (1.5× target; 75 min per ramp step) | The run is stopped, the timeout is recorded, the next scenario runs |
| Bencher unreachable | The job fails with a clear message; `results.json` stays as an artifact for re-upload |
| Bad scenario file or mapping | Fails before timing starts, so a harness defect never reads as a regression |

## Testing

- Unit tests (normal CI): the generator produces N sources in the right mix that `SourceRegistryLoader` accepts; the
  auditor catches a planted violation and passes a clean journal; the reporter's output is valid Bencher Metric
  Format.
- The smoke scenario runs on every push and PR.
- Requirement rows join the register in `2026-11-07-comply-crawler-normalizer-scan-design.md`, each tied to a test:
  - PERF-01 run under 600 s at 50 sources (warm and cold);
  - PERF-02 peak RSS under 768 MiB at 50 sources and for the 50 MB artifact;
  - PERF-03 zero politeness violations in every scenario;
  - PERF-04 fault-mix and big-artifact exit 0 with correct failure classes;
  - PERF-05 fetch p95 within +20% of the previous run;
  - PERF-06 stress-ramp reports the first limit broken;
  - PERF-07 the harness never ships in a production image and never reaches a non-local host.

## Human steps

1. Create a free Bencher account and project; put its API token in the repository secret `BENCHER_API_TOKEN`.
2. Decide separately whether to resume `comply-ingestion-schedule` in dev (the soak). This spec does not resume it.

## Out of scope

- Fetching from different hosts in parallel (the expected follow-up after the first baseline).
- The observability work (OpenTelemetry export, Managed Prometheus, Grafana).
- JMH micro-benchmarks for the normalizer.
- Load against real sources, or tests in GCP.
