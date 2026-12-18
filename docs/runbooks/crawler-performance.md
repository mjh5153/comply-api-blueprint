<!-- implements: PERF-01, PERF-02, PERF-05, PERF-07 -->
# Crawler performance runbook

How the crawler's performance, load and stress runs work, how to read them and what to do when one fails. The runs
use a fake origin and synthetic `.invalid` hosts. Nothing here touches a cloud project or a real source.

## What runs when

- **Manual, for now.** Start a run with `gh workflow run crawler-perf.yml --ref platform` (the `weekly` scenario set:
  `load-warm-1x`, `load-warm-2x`, `load-warm-10x`, `load-cold-1x`, `fault-mix`, `big-artifact`; about 2.5 hours) or
  with `-f scenario=<name>[,<name>...]` (optionally `-f sources=<n>`). Always run it with `--ref platform`, never main. There is no "Run
  workflow" button in the web page: it appears only for workflows on the default branch. That `workflow_dispatch`
  registers on `platform` through the first push is unproven until that push happens. If `gh workflow run` returns
  404, the remaining trigger is a push that touches the workflow file.
- **No cron.** GitHub runs `schedule:` workflows only from the default branch, and the platform never touches main,
  so a cron here would never fire. Whether and how to automate is decided at rollout.
- **On a push to `platform` that changes the workflow file:** the `smoke` scenario runs in container mode. This
  registers the workflow on `platform` (a workflow must have run once on a branch before it can be dispatched there)
  and is the first container-mode proof in CI. Smoke is not reported to Bencher.
- **Smoke in the build:** on every push, inside the `platform` job (a small run of the harness in process mode).

## Reading a run

- The job's step summary has one row per scenario: sources, run seconds, RSS, politeness violations and breaches.
- `results.json` is kept as the `crawler-perf-results` artifact for 90 days.
- Trends are in the Bencher project `comply-crawler` (testbed `gha-ubuntu-1cpu-1g`).

## Gates

The Bencher step fails the run on:

- `target-breaches` above 0
- `politeness-violations` above 0
- `fetch-latency` p95 more than 20% above the previous run

`run-duration` includes the child's Spring startup, so the 600 second target covers startup as well as the crawl.

The first cold baseline is expected to breach run duration on `load-cold-1x` (about 17 minutes against the
600 second target). That result is the reason for the parallel-host fetch follow-up spec, not a fault in the harness.

`politeness-first-gap-shortfall` (milliseconds) is reported to Bencher but is not a threshold. The rate limiter
spaces the grant of permission to send, not the arrival of the request, so the first request to a host, slowed by
connection and TLS setup, lands closer to the second than the limit allows. The auditor therefore exempts each host's
first gap from the violation count and reports its shortfall instead. Later gaps get a 100 ms tolerance for
transport jitter. A follow-up spec will change the limiter to space from send or finish time; until then, watch the
shortfall trend rather than gate on it.

A child run that leaves no readable result, including a container that crashes at startup, is a failed run and its
log is kept.

## Local run

Process mode only; container mode is for CI. Build first, then from the repository root:

```
./platform/mvnw -B -f platform/pom.xml -pl comply-crawler-perf -am test-compile -DskipTests
java -Dapi.version=1.44 -Djdk.net.hosts.file=platform/test-hosts.txt \
  -cp "platform/comply-crawler-perf/target/test-classes:$(cat platform/comply-crawler-perf/target/perf-classpath.txt)" \
  io.github.mjh5153.comply.perf.PerfMain --scenario big-artifact --mode process --out results.json
```

Flags: `--scenario <name>[,<name>...]` or `--weekly`, `--mode process|container`, `--sources <n>`, `--out <file>`.
Exit codes: 0 all targets met, 1 a breach, 2 a harness error. Docker must be running (Testcontainers starts the
origin, the fake GCS server and Postgres).

The crawler child gets `-Xmx768m` in process mode. In container mode it runs in a 1 CPU, 1 GiB container with
`-XX:MaxRAMPercentage=75`, which is the same 768 MiB of heap.

## First manual run: watch it

These parts could not be proven on the developer machine (Docker was down, and Docker Desktop on a Mac cannot do host
networking): container mode, the 45 MiB and 60 MiB `big-artifact` check, and the origin re-runs. The first manual
`workflow_dispatch` run is where they are proven. Start it with `big-artifact` (the shortest container-mode proof),
watch it to the end, and only then run `weekly`. The push-triggered smoke run comes first and already exercises container mode. Expect to fix small things on that run.

The in-build smoke run paces hosts at 60 requests a minute, so the 100 ms politeness tolerance is tight on a busy CI
runner. Watch the first ten or so CI runs; if it flakes, widen the tolerance for smoke only rather than adding
reruns.

## One-time setup (human)

1. Create the Bencher project `comply-crawler`. Its thresholds are set by the workflow on each run (adapter `json`,
   BMF version 1, the default for new projects).
2. Add the repository secret `BENCHER_API_KEY` (GitHub, Settings, Secrets and variables, Actions). Never paste the
   key into a chat or a file.

## Safety

- No cloud access: the workflow has `contents: read` only, no `id-token`, no `gcloud`, and does not run on pull
  requests, so the Bencher key is never exposed to them.
- Synthetic `.invalid` hosts only; every child JVM resolves names through `platform/test-hosts.txt`.
- The live crawler in dev is the soak test. Its ingestion schedule is paused and is resumed separately.
