<!-- implements: AC-18, PROC-09 -->
# Comply platform

The Comply platform crawls allow-listed regulatory sources, normalizes them into reviewed rule catalogs, and scans a
company's declared operating context against a published ruleset. This README describes the multi-module build under
`platform/`; the Render prototype at the repository root is separate and unchanged.

**Not production-ready.** Nothing here has run in a deployed environment. This statement stays until launch approval
(PROC-09) is recorded after phase P5b.

**Dev URLs.** Once the custom domains are rolled out (runbook, "Custom domains"; ADR-016), the dev deployment is served at
`https://comply.joelhess.com` (landing page and operator workbench) and `https://api.comply.joelhess.com` (API).

## What is built, measured, planned and excluded

Each capability is labelled with how it is known, and cites the requirement rows of
`docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` it rests on (`phase:Pn` means every row of
that phase). `ReadmeTruthLabelsTest` checks every label against those rows in each build.

- **Implemented**: every cited row is marked IMPLEMENTED in the register. The test enforces that and nothing more.
- **Measured (locally)**: implemented, and backed by the local load report. Measured on one machine with the model
  stubbed; not a production figure, and not a commitment.
- **Planned**: at least one cited row is not built yet.
- **Excluded**: a non-goal.

| Capability | Label | Register rows | Evidence |
|---|---|---|---|
| Discovery and platform foundation: reactor, tenancy, outbox, audit, CI checks | Implemented | phase:P0, phase:P1, phase:P1+ | P0-discovery.md, P1-gate.md |
| Source registry, secure fetching, source checks and freshness alerts | Implemented | phase:P2a | P2a gate record |
| NIST and HIPAA normalization with golden tests | Implemented | phase:P2b | P2b gate record |
| Validation, review, separation of duties and atomic publication | Implemented | phase:P3a | P3a gate record |
| AI rule proposals, off by default, never self-publishing | Implemented | phase:P3b | P3b gate record |
| Company scans: context, scope, evaluation, outbox, worker, evidence | Implemented | phase:P4a | P4a gate record |
| Explanations, disposition and retention | Implemented | phase:P4b | P4b gate record |
| Operations: per-scan cost, alerts and dashboard, trace correlation, derived-state check, purpose audit, signed images, rollback and dead-letter rehearsals, these labels | Implemented | FR-14, OBS-16, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, GCP-12, DATA-42, AC-03, SEC-22, AC-17, AC-18, PROC-09, DEC-P5-SPLIT, DEC-LOG-METRICS | P5a gate record |
| Scan latency, cached retrieval and 25 concurrent scans | Measured (locally) | NFR-02, NFR-03, NFR-09, TEST-10, REL-13, DEC-LOAD-HARNESS | docs/superpowers/evidence/P5a-load.md |
| Deployed stack on dev: restore drill and replay, mixed-version rollout and rollback, end-to-end and 25-scan load | Implemented | DATA-43, AC-14, AC-16 | P5b-deployment-gate.md |
| Production availability (99.9%) and launch | Planned | NFR-01 | - |
| Rule Governance Workbench read API: draft list and detail, proposal queue and detail, exact-origin CORS | Implemented | phase:RGW-1 | RGW-1-gate.md |
| Rule Governance Workbench web foundation: operator sign-in, generated API types, nginx image with CSP, CI web job | Implemented | phase:RGW-2 | RGW-2-gate.md |
| Rule Governance Workbench review: drafts list, AI proposal queue, workbench with accept and reject | Implemented | phase:RGW-3 | RGW-3-gate.md |
| Rule Governance Workbench publication: draft validate, approve, reject and publish, confirmation, accessibility scan, real-API journey | Implemented | phase:RGW-4 | RGW-4-gate.md |
| Rule Governance Workbench deployment: comply-web on Cloud Run, one web origin, dev AI run reviewed and published by two operators | Implemented | phase:RGW-5 | RGW-5-gate.md |
| Rule Governance Workbench live-run lessons: gateway status log, explanation prompt v2, empty-run outcome, accept reasons, next step, no AI defaults | Implemented | phase:RGW-6 | RGW-6-gate.md |
| Ruleset carry-forward: new rulesets inherit published rules, reviewer carry decisions for changed units, lineage | Implemented | RKG-01, RKG-02, RKG-03, RKG-04, RKG-05, RKG-06, RKG-07, RKG-08, RKG-09, RKG-10, RKG-11 | RKG-0-gate.md |
| Ruleset carry-forward for copy runs: sample and demo drafts join the catalog as copies, stale-copy finding | Planned | RKG-12, RKG-13, RKG-14, RKG-15 | - |
| General-purpose or caller-directed web crawling | Excluded | NG-01, NG-02 | - |
| Crawling during a company scan; inferring facts from authority documents or the analyst | Excluded | NG-03, NG-10, NG-11 | - |
| License-sensitive corpora (ISO, CIS, CSA) | Excluded | NG-04 | - |
| Autonomous publication of AI-generated rules; a generic agent swarm | Excluded | NG-05, NG-06 | - |
| Kubernetes, multi-region active-active, a dedicated vector database | Excluded | NG-07, NG-08, NG-09 | - |

## Building

Run from the repository root; integration tests need Docker.

    ./platform/mvnw -B -f platform/pom.xml clean verify

The local load report is regenerated by hand with the `comply-load` profile of `comply-scan-worker`:

    ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am -Pcomply-load test-compile -DskipTests

See `docs/superpowers/evidence/P5a-load.md` for the report.

## Operations

`docs/runbooks/operations.md` covers the alerts, cost per scan, rolling back a migration, dead letters and replay, and
the derived-state check. `docs/runbooks/` holds the earlier runbooks.
