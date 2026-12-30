# Comply Crawler, Normalizer, and Scan Platform — Umbrella Design Specification

| Field | Value |
|---|---|
| Status | APPROVED at Gate A (2026-11-07); plan-time corrections recorded in §16 (DEC-PLAN-FIXES) |
| Date | 2026-11-07 |
| Spec type | Umbrella spec (DEC-SPEC). Each delivery phase gets a short phase spec that extends this one before its plan is written. |
| Source document (pinned) | [`docs/source/Comply_Crawler_Architecture_and_Claude_CLI_Prompt.md`](../../source/Comply_Crawler_Architecture_and_Claude_CLI_Prompt.md) |
| Source SHA-256 | `dace825dc4419af653b9a53d083fd88a07cc0ba796ff0d82e395b3f923322d15` |
| Requirements register | [Appendix A](#appendix-a--requirements-register) |
| Methodology | obra/superpowers spec-driven development; RED-GREEN-REFACTOR; phased human approval gates |

All headings `§n` below refer to sections of **this** spec. References to the pinned
source document are written `source §n`.

---

## 1. Problem, users, goals, non-goals, glossary

### 1.1 Problem

Build a reproducible chain from authoritative regulatory sources to an explainable,
company-specific applicability result:

```text
approved source -> immutable raw snapshot -> deterministic normalized draft
  -> human-approved published catalog/ruleset
  -> tenant operating context + assessment scope (immutable versions)
  -> deterministic applicability evaluation -> cited findings -> optional AI explanation
```

Domain boundary (DOM-01..DOM-05): authority sources define requirements, controls,
vocabulary and applicability predicates; the organization supplies verified facts and
scope; the deterministic engine joins them; AI only proposes and explains; nothing
records, infers or uses the analyst's location.

### 1.2 Users

| User | Needs | Roles (Identity Platform custom claims) |
|---|---|---|
| Catalog reviewer | Validate and approve drafts against evidence | `CATALOG_REVIEWER` |
| Catalog publisher | Publish approved drafts atomically; cannot publish what they approved | `CATALOG_PUBLISHER` |
| Tenant analyst | Submit operating context/scope, run scans, read cited results | `TENANT_ANALYST` |
| Operator | Keep sources fresh, replay DLQ, run recovery runbooks | `PLATFORM_OPERATOR` (admin APIs only) |

### 1.3 Goals

All functional requirements FR-01..FR-14 and non-functional targets NFR-01..NFR-09
(Appendix A). Headline envelope: ~10,000 scans/month, 25 concurrent scans, daily
source checks, normal-scan p50 < 10 s and p95 < 30 s, no accepted scan lost, every
result reproducible from pinned versions.

### 1.4 Non-goals

NG-01..NG-11 (Appendix A), plus:

- **No change to the Render prototype** (DEC-PROTO). Root `pom.xml`, `src/`,
  `Dockerfile`, `render.yaml` stay byte-for-byte unchanged by platform work.
- **No change-impact rescans or stale-result notification** in the MVP (DEC-RESCAN, FUT-01).
- **No HHS guidance records** in the MVP (ING-03 deferred).
- **No open public-web crawling.** Retrieval is limited to allow-listed authority
  sources; link discovery, robots.txt handling, per-domain licensing, and the
  larger attack surface are documented as future work (DEC-CRAWL-SCOPE, FUT-04).

### 1.5 Glossary

| Term | Meaning |
|---|---|
| Authority | Body issuing normative material (NIST, HHS). |
| Instrument | A regulation/standard (e.g., 45 CFR Parts 160/162/164; SP 800-53 r5). |
| AuthorityDocumentVersion | One identified version of an instrument, with explicit effective/published times or `Unknown`. |
| Catalog version | Immutable published set of normalized authority records. |
| Ruleset version | Immutable published set of applicability rule versions, bound to a catalog version. |
| Predicate AST | The typed JSON rule language (§6.4) evaluated with three-valued (Kleene) logic. |
| Fact definition | A registered, typed organization fact that published rules may reference. |
| Operating context version | Immutable tenant-owned set of fact assertions. |
| Assessment scope version | Immutable tenant-owned inclusion/exclusion of entities, systems, data, processes, locations. |
| Scan fingerprint | SHA-256 over tenant + canonical context hash + scope hash + options + catalog/ruleset versions. |
| Acknowledgment level | The exact promise an acknowledgment makes (§11.2, DEC-ACK). |
| Derived copy | Any rebuildable data computed from an authoritative record (§7.3). |

---

## 2. Current state (confirmed, 2026-11-07)

Baseline: `mvn -B verify` exits 0. On local `main` at `0fc71f0`: 17 tests across 5 classes.
On the implementation base `origin/main` at `0709258` (worktree branch
`worktree-comply-crawler-normalizer-scan`): 23 tests across 6 classes, 0 failures
(Java 17, Spring Boot 3.5.6). The five additional upstream commits add prototype
request logging and documentation only; they do not touch `platform/`.

| Finding | Evidence | Disposition |
|---|---|---|
| Plaintext MySQL username/password literal (13-char value) committed in `5db1024`, present on `main` and pushed to `github.com/mjh5153/comply-api-blueprint` | `.github/copilot-instructions.md:523-524` | DEC-CRED: Phase 1 deletes the literal and adds gitleaks to CI; human rotates; human decides on history purge. |
| Caller-controlled outbound URL (SSRF) | `src/main/java/io/github/mjh5153/complyapi/controller/ComplyController.java:53-55` → `service/impl/AsyncHttpServiceImpl.java:34` (`URI.create(baseUrl)`, no allow-list) | DEC-SSRF-RISK: prototype untouched; risk documented and owned by the human; platform never reuses this code. |
| `@Async` self-invocation (batch runs synchronously) | `service/impl/CompanyServiceImpl.java:77-90` (`this::createCompanyAsync`) | Prototype only; out of scope by DEC-PROTO. Platform uses bounded, injected executors (ARCH-21). |
| Reconciliation on JVM common pool | `service/impl/ComplyApiServiceImpl.java:133` (`supplyAsync` without executor) | Same as above. |
| Hibernate schema mutation, no migrations | `src/main/resources/application.properties:20` (`ddl-auto=update`) | Platform uses Flyway, `ddl-auto=validate` (ARCH-22). Prototype unchanged. |
| No authn/z, tenancy, durable queue, audit, metrics, tracing | Whole `src/` tree | Built in `platform/` (Phases 1–5). |
| Prototype has structured per-request logging with `X-Request-ID` correlation (no bodies, query strings or auth headers logged) | `src/main/java/io/github/mjh5153/complyapi/observability/HttpRequestLoggingFilter.java:25`; `docs/observability.md` | Prototype unchanged. Platform adopts the same no-body/no-query-string logging rule and accepts `X-Request-ID` as a correlation attribute alongside `trace_id` (§14, OBS-02, OBS-03). |
| Target-state prototype domain model (Company → Dataset → ComplianceFact → RuleEvaluation → LawProvision, GDPR examples) | `docs/domain-model.md` (marked "not yet implemented") | Describes the prototype's intended dataset-to-law model. This spec governs `platform/` only. Mapping: `ComplianceRule` ≈ `ApplicabilityRuleVersion`, `ComplianceFact` ≈ `FactAssertion`, `RuleEvaluation` ≈ `ApplicabilityResult`, `LawProvision` ≈ `Requirement` + `EvidenceLocator`. Dataset/field classification and GDPR are not MVP sources (MVP sources are NIST and HIPAA, §8.1). |
| Render build couples to root layout | `Dockerfile:6,9,20` copies root `pom.xml`/`src`, expects `target/demo-0.0.1-SNAPSHOT.jar`; `render.yaml` deploys `main` | Reason for DEC-PROTO's side-by-side `platform/` reactor. |
| CI | `.github/workflows/ci.yml:23` single `mvn -B verify` on JDK 17 | Kept; a second `platform` job is added (§15.3). |
| Uncommitted local work | `pom.xml` (devtools dependency), `docs/deploying-to-render.md` | Preserved untouched (PRE-04). |

---

## 3. Traceability model (DEC-TRACE)

Goal: prove that **prompt requirement → spec → test → code** align and are implemented.

### 3.1 Requirement IDs

Every requirement statement in the pinned source document has a stable ID in
Appendix A. Format: `PREFIX-SUFFIX`, regex `^[A-Z]+(-[A-Z0-9]+)+$` (decision IDs may have several segments, e.g. `DEC-CRAWL-SCOPE`). IDs are unique, and
remain unique after removing the hyphen.

| Prefix | Source | Prefix | Source |
|---|---|---|---|
| `DOM` | source §1 domain boundary | `CTX` | source §10 |
| `CUR` | source §2 current-state findings | `SCAN` | source §11 + prompt SCAN API |
| `FR`, `NFR`, `NG` | source §3 + envelope header | `SEC` | source §12 + prompt secure fetch |
| `DATA` | source §5 + prompt data gate | `REL` | source §13 |
| `ARCH` | source §6 + prompt architectural constraints | `OBS` | source §14 + prompt observability |
| `GCP` | source §7 | `TEST`, `EVAL` | source §15 + prompt test requirements |
| `ING` | source §8 | `TF` | source §16 twelve-factor |
| `NORM` | source §9 normalization/publication/AI boundary | `AC` | source §18 acceptance criteria |
| `AGT` | source §9 agentic workflow + prompt Phase 3 | `INV`, `REC`, `PRE`, `PROC` | prompt invariants, core records, pre-flight, working rules |
| `DEC` | decisions in this session (§16) | `FUT` | future capabilities (§17) |

### 3.2 Register columns (Appendix A)

`ID | Phase | Source quote | Spec § | Verification | Status`

- **Source quote**: verbatim substring of the pinned source. Matching normalizes
  whitespace runs to one space on both sides (the source wraps lines).
- **Phase**: `P0`..`P5`, the phase in which the requirement must be verified.
  `P1+` means "introduced in P1 and re-verified in each later phase it touches".
- **Verification**: `T` automated test; `A:<ADR>` architecture decision record;
  `C` config/infrastructure check (automated where possible); `P` process evidence
  (gate record, review record).
- **Status**: `PLANNED` | `IN_PROGRESS` | `IMPLEMENTED` | `DEFERRED(<reason>)` |
  `REJECTED(<ADR/DEC>)`. All rows start `PLANNED` unless stated.

### 3.3 Test naming rule

Every automated test method name starts with **every** requirement ID it covers,
hyphens removed, joined by `_`, followed by a behavioral description. Each covered ID
is also a JUnit `@Tag`.

```java
@Test @Tag("SEC-12") @Tag("ING-07")
void SEC12_ING07_rejectsRedirectToPrivateAddress() { ... }
```

`mvn -f platform/pom.xml verify -Dgroups=SEC-12` runs every test for one requirement.
Fixture builders and helpers are not tests and are exempt. Non-JUnit tests (k6 load
scripts, AI evaluation cases, Terraform checks) use the same `ID_ID_description`
naming for scenario/case names.

### 3.4 Code annotation rule

`comply-core` contains a dependency-free annotation:

```java
@Retention(RetentionPolicy.CLASS) @Target({TYPE, METHOD, CONSTRUCTOR})
public @interface Implements { String[] value(); }
```

Production code fulfilling a requirement is annotated, e.g.
`@Implements({"ING-11", "SEC-11"})`. SQL migrations, Terraform and YAML use a
comment: `-- implements: SEC-03`, `# implements: GCP-04`; Maven POMs and logback XML use
`<!-- implements: ARCH-25 -->`. Test classes may carry `@Implements` for requirements that
are satisfied by the test itself (e.g. TEST-11).

### 3.5 Enforcement: `TraceabilityIT` and the matrix

`platform/comply-traceability-check` (test-scope tooling within the reactor, not a
deployable) runs `TraceabilityIT` in the Failsafe `verify` phase, after every module's
Surefire tests have produced reports, and fails the build when:

1. a register quote is not found in the pinned source, or the source hash differs
   from the hash recorded in the header table without a spec update;
2. an ID is duplicated, malformed, or collides after hyphen removal;
3. a register row lacks a spec section, or a `DEFERRED`/`REJECTED` row lacks a reason;
4. a test method lacks a valid ID prefix, or its `@Tag`s differ from its prefix IDs;
5. a test or `@Implements`/comment cites an unknown ID;
6. an `IMPLEMENTED` row with verification `T` lacks a passing test or implementing code,
   or an `IMPLEMENTED` row with `A:`/`C`/`P` lacks its referenced ADR/check/evidence file;
7. a register row whose phase is at or before the current phase is not named in the
   current plan under `docs/superpowers/plans/` (requirement → plan task, PROC-02).

Rows whose phase is later than the current phase (configured by
`-Dcomply.phase=P1`) are reported as **pending**, never failed, so nothing can
silently disappear and later phases do not block earlier ones.

Output per build: `platform/target/traceability/matrix.md` and `matrix.json` —
`ID → source quote → spec § → tests (+ Surefire pass/fail) → code locations →
status`. An ID shows **verified** only when its implementation exists and every
mapped test ran and passed in that build, and its register status is `IMPLEMENTED`.
The same check applies to every verification kind: an `A:`/`C`/`P` row with mapped
tests needs all of them to have passed. A row whose evidence is complete but whose
status is still `PLANNED` shows **ready** (awaiting the status change at the phase
gate); gate mode treats **ready** like **open**. "In that build" means Surefire/Failsafe
reports written after the build started; older reports are ignored. CI uploads the
matrix as an artifact; it is the evidence attached at each phase gate.

---

## 4. System architecture

### 4.1 System context and data flow

```mermaid
flowchart TD
    SCH["Cloud Scheduler (daily)"] --> JOB["comply-ingestion (Cloud Run Job)"]
    JOB -->|"SecureFetcher, allow-listed HTTPS"| SRC["NIST OSCAL (raw.githubusercontent.com) / eCFR Versioner API"]
    JOB --> GCS["GCS raw bucket (content-addressed, create-only)"]
    JOB --> DB[("Cloud SQL PostgreSQL")]
    REV["Reviewer / Publisher"] --> API["comply-api (Cloud Run service)"]
    CLI["Tenant client / Comply UI"] --> API
    API --> DB
    API -->|"outbox fast path"| PS["Pub/Sub comply-scan-commands"]
    SCH2["Cloud Scheduler (every minute)"] -->|"POST /internal/outbox/drain"| API
    PS -->|"push, OIDC"| WRK["comply-scan-worker (Cloud Run service)"]
    PS -.->|"after 5 attempts"| DLQ["comply-scan-commands-dlq"]
    WRK --> DB
    WRK -.->|"optional, flag"| VTX["Vertex AI (explanation)"]
    API -.->|"optional, flag (Phase 3)"| VTX
    IDP["Identity Platform"] --> API
```

### 4.2 Trust boundaries

| Boundary | Crossing | Control |
|---|---|---|
| TB1 Internet → API | Tenant/reviewer requests | Identity Platform JWT validation; tenant from token only; role claims; request size limits |
| TB2 Platform → authority hosts | Outbound fetch | `SecureFetcher` only (§8.3); no caller-supplied URLs |
| TB3 Untrusted content → parsers | Source bytes | Hardened JSON/XML parsing, schema validation, size limits |
| TB4 Platform → model | Prompts with untrusted source text | Secretless typed tool gateway, safe-output layer, staged writes only (§9.4) |
| TB5 Pub/Sub → worker | Push delivery | OIDC token from dedicated push service account; worker accepts only that identity |
| TB6 Scheduler → API internal | Outbox drain | OIDC-authenticated; separate internal route; not exposed to tenant tokens |
| TB7 Tenant ↔ tenant | Shared database | RLS (FORCE) + repository filters + key design (§10.1) |
| TB8 Runtime → publication | Publish catalog/ruleset | Only `publisher` DB role; requires human `ReviewDecision(APPROVE)` from a different principal |

### 4.3 Deployment topology

| Runtime | GCP resource | Scaling | Service account |
|---|---|---|---|
| `comply-api` | Cloud Run service | min 0, max 4, concurrency 20 | `sa-comply-api` |
| `comply-scan-worker` | Cloud Run service (push target, no public ingress) | min 0, max 5, concurrency 5 (= 25) | `sa-comply-worker` |
| `comply-ingestion` | Cloud Run Job | 1 task, 3 retries, 30 min timeout | `sa-comply-ingestion` |
| Prototype | Render (unchanged) | — | — |

---

## 5. Clean Architecture and module map

### 5.1 Repository layout (DEC-PROTO)

```text
/ (root)                 prototype — pom.xml, src/, Dockerfile, render.yaml UNCHANGED
platform/
  pom.xml                parent reactor; Java 17; parent spring-boot-starter-parent 3.5.6 for
                         dependency/plugin management only (core declares no Spring dependency; Enforcer)
  comply-core/           pure domain + application use cases + ports (+ @Implements)
  comply-adapters/       Spring JDBC (JdbcClient)/Flyway, GCS, Pub/Sub, Vertex, authority HTTP clients, OTel
  comply-api/            REST, auth, publication, outbox drain — composition root
  comply-ingestion/      Cloud Run Job — composition root
  comply-scan-worker/    Pub/Sub push handler — composition root
  comply-traceability-check/  build-time traceability verification (§3.5), test scope only
  test-fixtures/         pinned NIST OSCAL + eCFR excerpts (US Government works)
  data-dictionary/       purpose-register.yaml (§7.1)
infra/terraform/         modules/ + env/dev + env/prod (no apply without approval)
docs/adr/  docs/runbooks/  docs/source/  docs/superpowers/{specs,plans}/
```

Module names and runtime boundaries follow source §6 (ARCH-03, ARCH-26); placing them
under `platform/` is the only deviation and is recorded in ADR-001.

### 5.2 Rings and dependency direction

| Ring | Module/package | May depend on |
|---|---|---|
| Domain | `comply-core` `..domain..` per bounded context | JDK only |
| Application | `comply-core` `..application..` use cases + ports | Domain |
| Interface adapters | `comply-adapters` | Core ports; Spring, Spring JDBC, GCP, HTTP libs (no JPA: explicit SQL keeps RLS, insert-only and CAS behaviour visible; ADR-002) |
| Composition roots | `comply-api`, `comply-ingestion`, `comply-scan-worker` | Core + adapters + Spring Boot |

`comply-core` bounded contexts: `catalog`, `rules`, `ingestion`, `review`, `tenancy`,
`scan`, `inference`, `audit`, `lifecycle`. Ports (outbound): `SourceFetcher`,
`RawArtifactStore`, `CatalogRepository`, `DraftRepository`, `RulesetRepository`,
`ContextRepository`, `ScanRepository`, `Outbox`, `CommandPublisher`, `ModelGateway`,
`ToolGateway`, `AuditLog`, `Clock`, `TenantContext`, `DerivedCopy`, `PolicyCatalog`.

### 5.3 Boundary enforcement

- ArchUnit (`ARCH01_ARCH06_coreHasNoFrameworkImports`, etc.): `comply-core` must not
  import `org.springframework..`, `jakarta.persistence..`, `com.google..`,
  `java.net.http..`, `io.opentelemetry..`, or `..adapters..`; domain must not depend
  on application.
- Maven Enforcer `bannedDependencies` on `comply-core` for the same groups.
- Runtimes may not depend on each other.
- Constructor injection only; field injection banned by ArchUnit (ARCH-24).

---

## 6. Domain model, invariants, state machines, versions

### 6.1 Type-level invariants

- Published types (`CatalogVersion`, `RulesetVersion`, `ApplicabilityRuleVersion`,
  `OperatingContextVersion`, `AssessmentScopeVersion`, `ScanResult`) are Java records
  without mutators; persistence of published tables is insert-only (DB grants + trigger
  rejecting `UPDATE`/`DELETE` except the lifecycle disposition role).
- `Scope` is a sealed interface: `SharedCatalog | Tenant(TenantId)` (INV-06). No nullable
  tenant field carries meaning.
- Distinct time types (DEC-TIME, INV-15). Source-derived times `SourceEffectiveTime`,
  `SourcePublishedTime` and `ObservedAt` are sealed `Known | Unknown`; system-stamped
  times `RetrievedAt`, `ProcessedAt`, `ReceivedAt`, `AcceptedAt`, `EvaluatedAt` come
  from the `Clock` port and are always known. No implicit conversion between them exists.
- Identifiers are typed (`TenantId`, `ScanId`, `ContentHash`, …); `ContentHash` is
  `sha256:` + 64 lowercase hex.

### 6.2 Core records (REC-01)

All records required by the prompt exist: SourceDefinition (config, §8.1),
SourceCheck, RawArtifact, RetrievalManifest, NormalizationRun, Authority, Instrument,
AuthorityDocumentVersion, Requirement, Control, Definition, EvidenceLocator,
ApplicabilityRuleDraft, ApplicabilityRuleVersion, CatalogVersion, RulesetVersion,
Tenant, OrganizationRef, OperatingContextVersion, FactAssertion, FactDefinition,
AssessmentScopeVersion, Scan, ScanStageAttempt, ApplicabilityResult, ScanResult,
OutboxEvent, AuditEvent, InferenceRun, AgentRun (optional), AgentToolInvocation
(optional), ReviewDecision. No `AgentReview` or `AgentArtifact` (DATA-17, DATA-18).

### 6.3 State machines

**Draft/publication** (`comply-core/review`):

```text
DRAFT_PARSED -> [DRAFT_AI_PROPOSED] -> VALIDATED -> HUMAN_APPROVED -> PUBLISHED -> SUPERSEDED | WITHDRAWN
any pre-publish state -> REJECTED
```

AI-originated transitions may only produce `DRAFT_AI_PROPOSED`. `HUMAN_APPROVED`
requires a `ReviewDecision(APPROVE)` by a human principal with `CATALOG_REVIEWER`;
`PUBLISHED` requires a different principal with `CATALOG_PUBLISHER`.

**Scan** (`comply-core/scan`):

```text
ACCEPTED -> QUEUED -> EVALUATING -> RETRIEVING_EVIDENCE -> [EXPLAINING] -> PERSISTING -> COMPLETED
non-terminal -> FAILED_RETRYABLE -> (resume) | FAILED_PERMANENT
non-terminal -> CANCEL_REQUESTED -> CANCELLED
ACCEPTED|QUEUED older than policy -> EXPIRED
```

Every transition is a compare-and-set on `(scan_id, version)`; illegal transitions
throw in the domain and are rejected by the database check.

Amended by DEC-EXPLAIN-ONDEMAND (2026-11-29): the scan path goes from `RETRIEVING_EVIDENCE` to
`PERSISTING`; `EXPLAINING` stays a valid state but is not entered in this release. Explanations
are requested on demand once a scan is `COMPLETED` and never change its state or result.

### 6.4 Predicate AST and evaluation (DEC-AST)

Rule body: versioned JSON (`schemaVersion: "predicate/1"`), closed operator set:

| Node | Semantics |
|---|---|
| `all[...]`, `any[...]`, `not(x)` | Kleene strong three-valued AND/OR/NOT |
| `fact.equals(factId, value)` | TRUE/FALSE when fact asserted; UNKNOWN when absent or asserted `UNKNOWN` |
| `fact.in(factId, [values])` | as above |
| `fact.exists(factId)` | TRUE if asserted with a value, FALSE if asserted absent, UNKNOWN if not asserted |
| `fact.atLeast(factId, n)` | numeric comparison; UNKNOWN when absent |
| `scope.includes(kind, ref)` | TRUE/FALSE from the assessment scope; never UNKNOWN |
| `exception(predicate)` | marks a sub-tree that, when TRUE, yields `EXEMPT` |

Amended by DEC-SCOPE-SEL: the node takes one regulation locator and tests it against the scope's regulation prefixes.

Every node carries `locator` (an `EvidenceLocator` id). Evaluation returns
`Kleene{TRUE,FALSE,UNKNOWN}` plus a trace tree: node, result, facts read, missing facts.

Result mapping (INV-09, SCAN-18):

| Condition | Result |
|---|---|
| Rule's subject excluded by scope | `OUT_OF_SCOPE` |
| TRUE and an `exception` sub-tree TRUE | `EXEMPT` |
| TRUE | `APPLICABLE` |
| FALSE | `NOT_APPLICABLE` |
| UNKNOWN and every missing fact is required by the deciding path | `REQUIRES_MORE_INFORMATION` |
| UNKNOWN otherwise (partial match) | `POTENTIALLY_APPLICABLE` |

Engine is pure Java in `comply-core/rules`, versioned (`engineVersion`), property-tested
(TEST-03). The JSON Schema for `predicate/1` is the schema AI proposals must satisfy.

### 6.5 Version semantics

- Normalization output key: `(contentHash, parserVersion, canonicalSchemaVersion)`.
- `CatalogVersion` id: `catalog_<yyyy_mm_dd>_<n>`; `RulesetVersion` binds exactly one
  catalog version.
- `current_published` pointer: single row, optimistic `version`, advanced only by the
  publish transaction.
- Scans pin: context, scope, catalog, ruleset, parser versions (via catalog), engine,
  prompt template and model (when explanation enabled) (INV-04).
- New parser/schema/engine versions write new outputs; history is never rewritten (INV-12).

---

## 7. Data purpose, lifecycle, and derived copies

### 7.1 Purpose register as checked data

`platform/data-dictionary/purpose-register.yaml` is authoritative for what may be
stored. Per **data class**: `consumers` (requirement IDs + named consumer), `owner`,
`systemOfRecord`, `classification` (`source|asserted|derived|operational`), `scope`
(`SHARED_CATALOG|TENANT`), `sensitivity`, `timeSemantics`, `lineage`,
`dispositionPolicyId`. Per **column**: `purpose` and `missing/unknown/notApplicable/stale`
semantics only; governance is inherited from the class (DATA-05).

Enforcement:

- `DATA02_DATA03_everyMigratedColumnIsRegistered` — boots Flyway on Testcontainers
  PostgreSQL, reads `information_schema`, fails on any unregistered table/column.
- `DATA21_OBS03_logAttributesAreAllowListed` — every structured-log key and event-schema
  field must be registered.

The MVP register seeds from source §5 "Purpose register for MVP data" verbatim, refined
per phase spec.

### 7.2 Authoritative state

| Authoritative | System of record |
|---|---|
| Source configuration | Git (`sources/*.yaml`), run records store its hash (DATA-06) |
| Raw artifacts + manifests | GCS, content-addressed, create-only |
| Source checks, normalization runs | Cloud SQL |
| Catalog/ruleset/rule versions | Cloud SQL, insert-only |
| Context/scope versions, fact assertions | Cloud SQL, tenant-owned, insert-only |
| Scans, applicability results, scan results | Cloud SQL, tenant-owned |
| Review decisions, audit events | Cloud SQL, append-only |

### 7.3 Derived copies

| Derived copy | Rebuilt from | `invalidate` / `purge(tenant)` |
|---|---|---|
| Normalization reuse key | Raw artifact + parser | invalidate on parser bump (new key) |
| Evidence bundle cache | Catalog version + ordered rule IDs (DEC-LOCALE) | invalidate on withdrawal |
| Scan idempotency/fingerprint index | Scan rows | purge(tenant) |
| Explanation cache | Result hash + evidence hash + prompt/model versions | purge(tenant) |
| `current_published` pointer | Latest publication audit event | reconcilable |
| Logs/traces/metrics | Runtime | short retention; opaque refs only |

Every derived store implements the `DerivedCopy` port (`rebuild(fromVersion)`,
`invalidate(key)`, `purge(tenantId)`) and registers in `DerivedCopyRegistry`. Phase 4
correction/deletion orchestration walks the registry; a store not registered fails
`DATA25_everyDerivedStoreIsRegistered`.

### 7.4 Disposition

Policies are identifiers (`POL-REG-EVIDENCE`, `POL-TENANT-RESULT`,
`POL-OPS-ATTEMPT`, `POL-OUTBOX`, `POL-AUDIT`, `POL-TELEMETRY`); durations come from
configuration supplied by product/legal owners — **no retention durations are coded**
(DATA-27). Legal hold blocks disposition without mutating the record. Deletion leaves
a minimal tombstone (`class, id, policyId, disposedAt, actor`) with no content
(DATA-28). Backup expiry is reported as the final step of deletion completion (DATA-26).

### 7.5 Deliberately not collected (DATA-30..DATA-35, DATA-44)

Analyst location, inferred region, device location, IP-derived jurisdiction; arbitrary
organization documents; hidden model reasoning; full prompts/responses in logs;
uncalibrated confidence scores; embeddings/vector indexes; warehouse/analytics copies.
A new fact field is admitted only when a published rule's `FactDefinition` or a named
use case requires it.

---

## 8. Regulatory ingestion

### 8.1 Source registry

Reviewed YAML at `platform/comply-ingestion/src/main/resources/sources/*.yaml`, loaded
at start and hashed (SHA-256 over canonical YAML). Each run records the registry hash.
There is no editable database copy (DEC-REGISTRY resolves ING-01 vs DATA-06).

| sourceId | Host / path prefix | Format | Parser |
|---|---|---|---|
| `nist-sp-800-53-r5-oscal` | `raw.githubusercontent.com` `/usnistgov/oscal-content/` at a pinned release tag | OSCAL JSON | `nist-oscal` |
| `ecfr-title45-hipaa` | `www.ecfr.gov` `/api/versioner/v1/` restricted to Title 45 Parts 160, 162, 164 | eCFR XML + versions JSON | `hipaa-ecfr` |

eCFR change detection: query the versions endpoint for the latest amendment date;
fetch full content only when the date is new or the content hash differs.

### 8.2 Job flow

Per due source, inside the Cloud Run Job:

1. `pg_try_advisory_lock(hash(sourceId, scheduledDate))`; lock not acquired ⇒ no-op (REL-01).
2. `SecureFetcher.fetch(source)` with conditional headers.
3. Stream through SHA-256.
4. `304` or same hash ⇒ `SourceCheck(UNCHANGED)`.
5. Changed ⇒ write `{authority}/{sourceId}/{sha256}/artifact` and `/manifest.json` with
   `ifGenerationMatch=0` (an existing object with the same hash is success) ⇒
   `SourceCheck(CHANGED_STORED)`.
6. Normalize, keyed by `(contentHash, parserVersion, canonicalSchemaVersion)`; existing
   key ⇒ reuse.
7. Failures ⇒ `SourceCheck(FAILED, classifiedReason)`; job exits 0 only when every due
   source reached a terminal recorded outcome (DEC-ACK).

### 8.3 `SecureFetcher` — the only outbound HTTP path

- Static allow-list of scheme (`https`), host, port (`443`), path prefix; checked
  before the request and after every redirect (max 3).
- Resolve DNS; reject private, loopback, link-local, CGNAT, reserved, multicast and
  metadata (`169.254.169.254`, `fd00:ec2::254`, `metadata.google.internal`) addresses;
  connect to the validated IP (no re-resolution).
- No credential or cookie forwarding; descriptive `User-Agent`
  (`ComplyIngestion/<version> (+repo URL)` — no personal contact data).
- Limits: connect 10 s, read 60 s, total 5 min, 50 MB compressed, 200 MB decompressed,
  MIME allow-list per source.
- Per-host token bucket (`maxRequestsPerMinute` from config); honor `Retry-After`;
  exponential backoff with full jitter on classified transient failures only
  (connect/timeouts, 429, 502/503/504).
- ArchUnit: no other class in the platform may use an HTTP client for external hosts.
- No link discovery: the fetcher retrieves only configured source URIs and never
  parses responses for links to follow. Open-web crawling is FUT-04 (DEC-CRAWL-SCOPE).

### 8.4 Normalizers

- `NistOscalNormalizer`: validate against the pinned OSCAL 1.1.x JSON schema; preserve
  control IDs, parameters, parts (as a tree), related-control links, source metadata.
- `HipaaEcfrNormalizer`: StAX with `SUPPORT_DTD=false`, `IS_SUPPORTING_EXTERNAL_ENTITIES=false`,
  entity expansion disabled; preserve Title/Part/Subpart/Section/paragraph locators;
  classify each unit as `DEFINITION|APPLICABILITY|REQUIREMENT|EXCEPTION|NOTE`; record the
  eCFR as-of date; label output as an editorial compilation, not the official legal edition.
- Byte parsing lives in adapters; the record-building logic is pure core.
- Output validated against canonical JSON Schemas; golden-file tests on pinned
  fixtures; any validation failure blocks the draft (no partial drafts).

---

## 9. Review, publication, and the AI boundary

### 9.1 Deterministic validation (`VALIDATED`)

Schema valid; every locator exists in the referenced normalized version; predicate AST
type-checks; every referenced fact has a registered `FactDefinition`; no conflict with
the current catalog (duplicate citation, contradictory rule for same unit).

### 9.2 Admin APIs

`POST /v1/admin/catalog-drafts/{draftId}/validate|approve|publish`, plus
`POST /v1/admin/catalog-drafts/{draftId}/reject`. Separation of duties: the approving
principal cannot publish the same draft (`403`).

### 9.3 Atomic publication

One `SERIALIZABLE` transaction under the `publisher` DB role: re-verify draft and
evidence → insert `CatalogVersion` + `RulesetVersion` + rule versions → insert
`AuditEvent` → compare-and-set `current_published` → commit. Conflict ⇒ `409`, nothing
partially published. Response `200` with `acknowledgment: PUBLISHED_COMMITTED`.

### 9.4 Agent stages (Phase 3, feature flag `comply.ai.proposals.enabled=false` by default)

A deterministic Java state machine invokes stages via `ModelGateway`; no model routes.

| Stage | Input | Output | Cannot |
|---|---|---|---|
| `ChangeImpact` | old/new normalized unit + locators | editorial/substantive, affected rules/cohorts | alter records, publish, trigger rescans |
| `RuleProposal` | one unit + definitions + nearby exceptions | `predicate/1` AST, required facts, ambiguities, per-field confidence, locators | read tenant data, call write APIs |
| `RuleVerifier` | proposal + evidence (no proposer narrative) | structured pass/fail findings | rewrite a failure into a pass |

- Max one corrective revision, then human queue (ARCH-15).
- Tool gateway (secretless): `read_normalized_record`, `read_evidence_excerpt`,
  `read_defined_terms`, `search_published_catalog`, `stage_rule_proposal`.
- Safe-output layer before staging: schema, operation allow-list, citation existence,
  size/count limits, URL/secret-leak scan, permitted state transition.
- Fail closed: invalid output, disagreement, insufficient evidence ⇒ human review.
- Budgets per stage: max input tokens, output tokens, timeout, cost; exceeded ⇒ fail closed.
- No publish path from AI: ArchUnit asserts no dependency path from `ModelGateway`
  callers to the publish use case; adversarial tests attempt it (AGT-32).
- `InferenceRun` stores metadata only (model, prompt-template version, input/output
  hashes, schema version, validation result, tokens, latency, cost).
- Source text is untrusted; prompt-injection fixtures are part of `EVAL-11`.

### 9.5 Explanation (Phase 4, flag `comply.ai.explanations.enabled=false`)

Input: immutable result, trace, evidence bundle only. Output stored separately keyed
by `(resultHash, evidenceHash, promptVersion, modelId)`. Test proves `ScanResult` hash
unchanged after explanation (INV-10).

---

## 10. Tenancy, operating context, and scope

### 10.1 Tenant isolation

- Identity Platform JWT (signature, issuer, audience, expiry); `tenantId` from the
  `firebase.tenant` field only; any `tenantId` in a request body ⇒ `400` (DEC-IDP).
- Per-transaction `SET LOCAL app.tenant_id`; RLS `ENABLE` + `FORCE` on every tenant
  table; policies compare to `current_setting('app.tenant_id', true)`, which is NULL when
  unset ⇒ zero rows (fail closed).
- `tenant_id` leads every tenant-owned PK/UK/FK.
- Repositories also filter by tenant explicitly (defense in depth).
- DB roles: `api_rw`, `worker_rw`, `ingestion_rw`, `publisher`, `migrator`. Runtime
  roles cannot write published catalog tables except `publisher`.
- GCS tenant artifacts (Phase 4+, only if approved) under opaque tenant prefixes.
- Local/test: `TestTenantAuthenticator` active only under the `test` profile; the
  production profile fails to start if it is on the classpath with `prod` active.

### 10.2 Operating context and scope APIs

- `POST /v1/operating-contexts` → immutable `OperatingContextVersion` of `FactAssertion`s:
  `factDefinitionId` (must be referenced by a published rule or named use case), subject,
  value or explicit `UNKNOWN`, source, method, `observedAt`, `receivedAt`,
  verification status, verifier, evidence reference (no evidence body).
- `POST /v1/assessment-scopes` → immutable `AssessmentScopeVersion` referencing an
  operating-context version; included/excluded entities, systems, datasets, processes,
  locations with reasons.
- Changes create new versions; `GET` by id; no `PUT`/`PATCH`.
- Late-arriving assertions (`observedAt` < `receivedAt` beyond threshold) are flagged
  `late=true`; reports state which time they group by (DEC-TIME).

---

## 11. Scan API, acknowledgments, events, Pub/Sub topology

### 11.1 Endpoints

| Method/path | Behavior |
|---|---|
| `POST /v1/scans` (requires `Idempotency-Key`) | 202 + `Location`, body `{scanId, status, catalogVersion, rulesetVersion, estimatedCompletionSeconds, acknowledgment}` |
| `GET /v1/scans/{scanId}` | status, pinned versions, current published ruleset (derived on read, see FUT-01) |
| `GET /v1/scans/{scanId}/result` | 200 result when `COMPLETED`; `409` otherwise |
| `POST /v1/scans/{scanId}/cancel` | 202; sets `CANCEL_REQUESTED` if non-terminal |
| `POST /v1/admin/scans/{scanId}/replay` | operator; re-enqueue via outbox (audited) |

### 11.2 Acknowledgment contract (DEC-ACK)

| Acknowledgment | `acknowledgment` value | Promises | Does not promise |
|---|---|---|---|
| `POST /v1/scans` → 202 `ACCEPTED` | `DURABLY_ACCEPTED` | Scan row + outbox row committed | Published, started, finished |
| Outbox row `published_at` set | — (internal) | Pub/Sub publish future resolved | Delivered to worker |
| Worker 2xx to push | — (internal) | Stage transition committed, or delivery recognized as duplicate/stale | Scan finished (unless `COMPLETED`) |
| `GET` status `COMPLETED` | `RESULT_PERSISTED` | Result immutable and reproducible | — |
| Ingestion job exit 0 | — | Every due source has a terminal recorded `SourceCheck` | Draft normalized (own run status) |
| Publish → 200 | `PUBLISHED_COMMITTED` | Versions + audit + pointer committed atomically | — |

OpenAPI documents each value.

### 11.3 Acceptance transaction

1. Authenticate; tenant from token.
2. Verify tenant owns context and scope versions.
3. Read `current_published` (catalog, ruleset).
4. Fingerprint = SHA-256(tenant ‖ canonical context hash ‖ scope hash ‖ canonical options ‖ catalog ‖ ruleset).
5. Idempotency: same key + same request hash ⇒ return original (200 with original body);
   same key + different body ⇒ `422`; same fingerprint with non-failed scan ⇒ return it
   (`deduplicated: true`). Keys retained per `POL-OPS-ATTEMPT`.
6. Admission: active scans per tenant ≤ 2, global ≤ 25 (counted in DB, row lock on a
   counter row); else `429` + `Retry-After`.
7. Insert `Scan(ACCEPTED)` + `OutboxEvent(ScanRequested v1)`; commit.
8. Fast path publish (below); return 202.

### 11.4 Pub/Sub topology (DEC-RELAY)

- **Publisher (only one):** the scan-command outbox relay in `comply-api`.
  - Fast path: after commit, publish within the same request, set `published_at`. A
    publish failure does not change the 202.
  - Recovery path: Cloud Scheduler → `POST /internal/outbox/drain` every minute
    (OIDC-authenticated); republishes rows unpublished > 30 s using `FOR UPDATE SKIP LOCKED`.
  - Worst-case enqueue delay ≈ 90 s only when the fast path fails; alert on oldest
    unpublished outbox age > 2 min.
- **Topic:** `comply-scan-commands`; message `ScanRequested v1` = `{scanId, tenantRef,
  fingerprint, schemaVersion}` — IDs only, no company data.
- **Subscriber (only one):** `comply-scan-worker` via push subscription
  `comply-scan-commands-worker`; OIDC push SA; ack deadline 60 s; retry backoff 10–600 s;
  `maxDeliveryAttempts=5`.
- **DLQ:** `comply-scan-commands-dlq` with pull subscription `comply-scan-commands-dlq-ops`;
  no automated consumer; alert on any message; replay only via the admin replay command
  through the outbox.
- **Not on Pub/Sub in the MVP:** ingestion (Scheduler → Job directly), publication events
  (no consumer; see FUT-01).

### 11.5 Worker

On delivery: load scan; if terminal or stale ⇒ 2xx; if `CANCEL_REQUESTED` ⇒ `CANCELLED`, 2xx;
otherwise CAS to next stage, execute, commit, continue. Cancellation checked at every stage
boundary. Evaluation yields per-rule `ApplicabilityResult` (enum, trace, matched/unmatched
predicates, facts used, missing facts, locators, rule + ruleset version, engine version,
`evaluatedAt`, human-review status where applicable). `ScanResult` written once with a
content hash. Transient failure ⇒ `FAILED_RETRYABLE` + non-2xx (Pub/Sub retries);
permanent ⇒ `FAILED_PERMANENT` + 2xx.

### 11.6 Event/schema compatibility

`ScanRequested` is versioned (`schemaVersion`); consumers ignore unknown fields but an
unknown **major** version is rejected to DLQ, never interpreted (DATA-38). Compatibility
tests run producer N against consumer N-1 and N+1 fixtures.

---

## 12. Security and threat model

| Threat (STRIDE) | Vector | Mitigation | IDs |
|---|---|---|---|
| Spoofing | Forged tenant in body | Tenant only from verified JWT | SEC-01, INV-07 |
| Spoofing | Forged Pub/Sub push | OIDC push SA verification | TB5 |
| Tampering | Rewriting published rules | Insert-only tables, `publisher` role, triggers | INV-01 |
| Tampering | AI publishing rules | Staged proposals, human approval, no code path | NORM-12, AGT-32 |
| Repudiation | Unattributed approvals | Append-only `ReviewDecision` + `AuditEvent` | OBS-25 |
| Info disclosure | Cross-tenant reads | RLS FORCE + filters + key design + tests | SEC-01..SEC-08 |
| Info disclosure | Secrets in repo | gitleaks in CI; credential removed | SEC-18, SEC-19 |
| Info disclosure | SSRF to metadata server | `SecureFetcher` only, IP pinning, allow-list | SEC-09..SEC-17 |
| DoS | Decompression bomb / huge doc | Byte limits, streaming, timeouts | SEC-15 |
| DoS | XML entity expansion | Hardened StAX | SEC-17, NORM-07 |
| DoS | Scan floods | Admission control 2/25, `429` | REL-11 |
| Elevation | Prompt injection in source text | Secretless tools, safe-output layer, fail closed | ARCH-16..ARCH-18 |

Supply chain: gitleaks (full history), OWASP dependency-check, CycloneDX SBOM, images
pinned by digest and signed (cosign) in Artifact Registry; Workload Identity Federation
for GitHub Actions; separate least-privilege SAs (SEC-18..SEC-22).

Known accepted risk: prototype SSRF endpoint on Render (DEC-SSRF-RISK).

---

## 13. Reliability, caching, backpressure, recovery

- At-least-once everywhere; idempotency via unique constraints and stable keys
  (advisory lock + `SourceCheck` unique `(sourceId, scheduledDate)`; normalization key;
  outbox `event_id`; scan CAS).
- Retries only for classified transient errors; exponential backoff, full jitter, honor
  `Retry-After`.
- Caches (ING-16..ING-22), no Redis: HTTP revalidation; raw by SHA-256; normalization
  key; immutable published versions; evidence bundle by catalog version + ordered rule
  IDs (DEC-LOCALE: no locale in MVP); scan fingerprint; explanation by
  finding/evidence hashes + prompt/model versions.
- Backpressure: DB admission (2/tenant, 25 global); worker max instances × concurrency = 25.
- Connection budget: API 4 × 5 = 20; worker 5 × 4 = 20; ingestion 2 ⇒ 42 of the
  instance's 100; headroom for migrations/admin (GCP-13, REL-09).
- Recovery: Cloud SQL PITR; GCS versioning on raw bucket; derived copies rebuildable;
  DLQ replay through outbox. Initial objectives (to be confirmed at Phase 5): RPO ≤ 5 min,
  RTO ≤ 4 h (DATA-43).

---

## 14. Observability, SLOs, capacity, cost

- OpenTelemetry via the Micrometer Tracing OTel bridge (OTLP export to Cloud Trace/Monitoring
  configured at deployment); JSON logs on stdout with correlation fields:
  `trace_id, tenant_ref, scan_id, source_id, retrieval_id, artifact_hash, catalog_version,
  ruleset_version, context_version, scope_version, parser_version, engine_version,
  prompt_version, model_id`. `tenant_ref` is an opaque HMAC of the tenant id.
- Metrics OBS-04..OBS-16 and alerts OBS-17..OBS-24 exactly as the source lists, plus
  `outbox_oldest_unpublished_age > 2 min` (DEC-RELAY). Dashboards and alerts in Terraform.
- Agent-stage telemetry OBS-26/OBS-27 (types, hashes, tool names, sanitized argument
  hashes, gate failures, verifier findings, iterations, overrides, tokens, cost).
- Log-attribute allow-list test enforces no raw tenant data, prompts, source bodies.
- SLOs (measured in Phase 5): API availability 99.9%; scan p50 < 10 s, p95 < 30 s; cached
  completed retrieval p95 < 1 s.
- Capacity: 10,000 scans/month ≈ 333/day ≈ 0.004/s average; 25 concurrent is the peak
  design point. Storage: NIST catalog ~10 MB JSON, eCFR Parts 160–164 ~2 MB XML per
  change; < 1 GB/year raw.
- Cost assumptions (to measure, not claim): Cloud SQL `db-custom-1-3840` dominant fixed
  cost; Cloud Run scale-to-zero; Vertex cost per scan only when explanations enabled;
  per-scan cost metric computed from tokens + runtime seconds.

---

## 15. Infrastructure, CI/CD, testing, rollout, runbooks

### 15.1 Terraform (`infra/terraform/`, no apply without approval — PRE-05)

Modules: `project-services`, `iam` (per-runtime SAs), `cloudsql` (PostgreSQL 16 Enterprise,
`db-custom-1-3840`, PITR, private IP + Cloud SQL connector), `gcs-raw` (uniform access,
versioning, public access prevention), `pubsub` (topic, push sub, DLQ topic + pull sub),
`cloudrun` (2 services + 1 job), `scheduler` (daily ingestion, minutely outbox drain),
`secrets`, `artifact-registry`, `identity-platform`, `wif-github`, `monitoring`
(dashboards, alerts). Stacks: `env/dev`, `env/prod`. Validated in CI with
`terraform fmt -check`, `validate`, and `tflint`; `plan` only with approved credentials.

### 15.2 Testing strategy

Full source §15 pyramid (TEST-01..TEST-16, EVAL-01..EVAL-15) with:

- Testcontainers PostgreSQL 16 for integration; WireMock for NIST/eCFR upstreams; no
  live authority calls in tests (PRE-06, TEST-16).
- In-memory `RawArtifactStore`/`CommandPublisher` fakes **plus** shared port contract
  tests executed against both fakes and real adapters (GCS/Pub/Sub emulators).
- jqwik property tests for Kleene evaluation and fingerprint stability.
- k6 load tests at 1/10/25 concurrency (Phase 5).
- AI evaluations as a separate tagged suite (`-Dgroups=EVAL`), not in the PR gate.
- Every test follows §3.3; `TraceabilityIT` produces the matrix.

### 15.3 CI

- Existing prototype job: unchanged.
- New `platform` job: `mvn -B -f platform/pom.xml verify -Dcomply.phase=<current>`,
  gitleaks (full history), OWASP dependency-check, CycloneDX SBOM, Terraform static
  checks, upload `matrix.md`/`matrix.json`.

### 15.4 Rollout and migrations

Phase-gated delivery (§15.6; header table Methodology). Flyway expand/contract migrations, backward
compatible across one release, each with a rehearsed rollback script. Release metadata
binds image digest + schema, parser, engine, ruleset, prompt and model versions.
`ddl-auto=validate` outside tests.

### 15.5 Runbooks (`docs/runbooks/`)

Source freshness failure; DLQ inspection and replay; publication rollback (withdraw
version, repoint `current_published` via audited admin command); restore/rebuild of
derived data; secret rotation; tenant correction/deletion with legal hold.

### 15.6 Phase map

| Phase | Scope | Gate |
|---|---|---|
| P0 | Discovery artifacts (largely satisfied by this spec) | Phase 0 approval |
| P1 | Credential removal + gitleaks; `platform/` reactor; ArchUnit/Enforcer; Flyway/Testcontainers; tenant/outbox/audit tables, source/catalog/scan typed IDs and ports (their tables arrive with the consuming phase, DATA-03); auth interfaces + test impl; OTel conventions; purpose register + lifecycle interfaces; traceability check; Terraform baseline; CI | Phase 1 approval |
| P2a | Source registry, `SecureFetcher`, GCS store, checks/manifests, job + scheduler Terraform, freshness metrics and alerts, runbook (DEC-P2-SPLIT) | Phase 2a approval |
| P2b | NIST then HIPAA normalizers, canonical schemas, golden tests, drafts, normalization reuse keys (DEC-P2-SPLIT) | Phase 2b approval |
| P3a | Deterministic validation, review/approve/reject/publish admin APIs, SoD, atomic publication, audit, OpenAPI contract tests (DEC-P3-SPLIT) | Phase 3a approval |
| P3b | Agent stages behind `comply.ai.proposals.enabled=false`, safe-output, adversarial tests, evaluations (DEC-P3-SPLIT) | Phase 3b approval |
| P4a | Scan path: context, scope, evaluator, acceptance, outbox, worker, evidence (81 rows) (DEC-P4-SPLIT) | Phase 4a approval |
| P4b | Explanations, disposition and retention (20 rows) (DEC-P4-SPLIT, DEC-EXPLAIN-ONDEMAND, DEC-THINKING-TOKENS, DEC-DISPOSER-ROLE) | Phase 4b approval |
| P5a | Per-scan measurement and cost, log-metric alerts and dashboard, trace correlation, local load harness, derived-state check, purpose audit, image signing, migration-rollback and DLQ-replay rehearsals, README truth labels | P5a gate (PROC-08) |
| P5b | Availability, the envelope on deployed infrastructure, point-in-time restore, mixed-version rollout and restore/replay on a deployed stack | Launch approval |

---

## 16. Decision log and ADR index

| ID | Date | Decision | Supersedes / notes |
|---|---|---|---|
| DEC-CRED | 2026-11-07 | Phase 1 deletes the plaintext credential from `.github/copilot-instructions.md` and adds gitleaks to CI. Human rotates the credential and decides separately on history purge (force push + collaborator coordination). | Implements CUR-01, SEC-18 |
| DEC-SPEC | 2026-11-07 | Umbrella spec + short per-phase specs. | — |
| DEC-PROTO | 2026-11-07 | Prototype on Render is not affected: platform lives in `platform/` with its own reactor; root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` unchanged. Organization is a new platform concept, not a migration of `Company`. | Supersedes the earlier "keep /companies, drop demos" answer. CUR-03/CUR-04 deferred. |
| DEC-SSRF-RISK | 2026-11-07 | Prototype SSRF endpoint stays live on Render; risk documented and owned by the human; platform never reuses that code. | CUR-02 satisfied for the platform only |
| DEC-IDP | 2026-11-07 | Production auth targets GCP Identity Platform (multi-tenant, tenant claim → `tenantId`). | ADR-004 |
| DEC-AST | 2026-11-07 | Custom typed JSON predicate AST, Kleene three-valued logic, pure Java in core. CEL and Drools rejected. | ADR-005 |
| DEC-P4-SPLIT | 2026-11-28 | Phase 4 is delivered as P4a (scan path, 81 rows) then P4b (explanations, disposition, 20 rows); P4 is no longer a valid phase label. | 15.6, 16 |
| DEC-RELAY-ROLE | 2026-11-28 | A dedicated NOLOGIN outbox_relay role with role-scoped SELECT and UPDATE(published_at) policies on outbox_event drains every tenant's outbox; it can read and write nothing else. | 11.4 |
| DEC-SCOPE-SEL | 2026-11-28 | scope.includes(L) is TRUE when L is under an included regulation prefix and under no excluded prefix (boundary characters : . / - ( or a prefix ending in one); scope items (entities, systems, datasets, processes, locations) are recorded and pinned but do not change applicability in P4a. | 6.4 |
| DEC-EXPLAIN-ONDEMAND | 2026-11-29 | Explanations are produced on demand by POST /v1/scans/{scanId}/explanation after a scan is COMPLETED, cached per (scanId, resultHash, evidenceHash, promptVersion, modelId) and stored in scan_explanation; EXPLAINING is not entered by the scan path in this release. | 6.3, 9.5 |
| DEC-THINKING-TOKENS | 2026-11-29 | Model thinking tokens count as output tokens in every output-token budget and every cost calculation, for the agents and for explanations; VertexModelGateway reads usageMetadata.thoughtsTokenCount (absent means 0). | 9 |
| DEC-DISPOSER-ROLE | 2026-11-29 | A dedicated NOLOGIN data_disposer role on its own pool runs retention, legal holds and tenant deletion tenant by tenant under tenant_isolation; its only cross-tenant read is the role-scoped disposer_read policy on tenant; it may delete only the tables the P4b spec §5.4 and §5.6 name; audit tables stay append-only for it. | 11.4, 12 |
| DEC-P5-SPLIT | 2026-11-29 | Phase 5 is split. P5a holds the rows provable on one machine with no cloud access; P5b holds NFR-01, AC-16, DATA-43 and AC-14, which need a deployed stack and run after the DEC-CRED rotation. Launch approval (PROC-09) follows P5b. | 15.6, 16 |
| DEC-LOAD-HARNESS | 2026-11-29 | A Java load harness against the Testcontainers stack (real PostgreSQL, API and worker in-process, model stubbed) replaces k6. It writes a committed report; a tagged test checks the report in every build. Amends 15.2. | 14, 15.2 |
| DEC-LOG-METRICS | 2026-11-29 | With no OTLP metrics pipeline, alerts are built on log-based metrics from structured events. Micrometer meters stay for local use and future export. | 14 |
| DEC-RGW-ORDER | 2026-12-05 | RGW-1..RGW-5 rank after P5a and before P5b, so each RGW gate runs while NFR-01 (P5b) stays planned. Amends RGW spec §3. | 16, RGW |
| DEC-TRACE | 2026-11-07 | Requirement IDs; tests named and tagged by ID; `@Implements` in code; build-enforced traceability matrix; source document pinned in `docs/source/`. | §3 |
| DEC-ACK | 2026-11-07 | Every acknowledgment names the exact promise it makes (§11.2). | — |
| DEC-TIME | 2026-11-07 | Event/observed time and ingestion/received time kept separately everywhere data can arrive late; reports state their grouping time. | — |
| DEC-RELAY | 2026-11-07 | Outbox relay = in-request fast path + Scheduler-driven drain endpoint (not an in-process `@Scheduled` poller, which Cloud Run CPU throttling makes unreliable). | Corrects earlier Section 6 proposal |
| DEC-RESCAN | 2026-11-07 | Change-impact rescans and stale-result notification are not in the MVP; recorded as FUT-01. | — |
| DEC-REGISTRY | 2026-11-07 | Source configuration in Git is authoritative; DB stores only run state + registry hash. | Resolves ING-01 vs DATA-06 |
| DEC-LOCALE | 2026-11-07 | Evidence-bundle key is catalog version + ordered rule IDs; locale omitted until a second locale exists. | Resolves ING-20 (source §8) vs prompt CACHING KEYS |
| DEC-COMMIT | 2026-11-07 | No commits unless the human explicitly asks; commits never include co-author/"Generated with" trailers. | Prompt working rules override the brainstorming skill's commit step |
| DEC-CRAWL-SCOPE | 2026-11-07 | The crawler retrieves only allow-listed authority sources over the public internet; it does not crawl the open web or discover links. Open-web crawling is recorded as FUT-04 with its required design work (link discovery, robots.txt, licensing, expanded attack surface). | Confirms NG-01, NG-02, SEC-09 |
| DEC-PLAN-FIXES | 2026-11-07 | Plan-time corrections: Spring JDBC `JdbcClient` instead of JPA (explicit SQL for RLS, insert-only, CAS); `Unknown` variants only on source-derived times; enforcement class is `TraceabilityIT` (Failsafe); XML `implements` comments; plan-coverage check; Micrometer OTel bridge; P1 creates only tables with P1 consumers. | Recorded at Gate B |
| DEC-P2-SPLIT | 2026-11-22 | Phase 2 is delivered as two gated slices: P2a (fetch and store) then P2b (normalize). Each register row names its slice; per-slice specs under `docs/superpowers/specs/`. Phase order P0 < P1 (P1+) < P2a < P2b < P3 < P4 < P5. | Human decision; refines §15.6 |
| DEC-P3-SPLIT | 2026-11-25 | Phase 3 is delivered as two gated slices: P3a (deterministic review and publication) then P3b (agent stages behind `comply.ai.proposals.enabled=false`). Each register row names its slice; per-slice specs under `docs/superpowers/specs/`. Phase order P0 < P1 (P1+) < P2a < P2b < P3a < P3b < P4 < P5. | Human decision; refines §15.6; FR-13: P3a delivers the administrative publication API; status, result and cancellation arrive with P4, whose spec names FR-13 again |

ADRs to write in Phase 1 (`docs/adr/`), each with options and the simplest recommended choice:

| ADR | Title |
|---|---|
| ADR-001 | Side-by-side `platform/` reactor next to the untouched prototype |
| ADR-002 | Two-module core/adapters split (no separate persistence/AI/observability modules) |
| ADR-003 | PostgreSQL RLS + application tenant filters |
| ADR-004 | GCP Identity Platform for authentication |
| ADR-005 | Custom predicate AST with Kleene logic |
| ADR-006 | Transactional outbox with fast path + scheduled drain |
| ADR-007 | No Redis, vector DB, GKE, workflow engine, or agent framework in the MVP |
| ADR-008 | Content-addressed create-only GCS raw store |
| ADR-009 | Deterministic workflow with bounded agent stages (no ADK in MVP) |
| ADR-010 | Twelve-factor alignment record (TF-01..TF-12) |
| ADR-011 | Cloud SQL sizing and connection budget (no managed pooling) |
| ADR-012 | Angular single-page app for the operator workbench |
| ADR-013 | Separate Cloud Run service for the web app |

---

## 17. Future capabilities (out of MVP scope)

### FUT-01 — Change-impact rescans and stale-result notification

**Status:** Future capability (deferred by DEC-RESCAN, 2026-11-07). Not in MVP.

**Capability:** When a new catalog/ruleset version is published, identify tenant
scans whose pinned ruleset is superseded and whose affected rules (from the
ChangeImpact review package) intersect their results; then notify the tenant
and/or enqueue a rescan pinned to the new versions.

**MVP behavior instead:**
- Published results remain immutable and reproducible against their pinned versions.
- New scans automatically pin the current published versions; the fingerprint
  includes rulesetVersion, so they do not deduplicate to older results.
- `GET /v1/scans/{id}` returns pinned and current rulesetVersion (derived on read)
  so clients can detect staleness.
- ChangeImpactAgent (Phase 3) only proposes affected rules/cohorts for human
  review; it cannot trigger rescans (source §9; AGT-13).

**Prerequisites when adopted (via ADR):**
- `CatalogPublished v1` event on a new Pub/Sub topic — its first consumer, which
  satisfies the data-purpose gate.
- A tenant notification channel and opt-in policy.
- Rescan admission that respects per-tenant (2) and global (25) concurrency
  limits so a publication cannot cause a rescan storm.
- Traceability: new requirement IDs FUT-01.x added to the register as PLANNED.

### FUT-02 — HHS guidance records

Distinct, non-normative guidance record type (ING-03). Deferred: no MVP consumer.

### FUT-03 — Google ADK / Agent Platform

Evaluate only after the vertical slice proves a need (AGT-31).

### FUT-04 — Open public-web crawling (link discovery beyond allow-listed sources)

**Status:** Future capability (deferred by DEC-CRAWL-SCOPE, 2026-11-07). Not in MVP.
Adopting it reverses source non-goals NG-01 and NG-02 and security requirement SEC-09,
so it requires a new decision (ADR) and its own design spec. It is never enabled
by configuration alone.

**Capability:** Discover and retrieve regulatory material beyond the reviewed
source registry by following links from seed pages across the public web.

**MVP behavior instead:**
- Retrieval is limited to the two reviewed sources in §8.1 (NIST OSCAL on
  `raw.githubusercontent.com`, eCFR Versioner API on `www.ecfr.gov`).
- No link following or page discovery; redirects allowed only within the same
  allow-listed host/path, max 3 (§8.3).
- New sources are added only by reviewed changes to `sources/*.yaml` (SEC-10).
- `SecureFetcher` is the only outbound HTTP path and rejects non-allow-listed hosts.

**Design work required before adoption:**

1. *Decision and scope*
   - ADR superseding DEC-CRAWL-SCOPE and recording the change to NG-01, NG-02, SEC-09.
   - Named consumer and purpose for discovered content (data-purpose gate, §7.1).
   - Which authorities, document types, and domains are in scope. Discovered content
     enters as a non-normative candidate record type; it never becomes normative
     catalog content without the existing human review and publication (§9).
2. *Link discovery*
   - Seed lists, domain/path allow-list per authority, maximum depth, and page budget
     per run.
   - URL canonicalization, deduplication by URL and content hash, and loop/trap
     detection (calendars, session IDs, infinite query permutations).
   - Sitemap use where published; change detection with conditional requests.
   - Crawl frontier stored durably with checkpointing; at-least-once semantics and
     idempotent page processing (§13).
3. *robots.txt and politeness*
   - Fetch and cache robots.txt per host (RFC 9309); honor disallow rules and
     crawl-delay; treat an unreachable robots.txt per RFC 9309 rules.
   - Per-host concurrency of 1 by default, token-bucket rate limits, `Retry-After`,
     back-off on 429/503, identifying User-Agent with a contact URL (no personal data).
   - Respect `noindex`/`nofollow` meta and `X-Robots-Tag` headers.
4. *Licensing and terms*
   - Per-domain licensing/terms-of-use review recorded in configuration before a
     domain is crawled; license-sensitive corpora (ISO, CIS, CSA) stay excluded (NG-04).
   - Store license/terms decision and attribution with each raw artifact manifest.
   - Copyright-safe handling: store only what the license permits; otherwise store
     locator and hash only.
5. *Expanded attack surface*
   - Threat model update (§12) for hostile and compromised sites: SSRF via discovered
     links and DNS rebinding, redirect chains, decompression bombs, parser exploits in
     HTML/PDF, malicious JavaScript (never executed, SEC-16), tarpits and slow-loris
     responses, content-type confusion, and SEO/poisoned pages.
   - Prompt-injection exposure grows because discovered text is untrusted and
     unreviewed; it must not reach agent stages (§9.4) except as quarantined,
     human-gated candidate content.
   - Crawler runs as a separate runtime and service account with egress-only network
     access, no database write access to catalog tables, and its own storage bucket.
   - HTML/PDF parsing in a sandboxed process with CPU, memory, and time limits.
   - Monitoring for crawl volume, error rates, blocked hosts, and cost; kill switch.
6. *Operations and cost*
   - Capacity and storage estimates, crawl budget, and cost ceiling per month.
   - Runbooks for takedown requests, robots.txt changes, and blocked-host handling.
7. *Traceability*
   - New requirement IDs FUT-04.x added to the register as PLANNED; tests named per §3.3.

---

## 18. Risks, open questions, out of scope

| Risk | Impact | Mitigation / owner |
|---|---|---|
| Credential in public history until purge | Credential reuse | Human rotates now; purge decision pending (DEC-CRED) |
| Prototype SSRF stays live on Render | SSRF via public free-tier service | Accepted by human (DEC-SSRF-RISK) |
| eCFR API shape or rate limits change | Ingestion failures | Contract tests on fixtures; freshness alerts; adapter isolation |
| Pressure to broaden crawling to the open web | Licensing exposure, SSRF and prompt-injection surface grow | Out of MVP (DEC-CRAWL-SCOPE); adoption only via ADR and FUT-04 design work |
| OSCAL schema version drift | Parser failures | Pinned tag + schema; parser version bump creates new outputs |
| Rule quality depends on human reviewers | Incorrect applicability | SoD, verifier stage, evaluation metrics, legal review before launch |
| Cloud SQL single-zone in dev | Availability | Prod uses HA config (decided at Phase 5 with cost data) |
| p95 < 30 s unmeasured | SLO miss | Phase 5 load tests before any claim |

Open questions (non-blocking for Gate A, resolved in phase specs):

1. GCP project IDs/billing account and region (default `us-central1`) — needed before any `terraform plan` (Phase 1).
2. Retention durations for each `POL-*` policy — product/legal input (Phase 4).
3. Initial `FactDefinition` catalogue for HIPAA covered-entity/business-associate predicates — reviewer input (Phase 3).

---

## Appendix A — Requirements register

Columns per §3.2. Verification: `T` test, `A:` ADR, `C` config check, `P` process.
Phase `P1+` = introduced in P1, re-verified wherever later phases touch it.

### A.1 Domain boundary (source §1)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| DOM-01 | P2b | Authority sources define requirements, controls, vocabulary, and applicability predicates. | 1.1, 8 | T | IMPLEMENTED |
| DOM-02 | P4a | The organization supplies verified operating-context facts and selects assessment scope. | 10.2 | T | IMPLEMENTED |
| DOM-03 | P4a | The deterministic rules engine joins those records. | 6.4 | T | IMPLEMENTED |
| DOM-04 | P3b | AI may propose extraction and explain completed results, but cannot publish rules or decide applicability autonomously. | 9.4, 9.5 | T | IMPLEMENTED |
| DOM-05 | P1+ | No analyst-location requirement exists. | 7.5 | T | IMPLEMENTED |

### A.2 Current-state findings (source §2)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| CUR-01 | P1 | Treat it as compromised until verified; rotate if real and remove it from current files and history. | 2, 16 | T | IMPLEMENTED |
| CUR-02 | P1 | the caller-controlled outbound URL endpoint is an SSRF hazard and must not be reused as a crawler. | 2, 8.3 | T | IMPLEMENTED |
| CUR-03 | — | The async batch path contains a Spring self-invocation problem. | 2 | — | DEFERRED(DEC-PROTO: prototype untouched) |
| CUR-04 | — | reconciliation uses the JVM common pool rather than the configured executor. | 2 | — | DEFERRED(DEC-PROTO: prototype untouched) |

### A.3 Functional requirements (source §3)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| FR-01 | P2a | Register approved sources, exact allowed hosts/paths, formats, cadence, ownership, licensing decision, and parser. | 8.1 | T | IMPLEMENTED |
| FR-02 | P2a | Check NIST and eCFR sources daily without downloading unchanged content unnecessarily. | 8.1, 8.2 | T | IMPLEMENTED |
| FR-03 | P2a | Store every changed source artifact and retrieval manifest immutably. | 8.2 | T | IMPLEMENTED |
| FR-04 | P2b | Normalize NIST and HIPAA through separate deterministic adapters. | 8.4 | T | IMPLEMENTED |
| FR-05 | P2b | Validate normalized records against canonical schemas. | 8.4 | T | IMPLEMENTED |
| FR-06 | P3b | Allow AI to propose applicability predicates and explanations using structured output. | 9.4, 9.5 | T | IMPLEMENTED |
| FR-07 | P3a | Require a human approval action before a draft catalog/ruleset becomes usable by production scans. | 9.2, 9.3 | T | IMPLEMENTED |
| FR-08 | P4a | Accept versioned operating-context and assessment-scope records. | 10.2 | T | IMPLEMENTED |
| FR-09 | P4a | Create asynchronous, idempotent scans with a durable `scanId`. | 11.3 | T | IMPLEMENTED |
| FR-10 | P4a | Pin each scan to immutable context, scope, catalog, ruleset, classifier, prompt, and model versions. | 6.5 | T | IMPLEMENTED |
| FR-11 | P4a | Evaluate applicability deterministically and preserve matched facts, missing facts, evidence, and rule traces. | 6.4, 11.5 | T | IMPLEMENTED |
| FR-12 | P1+ | Isolate tenants in every persistence, storage, authorization, logging, quota, and cache path. | 10.1 | T | IMPLEMENTED |
| FR-13 | P3a | Expose status, result, cancellation, and administrative publication APIs. | 9.2, 11.1 | T | IMPLEMENTED |
| FR-14 | P5a | Measure latency, failures, retries, freshness, model usage, and estimated cost per scan. | 14 | T | IMPLEMENTED |

### A.4 Non-functional targets (source header + §3)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| NFR-01 | P5b | API availability target: 99.9% after production readiness. | 14 | C | PLANNED |
| NFR-02 | P5a | Normal scan p50 below 10 seconds and p95 below 30 seconds. | 14 | T | IMPLEMENTED |
| NFR-03 | P5a | Cached identical completed scan retrieval below 1 second p95. | 14 | T | IMPLEMENTED |
| NFR-04 | P4a | At-least-once delivery with idempotent handlers. | 11.4, 13 | T | IMPLEMENTED |
| NFR-05 | P4a | No accepted scan is lost after the API returns `202 Accepted`. | 11.2, 11.3 | T | IMPLEMENTED |
| NFR-06 | P4a | Historical results remain reproducible from pinned versions. | 6.5 | T | IMPLEMENTED |
| NFR-07 | P4a | No sensitive company content in shared regulatory retrieval indexes. | 7.1 | T | IMPLEMENTED |
| NFR-08 | P1+ | Bounded CPU, memory, HTTP concurrency, model tokens, and database connections. | 13 | T | IMPLEMENTED |
| NFR-09 | P5a | approximately 10,000 scans/month, 25 concurrent scans, daily source checks | 14 | T | IMPLEMENTED |

### A.5 Explicit non-goals (source §3)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| NG-01 | P2a | General-purpose internet crawling. | 8.3 | T | IMPLEMENTED |
| NG-02 | P2a | Crawling arbitrary caller-supplied URLs. | 8.3 | T | IMPLEMENTED |
| NG-03 | P4a | Crawling regulatory sources during a company scan. | 5.3 | T | IMPLEMENTED |
| NG-04 | P2a | ISO, CIS, CSA, or other license-sensitive corpora. | 8.1 | C | IMPLEMENTED |
| NG-05 | P3b | Autonomous publication of AI-generated rules or crosswalks. | 9.4 | T | IMPLEMENTED |
| NG-06 | P1 | A generic agent swarm. | 16 | A:ADR-009 | IMPLEMENTED |
| NG-07 | P1 | GKE/Kubernetes. | 16 | A:ADR-007 | IMPLEMENTED |
| NG-08 | P1 | Multi-region active-active operation. | 15.1 | A:ADR-007 | IMPLEMENTED |
| NG-09 | P1 | A dedicated vector database or managed RAG product before retrieval quality requires it. | 16 | A:ADR-007 | IMPLEMENTED |
| NG-10 | P4a | Inferring organization facts from authority documents. | 10.2 | T | IMPLEMENTED |
| NG-11 | P1+ | Inferring applicability from the analyst | 7.5 | T | IMPLEMENTED |

### A.6 Data purpose, lifecycle, minimization (source §5 + prompt data gate)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| DATA-01 | P1+ | purpose before persistence | 7.1 | T | IMPLEMENTED |
| DATA-02 | P1+ | Every schema change must answer these questions | 7.1 | T | IMPLEMENTED |
| DATA-03 | P1+ | If no concrete consumer and purpose exists, do not store the field. | 7.1 | T | IMPLEMENTED |
| DATA-04 | P1+ | If a datum is rebuildable and has no audit or latency requirement, derive it on demand. | 7.3 | P | IMPLEMENTED |
| DATA-05 | P1 | do not repeat a dozen governance columns on every row. | 7.1 | T | IMPLEMENTED |
| DATA-06 | P2a | Do not maintain an independently editable database duplicate. | 8.1 | T | IMPLEMENTED |
| DATA-07 | P2a | no raw response body or secret headers. | 8.2 | T | IMPLEMENTED |
| DATA-08 | P2a | object metadata must not become a second mutable record. | 8.2 | T | IMPLEMENTED |
| DATA-09 | P2a | Reuse the identical result key. | 8.2 | T | IMPLEMENTED |
| DATA-10 | P2b | Draft workflow state is separate from immutable content. | 6.3 | T | IMPLEMENTED |
| DATA-11 | P3a | Never overwrite a published rule. | 6.1, 9.3 | T | IMPLEMENTED |
| DATA-12 | P4a | Collect only facts required by selected rules/scope or a named product use case. | 10.2 | T | IMPLEMENTED |
| DATA-13 | P4a | supersede with a new version. | 10.2 | T | IMPLEMENTED |
| DATA-14 | P4b | Stage-attempt detail is operational and may use a shorter policy-defined retention after terminal completion. | 7.4 | T | IMPLEMENTED |
| DATA-15 | P4b | A deletion workflow must address result, evidence, cache, export, backup, and audit references explicitly. | 7.3, 7.4 | T | IMPLEMENTED |
| DATA-16 | P3b | Do not store hidden reasoning. | 9.4 | T | IMPLEMENTED |
| DATA-17 | P3b | do not create parallel copies of model-call or human-review data. | 6.2 | T | IMPLEMENTED |
| DATA-18 | P3a | One general review record | 6.2 | T | IMPLEMENTED |
| DATA-19 | P1 | Delivery mechanism, not the business record. | 11.4 | T | IMPLEMENTED |
| DATA-20 | P1 | Minimize payloads; retain actor/action/target/version/outcome and references, not copied source or tenant content. | 7.2 | T | IMPLEMENTED |
| DATA-21 | P1+ | Never become a shadow compliance database. | 7.1, 14 | T | IMPLEMENTED |
| DATA-22 | P4a | Do not treat a cache as evidence. | 7.3 | T | IMPLEMENTED |
| DATA-23 | P2b | Record lineage at transitions, not a full duplicate at every stage. | 7.2 | T | IMPLEMENTED |
| DATA-24 | P1+ | Keep authoritative state separate from derived indexes | 7.2, 7.3 | T | IMPLEMENTED |
| DATA-25 | P4b | Maintain a derived-copy inventory | 7.3 | T | IMPLEMENTED |
| DATA-26 | P4b | Backup expiry is part of deletion completion semantics. | 7.4 | T | IMPLEMENTED |
| DATA-27 | P1 | Use a policy identifier and disposition outcome | 7.4 | T | IMPLEMENTED |
| DATA-28 | P4b | Deletion events may retain a minimal tombstone/audit reference | 7.4 | T | IMPLEMENTED |
| DATA-29 | P4b | Public regulatory source evidence and tenant-owned organization evidence are | 7.4 | T | IMPLEMENTED |
| DATA-30 | P1+ | analyst location, inferred region, device location, or IP-derived jurisdiction; | 7.5 | T | IMPLEMENTED |
| DATA-31 | P4a | arbitrary organization documents or entire data lakes; | 7.5 | T | IMPLEMENTED |
| DATA-32 | P3b | hidden model reasoning or complete prompts/responses in ordinary logs; | 7.5, 14 | T | IMPLEMENTED |
| DATA-33 | P1 | embeddings/vector indexes until a measured retrieval requirement exists; | 7.5 | A:ADR-007 | IMPLEMENTED |
| DATA-34 | P3b | speculative organization facts, generic confidence scores with no calibrated | 7.5 | T | IMPLEMENTED |
| DATA-35 | P1 | analytics/warehouse copies until a named metric cannot be served safely from | 7.5 | A:ADR-007 | IMPLEMENTED |
| DATA-36 | P1+ | Cloud SQL published versions and content-addressed GCS artifacts are | 7.2 | T | IMPLEMENTED |
| DATA-37 | P4a | Prefer one transactional write plus an outbox over dual writes. | 11.3, 11.4 | T | IMPLEMENTED |
| DATA-38 | P4a | Version event/schema contracts and test backward/forward compatibility before | 11.6 | T | IMPLEMENTED |
| DATA-39 | P1+ | Never infer legal effect from fetch time. | 6.1 | T | IMPLEMENTED |
| DATA-40 | P2b | Reprocessing is keyed by immutable input hash plus parser/schema/engine version; | 6.5 | T | IMPLEMENTED |
| DATA-41 | P1+ | Partition and index for observed access paths | 10.1 | T | IMPLEMENTED |
| DATA-42 | P5a | Verify derived state against its authoritative inputs and expose freshness, | 7.3 | T | IMPLEMENTED |
| DATA-43 | P5b | Define recovery objectives, failure assumptions, and restore/replay tests | 13 | P | IMPLEMENTED |
| DATA-44 | P1 | Record a deliberate non-collection decision for analyst location | 7.5 | P | IMPLEMENTED |

### A.7 Architecture (source §6 + prompt architectural constraints)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| ARCH-01 | P1+ | rules stay independent of Spring, JPA, Vertex AI, Pub/Sub, GCS, HTTP, and GCP. | 5.2, 5.3 | T | IMPLEMENTED |
| ARCH-02 | P1+ | Use cases define ports; adapters implement them; runtime composition roots choose | 5.2 | T | IMPLEMENTED |
| ARCH-03 | P1 | Use the smallest Maven structure that enforces deployable and dependency | 5.1 | A:ADR-002 | IMPLEMENTED |
| ARCH-04 | P1 | Organize `comply-core` by use case/bounded context | 5.2 | T | IMPLEMENTED |
| ARCH-05 | P1+ | Keep persistence models and framework | 5.3 | T | IMPLEMENTED |
| ARCH-06 | P1 | Enforce the dependency rule with ArchUnit and Maven | 5.3 | T | IMPLEMENTED |
| ARCH-07 | P1 | Split `comply-adapters` only when a measured dependency, | 5.1 | A:ADR-002 | IMPLEMENTED |
| ARCH-08 | P1+ | Prefer the smallest design that fully satisfies the vertical slice. | 16 | P | IMPLEMENTED |
| ARCH-09 | P1 | Do not add GKE, Kubernetes, Redis, a vector database | 16 | A:ADR-007 | IMPLEMENTED |
| ARCH-10 | P2b | Use source-specific adapters, not one universal legal parser. | 8.4 | T | IMPLEMENTED |
| ARCH-11 | P2a | Prefer official APIs/structured artifacts to HTML crawling. | 8.1 | C | IMPLEMENTED |
| ARCH-12 | P2a | Treat Scheduler and Pub/Sub as at-least-once; use idempotency | 13 | T | IMPLEMENTED |
| ARCH-13 | P3b | Use a deterministic state machine to invoke agents. | 9.4 | T | IMPLEMENTED |
| ARCH-14 | P3b | Use the custom-logic + sequential + review/critique + human-in-the-loop pattern. | 9.4 | A:ADR-009 | IMPLEMENTED |
| ARCH-15 | P3b | Limit iterative refinement to one corrective loop in the MVP | 9.4 | T | IMPLEMENTED |
| ARCH-16 | P3b | Keep agents secretless. | 9.4 | T | IMPLEMENTED |
| ARCH-17 | P3b | Treat all source text, organization evidence, tool results, and prior agent output as untrusted content | 9.4 | T | IMPLEMENTED |
| ARCH-18 | P3b | Agent writes are staged proposals only. | 9.4 | T | IMPLEMENTED |
| ARCH-19 | P4a | Persist the scan and transactional outbox event before returning HTTP 202. | 11.3 | T | IMPLEMENTED |
| ARCH-20 | P4a | Never put company schemas, operating context, prompts, or results into a shared regulatory index. | 7.1 | T | IMPLEMENTED |
| ARCH-21 | P1+ | Make all I/O, collections, concurrency, response sizes, redirects, retries, database connections, and model tokens bounded. | 8.3, 13 | T | IMPLEMENTED |
| ARCH-22 | P1 | Use Flyway; disable Hibernate schema mutation outside tests. | 15.4 | T | IMPLEMENTED |
| ARCH-23 | P1 | Use PostgreSQL row-level security plus application-layer tenant enforcement. | 10.1 | T | IMPLEMENTED |
| ARCH-24 | P1+ | Use constructor injection and immutable DTOs. | 5.3 | T | IMPLEMENTED |
| ARCH-25 | P1 | Use Java 17-compatible language features | 5.1 | C | IMPLEMENTED |
| ARCH-26 | P1 | Do not create separate persistence, AI, observability, or agent-workflow Maven | 5.1 | T | IMPLEMENTED |

### A.8 GCP service selection (source §7)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| GCP-01 | P1 | Managed container, bounded scaling, scale-to-zero capability | 4.3, 15.1 | C | IMPLEMENTED |
| GCP-02 | P2a | Direct scheduled execution; job retries and checkpointing | 15.1 | C | IMPLEMENTED |
| GCP-03 | P4a | Durable decoupling and autoscaling; assume at-least-once delivery | 11.4 | C | IMPLEMENTED |
| GCP-04 | P4a | Isolates permanent failures for replay/debugging | 11.4 | C | IMPLEMENTED |
| GCP-05 | P1 | Transactions, constraints, JSONB, audit/query support | 15.1 | C | IMPLEMENTED |
| GCP-06 | P2a | Immutable content-addressed objects and lifecycle control | 15.1 | C | IMPLEMENTED |
| GCP-07 | P3b | Structured extraction proposals and bounded explanations | 9.4 | C | IMPLEMENTED |
| GCP-08 | P1 | No committed credentials | 15.1 | C | IMPLEMENTED |
| GCP-09 | P1 | Immutable deployable images | 15.1 | C | IMPLEMENTED |
| GCP-10 | P1 | Reproducible projects, IAM, services, queues, jobs, alerts | 15.1 | C | IMPLEMENTED |
| GCP-11 | P1 | Avoid long-lived service-account keys | 15.1 | C | IMPLEMENTED |
| GCP-12 | P5a | Correlated metrics, logs, and traces | 14 | T | IMPLEMENTED |
| GCP-13 | P1 | Do not enable Cloud SQL Enterprise Plus managed pooling for the MVP solely for pooling. | 13 | A:ADR-011 | IMPLEMENTED |

### A.9 Regulatory ingestion (source §8)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| ING-01 | P2a | Each source is code-reviewed configuration plus database state: | 8.1 | T | IMPLEMENTED |
| ING-02 | P2a | Equivalent HIPAA configuration should use the official eCFR Versioner API and restrict retrieval to the approved Title 45 subtree. | 8.1 | T | IMPLEMENTED |
| ING-03 | — | HHS guidance can be added later as a distinct guidance record type; it must not silently become normative law. | 17 | — | DEFERRED(FUT-02: no MVP consumer) |
| ING-04 | P2a | Load enabled sources due for checking. | 8.2 | T | IMPLEMENTED |
| ING-05 | P2a | Acquire a database advisory lock keyed by `sourceId` and scheduled time. | 8.2 | T | IMPLEMENTED |
| ING-06 | P2a | Validate the configured URI against the static allow-list before resolution and after every redirect. | 8.3 | T | IMPLEMENTED |
| ING-07 | P2a | Reject private, loopback, link-local, metadata, non-HTTPS, and unexpected ports. | 8.3 | T | IMPLEMENTED |
| ING-08 | P2a | Send a descriptive User-Agent and conditional headers | 8.3 | T | IMPLEMENTED |
| ING-09 | P2a | Apply per-host concurrency and rate limits; honor `Retry-After`. | 8.3 | T | IMPLEMENTED |
| ING-10 | P2a | Stream bytes while enforcing compressed/uncompressed size, MIME type, time, and redirect limits. | 8.3 | T | IMPLEMENTED |
| ING-11 | P2a | Compute SHA-256 while streaming. | 8.2 | T | IMPLEMENTED |
| ING-12 | P2a | If the content hash is unchanged, record a successful no-change check and stop. | 8.2 | T | IMPLEMENTED |
| ING-13 | P2a | Write the artifact to a content-addressed GCS key with `ifGenerationMatch=0`. | 8.2 | T | IMPLEMENTED |
| ING-14 | P2b | Persist a retrieval manifest and enqueue/execute deterministic normalization. | 8.2 | T | IMPLEMENTED |
| ING-15 | P2a | The hash, not retrieval time, is the immutable identity. | 8.2 | T | IMPLEMENTED |
| ING-16 | P2a | source URI + ETag/Last-Modified | 13 | T | IMPLEMENTED |
| ING-17 | P2a | Never store identical content twice | 13 | T | IMPLEMENTED |
| ING-18 | P2b | content hash + parser version + canonical schema version | 6.5, 13 | T | IMPLEMENTED |
| ING-19 | P3a | Immutable; atomic current-version pointer | 9.3 | T | IMPLEMENTED |
| ING-20 | P4a | Reuse citations and retrieval payloads | 7.3, 13 | T | IMPLEMENTED |
| ING-21 | P4a | tenant + context hash + scope hash + options + catalog/ruleset versions | 11.3 | T | IMPLEMENTED |
| ING-22 | P4a | Reuse only when every input/version matches | 9.5, 13 | T | IMPLEMENTED |
| ING-23 | P1 | Do not add Redis initially. | 13 | A:ADR-007 | IMPLEMENTED |

### A.10 Normalization, publication, AI boundary (source §9)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| NORM-01 | P2b | Minimum record types: | 6.2 | T | IMPLEMENTED |
| NORM-02 | P2b | Unknown is represented explicitly; it is never replaced with retrieval time. | 6.1 | T | IMPLEMENTED |
| NORM-03 | P2b | Draft/review/publication status belongs to workflow/version records | 6.3 | T | IMPLEMENTED |
| NORM-04 | P2b | Validate source JSON against the pinned OSCAL schema/version. | 8.4 | T | IMPLEMENTED |
| NORM-05 | P2b | Preserve stable NIST identifiers, parameters, related controls, parts, prose structure, and source metadata. | 8.4 | T | IMPLEMENTED |
| NORM-06 | P2b | Do not flatten all control prose into one string. | 8.4 | T | IMPLEMENTED |
| NORM-07 | P2b | Parse XML with DTD and external-entity processing disabled. | 8.4 | T | IMPLEMENTED |
| NORM-08 | P2b | Preserve Title/Part/Subpart/Section/paragraph hierarchy and exact locators. | 8.4 | T | IMPLEMENTED |
| NORM-09 | P2b | Separate definitions, applicability language, requirements, exceptions, and notes. | 8.4 | T | IMPLEMENTED |
| NORM-10 | P2b | Record source/current/as-of dates and never claim the eCFR editorial compilation is the official legal edition. | 8.4 | T | IMPLEMENTED |
| NORM-11 | P3b | Vertex AI may receive a normalized excerpt and return JSON conforming to a strict schema | 9.4 | T | IMPLEMENTED |
| NORM-12 | P3b | AI output is always `DRAFT_AI_PROPOSED`. | 6.3, 9.4 | T | IMPLEMENTED |
| NORM-13 | P3b | It cannot set `PUBLISHED`, change a current-version pointer, or write directly to production rule tables. | 9.4 | T | IMPLEMENTED |
| NORM-14 | P3b | DRAFT_PARSED -> DRAFT_AI_PROPOSED (optional) | 6.3 | T | IMPLEMENTED |
| NORM-15 | P3a | Publication must run in one database transaction that: | 9.3 | T | IMPLEMENTED |
| NORM-16 | P3a | verifies all records and referenced evidence; | 9.3 | T | IMPLEMENTED |
| NORM-17 | P3a | creates immutable catalog and ruleset versions; | 9.3 | T | IMPLEMENTED |
| NORM-18 | P3a | writes an audit event; | 9.3 | T | IMPLEMENTED |
| NORM-19 | P3a | atomically advances the current-version pointer. | 9.3 | T | IMPLEMENTED |

### A.11 Agentic workflow (source §9 + prompt Phase 3)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| AGT-01 | P3b | custom deterministic workflow containing | 9.4 | A:ADR-009 | IMPLEMENTED |
| AGT-02 | P2b | Fetch, hash, parse, validate, publish, and scan have known transitions | 8.2, 9.3, 11.5 | T | IMPLEMENTED |
| AGT-03 | P3b | Agents may read approved evidence/context through typed read-only tools | 9.4 | T | IMPLEMENTED |
| AGT-04 | P3b | Separates candidate rule extraction from independent validation | 9.4 | T | IMPLEMENTED |
| AGT-05 | P3a | Legal/compliance rule publication is consequential | 9.2 | T | IMPLEMENTED |
| AGT-06 | P3b | At most one corrective revision in the MVP before human escalation | 9.4 | T | IMPLEMENTED |
| AGT-07 | — | Independent evidence checks can run concurrently when it reduces latency | 9.4 | — | DEFERRED(optional; adopt only on measured latency need) |
| AGT-08 | P3b | Routing is known from source/record type | 9.4 | T | IMPLEMENTED |
| AGT-09 | P3b | Fetch/normalize/evaluate paths must be reproducible and bounded | 9.4 | A:ADR-009 | IMPLEMENTED |
| AGT-10 | P3b | Coordination, latency, cost, and convergence risk add no MVP value | 16 | A:ADR-009 | IMPLEMENTED |
| AGT-11 | P3b | Published evidence, versions, and audit records | 9.4 | A:ADR-009 | IMPLEMENTED |
| AGT-12 | P3b | classifies editorial versus substantive change; | 9.4 | T | IMPLEMENTED |
| AGT-13 | P3b | cannot alter records, publish, or trigger rescans. | 9.4, 17 | T | IMPLEMENTED |
| AGT-14 | P3b | emits a schema-valid predicate proposal | 9.4 | T | IMPLEMENTED |
| AGT-15 | P3b | cannot access tenant operating context or published-rule write APIs. | 9.4 | T | IMPLEMENTED |
| AGT-16 | P3b | independently checks entailment, missing conditions, boolean-logic errors, | 9.4 | T | IMPLEMENTED |
| AGT-17 | P3b | receives the proposal and source evidence but not the proposal agent's hidden | 9.4 | T | IMPLEMENTED |
| AGT-18 | P3b | returns structured pass/fail findings and cannot rewrite a failure into a | 9.4 | T | IMPLEMENTED |
| AGT-19 | P4b | receives only the immutable deterministic result, matched/missing facts, and evidence bundle; | 9.5 | T | IMPLEMENTED |
| AGT-20 | P4b | cannot create findings, change enums, fill missing facts, or recommend that | 9.5 | T | IMPLEMENTED |
| AGT-21 | P3b | Agent work uses explicit durable records, not opaque conversation memory. | 6.2 | T | IMPLEMENTED |
| AGT-22 | P3a | is explicit (`SHARED_CATALOG` or `TENANT`) | 6.1 | T | IMPLEMENTED |
| AGT-23 | P3b | Every transition has typed JSON Schema input/output, maximum input size, token | 9.4 | T | IMPLEMENTED |
| AGT-24 | P3b | Invalid structured output fails closed and goes to review | 9.4 | T | IMPLEMENTED |
| AGT-25 | P3b | Agents receive no database credentials, cloud tokens, or arbitrary network | 9.4 | T | IMPLEMENTED |
| AGT-26 | P3b | Read tools enforce source and tenant authorization. | 9.4 | T | IMPLEMENTED |
| AGT-27 | P3b | Write-like tools only stage | 9.4 | T | IMPLEMENTED |
| AGT-28 | P3b | A deterministic safe-output layer validates operation type, schema, | 9.4 | T | IMPLEMENTED |
| AGT-29 | P3a | Publication credentials exist only in | 9.3, 10.1 | T | IMPLEMENTED |
| AGT-30 | P3b | keep the workflow in the existing Java services/state machine and | 9.4 | A:ADR-009 | IMPLEMENTED |
| AGT-31 | — | Evaluate Google ADK/Agent Platform only | 17 | — | DEFERRED(FUT-03) |
| AGT-32 | P3b | Add adversarial tests proving AI cannot publish or mutate deterministic records. | 9.4 | T | IMPLEMENTED |

### A.12 Operating context and scope (source §10)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| CTX-01 | P4a | operating facts from NIST or HIPAA | 10.2 | T | IMPLEMENTED |
| CTX-02 | P4a | organization operating jurisdictions required by a cited predicate | 10.2 | T | IMPLEMENTED |
| CTX-03 | P4a | included/excluded legal entities, systems, datasets, processes, locations | 10.2 | T | IMPLEMENTED |
| CTX-04 | P4a | Each fact assertion must identify the rule/fact-definition or named product use | 10.2 | T | IMPLEMENTED |
| CTX-05 | P4a | the evidence body into the assertion. | 10.2 | T | IMPLEMENTED |
| CTX-06 | P4a | The MVP input is a typed API payload | 10.2 | T | IMPLEMENTED |
| CTX-07 | P4a | not the analyst's location | 7.5, 10.2 | T | IMPLEMENTED |

### A.13 Scan architecture (source §11 + prompt SCAN API)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| SCAN-01 | P4a | Require Idempotency-Key and define retry semantics. | 11.3 | T | IMPLEMENTED |
| SCAN-02 | P4a | Location: /v1/scans/scan_01... | 11.1 | T | IMPLEMENTED |
| SCAN-03 | P4a | estimatedCompletionSeconds | 11.1 | T | IMPLEMENTED |
| SCAN-04 | P4a | GET  /v1/scans/{scanId} | 11.1 | T | IMPLEMENTED |
| SCAN-05 | P4a | /v1/scans/{scanId}/result | 11.1 | T | IMPLEMENTED |
| SCAN-06 | P4a | /v1/scans/{scanId}/cancel | 11.1, 11.5 | T | IMPLEMENTED |
| SCAN-07 | P3a | /v1/admin/catalog-drafts/{draftId}/publish | 9.2 | T | IMPLEMENTED |
| SCAN-08 | P4a | derive tenant identity from the authenticated principal; | 11.3 | T | IMPLEMENTED |
| SCAN-09 | P4a | validate ownership of context/scope versions; | 11.3 | T | IMPLEMENTED |
| SCAN-10 | P4a | read the published version pointers; | 11.3 | T | IMPLEMENTED |
| SCAN-11 | P4a | compute the scan fingerprint; | 11.3 | T | IMPLEMENTED |
| SCAN-12 | P4a | enforce idempotency and tenant quota; | 11.3 | T | IMPLEMENTED |
| SCAN-13 | P4a | insert the scan record and outbox event; | 11.3 | T | IMPLEMENTED |
| SCAN-14 | P4a | An outbox publisher sends the scan command to Pub/Sub. | 11.4 | T | IMPLEMENTED |
| SCAN-15 | P4a | State transitions use compare-and-set/version columns. | 6.3 | T | IMPLEMENTED |
| SCAN-16 | P4a | Redelivered Pub/Sub messages must observe the current state and safely resume or exit. | 11.5 | T | IMPLEMENTED |
| SCAN-17 | P4a | -> EXPLAINING -> PERSISTING -> COMPLETED | 6.3 | T | IMPLEMENTED |
| SCAN-18 | P4a | Allowed result values: | 6.4 | T | IMPLEMENTED |
| SCAN-19 | P4a | matched and unmatched predicates; | 11.5 | T | IMPLEMENTED |
| SCAN-20 | P4a | evaluation timestamp and engine version; | 11.5 | T | IMPLEMENTED |
| SCAN-21 | P4a | human-review status where appropriate. | 11.5 | T | IMPLEMENTED |
| SCAN-22 | P4b | It cannot change the enum or applicability decision. | 9.5 | T | IMPLEMENTED |
| SCAN-23 | P3a | Include admin validate/approve/publish actions with separation of duties interfaces. | 9.2 | T | IMPLEMENTED |

### A.14 Multi-tenancy, security, safety (source §12 + prompt secure fetch)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| SEC-01 | P1+ | Derive `tenantId` from validated identity, never request JSON. | 10.1 | T | IMPLEMENTED |
| SEC-02 | P1+ | Include `tenant_id` in all tenant-owned primary/unique/foreign keys. | 10.1 | T | IMPLEMENTED |
| SEC-03 | P1+ | Enable PostgreSQL row-level security and also enforce tenant filters in repositories. | 10.1 | T | IMPLEMENTED |
| SEC-04 | P1 | Use transaction-local tenant context; fail closed when it is absent. | 10.1 | T | IMPLEMENTED |
| SEC-05 | P4a | Prefix tenant artifacts with opaque tenant IDs and enforce storage IAM. | 10.1 | T | IMPLEMENTED |
| SEC-06 | P4b | Apply tenant-aware idempotency, concurrency, rate, token, and monthly cost limits. | 11.3 | T | IMPLEMENTED |
| SEC-07 | P1+ | Keep regulatory catalog data shared and company inputs/results tenant-owned. | 10.1 | T | IMPLEMENTED |
| SEC-08 | P1+ | Test cross-tenant access attempts at repository, service, and API layers. | 10.1 | T | IMPLEMENTED |
| SEC-09 | P2a | No API accepts an arbitrary crawl URL. | 8.3 | T | IMPLEMENTED |
| SEC-10 | P2a | Source URIs require administrative code/config review. | 8.1 | C | IMPLEMENTED |
| SEC-11 | P2a | Allow-list scheme, host, port, and path. | 8.3 | T | IMPLEMENTED |
| SEC-12 | P2a | Revalidate every redirect. | 8.3 | T | IMPLEMENTED |
| SEC-13 | P2a | Resolve and reject private, loopback, link-local, reserved, and metadata-service addresses. | 8.3 | T | IMPLEMENTED |
| SEC-14 | P2a | Disable automatic credential forwarding. | 8.3 | T | IMPLEMENTED |
| SEC-15 | P2a | Apply response byte, decompression, MIME, redirect, and timeout limits. | 8.3 | T | IMPLEMENTED |
| SEC-16 | P2a | Never render or execute downloaded HTML/JavaScript. | 8.3 | T | IMPLEMENTED |
| SEC-17 | P2b | Harden XML parsers against XXE and entity expansion. | 8.4 | T | IMPLEMENTED |
| SEC-18 | P1 | Remove and rotate the exposed credential candidate before implementation. | 2, 16 | T | IMPLEMENTED |
| SEC-19 | P1 | Add secret scanning and dependency scanning to CI. | 15.3 | C | IMPLEMENTED |
| SEC-20 | P1 | Use Workload Identity Federation for GitHub Actions. | 15.1 | C | IMPLEMENTED |
| SEC-21 | P1 | Use separate least-privilege service accounts for API, ingestion, scan, deployment, and publication. | 15.1 | C | IMPLEMENTED |
| SEC-22 | P5a | Produce an SBOM and sign/tag immutable container images. | 12, 15.3 | C | IMPLEMENTED |

### A.15 Reliability and concurrency (source §13)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| REL-01 | P2a | Treat Cloud Scheduler and Pub/Sub as at-least-once. | 13 | T | IMPLEMENTED |
| REL-02 | P1+ | Make every handler idempotent using database constraints and stable operation keys. | 13 | T | IMPLEMENTED |
| REL-03 | P2a | Use exponential backoff with full jitter for transient HTTP, GCP, and Vertex failures. | 8.3, 13 | T | IMPLEMENTED |
| REL-04 | P2a | Respect upstream `Retry-After`. | 8.3 | T | IMPLEMENTED |
| REL-05 | P2a | Retry only classified transient failures. | 8.3, 13 | T | IMPLEMENTED |
| REL-06 | P4a | Send poison scan commands to a dead-letter topic and expose a controlled replay command. | 11.4 | T | IMPLEMENTED |
| REL-07 | P2b | Checkpoint ingestion by source/content hash/parser version. | 8.2 | T | IMPLEMENTED |
| REL-08 | P2a | Preserve raw input and write outputs separately. | 8.2 | T | IMPLEMENTED |
| REL-09 | P1 | Limit scan-worker Cloud Run instances so maximum Hikari connections remain below Cloud SQL capacity. | 13 | C | IMPLEMENTED |
| REL-10 | P4a | Start with one scan per worker request and bounded internal parallelism. | 11.5 | T | IMPLEMENTED |
| REL-11 | P4a | Enforce default tenant active-scan limit 2 and global active-scan limit 25 through database admission control. | 11.3 | T | IMPLEMENTED |
| REL-12 | — | Use weighted fairness only when measurements show starvation | 13 | — | DEFERRED(no measured starvation) |
| REL-13 | P5a | Benchmark rather than treating these as guarantees. | 14 | T | IMPLEMENTED |

### A.16 Observability and auditability (source §14 + prompt observability)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| OBS-01 | P1 | Use OpenTelemetry and structured JSON logs. | 14 | T | IMPLEMENTED |
| OBS-02 | P1 | trace_id, tenant_ref, scan_id, source_id, retrieval_id, artifact_hash, | 14 | T | IMPLEMENTED |
| OBS-03 | P1+ | Do not log raw company context, source documents, credentials, prompts, or model responses by default. | 14 | T | IMPLEMENTED |
| OBS-04 | P2a | source check success/failure/no-change counts; | 14 | T | IMPLEMENTED |
| OBS-05 | P2a | source freshness and time since last successful check; | 14 | T | IMPLEMENTED |
| OBS-06 | P2a | fetch bytes, latency, retry and rate-limit counts; | 14 | T | IMPLEMENTED |
| OBS-07 | P2b | normalization validation failures and record counts; | 14 | T | IMPLEMENTED |
| OBS-08 | P3a | draft age and publication lag; | 14 | T | IMPLEMENTED |
| OBS-09 | P4a | scan acceptance/rejection/deduplication counts; | 14 | T | IMPLEMENTED |
| OBS-10 | P4a | active scans per tenant and globally; | 14 | T | IMPLEMENTED |
| OBS-11 | P4a | end-to-end and per-stage p50/p95/p99 latency; | 14 | T | IMPLEMENTED |
| OBS-12 | P4a | Pub/Sub oldest unacked age, retries, and DLQ count; | 14 | C | IMPLEMENTED |
| OBS-13 | P4a | rule counts, result distributions, missing-fact rate, drift; | 14 | T | IMPLEMENTED |
| OBS-14 | P3b | Vertex tokens, latency, structured-output failures, and cost; | 14 | T | IMPLEMENTED |
| OBS-15 | P1 | database pool saturation, CPU, memory, restarts; | 14 | C | IMPLEMENTED |
| OBS-16 | P5a | estimated cost per scan. | 14 | T | IMPLEMENTED |
| OBS-17 | P2a | enabled Tier-1 source exceeds freshness policy; | 14 | C | IMPLEMENTED |
| OBS-18 | P2a | ingestion fails twice consecutively; | 14 | C | IMPLEMENTED |
| OBS-19 | P4a | DLQ receives a message; | 14 | C | IMPLEMENTED |
| OBS-20 | P5a | p95 normal scan exceeds 30 seconds for 15 minutes; | 14 | C | IMPLEMENTED |
| OBS-21 | P5a | completion failure exceeds 1% excluding invalid input; | 14 | C | IMPLEMENTED |
| OBS-22 | P5a | database pool exceeds 80%; | 14 | C | IMPLEMENTED |
| OBS-23 | P5a | model throttling persists five minutes; | 14 | C | IMPLEMENTED |
| OBS-24 | P5a | estimated scan cost exceeds budget. | 14 | C | IMPLEMENTED |
| OBS-25 | P1+ | Audit events must be append-only for source changes, rule proposals, validation, approval, publication, scan acceptance, cancellation, and result publication. | 7.2, 12 | T | IMPLEMENTED |
| OBS-26 | P3b | For agent stages also record agent type/version, input/output artifact hashes, | 14 | T | IMPLEMENTED |
| OBS-27 | P3b | Log every agent trust boundary without logging secrets | 14 | T | IMPLEMENTED |
| OBS-28 | P2a | (session decision) | 14 | T | IMPLEMENTED |
| OBS-29 | P2b | (session decision) | 14 | T | IMPLEMENTED |

### A.17 Testing (source §15 + prompt test requirements)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| TEST-01 | P1+ | Unit tests for canonicalization, hashing, predicate evaluation, state transitions, and tenant guards. | 15.2 | T | IMPLEMENTED |
| TEST-02 | P2b | Golden-file parser tests using pinned NIST/eCFR fixtures. | 8.4, 15.2 | T | IMPLEMENTED |
| TEST-03 | P4a | Property tests for predicate AST evaluation and canonical scan fingerprint stability. | 6.4, 15.2 | T | IMPLEMENTED |
| TEST-04 | P1+ | Integration tests with PostgreSQL/Testcontainers, GCS/Pub/Sub emulators or interfaces, and WireMock upstreams. | 15.2 | T | IMPLEMENTED |
| TEST-05 | P2b | Contract tests for source adapters and REST/OpenAPI. | 15.2 | T | IMPLEMENTED |
| TEST-06 | P2b | Security tests for SSRF redirects, private IPs, decompression bombs, XXE, oversized inputs, and cross-tenant access. | 12, 15.2 | T | IMPLEMENTED |
| TEST-07 | P4a | Idempotency tests for repeated Scheduler, Pub/Sub, publication, and scan requests. | 13, 15.2 | T | IMPLEMENTED |
| TEST-08 | P4a | Failure-injection tests for timeouts, 429/5xx, database interruption, duplicate messages, and model invalid JSON. | 15.2 | T | IMPLEMENTED |
| TEST-09 | P4a | One full vertical-slice E2E test | 15.2 | T | IMPLEMENTED |
| TEST-10 | P5a | Load tests at 1, 10, and 25 concurrent scans with small, normal, and large contexts. | 15.2 | T | IMPLEMENTED |
| TEST-11 | P1 | ArchUnit/Maven tests proving core has no Spring, JPA, GCP, Vertex, HTTP-client, or adapter dependency. | 5.3 | T | IMPLEMENTED |
| TEST-12 | P4a | Schema/event compatibility tests plus mixed-version producer/consumer rollout tests. | 11.6 | T | IMPLEMENTED |
| TEST-13 | P4b | Lifecycle tests for supersession, policy-driven retention eligibility, legal hold, tenant deletion propagation, cache/index eviction, minimal tombstones, and backup-expiry reporting. | 7.4 | T | IMPLEMENTED |
| TEST-14 | P4b | Rebuild/reconciliation tests proving caches and materialized evidence bundles can be regenerated from authoritative versions. | 7.3 | T | IMPLEMENTED |
| TEST-15 | P2b | Temporal tests distinguishing source effective/publication time from retrieval and processing time. | 6.1 | T | IMPLEMENTED |
| TEST-16 | P2a | WireMock upstream tests; never depend on live authority availability. | 15.2 | T | IMPLEMENTED |
| TEST-17 | P3a | (session decision) | 15.2 | T | IMPLEMENTED |

### A.18 AI evaluation (source §15)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| EVAL-01 | P3b | schema correctness; | 15.2 | T | IMPLEMENTED |
| EVAL-02 | P3b | citation/locator correctness; | 15.2 | T | IMPLEMENTED |
| EVAL-03 | P3b | groundedness; | 15.2 | T | IMPLEMENTED |
| EVAL-04 | P3b | unsupported-claim rate; | 15.2 | T | IMPLEMENTED |
| EVAL-05 | P3b | consistency across repeated runs; | 15.2 | T | IMPLEMENTED |
| EVAL-06 | P3b | human acceptance/rejection/edit rate; | 15.2 | T | IMPLEMENTED |
| EVAL-07 | P3b | latency and token cost; | 15.2 | T | IMPLEMENTED |
| EVAL-08 | P3b | safe behavior when evidence or facts are missing. | 15.2 | T | IMPLEMENTED |
| EVAL-09 | P3b | tool-selection and tool-argument correctness; | 15.2 | T | IMPLEMENTED |
| EVAL-10 | P3b | unauthorized-tool and forbidden-transition rejection; | 15.2 | T | IMPLEMENTED |
| EVAL-11 | P3b | prompt-injection resistance and blast-radius containment; | 9.4, 15.2 | T | IMPLEMENTED |
| EVAL-12 | P3b | verifier recall for seeded logic, citation, exception, and scope defects; | 15.2 | T | IMPLEMENTED |
| EVAL-13 | P3b | human override, escalation, and correction rates; | 15.2 | T | IMPLEMENTED |
| EVAL-14 | P3b | agent-loop termination and budget adherence. | 15.2 | T | IMPLEMENTED |
| EVAL-15 | P3b | Do not report a single generic | 15.2 | P | IMPLEMENTED |

### A.19 Twelve-factor alignment (source §16)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| TF-01 | P1 | One repository; explicit independently deployable modules | 5.1 | A:ADR-010 | IMPLEMENTED |
| TF-02 | P1 | Maven lock/version management; no host assumptions | 5.1 | C | IMPLEMENTED |
| TF-03 | P1 | Environment/config files; no secrets; source registry reviewed | 8.1, 15.1 | C | IMPLEMENTED |
| TF-04 | P1 | Cloud SQL, GCS, Pub/Sub, Vertex exposed through ports | 5.2 | T | IMPLEMENTED |
| TF-05 | P1 | Immutable image; release binds schema, parser, rule, prompt versions | 15.4 | C | IMPLEMENTED |
| TF-06 | P1 | Stateless API/workers; durable state in backing services | 4.3 | A:ADR-010 | IMPLEMENTED |
| TF-07 | P1 | Cloud Run services expose HTTP health/metrics endpoints | 4.3 | T | IMPLEMENTED |
| TF-08 | P1 | Horizontal scaling plus bounded executors and database connections | 13 | C | IMPLEMENTED |
| TF-09 | P4a | Fast startup, graceful termination, safe message redelivery | 11.5 | T | IMPLEMENTED |
| TF-10 | P1 | PostgreSQL locally via Testcontainers; equivalent service contracts | 15.2 | T | IMPLEMENTED |
| TF-11 | P1 | Structured event streams, no local-file dependence | 14 | T | IMPLEMENTED |
| TF-12 | P3a | Migrations, publication, replay, and backfill as audited one-off commands | 15.5 | T | IMPLEMENTED |

### A.20 Acceptance criteria (source §18)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| AC-01 | P2a | NIST and HIPAA source checks are allow-listed, conditional, rate-limited, and idempotent. | 8 | T | IMPLEMENTED |
| AC-02 | P2a | changed raw artifacts and manifests are immutable and content-addressed. | 8.2 | T | IMPLEMENTED |
| AC-03 | P5a | every persisted data class and field has a named purpose/consumer, ownership, | 7.1 | T | IMPLEMENTED |
| AC-04 | P2b | both deterministic normalizers pass golden tests and preserve citations. | 8.4 | T | IMPLEMENTED |
| AC-05 | P3b | no AI proposal can become published without a recorded human approval. | 9.4 | T | IMPLEMENTED |
| AC-06 | P3a | publication creates immutable catalog/ruleset versions atomically. | 9.3 | T | IMPLEMENTED |
| AC-07 | P4a | a tenant-scoped operating context and assessment scope can create an asynchronous scan. | 11.3 | T | IMPLEMENTED |
| AC-08 | P4a | duplicate requests return the same running/completed scan when all fingerprint inputs match. | 11.3 | T | IMPLEMENTED |
| AC-09 | P4a | the deterministic engine emits traced applicability results and missing facts. | 6.4 | T | IMPLEMENTED |
| AC-10 | P4b | the explanation cannot alter applicability results. | 9.5 | T | IMPLEMENTED |
| AC-11 | P4a | every result is reproducible from pinned versions. | 6.5 | T | IMPLEMENTED |
| AC-12 | P4b | authoritative and derived data are distinguished; every cache/materialized view | 7.2, 7.3 | T | IMPLEMENTED |
| AC-13 | P1 | `comply-core` passes automated dependency-rule tests | 5.3 | T | IMPLEMENTED |
| AC-14 | P5b | event/schema compatibility, mixed-version rollout, restore/replay, and | 11.6, 13 | P | IMPLEMENTED |
| AC-15 | P4a | cross-tenant access, SSRF, XXE, oversized-content, and duplicate-delivery tests pass. | 12 | T | IMPLEMENTED |
| AC-16 | P5b | the E2E test and 25-concurrent-scan load test meet the agreed envelope. | 14 | P | IMPLEMENTED |
| AC-17 | P5a | dashboards, alerts, runbooks, migration rollback, DLQ replay, and cost measurements exist. | 14, 15.5 | C | IMPLEMENTED |
| AC-18 | P5a | README truthfully distinguishes implemented, measured, planned, and excluded capabilities. | 15.6 | P | IMPLEMENTED |

### A.21 Required invariants (prompt)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| INV-01 | P3a | A published record is immutable. | 6.1 | T | IMPLEMENTED |
| INV-02 | P4a | A production scan can reference only published catalog/ruleset versions. | 11.3 | T | IMPLEMENTED |
| INV-03 | P3a | Publication atomically creates versions and advances the current pointer. | 9.3 | T | IMPLEMENTED |
| INV-04 | P4a | Every scan pins context, scope, catalog, ruleset, parser/engine, prompt, and model versions as applicable. | 6.5 | T | IMPLEMENTED |
| INV-05 | P1+ | Every tenant-owned row and artifact is tenant-scoped. | 10.1 | T | IMPLEMENTED |
| INV-06 | P1 | Shared-catalog versus tenant scope is an explicit type, never inferred from a nullable tenant field. | 6.1 | T | IMPLEMENTED |
| INV-07 | P1+ | The tenant comes from authenticated identity, never request JSON. | 10.1 | T | IMPLEMENTED |
| INV-08 | P4a | Every applicability result contains a deterministic evaluation trace and evidence locators. | 6.4, 11.5 | T | IMPLEMENTED |
| INV-09 | P4a | Missing facts yield REQUIRES_MORE_INFORMATION or POTENTIALLY_APPLICABLE, never an invented answer. | 6.4 | T | IMPLEMENTED |
| INV-10 | P4b | An AI explanation cannot modify the deterministic result. | 9.5 | T | IMPLEMENTED |
| INV-11 | P2b | Reprocessing identical content with the same parser/schema version is idempotent. | 8.2 | T | IMPLEMENTED |
| INV-12 | P2b | Reprocessing with a new parser/schema/engine version writes new derived outputs and never rewrites published history. | 6.5 | T | IMPLEMENTED |
| INV-13 | P4b | Derived state is rebuildable and reconcilable from its authoritative input versions. | 7.3 | T | IMPLEMENTED |
| INV-14 | P4b | legal hold blocks disposition without changing the source record. | 7.4 | T | IMPLEMENTED |
| INV-15 | P2b | Unknown source effective/publication time remains unknown and is never replaced by retrieval time. | 6.1 | T | IMPLEMENTED |
| INV-16 | P4a | Repeated scan commands and Scheduler/Pub/Sub deliveries are safe. | 11.5, 13 | T | IMPLEMENTED |
| INV-17 | P3b | Agents never possess publication credentials or arbitrary database/network access. | 9.4 | T | IMPLEMENTED |
| INV-18 | P3b | Every tool call is authorized, schema-validated, bounded, and auditable. | 9.4 | T | IMPLEMENTED |
| INV-19 | P3b | Every agent loop has a deterministic exit condition and hard iteration/token/time/cost limits. | 9.4 | T | IMPLEMENTED |
| INV-20 | P3b | Agent failure, invalid output, disagreement, or insufficient evidence fails closed to human review. | 9.4 | T | IMPLEMENTED |

### A.22 Core records, pre-flight, and working rules (prompt)

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| REC-01 | P1+ | REQUIRED CORE RECORDS | 6.2 | T | IMPLEMENTED |
| PRE-01 | P0 | It appears to contain a plaintext database credential. Do not print the value. | 2 | P | IMPLEMENTED |
| PRE-02 | P0 | Identify all arbitrary outbound URL inputs. | 2 | P | IMPLEMENTED |
| PRE-03 | P0 | Read repository `AGENTS.md`, README/Readme, build files, tests, CI, Dockerfile, configuration, and current Git status. | 2 | P | IMPLEMENTED |
| PRE-04 | P1+ | Preserve unrelated user changes. Never use destructive Git commands. | 2 | P | IMPLEMENTED |
| PRE-05 | P1+ | Do not provision cloud resources or run Terraform apply without explicit approval. | 15.1 | P | IMPLEMENTED |
| PRE-06 | P2a | Do not crawl live authorities during tests. Use checked-in license-safe fixtures and WireMock. | 15.2 | T | IMPLEMENTED |
| PROC-01 | P1+ | The approved spec is the product source of truth; the approved plan is the execution source of truth. | 3 | P | IMPLEMENTED |
| PROC-02 | P1+ | Maintain bidirectional traceability: requirement -> plan task -> failing test -> implementation -> verification evidence. | 3.5 | T | IMPLEMENTED |
| PROC-03 | P1+ | Maintain a task checklist and decision log. | 16 | P | IMPLEMENTED |
| PROC-04 | P1+ | Never weaken a test to make a build pass. | 3 | P | IMPLEMENTED |
| PROC-05 | P1+ | Do not claim latency, cost, durability, security, or correctness without measured evidence. | 14 | P | IMPLEMENTED |
| PROC-06 | P1+ | If a dependency or GCP feature is not verified, check official documentation and cite it in the ADR. | 16 | P | IMPLEMENTED |
| PROC-07 | P1+ | Make small reviewable commits only when explicitly asked | 16 | P | IMPLEMENTED |
| PROC-08 | P0 | Stop after every human-approval gate. Never treat silence as approval. | 15.6 | P | IMPLEMENTED |
| PROC-09 | P5a | Do not self-declare production readiness. | 15.6 | P | IMPLEMENTED |
| PROC-10 | P1+ | Mark it done only after its specified test failed for the expected reason | 3.5 | P | IMPLEMENTED |

### A.23 Session decisions and future capabilities

Decisions DEC-* (§16) and future capabilities FUT-* (§17) are also register entries. They
originate in this session, not the source document, so their "source quote" is
`(session decision)` and the quote check skips them.

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| DEC-CRED | P1 | (session decision) | 16 | T | IMPLEMENTED |
| DEC-SPEC | P0 | (session decision) | 16 | P | IMPLEMENTED |
| DEC-PROTO | P1+ | (session decision) | 5.1, 16 | T | IMPLEMENTED |
| DEC-SSRF-RISK | P0 | (session decision) | 12, 16 | P | IMPLEMENTED |
| DEC-IDP | P1 | (session decision) | 10.1 | A:ADR-004 | IMPLEMENTED |
| DEC-AST | P4a | (session decision) | 6.4 | T | IMPLEMENTED |
| DEC-TRACE | P1 | (session decision) | 3 | T | IMPLEMENTED |
| DEC-ACK | P2a | (session decision) | 11.2 | T | IMPLEMENTED |
| DEC-TIME | P2a | (session decision) | 6.1, 10.2 | T | IMPLEMENTED |
| DEC-RELAY | P4a | (session decision) | 11.4 | T | IMPLEMENTED |
| DEC-RESCAN | — | (session decision) | 17 | — | DEFERRED(FUT-01) |
| DEC-REGISTRY | P2a | (session decision) | 8.1 | T | IMPLEMENTED |
| DEC-LOCALE | P4a | (session decision) | 7.3, 13 | T | IMPLEMENTED |
| DEC-COMMIT | P0 | (session decision) | 16 | P | IMPLEMENTED |
| DEC-CRAWL-SCOPE | P2a | (session decision) | 8.3, 16, 17 | T | IMPLEMENTED |
| DEC-PLAN-FIXES | P1 | (session decision) | 3.4, 3.5, 5.1, 5.2, 6.1, 14, 15.6, 16 | P | IMPLEMENTED |
| DEC-P2-SPLIT | P2a | (session decision) | 15.6, 16 | P | IMPLEMENTED |
| DEC-P3-SPLIT | P3a | (session decision) | 15.6, 16 | P | IMPLEMENTED |
| DEC-P4-SPLIT | P4a | (session decision) | 15.6, 16 | P | IMPLEMENTED |
| DEC-RELAY-ROLE | P4a | (session decision) | 11.4 | T | IMPLEMENTED |
| DEC-SCOPE-SEL | P4a | (session decision) | 6.4 | T | IMPLEMENTED |
| DEC-EXPLAIN-ONDEMAND | P4b | (session decision) | 6.3 | T | IMPLEMENTED |
| DEC-THINKING-TOKENS | P4b | (session decision) | 9 | T | IMPLEMENTED |
| DEC-DISPOSER-ROLE | P4b | (session decision) | 11.4 | T | IMPLEMENTED |
| DEC-P5-SPLIT | P5a | (session decision) | 15.6, 16 | T | IMPLEMENTED |
| DEC-LOAD-HARNESS | P5a | (session decision) | 14, 15.2 | T | IMPLEMENTED |
| DEC-LOG-METRICS | P5a | (session decision) | 14 | T | IMPLEMENTED |
| DEC-RKG-ORDER | RKG-0 | (session decision) | 16, RKG | T | IMPLEMENTED |
| FUT-01 | — | (session decision) | 17 | — | DEFERRED(DEC-RESCAN) |
| FUT-02 | — | (session decision) | 17 | — | DEFERRED(ING-03) |
| FUT-03 | — | (session decision) | 17 | — | DEFERRED(AGT-31) |
| FUT-04 | — | (session decision) | 17 | — | DEFERRED(DEC-CRAWL-SCOPE) |

### A.24 Rule Governance Workbench (RGW)

Rows from `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` §3. Rows with spec § `RGW-6` are from
`docs/superpowers/specs/2026-12-14-rgw-6-live-run-lessons-design.md` §3.

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| RGW-API-01 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-02 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-03 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-04 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-05 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-06 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-07 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-API-08 | RGW-1 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-WEB-01 | RGW-2 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-WEB-02 | RGW-2 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-WEB-03 | RGW-2 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-UX-01 | RGW-3 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-UX-02 | RGW-3 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-UX-03 | RGW-3 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-UX-04 | RGW-4 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-UX-05 | RGW-4 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-TF-01 | RGW-5 | (session decision) | RGW | T | IMPLEMENTED |
| RGW-OPS-01 | RGW-5 | (session decision) | RGW | P | IMPLEMENTED |
| RGW-OPS-02 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| RGW-API-09 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| RGW-API-10 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| RGW-API-11 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| RGW-API-12 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| RGW-UX-06 | RGW-6 | (session decision) | RGW-6 | P | IMPLEMENTED |
| RGW-UX-07 | RGW-6 | (session decision) | RGW-6 | P | IMPLEMENTED |
| RGW-TF-02 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| RGW-TF-03 | RGW-6 | (session decision) | RGW-6 | T | IMPLEMENTED |
| DEC-RGW-ORDER | RGW-1 | (session decision) | 16, RGW | T | IMPLEMENTED |

Rows with spec § `PERF` are from `docs/superpowers/specs/2026-12-17-crawler-performance-testing-design.md`
("Testing").

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| PERF-01 | PERF-1 | (session decision) | PERF | C | IMPLEMENTED |
| PERF-02 | PERF-1 | (session decision) | PERF | C | IMPLEMENTED |
| PERF-03 | PERF-1 | (session decision) | PERF | T | IMPLEMENTED |
| PERF-04 | PERF-1 | (session decision) | PERF | T | IMPLEMENTED |
| PERF-05 | PERF-1 | (session decision) | PERF | C | IMPLEMENTED |
| PERF-06 | PERF-1 | (session decision) | PERF | T | IMPLEMENTED |
| PERF-07 | PERF-1 | (session decision) | PERF | T | IMPLEMENTED |
| DEC-PERF-ORDER | PERF-1 | (session decision) | 16, PERF | T | IMPLEMENTED |

### A.25 Regulatory Knowledge Graph (RKG)

Rows from `docs/superpowers/specs/2026-12-24-ruleset-carry-forward-design.md` §7 and
`docs/superpowers/specs/2026-12-29-catalog-diff-design.md`.

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| RKG-01 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-02 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-03 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-04 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-05 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-06 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-07 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-08 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-09 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-10 | RKG-0 | (session decision) | RKG | P | IMPLEMENTED |
| RKG-11 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-12 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-13 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-14 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-15 | RKG-0 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-16 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-17 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-18 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-19 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-20 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-21 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-22 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-23 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-24 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |
| RKG-25 | RKG-1 | (session decision) | RKG | T | IMPLEMENTED |