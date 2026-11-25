# Phase 2b — Normalize Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn every raw artifact stored by P2a into deterministic, schema-validated normalized units with exact citations (NIST SP 800-53 Rev. 5 from OSCAL JSON, HIPAA 45 CFR Parts 160/162/164 from eCFR XML), each successful run opening a `DRAFT_PARSED` draft, and give all three runtimes one shared OpenTelemetry observability library.

**Architecture:** Core holds an I/O-free normalization domain: neutral parse trees, two pure record builders, the reuse key, run and draft records, and a `NormalizationService` behind ports. Adapters hold the byte-level parsers (Jackson for OSCAL, hardened StAX for eCFR), the offline JSON Schema validator and the JDBC repository (Flyway `V6`). The ingestion job runs normalization in-process after its source checks; the exit code still depends only on the checks (DEC-ACK). A new runtime-ring module, `comply-observability`, owns tracing, metrics export, the log format and `TenantRefHasher` for the API, the worker and the job.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, Jackson 2.19.2 (Boot-managed), StAX (JDK), networknt `json-schema-validator` 1.5.9, Micrometer Observation and Tracing with `micrometer-tracing-bridge-otel` and `opentelemetry-exporter-otlp` (Boot-managed), `micrometer-registry-otlp` and `micrometer-registry-prometheus` (Boot-managed), Flyway, PostgreSQL and fake GCS in Testcontainers, WireMock 3.13.2, ArchUnit 1.4.1.

**Specs:** `docs/superpowers/specs/2026-11-23-phase-2b-normalize-design.md` (P2b, Gate A approved 2026-11-23, TEST-05 split), governed by `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (umbrella). Where they disagree the umbrella governs.

**Status:** Approved at Gate B (human, 2026-11-24, "Approve"; decisions 1–35 as written, including the human items 1–7 and 19–21).

## Global Constraints

- Java 17 language level: no pattern-matching `switch`, no record patterns; `instanceof` patterns are fine.
- Every requirement has an ID. A test method's name starts with the ID(s) without hyphens (`NORM07_...`) and carries one `@Tag("NORM-07")` per ID; the uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An untagged `@Test` is forbidden.
- Every implementing class or file carries `@Implements({...})` (Java, including test Java) or a first-line `# implements:` / `-- implements:` / `<!-- implements: -->` comment (`.yaml`, `.yml`, `.sql`, `.xml`). JSON files cannot carry a comment: the class that loads them carries the IDs.
- Verification kinds: `T` needs a passing tagged test **and** an implements location; `C` needs a location or a test; `P` needs a mention in `docs/superpowers/evidence/*`. A skipped or not-run mapped test blocks `verified`, so never use JUnit assumptions on a tagged test.
- Test keys are `declaringClass#method`. Do not put tagged `@Test` methods in an abstract base class. Shared test logic lives in static helper methods (the parser contract below is a static helper class, not an abstract test).
- `comply-core` stays framework-free: no Spring, Jackson, Micrometer, OpenTelemetry or Google classes (the existing enforcer rule). Add `comply-observability` to its banned list.
- No test contacts a live authority or any network (PRE-06, TEST-16). Fixtures were downloaded once, with approval, on 2026-11-23; nothing is downloaded again.
- No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning (PRE-05). The only Terraform change is a text edit to two modules in Task 9 (decision 20), with no plan or apply.
- Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Never add the DEC-CRED credential to any allowlist or ignore file. New `.gitleaksignore` or allowlist entries need an explicit human decision.
- The Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `.github` except append-only `ci.yml`) is not touched.
- Per-task local commits on `worktree-comply-crawler-normalizer-scan`. Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash or rebase (`.gitleaksignore` fingerprints contain commit SHAs).
- Never weaken a test (PROC-04). Every changed assertion in an existing test is listed in `docs/superpowers/evidence/P2b-gate.md` with the reason.
- No unit text, prose, document content or exception message in any log, span, metric or failure field (OBS-03). Exceptions are logged by simple class name only.
- Build commands (run from the worktree root; never `cd`):
  - Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a`
  - Phase check while building P2b (reports, does not fail on open rows): same with `-Dcomply.phase=P2b`
  - Gate (Task 11 only): same with `-Dcomply.phase=P2b -Dcomply.gate=true`
  - Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ReuseKeyTest -Dsurefire.failIfNoSpecifiedTests=false`
  - Integration test: replace `test -Dtest=` with `verify -Dit.test=` and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`.
- Fixed values:
  - Parser ids: `oscal-catalog-json`, `ecfr-full-xml` (the `parser:` values in `sources/*.yaml`; unchanged, because a rename would change the registry hash). Both at `ParserVersion` 1.
  - Canonical schema version: `canonical/1`.
  - eCFR edition note, verbatim: `eCFR editorial compilation; not the official legal edition`.
  - Input bound: 200 MB (209,715,200 bytes), the P2a decompressed bound.
  - Jackson limits: nesting depth 64, string length 1,000,000 characters, number length 100, document length 209,715,200 bytes.
  - StAX: `SUPPORT_DTD=false`, `IS_SUPPORTING_EXTERNAL_ENTITIES=false`, `IS_REPLACING_ENTITY_REFERENCES=false`, `jdk.xml.entityExpansionLimit=1`, `jdk.xml.maxGeneralEntitySizeLimit=1000000`, `jdk.xml.totalEntitySizeLimit=209715200`, `jdk.xml.elementAttributeLimit=50`, `jdk.xml.maxElementDepth=64`.
  - Metric names: `comply.normalization.runs` (tags `source_id`, `status`, `reason`), `comply.normalization.units` (tags `source_id`, `kind`), `comply.normalization.duration` (tag `source_id`). Span: `comply.normalize`. Log event: `normalization_result`.
  - Export switch: `comply.observability.metrics.export` = `otlp | prometheus | none`. Endpoint: `OTEL_EXPORTER_OTLP_ENDPOINT`.

## Spec corrections and decisions for Gate B

These change or narrow the P2b spec. Items marked **human** need an explicit decision at Gate B; the rest are corrections this plan makes, recorded in `P2b-gate.md`.

1. **human. OSCAL version.** The pinned catalog (oscal-content v1.6.0) states `oscal-version` **1.2.3**; umbrella §8.4 says "OSCAL 1.1.x". The plan vendors the official 1.2.3 catalog schema (`usnistgov/OSCAL` release v1.2.3, `oscal_catalog_schema.json`, JSON Schema draft-07) and supports exactly that version; any other `oscal-version` fails `SCHEMA_INVALID`. Task 1 proves the schema accepts the full downloaded catalog before any parser is written. If the human rejects 1.2.3, Task 1 stops.
2. **human. JSON Schema validator version.** networknt `json-schema-validator` 1.5.9 (built on Jackson 2.18.x, compatible with Boot's 2.19.2). The newest, 2.0.8, is built on Jackson 2.22.1, newer than Boot's, which risks runtime skew. The version is a parent-pom property; Task 1 checks it for known CVEs when it is added.
3. **human. NOTE.** The downloaded eCFR parts contain no `NOTE` or `EDNOTE` elements. Each section's `CITA` (its Federal Register source citations) becomes a `NOTE` unit; `NOTE` and `EDNOTE`, if they ever appear, also become `NOTE`. The fixture's "one note" is therefore a `CITA`.
4. **human. TEST-06 renames.** TraceabilityIT rule 4 makes a test's name prefix equal its tag set, so "adding a tag" means renaming five tests to add the `TEST06_` prefix (list in Task 11). No assertion changes.
5. **human. Approved module list.** `ReactorStructureTest.APPROVED_MODULES` gains `comply-observability` (an addition to an exact list).
6. **human. Actuator port tests.** The TF-07 port change (Task 9) touches three test files: `ApiRuntimeIT`, `ApiInfoIT` and `ScanWorkerIT`. Only the port they call changes. `ObservabilityIT` is unchanged: its raw-socket checks call the serving port and still expect 404.
7. **human. Provisional dispositions.** `normalization_run`, `normalized_unit` and `catalog_draft` use `POL-REG-EVIDENCE` (spec §3.5); a draft never published would be `POL-OPS-ATTEMPT`, which needs P3 state to express and is recorded as a known limitation.
8. `DraftState` lives in `comply-core/review` (umbrella §6.3 names that package), not `normalization`.
9. Fixture dates: each eCFR part was downloaded at its own latest amendment date, as the job fetches it (Parts 160 and 164: 2026-11-19; Part 162: 2026-05-26), not at one shared date. The versions JSON files only chose the dates and are not checked in (their hashes are in `PROVENANCE.md`).
10. Contract test (TEST-05): the spec's "one abstract contract test both parsers extend" becomes a static helper class (`ParserContract`) called from one tagged test per parser, because tagged tests in an abstract base never verify (Global Constraints).
11. `RawArtifactStore` gains `open(String)` for streaming. It is a default method over `read` (fakes keep working); `GcsRawArtifactStore` overrides it with a streaming reader.
12. Meter tags use `source_id`, like the P2a meters, not `source`.
13. Log keys: `normalization_result` uses `source_id`, `request_key`, `artifact_hash` (a 19-character prefix, `sha256:` plus 12 hex), `parser_id`, `parser_version`, `status`, `failure_reason`, `unit_count`, `duration_ms`, `error_type`. New in the register's `logAttributes` and in `PurposeRegisterIT`'s test-local vocabulary: `request_key`, `parser_id`, `status`, `failure_reason`, `unit_count`. That vocabulary set is extended, not loosened.
14. Locators the spec leaves open: an OSCAL part without an `id` (2,931 `assessment-objects` parts in the catalog) is `<parent locator>/~<name>.<n>`; an undesignated eCFR paragraph is `<section>(u<n>)`; a definition is `<section>(def:<Term-With-Hyphens>)`; a section's citation is `<section>(cita)`; a `NOTE`/`EDNOTE` is `<section>(note<n>)`; a section outside any subpart omits the subpart segment. eCFR subpart ranges such as `B-C` are kept as written.
15. The JSON log format (`comply/logback-json.xml`) moves from `comply-adapters` to `comply-observability` with `TenantRefHasher` (spec §3.6 "shared"); its content is unchanged.
16. Task 9: the job gains `spring-boot-starter-actuator` (Micrometer and tracing auto-configuration) but no web server; its hand-made `SimpleMeterRegistry` bean is removed.
17. A FAILED artifact is retried on every run until it succeeds or new content arrives (no SUCCEEDED run holds its key). Each retry writes another FAILED row. Recorded as a known limitation.
18. P2a carry-overs fixed here (final-review rows 99 and 108): `telemetry.recorded` moves out of the per-request `try` in `IngestionRun`, and the unrecorded log gains `error_type` (simple class name only).
19. **human. Core bounded context.** `ArchitectureTest.CORE_PACKAGES` gains `normalization` (an addition to an exact list; every other rule still applies to it). Task 2.
20. **human. Observability ring and management port.** `ArchitectureTest` bans `..observability..` from core, forbids it from depending on adapters or runtimes, and excludes it from the core package rule like the other rings. Actuator moves to `management.server.port` (`${COMPLY_MANAGEMENT_PORT:8081}`); `/livez` and `/readyz` stay on the serving port for the Cloud Run probes. `infra/terraform/modules/cloudrun-service/main.tf` and `comply-stack/main.tf` get the matching text edit, with no plan or apply. Task 9.
21. **human. Meter tag guard.** `ComplyMeterTagGuard` denies (never registers) any `comply.*` meter whose tag keys are not all in `source_id`, `outcome`, `status`, `reason`, `kind`, `error`. Task 9.
22. The source-check span `comply.source.check` is a point span recorded with the check, because wrapping the check would change P2a's core `IngestionRun`. Its duration stays on the existing `comply.fetch.duration` timer. Task 10.
23. StAX entity size limits are set to 1,000,000 and the input bound, not 1 (Global Constraints); with entities forbidden they never apply. A limit breach surfaces as an `XMLStreamException` whose message contains `JAXP000`, mapped to `INPUT_TOO_LARGE`; any other `XMLStreamException` is `PARSE_ERROR`. Task 7.
24. With `SUPPORT_DTD=false` the JDK reader reports a `DTD` event instead of throwing. The parser itself rejects `DTD`, `ENTITY_REFERENCE`, `ENTITY_DECLARATION` and `NOTATION_DECLARATION` events with `XML_FORBIDDEN_CONSTRUCT`. Task 7.
25. The 200 MB bound is one helper, `InputBound` (`bounded`, `exceeded`, `MAX_INPUT_BYTES`), shared by both parsers, instead of a `BoundedInputStream` class. Task 6.
26. A stream that breaks while the XML parser reads it is `PARSE_ERROR`: the JDK wraps the read failure without a stable marker. A failed `open` is still `ARTIFACT_UNREADABLE` (Task 8). Task 7.
27. `ParserContract` is a static helper in the `adapters/normalize` test package, not a test-jar export. Task 6.
28. The OSCAL size and depth test is tagged `TEST-06` only: SEC-17 covers XML parsers. Task 6.
29. `NormalizationService.Result` reports requests whose stored artifact could not be read as `Unread(sourceId, requestKey, errorType)`; `IngestionRun.Result` carries `Unrecorded(check, errorType)`. Both are logged, never thrown. Tasks 8 and 10.
30. A telemetry failure is swallowed and logged (`normalization_telemetry_failed`): it never fails the artifact and never runs the work twice. Task 10.
31. The V6 migration moves the `schemaVersion` reported by `/actuator/info` from 5 to 6, so `ApiRuntimeIT:91` and `ApiInfoIT:50` pin 6. The assertions stay exact. Task 5.
32. The job sets `management.tracing.sampling.probability: 1.0` so every artifact and check is traced. Task 10.
33. The job tests capture spans with a small `RecordingSpanExporter` bean instead of adding `opentelemetry-sdk-testing`. Task 10.
34. `UpstreamStubs` serves the real fixtures plus per-test trailing whitespace, so content hashes, and with them reuse keys, never collide across job tests. Task 10.
35. Register rows: `OBS-29` is added in Task 9 Step 1, before any test cites it (TraceabilityIT rule 5); `TEST-17` is added in Task 11.
36. **human (2026-11-24, during Task 1). RFC 3339 `date-time`.** Six `last-modified` values in the pinned catalog use the offset `-00:00`, which RFC 3339 §4.3 allows and the OSCAL schema's own pattern accepts, but networknt 1.5.9's built-in `date-time` format rejects. `OfflineJsonSchemas` replaces the built-in `date-time` format with an RFC 3339 one that accepts `-00:00`; every other format assertion stays on, including the canonical run schema's `date-time` (Task 4). Format assertions are never disabled. Task 1.
37. **human (2026-11-24, during Task 1). Excerpt size.** "Under 200 KB" in Task 1 means under 200 KiB (204,800 bytes); the trimmed `catalog-excerpt.json` is 201,319 bytes and stands.
38. **human (2026-11-24, during Task 2). `BuildContext` placement.** ARCH-02 requires every class in `..application.port..` to be an interface, so `BuildContext` is a top-level record `io.github.mjh5153.comply.normalization.domain.BuildContext` (same components and checks), not a record nested in `DocumentBuilder`. ARCH-02 is unchanged. Code outside `normalization.domain` imports it; builders in that package use it unqualified. Also in Task 2: `CanonicalSchemaVersion` declares `FORMAT` before `CURRENT` so that `CURRENT` can be constructed.
39. **human (2026-11-24, during Task 3). Builder layering and immutability.** ARCH-04 forbids `..domain..` from depending on `..application..`, and the builders live in `normalization.domain`, so `DocumentBuilder` is the domain interface `io.github.mjh5153.comply.normalization.domain.DocumentBuilder` (same methods); the other four ports stay in `normalization.application.port`. ARCH-05 requires every field in `..domain..` to be final, so `HipaaRecordBuilder`'s private `Section` state is immutable (a new value per change, or local variables in the build) with the same behaviour and the same tests; mutable holders such as `AtomicReference` are not used. The `Section` code shown in Task 3 is superseded by that redesign. `EcfrDesignators.Entry` and `EcfrDesignators.Placement` are records at `EcfrDesignators` level, not nested in `Path`. ArchitectureTest is unchanged.
40. **human (2026-11-25, during Task 8). Failure table governs run construction.** The Task 8 failure table maps any other `RuntimeException` to `FAILED` / `INTERNAL_ERROR`, so `NormalizationService` builds the succeeded `NormalizationRun` (`NormalizationRun.succeeded(...)`, `RecordedInstant.now(clock)`) inside the `try` that wraps `recordSuccess`, not before it; a `RuntimeException` there is recorded as a FAILED run, never `UNRECORDED`. `NormalizationServiceTest` gains a test that a `RuntimeException` from `recordSuccess` gives `FAILED` / `INTERNAL_ERROR` with the simple class name.

## File Structure

Core (`platform/comply-core/src/main/java/io/github/mjh5153/comply/`):

| File | Responsibility |
|---|---|
| `normalization/domain/ParserId.java` | Parser ids with wire names and current versions |
| `normalization/domain/ParserVersion.java`, `CanonicalSchemaVersion.java` | Version values |
| `normalization/domain/ReuseKey.java` | Hash + parser + version + schema version; its advisory lock key |
| `normalization/domain/UnitKind.java` | The eleven unit kinds and which parser may emit each |
| `normalization/domain/NormalizedUnit.java` | One unit: locator, parent, ordinal, kind, immutable typed body |
| `normalization/domain/NormalizedDocument.java` | A builder's output: ordered units, source times, edition note |
| `normalization/domain/NormalizationFailure.java`, `NormalizationException.java` | Fixed failure reasons |
| `normalization/domain/NormalizationStatus.java`, `NormalizationOutcome.java` | Run status; per-artifact outcome (adds REUSED, LOCKED_ELSEWHERE, UNRECORDED) |
| `normalization/domain/NormalizationRun.java` | One run row |
| `normalization/domain/CatalogDraft.java` | Draft workflow row |
| `normalization/domain/UnitBody.java`, `UnitList.java` | Immutable unit body tree; ordered unit accumulator for the builders |
| `normalization/domain/ParsedSource.java` | Neutral trees: `JsonDocument`, `XmlDocument`, `XmlElement`, `XmlText` |
| `normalization/domain/BuildContext.java` | What P2a recorded about the artifact, handed to a builder (decision 38) |
| `normalization/domain/NistRecordBuilder.java` | OSCAL tree to units (pure) |
| `normalization/domain/EcfrDesignators.java` | eCFR paragraph designator rules |
| `normalization/domain/HipaaRecordBuilder.java` | eCFR tree to units, NORM-09 rule table (pure) |
| `normalization/domain/DocumentBuilder.java` | Pure tree-to-units contract the builders implement (decision 39) |
| `normalization/application/port/ArtifactParser.java`, `CanonicalValidator.java`, `NormalizationRepository.java`, `NormalizationTelemetry.java` | Ports |
| `normalization/application/NormalizationReport.java` | Per-artifact result for logs and telemetry |
| `normalization/application/NormalizationService.java` | Picks work, reuse, lock, parse, build, validate, record |
| `review/domain/DraftState.java` | Umbrella §6.3 machine |
| `ingestion/application/port/RawArtifactStore.java` (changed) | Default `open(String)` |
| `ingestion/application/IngestionRun.java` (changed) | Carry-overs |

Adapters (`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/`):

| File | Responsibility |
|---|---|
| `normalize/oscal/OscalCatalogParser.java` | Bounded Jackson read, OSCAL schema check, neutral tree |
| `normalize/oscal/OscalSchemas.java` | Vendored OSCAL schemas by `oscal-version` |
| `normalize/ecfr/EcfrXmlParser.java` | Hardened StAX to neutral tree |
| `normalize/ecfr/HardenedXmlInputFactory.java` | The StAX settings and limits |
| `normalize/InputBound.java` | 200 MB input bound |
| `normalize/schema/OfflineJsonSchemas.java` | networknt factory with classpath-only loading |
| `normalize/schema/NetworkntCanonicalValidator.java` | `CanonicalValidator` |
| `normalize/CanonicalJson.java` | Deterministic JSON for units and goldens |
| `jdbc/JdbcNormalizationRepository.java` | `NormalizationRepository` |
| `store/GcsRawArtifactStore.java` (changed) | Streaming `open` |
| `resources/db/migration/V6__normalization.sql` | Tables, triggers, grants |
| `resources/comply/schemas/oscal/1.2.3/oscal_catalog_schema.json` | Vendored, unmodified |
| `resources/comply/schemas/canonical/1/nist-unit.schema.json`, `hipaa-unit.schema.json`, `run.schema.json` | Canonical schemas |

Adapters tests (`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/` unless noted): `Fixtures`, `OscalSchemaFixtureTest`, `schema/OfflineJsonSchemasTest`, `oscal/OscalCatalogParserTest`, `ecfr/EcfrXmlParserTest`, `NistGoldenTest`, `HipaaGoldenTest`, `Goldens`, `ParserContract` (static helper), `OscalParserContractTest`, `EcfrParserContractTest`, `schema/NetworkntCanonicalValidatorTest`, `CanonicalJsonTest`; `jdbc/JdbcNormalizationRepositoryIT`, `jdbc/PurposeRegisterIT` (vocabulary), `store/GcsRawArtifactStoreIT` (one test added). Fixtures: `src/test/resources/fixtures/normalize/` (`PROVENANCE.md`, `nist/catalog-excerpt.json`, `ecfr/part-160.xml`, `ecfr/part-162.xml`, `ecfr/part-164.xml`, `golden/*.json`). Hostile inputs are built inside the tests.

Observability (new module `platform/comply-observability/`, package `io.github.mjh5153.comply.observability`):

| File | Responsibility |
|---|---|
| `pom.xml` | Actuator, tracing bridge, OTLP exporter, OTLP and Prometheus registries |
| `ObservabilityEnvironment.java` | `EnvironmentPostProcessor`: export switch and endpoint to Boot properties |
| `ComplyObservabilityAutoConfiguration.java` | Registers the tag guard |
| `ComplyMeterTagGuard.java` | Denies `comply.*` meters with unapproved tag keys |
| `TenantRefHasher.java` (moved) | HMAC tenant reference |
| `resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`, `META-INF/spring.factories` | Registration |
| `resources/comply/logback-json.xml` (moved) | JSON log format |

Runtimes: `comply-api` and `comply-scan-worker` depend on `comply-observability`; `application.yaml` gains `management.server.port`. `comply-ingestion`: `IngestionConfiguration` (wiring), `MicrometerIngestionTelemetry` (Observation API), `MicrometerNormalizationTelemetry` (new), `IngestionRunner` (normalization step and logs). Job tests: `MicrometerNormalizationTelemetryTest`, `RecordingSpanExporter`, `FailingNormalizations`, `IngestionJobIT` and its stubs. Core tests add `NormalizationFakes`; `IngestionRunTest` gains the carry-over tests.

Traceability check: `ReactorStructureTest` (module list), `ArchitectureTest` (decisions 19 and 20). Docs: `docs/runbooks/ingestion.md`, `docs/superpowers/evidence/P2b-gate.md`, umbrella register rows.

## Requirement map

Every P2b row (31), the new OBS-29, the task, the implements location and the verifying tests.

| ID | Task | Implements location | Verifying test |
|---|---|---|---|
| DOM-01 | 2, 3 | `UnitKind`, `NormalizedUnit`, `UnitBody`, `NormalizationStatus`, `NormalizationRun`, both builders | `NormalizedUnitTest.DOM01_aUnitBodyIsAnImmutableSortedNeutralTree`, `NormalizationRunTest.DOM01_aRunIsEitherSucceededWithUnitsOrFailedWithAFixedReasonAndNoUnits` |
| NORM-01 | 2 | `UnitKind`, `NormalizedUnit` | `NormalizedUnitTest.NORM01_theMinimumRecordTypesExist` |
| NORM-02 | 2, 5 | `NormalizationRun`, `JdbcNormalizationRepository`, `V6__normalization.sql` | `NormalizationRunTest.NORM02_INV15_TEST15_...`, `JdbcNormalizationRepositoryIT.TEST15_INV15_NORM02_...` |
| NORM-03 | 2, 5 | `DraftState`, `CatalogDraft`, `NormalizationRepository`, `JdbcNormalizationRepository`, `V6__normalization.sql` | `DraftStateTest.NORM03_AGT02_DATA10_...`, `JdbcNormalizationRepositoryIT.DATA10_NORM03_...` |
| DATA-10 | 2, 5 | same as NORM-03 | same as NORM-03 |
| DATA-23 | 2, 5 | `NormalizationRun`, `NormalizationRepository`, `JdbcNormalizationRepository`, `V6__normalization.sql` | `JdbcNormalizationRepositoryIT.DATA23_...` |
| AGT-02 | 2, 8 | `DraftState`, `NormalizationService` | `DraftStateTest.NORM03_AGT02_DATA10_...`, `NormalizationServiceTest.AGT02_...` |
| FR-04 | 2, 3, 4, 6, 7 | `NormalizedDocument`, `UnitBody`, `ArtifactParser`, `DocumentBuilder`, `UnitList`, both builders, `CanonicalJson`, both parsers | `NormalizedDocumentTest.FR04_...`, `NistRecordBuilderTest.ARCH10_FR04_...`, `HipaaRecordBuilderTest.FR04_...`, `CanonicalJsonTest.FR04_TEST02_...`, `OscalParserContractTest.TEST05_FR04_...`, `EcfrParserContractTest.TEST05_FR04_...` |
| ARCH-10 | 2, 3, 6, 7 | `ParserId`, `ParsedSource`, `ArtifactParser`, both builders, both parsers | `ParserIdTest.ARCH10_...`, `NistRecordBuilderTest.ARCH10_FR04_...` |
| NORM-04 | 1, 6 | `OfflineJsonSchemas`, `OscalSchemas`, `OscalCatalogParser` | `OscalSchemaFixtureTest.NORM04_...` (two), `OscalCatalogParserTest.NORM04_FR05_...`, `OscalCatalogParserTest.NORM04_onlyThePinnedOscalVersionIsAccepted` |
| NORM-05 | 3, 6 | `NistRecordBuilder` | `NistRecordBuilderTest.NORM05_NORM06_...`, `NistGoldenTest.TEST02_AC04_NORM05_NORM06_...`, `NistGoldenTest.NORM05_NORM06_...` |
| NORM-06 | 3, 6 | `NistRecordBuilder` | same as NORM-05 |
| NORM-07 | 7 | `HardenedXmlInputFactory`, `EcfrXmlParser` | `EcfrXmlParserTest.TEST06_SEC17_NORM07_...` (four), `EcfrXmlParserTest.NORM07_...` |
| NORM-08 | 3, 7 | `EcfrDesignators`, `HipaaRecordBuilder` | `EcfrDesignatorsTest.NORM08_...` (three), `HipaaRecordBuilderTest.NORM08_...`, `HipaaGoldenTest.TEST02_AC04_NORM08_NORM09_...`, `HipaaGoldenTest.NORM08_NORM09_...` |
| NORM-09 | 3, 7 | `HipaaRecordBuilder` rule table | `HipaaRecordBuilderTest.NORM09_...`, `HipaaGoldenTest.TEST02_AC04_NORM08_NORM09_...`, `HipaaGoldenTest.NORM08_NORM09_...` |
| NORM-10 | 2, 3, 8 | `NormalizedDocument`, `HipaaRecordBuilder`, `NormalizationService` | `HipaaRecordBuilderTest.NORM10_...`, `NormalizationServiceTest.NORM10_...` |
| SEC-17 | 7 | `HardenedXmlInputFactory`, `EcfrXmlParser` | `EcfrXmlParserTest.TEST06_SEC17_NORM07_...` (four), `EcfrXmlParserTest.TEST06_SEC17_...` |
| FR-05 | 1, 2, 4, 5, 6, 8 | `OfflineJsonSchemas`, `CanonicalValidator`, `NetworkntCanonicalValidator`, `V6__normalization.sql`, `OscalCatalogParser`, `NormalizationService` | `OfflineJsonSchemasTest.FR05_aRemoteRefIsNeverFetched`, `NetworkntCanonicalValidatorTest.FR05_...` (three), `OscalCatalogParserTest.NORM04_FR05_...`, `JdbcNormalizationRepositoryIT.FR05_...`, `NormalizationServiceTest.FR05_...` |
| ING-14 | 8, 10 | `NormalizationService`, `IngestionRunner` | `NormalizationServiceTest.ING14_...` (four), `GcsRawArtifactStoreIT.ING14_...`, `IngestionJobIT.ING14_AC04_...` |
| ING-18 | 2 | `ReuseKey`, `ParserId`, `ParserVersion`, `CanonicalSchemaVersion` | `ReuseKeyTest.ING18_DATA40_...` |
| DATA-40 | 2, 5 | `ReuseKey`, `JdbcNormalizationRepository`, `V6__normalization.sql` | `ReuseKeyTest.ING18_DATA40_...`, `JdbcNormalizationRepositoryIT.INV11_REL07_DATA40_...` |
| REL-07 | 2, 5, 8, 10 | `ReuseKey`, `NormalizationOutcome`, `NormalizationRepository`, `JdbcNormalizationRepository`, `NormalizationService` | `ReuseKeyTest.INV11_REL07_...`, `JdbcNormalizationRepositoryIT.INV11_REL07_DATA40_...`, `NormalizationServiceTest.ING14_REL07_INV11_...`, `NormalizationServiceTest.REL07_...` (two), `IngestionJobIT.INV11_REL07_...` |
| INV-11 | 2, 5, 8, 10 | `ReuseKey`, `NormalizationRepository`, `JdbcNormalizationRepository`, `V6__normalization.sql`, `NormalizationService` | `ReuseKeyTest.INV11_REL07_...`, `JdbcNormalizationRepositoryIT.INV11_REL07_DATA40_...`, `NormalizationServiceTest.ING14_REL07_INV11_...`, `NormalizationServiceTest.INV11_...`, `IngestionJobIT.INV11_REL07_...` |
| INV-12 | 5, 8 | `V6__normalization.sql`, `NormalizationService` | `JdbcNormalizationRepositoryIT.INV12_...` (two), `NormalizationServiceTest.INV12_...` |
| INV-15 | 2, 5 | `NormalizationRun`, `JdbcNormalizationRepository`, `V6__normalization.sql` | `NormalizationRunTest.NORM02_INV15_TEST15_...`, `JdbcNormalizationRepositoryIT.TEST15_INV15_NORM02_...` |
| TEST-15 | 2, 5 | `NormalizationRun`, `JdbcNormalizationRepository` | same as INV-15 |
| OBS-07 | 2, 10 | `NormalizationFailure`, `NormalizationException`, `NormalizationOutcome`, `NormalizationTelemetry`, `NormalizationReport`, `MicrometerNormalizationTelemetry`, `IngestionRunner` | `MicrometerNormalizationTelemetryTest.OBS07_...` (four), `IngestionJobIT.OBS07_OBS29_...`, `IngestionJobIT.OBS07_OBS03_...` |
| OBS-29 | 9, 10 | `ObservabilityEnvironment`, `ComplyMeterTagGuard`, `ComplyObservabilityAutoConfiguration`, `MicrometerNormalizationTelemetry`, `MicrometerIngestionTelemetry` | `ObservabilityEnvironmentTest.OBS29_...` (three), `ComplyMeterTagGuardTest.OBS29_...`, `ComplyObservabilityContextTest.OBS29_...`, `IngestionJobIT.OBS07_OBS29_...`, `IngestionJobIT.OBS29_...` |
| TEST-02 | 1, 4, 6, 7 | `Fixtures`, `PROVENANCE.md`, `CanonicalJson`, `Goldens` | `CanonicalJsonTest.FR04_TEST02_...`, `NistGoldenTest.TEST02_AC04_...`, `HipaaGoldenTest.TEST02_AC04_...` |
| TEST-05 | 6, 7 | `ParserContract` | `OscalParserContractTest.TEST05_FR04_...`, `EcfrParserContractTest.TEST05_FR04_...` |
| TEST-06 | 6, 7, 11 | `InputBound`, `OscalCatalogParser`, `EcfrXmlParser` | `OscalCatalogParserTest.TEST06_...`, `EcfrXmlParserTest.TEST06_...` (five), plus the five renamed P1/P2a tests (Task 11) |
| AC-04 | 6, 7, 10 | the golden tests and the job test | `NistGoldenTest.TEST02_AC04_...`, `HipaaGoldenTest.TEST02_AC04_...`, `IngestionJobIT.ING14_AC04_...` |

Register rows added by this plan: `OBS-29` (P2b, Task 9 Step 1, before any test cites it) and `TEST-17` (P3, "(session decision)", §15.2: contract tests for REST/OpenAPI, split from TEST-05 at Gate A; Task 11). TF-07 (Phase 1) stays verified through the changed port: `TF07_healthAndPrometheusEndpointsAreExposed` and `TF07_scanWorkerExposesHealthWithoutDetailsAndPrometheusAndNothingElse` (Task 9). DEC-ACK stays verified through the new `IngestionRunTest.DECACK_...` (Task 8) and `IngestionJobIT.DECACK_...` (Task 10) tests.

---

### Task 1: Fixtures, vendored OSCAL schema, offline schema loading, full-catalog schema check

The one-time download is approved and **already done** (2026-11-23). The files are in the scratchpad, not in git:

| File (scratchpad `p2b-dl/`) | Source | SHA-256 |
|---|---|---|
| `nist-catalog.json` | `https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json` | `64ca6b4161de51ab6af098a7d101d326f14c95e1abf721396cd8a049e8115eeb` |
| `oscal_catalog_schema-1.2.3.json` | `https://github.com/usnistgov/OSCAL/releases/download/v1.2.3/oscal_catalog_schema.json` | `ab95836e9e8dfeb6fde80007f6cc76fa3192f595d427c751a3f3923c3f474fc2` |
| `versions-160.json` | `https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=160` | `572d38c7b841ee9c1e4f1dbd038899f32891243a909b47acdd299593bc799eda` |
| `versions-162.json` | `…?part=162` | `1b416673831585a9961a3cd2a665bab469e90360d94ee074b7c1e130500084ba` |
| `versions-164.json` | `…?part=164` | `7ec61a2a14291214256304a0ac1c13e53166679f26734d99d94c7e0954d334d2` |
| `full-160.xml` | `https://www.ecfr.gov/api/versioner/v1/full/2026-11-19/title-45.xml?part=160` | `1a566e0a2ab4b14d70c9941203ecaf9a8cabdc1e7dce6dfdd8fa1a64e129b0f2` |
| `full-162.xml` | `https://www.ecfr.gov/api/versioner/v1/full/2026-05-26/title-45.xml?part=162` | `10a3f78bfdf79d3878b001f7d2422fac988e8f5dac6ea90cdc8dde59d3b25382` |
| `full-164.xml` | `https://www.ecfr.gov/api/versioner/v1/full/2026-11-19/title-45.xml?part=164` | `4a623a2916f74d0d0446949f7ec002458d951bbaccf6c963b9077cb125bc205d` |

Scratchpad: `/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad` (below: `$SCRATCH`, written out literally in every command; the command guard rejects shell variables). If any hash differs, **stop**: do not download again.

**Files:**
- Create: `platform/comply-adapters/src/test/resources/fixtures/normalize/PROVENANCE.md`
- Create: `platform/comply-adapters/src/test/resources/fixtures/normalize/nist/catalog-excerpt.json`
- Create: `platform/comply-adapters/src/test/resources/fixtures/normalize/ecfr/part-160.xml`, `part-162.xml`, `part-164.xml`
- Create: `platform/comply-adapters/src/main/resources/comply/schemas/oscal/1.2.3/oscal_catalog_schema.json` (copied byte for byte)
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/schema/OfflineJsonSchemas.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/Fixtures.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/OscalSchemaFixtureTest.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/schema/OfflineJsonSchemasTest.java`
- Modify: `platform/pom.xml` (property and managed dependency), `platform/comply-adapters/pom.xml` (dependency)
- Scratch only (not committed): `$SCRATCH/p2b-tools/trim.py`, `$SCRATCH/p2b-tools/CheckOscal.java`

**Interfaces:**
- Produces: `OfflineJsonSchemas.draft07()` → `com.networknt.schema.JsonSchemaFactory` that loads nothing over the network; `OfflineJsonSchemas.classpath(String resource)` → `JsonSchema` for a classpath resource (for example `"comply/schemas/oscal/1.2.3/oscal_catalog_schema.json"`); `OfflineJsonSchemas.BASE` = `"https://comply.invalid/schemas/"` (an `$id`/`$ref` under it maps to classpath `comply/schemas/`).
- Produces: test helper `Fixtures.bytes(String relative)` → `byte[]` of `fixtures/normalize/<relative>`; `Fixtures.json(String relative)` → Jackson `JsonNode`.
- Produces: the fixture files used by Tasks 6, 7 and 10.

- [ ] **Step 1: Verify the downloads**

Run: `shasum -a 256 /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-dl/*`
Expected: the eight hashes in the table above. Any mismatch: stop and report.

- [ ] **Step 2: Write the trim script (scratch, never committed)**

Create `$SCRATCH/p2b-tools/trim.py` (a directory separate from the downloads, so the interpreter loads nothing from the untrusted directory):

```python
"""Trims the P2b fixtures. Usage: python3 -I trim.py <download dir> <fixtures dir>."""
import json
import sys
import xml.etree.ElementTree as ET

src, out = sys.argv[1], sys.argv[2]

# NIST: metadata, group "ac" with ac-1, ac-2 (and all its enhancements) and ac-13 (withdrawn),
# and only the back-matter resources the kept links reference.
catalog = json.load(open(src + "/nist-catalog.json", encoding="utf-8"))["catalog"]
ac = next(g for g in catalog["groups"] if g["id"] == "ac")
kept = [c for c in ac["controls"] if c["id"] in ("ac-1", "ac-2", "ac-13")]
group = {k: v for k, v in ac.items() if k != "controls"}
group["controls"] = kept


def hrefs(node, found):
    if isinstance(node, dict):
        for link in node.get("links", []):
            if link.get("href", "").startswith("#"):
                found.add(link["href"][1:])
        for value in node.values():
            hrefs(value, found)
    elif isinstance(node, list):
        for value in node:
            hrefs(value, found)
    return found


wanted = hrefs(kept, set())
excerpt = {"catalog": {"uuid": catalog["uuid"], "metadata": catalog["metadata"], "groups": [group]}}
resources = [r for r in catalog.get("back-matter", {}).get("resources", []) if r["uuid"] in wanted]
if resources:
    excerpt["catalog"]["back-matter"] = {"resources": resources}
with open(out + "/nist/catalog-excerpt.json", "w", encoding="utf-8") as f:
    json.dump(excerpt, f, indent=2, ensure_ascii=False)
    f.write("\n")

# eCFR: per part keep DIV5 with HEAD, AUTH and SOURCE, and only the listed sections inside their subparts.
keep = {"160": {"160.103"}, "162": {"162.100", "162.103"}, "164": {"164.104", "164.308", "164.404"}}
for part, sections in keep.items():
    tree = ET.parse(src + "/full-" + part + ".xml")
    root = tree.getroot()
    for child in list(root):
        if child.tag in ("HEAD", "AUTH", "SOURCE"):
            continue
        if child.tag == "DIV6":
            for sub in list(child):
                if sub.tag != "HEAD" and sub.get("N") not in sections:
                    child.remove(sub)
            if all(sub.tag == "HEAD" for sub in child):
                root.remove(child)
            continue
        if child.tag == "DIV8" and child.get("N") in sections:
            continue
        root.remove(child)
    tree.write(out + "/ecfr/part-" + part + ".xml", encoding="utf-8", xml_declaration=True)
```

- [ ] **Step 3: Run the trim**

Run: `mkdir -p platform/comply-adapters/src/test/resources/fixtures/normalize/nist platform/comply-adapters/src/test/resources/fixtures/normalize/ecfr`
Run: `python3 -I /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-tools/trim.py /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-dl platform/comply-adapters/src/test/resources/fixtures/normalize`
Run: `grep -c 'TYPE="SECTION"' platform/comply-adapters/src/test/resources/fixtures/normalize/ecfr/part-160.xml platform/comply-adapters/src/test/resources/fixtures/normalize/ecfr/part-162.xml platform/comply-adapters/src/test/resources/fixtures/normalize/ecfr/part-164.xml`
Expected: `1`, `2`, `3`.
Run: `python3 -I -c "import json,sys; c=json.load(open(sys.argv[1]))['catalog']; print([x['id'] for x in c['groups'][0]['controls']], len(c['groups'][0]['controls'][1].get('controls',[])), c['metadata']['oscal-version'])" platform/comply-adapters/src/test/resources/fixtures/normalize/nist/catalog-excerpt.json`
Expected: `['ac-1', 'ac-2', 'ac-13'] 13 1.2.3` (ac-2 has 13 enhancements in Rev. 5).
Run: `ls -l platform/comply-adapters/src/test/resources/fixtures/normalize/nist platform/comply-adapters/src/test/resources/fixtures/normalize/ecfr`
Expected: every file under 200 KB. If one is larger, stop and report the sizes.

- [ ] **Step 4: Vendor the OSCAL schema unchanged**

Run: `mkdir -p platform/comply-adapters/src/main/resources/comply/schemas/oscal/1.2.3`
Run: `cp /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-dl/oscal_catalog_schema-1.2.3.json platform/comply-adapters/src/main/resources/comply/schemas/oscal/1.2.3/oscal_catalog_schema.json`
Run: `shasum -a 256 platform/comply-adapters/src/main/resources/comply/schemas/oscal/1.2.3/oscal_catalog_schema.json`
Expected: `ab95836e…74fc2` (unchanged; a JSON file cannot carry an implements comment, `OscalSchemas` in Task 6 carries the IDs).

- [ ] **Step 5: Write PROVENANCE.md**

Create `platform/comply-adapters/src/test/resources/fixtures/normalize/PROVENANCE.md`:

````markdown
# Normalization fixtures: provenance

<!-- implements: TEST-02 -->

Downloaded once, with human approval, on 2026-11-23 (P2b Gate A decision "download once, trim").
No test downloads anything; these files are the only copies in git.

| Fixture | Source URL | SHA-256 of the full download |
|---|---|---|
| nist/catalog-excerpt.json | https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json | 64ca6b4161de51ab6af098a7d101d326f14c95e1abf721396cd8a049e8115eeb |
| ecfr/part-160.xml | https://www.ecfr.gov/api/versioner/v1/full/2026-11-19/title-45.xml?part=160 | 1a566e0a2ab4b14d70c9941203ecaf9a8cabdc1e7dce6dfdd8fa1a64e129b0f2 |
| ecfr/part-162.xml | https://www.ecfr.gov/api/versioner/v1/full/2026-05-26/title-45.xml?part=162 | 10a3f78bfdf79d3878b001f7d2422fac988e8f5dac6ea90cdc8dde59d3b25382 |
| ecfr/part-164.xml | https://www.ecfr.gov/api/versioner/v1/full/2026-11-19/title-45.xml?part=164 | 4a623a2916f74d0d0446949f7ec002458d951bbaccf6c963b9077cb125bc205d |
| (main) comply/schemas/oscal/1.2.3/oscal_catalog_schema.json, unmodified | https://github.com/usnistgov/OSCAL/releases/download/v1.2.3/oscal_catalog_schema.json | ab95836e9e8dfeb6fde80007f6cc76fa3192f595d427c751a3f3923c3f474fc2 |

Each eCFR part was taken at its own latest amendment date, as the job fetches it. The dates came from
the versioner (not checked in): versions-160.json 572d38c7…99eda, versions-162.json 1b416673…084ba,
versions-164.json 7ec61a2a…4d334d2.

The full NIST catalog passed the vendored OSCAL 1.2.3 schema on 2026-11-23 (Task 1, scratch check).

## What was kept

- NIST: catalog uuid and metadata (oscal-version 1.2.3); group `ac` with `ac-1`, `ac-2` and all its
  enhancements, and `ac-13` (withdrawn); only back-matter resources referenced by the kept links.
- eCFR: per part the `DIV5` with `HEAD`, `AUTH` and `SOURCE`; Part 160 §160.103 (definitions);
  Part 162 §162.100 and §162.103; Part 164 §164.104 (applicability), §164.308 (requirements with
  implementation specifications), §164.404 (an exception).

## Trim script (run once with `python3 -I`, not kept in the repo)

```python
"""Trims the P2b fixtures. Usage: python3 -I trim.py <download dir> <fixtures dir>."""
import json
import sys
import xml.etree.ElementTree as ET

src, out = sys.argv[1], sys.argv[2]

# NIST: metadata, group "ac" with ac-1, ac-2 (and all its enhancements) and ac-13 (withdrawn),
# and only the back-matter resources the kept links reference.
catalog = json.load(open(src + "/nist-catalog.json", encoding="utf-8"))["catalog"]
ac = next(g for g in catalog["groups"] if g["id"] == "ac")
kept = [c for c in ac["controls"] if c["id"] in ("ac-1", "ac-2", "ac-13")]
group = {k: v for k, v in ac.items() if k != "controls"}
group["controls"] = kept


def hrefs(node, found):
    if isinstance(node, dict):
        for link in node.get("links", []):
            if link.get("href", "").startswith("#"):
                found.add(link["href"][1:])
        for value in node.values():
            hrefs(value, found)
    elif isinstance(node, list):
        for value in node:
            hrefs(value, found)
    return found


wanted = hrefs(kept, set())
excerpt = {"catalog": {"uuid": catalog["uuid"], "metadata": catalog["metadata"], "groups": [group]}}
resources = [r for r in catalog.get("back-matter", {}).get("resources", []) if r["uuid"] in wanted]
if resources:
    excerpt["catalog"]["back-matter"] = {"resources": resources}
with open(out + "/nist/catalog-excerpt.json", "w", encoding="utf-8") as f:
    json.dump(excerpt, f, indent=2, ensure_ascii=False)
    f.write("\n")

# eCFR: per part keep DIV5 with HEAD, AUTH and SOURCE, and only the listed sections inside their subparts.
keep = {"160": {"160.103"}, "162": {"162.100", "162.103"}, "164": {"164.104", "164.308", "164.404"}}
for part, sections in keep.items():
    tree = ET.parse(src + "/full-" + part + ".xml")
    root = tree.getroot()
    for child in list(root):
        if child.tag in ("HEAD", "AUTH", "SOURCE"):
            continue
        if child.tag == "DIV6":
            for sub in list(child):
                if sub.tag != "HEAD" and sub.get("N") not in sections:
                    child.remove(sub)
            if all(sub.tag == "HEAD" for sub in child):
                root.remove(child)
            continue
        if child.tag == "DIV8" and child.get("N") in sections:
            continue
        root.remove(child)
    tree.write(out + "/ecfr/part-" + part + ".xml", encoding="utf-8", xml_declaration=True)
```
````

The script above is the same text as Step 2; keep the two identical.

- [ ] **Step 6: Add the validator dependency and check it for known vulnerabilities**

In `platform/pom.xml` `<properties>`, after the wiremock property, add:

```xml
        <!-- 1.5.x is built on Jackson 2.18, compatible with Boot's 2.19 (2.x needs Jackson 2.22). -->
        <json-schema-validator.version>1.5.9</json-schema-validator.version>
```

In `<dependencyManagement><dependencies>`, add:

```xml
            <dependency>
                <groupId>com.networknt</groupId>
                <artifactId>json-schema-validator</artifactId>
                <version>${json-schema-validator.version}</version>
            </dependency>
```

In `platform/comply-adapters/pom.xml` `<dependencies>`, after `jackson-dataformat-yaml`, add:

```xml
        <dependency>
            <!-- FR-05, NORM-04: offline JSON Schema validation. -->
            <groupId>com.networknt</groupId>
            <artifactId>json-schema-validator</artifactId>
        </dependency>
```

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-adapters dependency:tree -Dincludes=com.networknt,com.fasterxml.jackson.core`
Expected: `json-schema-validator:jar:1.5.9`, and Jackson resolved at the Boot-managed 2.19.x (no 2.18 or 2.22 in the tree). Check OSV for `pkg:maven/com.networknt/json-schema-validator@1.5.9` (`https://osv.dev/list?q=json-schema-validator&ecosystem=Maven`; reading a public advisory page is not crawling an authority). A known vulnerability: stop and report.

- [ ] **Step 7: Write the failing tests**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/Fixtures.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/** Reads the pinned normalization fixtures from the test classpath (TEST-02). */
@Implements({"TEST-02"})
public final class Fixtures {
    private static final ObjectMapper JSON = new ObjectMapper();

    private Fixtures() {
    }

    public static byte[] bytes(String relative) {
        try (InputStream in = Fixtures.class.getClassLoader().getResourceAsStream("fixtures/normalize/" + relative)) {
            if (in == null) {
                throw new IllegalArgumentException("no fixture " + relative);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode json(String relative) {
        try {
            return JSON.readTree(bytes(relative));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/OscalSchemaFixtureTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-04"})
class OscalSchemaFixtureTest {
    private static final JsonSchema OSCAL =
            OfflineJsonSchemas.classpath("comply/schemas/oscal/1.2.3/oscal_catalog_schema.json");

    @Test
    @Tag("NORM-04")
    void NORM04_theTrimmedCatalogConformsToTheVendoredOscalSchema() {
        assertThat(OSCAL.validate(Fixtures.json("nist/catalog-excerpt.json"))).isEmpty();
    }

    @Test
    @Tag("NORM-04")
    void NORM04_theVendoredSchemaRejectsACatalogWithoutMetadata() {
        ObjectNode broken = (ObjectNode) Fixtures.json("nist/catalog-excerpt.json");
        ((ObjectNode) broken.get("catalog")).remove("metadata");

        assertThat(OSCAL.validate(broken)).isNotEmpty();
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/schema/OfflineJsonSchemasTest.java` (proves no schema is ever fetched: a `$ref` to a local WireMock fails and WireMock sees zero requests):

```java
package io.github.mjh5153.comply.adapters.normalize.schema;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-05"})
class OfflineJsonSchemasTest {
    @Test
    @Tag("FR-05")
    void FR05_aRemoteRefIsNeverFetched() throws Exception {
        WireMockServer server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
        server.start();
        try {
            server.stubFor(get(anyUrl()).willReturn(aResponse().withBody("{\"type\":\"string\"}")));
            String schema = "{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                    + "\"$ref\":\"http://127.0.0.1:" + server.port() + "/remote.json\"}";

            assertThatThrownBy(() -> OfflineJsonSchemas.draft07().getSchema(schema)
                    .validate(new ObjectMapper().readTree("\"x\"")))
                    .isInstanceOf(RuntimeException.class);
            assertThat(server.findAll(anyRequestedFor(anyUrl()))).isEmpty();
        } finally {
            server.stop();
        }
    }
}
```

- [ ] **Step 8: Run them to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='OscalSchemaFixtureTest,OfflineJsonSchemasTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `OfflineJsonSchemas` does not exist.

- [ ] **Step 9: Implement OfflineJsonSchemas**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/schema/OfflineJsonSchemas.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.schema;

import com.networknt.schema.AbsoluteIri;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.resource.InputStreamSource;
import com.networknt.schema.resource.SchemaLoader;
import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;

/**
 * JSON Schema (draft-07) that never touches the network. The library tries custom loaders before its built-in
 * classpath and URI loaders, and this loader answers every IRI: one under {@link #BASE} maps to the classpath
 * {@code comply/schemas/}, anything else yields a source that fails when opened. So no {@code $ref} is ever fetched
 * (FR-05, NORM-04: schemas are pinned and vendored).
 */
@Implements({"FR-05", "NORM-04"})
public final class OfflineJsonSchemas {
    public static final String BASE = "https://comply.invalid/schemas/";

    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7,
            builder -> builder.schemaLoaders(loaders -> loaders.add(0, new ClasspathOnly())));

    private OfflineJsonSchemas() {
    }

    public static JsonSchemaFactory draft07() {
        return FACTORY;
    }

    public static JsonSchema classpath(String resource) {
        InputStream in = OfflineJsonSchemas.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalStateException("missing schema resource " + resource);
        }
        try (in) {
            return FACTORY.getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read schema resource " + resource, e);
        }
    }

    private static final class ClasspathOnly implements SchemaLoader {
        @Override
        public InputStreamSource getSchema(AbsoluteIri iri) {
            String value = iri.toString();
            if (value.startsWith(BASE)) {
                String resource = "comply/schemas/" + value.substring(BASE.length());
                return () -> {
                    InputStream in = OfflineJsonSchemas.class.getClassLoader().getResourceAsStream(resource);
                    if (in == null) {
                        throw new IOException("no vendored schema for " + value);
                    }
                    return in;
                };
            }
            return () -> {
                throw new IOException("remote schema refused: " + value);
            };
        }
    }
}
```

Verify the 1.5.9 API before relying on it: run `unzip -l` on the jar from `~/.m2/repository/com/networknt/json-schema-validator/1.5.9/` and `javap -cp <jar> com.networknt.schema.JsonSchemaFactory\$Builder com.networknt.schema.resource.SchemaLoader com.networknt.schema.resource.InputStreamSource`. Expected: `Builder.schemaLoaders(java.util.function.Consumer<java.util.List<SchemaLoader>>)`, `SchemaLoader.getSchema(AbsoluteIri)` returning `InputStreamSource`, and `InputStreamSource.getInputStream() throws IOException`. If any name differs, adapt the code to the jar and keep the behaviour (custom loader first, answers every IRI). The test is the proof.

- [ ] **Step 10: Run the tests to verify they pass**

Run: the Step 8 command.
Expected: 3 tests PASS.

- [ ] **Step 11: Check the full downloaded catalog against the schema (scratch, not a test)**

A tagged test cannot use the 10 MB catalog (not in git) and untagged tests are forbidden, so this one-time check runs as a scratch program.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-adapters dependency:build-classpath -Dmdep.outputFile=/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-tools/cp.txt`

Create `$SCRATCH/p2b-tools/CheckOscal.java`:

```java
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import java.io.File;

public class CheckOscal {
    public static void main(String[] args) throws Exception {
        var errors = OfflineJsonSchemas.classpath("comply/schemas/oscal/1.2.3/oscal_catalog_schema.json")
                .validate(new ObjectMapper().readTree(new File(args[0])));
        System.out.println("errors=" + errors.size());
        errors.stream().limit(10).forEach(e -> System.out.println(e.getMessage()));
    }
}
```

Run: `java -cp "platform/comply-adapters/target/classes:$(cat /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-tools/cp.txt)" /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-tools/CheckOscal.java /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p2b-dl/nist-catalog.json`
(If the guard rejects `$(cat …)`, read cp.txt and paste the classpath literally.)
Expected: `errors=0`. Any error: stop and report the first ten messages (Gate B decision 1 depends on it).

- [ ] **Step 12: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/pom.xml platform/comply-adapters/pom.xml platform/comply-adapters/src/main/resources/comply/schemas platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize platform/comply-adapters/src/test/resources/fixtures/normalize platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the trimmed normalization fixtures, the vendored OSCAL 1.2.3 schema and offline schema loading"
```

---

### Task 2: Core normalization domain, ports and the draft state machine

All code is in `platform/comply-core` (framework-free). Paths below are relative to
`platform/comply-core/src/main/java/io/github/mjh5153/comply/` (main) and `…/src/test/java/io/github/mjh5153/comply/` (test).

**Files:**
- Create (main, `normalization/domain/`): `ParserId.java`, `ParserVersion.java`, `CanonicalSchemaVersion.java`, `ReuseKey.java`, `UnitKind.java`, `UnitBody.java`, `NormalizedUnit.java`, `NormalizedDocument.java`, `NormalizationFailure.java`, `NormalizationException.java`, `NormalizationStatus.java`, `NormalizationOutcome.java`, `NormalizationRun.java`, `CatalogDraft.java`, `ParsedSource.java`, `BuildContext.java`, `DocumentBuilder.java` (decision 39)
- Create (main, `normalization/application/port/`): `ArtifactParser.java`, `CanonicalValidator.java`, `NormalizationRepository.java`, `NormalizationTelemetry.java`
- Create (main): `normalization/application/NormalizationReport.java`, `review/domain/DraftState.java`
- Modify: `platform/comply-core/pom.xml` (enforcer: ban `comply-observability`); `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java` (`CORE_PACKAGES` gains `normalization`)
- Test: `normalization/domain/ParserIdTest.java`, `ReuseKeyTest.java`, `NormalizedUnitTest.java`, `NormalizedDocumentTest.java`, `NormalizationRunTest.java`; `review/domain/DraftStateTest.java`

**Interfaces:**
- Consumes: `ContentHash` (`shared.domain`, `value()` = `sha256:<64 hex>`), `SourcePublishedTime`, `SourceEffectiveTime`, `KnownOrUnknown`, `RecordedInstant`, `SourceId` (`shared.domain`); `LockKey(long)` (`ingestion.domain`); `SourceDefinition` (`ingestion.domain`).
- Produces (used by every later task; exact signatures):
  - `ParserId { OSCAL_CATALOG_JSON, ECFR_FULL_XML }`: `String wireName()`, `ParserVersion currentVersion()`, `static Optional<ParserId> fromWire(String)`.
  - `ParserVersion(int value)`; `CanonicalSchemaVersion(String value)`, `CanonicalSchemaVersion.CURRENT`.
  - `ReuseKey(ContentHash contentHash, ParserId parserId, ParserVersion parserVersion, CanonicalSchemaVersion schemaVersion)`, `static ReuseKey current(ContentHash, ParserId)`, `LockKey lockKey()`.
  - `UnitKind` (11 values), `boolean emittedBy(ParserId)`.
  - `UnitBody.of(Map<String, ?>)` → `Map<String, Object>` deep-immutable copy, keys sorted, values only `String`, `Boolean`, `Long`, `List`, `Map`.
  - `NormalizedUnit(String locator, String parentLocator, int ordinal, UnitKind kind, Map<String, Object> body)`.
  - `NormalizedDocument(List<NormalizedUnit> units, SourcePublishedTime sourcePublished, SourceEffectiveTime sourceEffective, String editionNote)`, `Map<UnitKind, Integer> countsByKind()`, constant `ECFR_EDITION_NOTE`.
  - `NormalizationFailure` (7 reasons); `NormalizationException(NormalizationFailure)` with `failure()`.
  - `NormalizationStatus { SUCCEEDED, FAILED }`; `NormalizationOutcome { SUCCEEDED, FAILED, REUSED, LOCKED_ELSEWHERE, UNRECORDED }`.
  - `NormalizationRun(UUID runId, SourceId sourceId, String requestKey, ReuseKey key, ContentHash registryHash, NormalizationStatus status, NormalizationFailure failureReason, int unitCount, SourcePublishedTime sourcePublished, SourceEffectiveTime sourceEffective, String editionNote, RecordedInstant processedAt)`, `static succeeded(UUID, SourceId, String, ReuseKey, ContentHash, NormalizedDocument, RecordedInstant)`, `static failed(UUID, SourceId, String, ReuseKey, ContentHash, NormalizationFailure, RecordedInstant)`.
  - `CatalogDraft(UUID draftId, UUID runId, DraftState state, long version, RecordedInstant createdAt)`.
  - `DraftState` (umbrella §6.3): `boolean canMoveTo(DraftState)`, `boolean isTerminal()`.
  - `ParsedSource` (sealed): `JsonDocument(Object root)`, `XmlDocument(XmlElement root)`, `XmlNode` (sealed), `XmlElement(String name, Map<String, String> attributes, List<XmlNode> children)` with `String attribute(String)`, `List<XmlElement> elements()`, `XmlText(String text)`.
  - Ports: `ArtifactParser { ParserId id(); ParsedSource parse(InputStream in) throws NormalizationException; }`; the domain interface (decision 39) `DocumentBuilder { ParserId id(); NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException; }` with the domain record `BuildContext(SourceId sourceId, String requestKey, SourcePublishedTime sourceStatedAt)` (decision 38); `CanonicalValidator { void validate(ParserId parser, NormalizedDocument document) throws NormalizationException; }`; `NormalizationRepository` (below); `NormalizationTelemetry { NormalizationReport observe(SourceDefinition source, String requestKey, Supplier<NormalizationReport> work); }`.
  - `NormalizationReport(SourceId sourceId, String requestKey, ContentHash contentHash, ParserId parserId, ParserVersion parserVersion, NormalizationOutcome outcome, NormalizationFailure failure, int unitCount, Map<UnitKind, Integer> unitsByKind, Duration duration, String errorType)`.

- [ ] **Step 1: Write the failing tests**

`normalization/domain/ParserIdTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ARCH-10"})
class ParserIdTest {
    @Test
    @Tag("ARCH-10")
    void ARCH10_eachSourceFormatHasItsOwnParserIdAndNoUniversalOneExists() {
        assertThat(ParserId.values()).containsExactly(ParserId.OSCAL_CATALOG_JSON, ParserId.ECFR_FULL_XML);
        assertThat(ParserId.fromWire("oscal-catalog-json")).contains(ParserId.OSCAL_CATALOG_JSON);
        assertThat(ParserId.fromWire("ecfr-full-xml")).contains(ParserId.ECFR_FULL_XML);
        assertThat(ParserId.fromWire("universal")).isEmpty();
        assertThat(ParserId.OSCAL_CATALOG_JSON.currentVersion()).isEqualTo(new ParserVersion(1));
        assertThat(ParserId.ECFR_FULL_XML.currentVersion()).isEqualTo(new ParserVersion(1));
        assertThat(UnitKind.DEFINITION.emittedBy(ParserId.OSCAL_CATALOG_JSON)).isFalse();
        assertThat(UnitKind.CONTROL.emittedBy(ParserId.ECFR_FULL_XML)).isFalse();
    }
}
```

`normalization/domain/ReuseKeyTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-18", "DATA-40", "INV-11", "REL-07"})
class ReuseKeyTest {
    private static final ContentHash HASH = ContentHash.of("catalog".getBytes(StandardCharsets.UTF_8));

    @Test
    @Tag("ING-18")
    @Tag("DATA-40")
    void ING18_DATA40_theKeyIsHashParserVersionAndSchemaVersionAndEachPartChangesIt() {
        ReuseKey key = ReuseKey.current(HASH, ParserId.OSCAL_CATALOG_JSON);

        assertThat(key.parserVersion()).isEqualTo(new ParserVersion(1));
        assertThat(key.schemaVersion()).isEqualTo(CanonicalSchemaVersion.CURRENT);
        assertThat(key.schemaVersion().value()).isEqualTo("canonical/1");
        assertThat(new ReuseKey(ContentHash.of(new byte[] {1}), key.parserId(), key.parserVersion(),
                key.schemaVersion()).lockKey()).isNotEqualTo(key.lockKey());
        assertThat(new ReuseKey(HASH, ParserId.ECFR_FULL_XML, key.parserVersion(), key.schemaVersion()).lockKey())
                .isNotEqualTo(key.lockKey());
        assertThat(new ReuseKey(HASH, key.parserId(), new ParserVersion(2), key.schemaVersion()).lockKey())
                .isNotEqualTo(key.lockKey());
        assertThat(new ReuseKey(HASH, key.parserId(), key.parserVersion(), new CanonicalSchemaVersion("canonical/2"))
                .lockKey()).isNotEqualTo(key.lockKey());
        assertThatThrownBy(() -> new ParserVersion(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CanonicalSchemaVersion("v1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("INV-11")
    @Tag("REL-07")
    void INV11_REL07_theSameInputsAlwaysGiveTheSameKeyAndLock() {
        ReuseKey first = ReuseKey.current(HASH, ParserId.ECFR_FULL_XML);
        ReuseKey second = ReuseKey.current(ContentHash.parse(HASH.value()), ParserId.ECFR_FULL_XML);

        assertThat(second).isEqualTo(first);
        assertThat(second.lockKey()).isEqualTo(first.lockKey());
    }
}
```

`normalization/domain/NormalizedUnitTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-01", "DOM-01"})
class NormalizedUnitTest {
    @Test
    @Tag("NORM-01")
    void NORM01_theMinimumRecordTypesExist() {
        assertThat(UnitKind.values()).extracting(Enum::name).containsExactly("CONTROL", "CONTROL_ENHANCEMENT",
                "PARAMETER", "PART", "SUBPART", "SECTION", "DEFINITION", "APPLICABILITY", "REQUIREMENT",
                "EXCEPTION", "NOTE");
    }

    @Test
    @Tag("DOM-01")
    void DOM01_aUnitBodyIsAnImmutableSortedNeutralTree() {
        List<Object> prose = new ArrayList<>(List.of("first"));
        NormalizedUnit unit = new NormalizedUnit("nist:ac-2", null, 1, UnitKind.CONTROL,
                UnitBody.of(Map.of("title", "Account Management", "id", "ac-2", "prose", prose, "withdrawn", false)));
        prose.add("second");

        assertThat(unit.body().keySet()).containsExactly("id", "prose", "title", "withdrawn");
        assertThat(unit.body().get("prose")).isEqualTo(List.of("first"));
        assertThatThrownBy(() -> unit.body().put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> UnitBody.of(Map.of("n", 1.5d))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedUnit("", null, 1, UnitKind.CONTROL, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedUnit("nist:ac-2", null, 0, UnitKind.CONTROL, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedUnit("nist:ac-2", "nist:ac-2", 1, UnitKind.CONTROL, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
```

`normalization/domain/NormalizedDocumentTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-04"})
class NormalizedDocumentTest {
    private static final SourcePublishedTime NO_PUBLISHED = SourcePublishedTime.unknown("not stated");
    private static final SourceEffectiveTime NO_EFFECTIVE = SourceEffectiveTime.unknown("not stated");

    private static NormalizedUnit unit(String locator, String parent, int ordinal, UnitKind kind) {
        return new NormalizedUnit(locator, parent, ordinal, kind, Map.of());
    }

    @Test
    @Tag("FR-04")
    void FR04_aDocumentIsANonEmptyTreeWithUniqueLocatorsAndParentsBeforeChildren() {
        NormalizedDocument ok = new NormalizedDocument(List.of(unit("nist:ac-2", null, 1, UnitKind.CONTROL),
                unit("nist:ac-2.1", "nist:ac-2", 1, UnitKind.CONTROL_ENHANCEMENT),
                unit("nist:ac-2/ac-2_smt", "nist:ac-2", 2, UnitKind.PART)), NO_PUBLISHED, NO_EFFECTIVE, null);

        assertThat(ok.countsByKind()).containsEntry(UnitKind.CONTROL, 1).containsEntry(UnitKind.PART, 1)
                .doesNotContainKey(UnitKind.NOTE);
        assertThatThrownBy(() -> new NormalizedDocument(List.of(), NO_PUBLISHED, NO_EFFECTIVE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedDocument(List.of(unit("nist:ac-2", null, 1, UnitKind.CONTROL),
                unit("nist:ac-2", null, 2, UnitKind.CONTROL)), NO_PUBLISHED, NO_EFFECTIVE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedDocument(List.of(
                unit("nist:ac-2.1", "nist:ac-2", 1, UnitKind.CONTROL_ENHANCEMENT),
                unit("nist:ac-2", null, 1, UnitKind.CONTROL)), NO_PUBLISHED, NO_EFFECTIVE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(NormalizedDocument.ECFR_EDITION_NOTE)
                .isEqualTo("eCFR editorial compilation; not the official legal edition");
    }
}
```

`normalization/domain/NormalizationRunTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-02", "INV-15", "TEST-15", "DOM-01"})
class NormalizationRunTest {
    private static final ContentHash HASH = ContentHash.of(new byte[] {7});
    private static final ContentHash REGISTRY = ContentHash.of(new byte[] {9});
    private static final ReuseKey KEY = ReuseKey.current(HASH, ParserId.ECFR_FULL_XML);
    private static final RecordedInstant PROCESSED = new RecordedInstant(Instant.parse("2026-11-23T06:00:00Z"));

    private static NormalizedDocument document(SourceEffectiveTime effective) {
        return new NormalizedDocument(List.of(new NormalizedUnit("ecfr:45/164", null, 1, UnitKind.PART, Map.of())),
                SourcePublishedTime.unknown("eCFR states no publication time"), effective,
                NormalizedDocument.ECFR_EDITION_NOTE);
    }

    @Test
    @Tag("NORM-02")
    @Tag("INV-15")
    @Tag("TEST-15")
    void NORM02_INV15_TEST15_unknownSourceTimesStayUnknownAndApartFromProcessingTime() {
        NormalizationRun run = NormalizationRun.succeeded(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, document(SourceEffectiveTime.unknown("no amendment date")), PROCESSED);

        assertThat(run.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(run.sourceEffective().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(run.processedAt()).isEqualTo(PROCESSED);

        NormalizationRun dated = NormalizationRun.succeeded(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, document(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z"))),
                PROCESSED);
        assertThat(dated.sourceEffective()).isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(dated.processedAt().value()).isNotEqualTo(Instant.parse("2026-11-19T00:00:00Z"));
    }

    @Test
    @Tag("DOM-01")
    void DOM01_aRunIsEitherSucceededWithUnitsOrFailedWithAFixedReasonAndNoUnits() {
        NormalizationRun failed = NormalizationRun.failed(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, NormalizationFailure.XML_FORBIDDEN_CONSTRUCT, PROCESSED);

        assertThat(failed.status()).isEqualTo(NormalizationStatus.FAILED);
        assertThat(failed.unitCount()).isZero();
        assertThat(failed.editionNote()).isNull();
        assertThatThrownBy(() -> new NormalizationRun(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, NormalizationStatus.SUCCEEDED, NormalizationFailure.PARSE_ERROR, 1,
                failed.sourcePublished(), failed.sourceEffective(), null, PROCESSED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizationRun(UUID.randomUUID(), SourceId.of("ecfr-title45-hipaa"),
                "part-164", KEY, REGISTRY, NormalizationStatus.SUCCEEDED, null, 0,
                failed.sourcePublished(), failed.sourceEffective(), null, PROCESSED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(NormalizationFailure.values()).extracting(Enum::name).containsExactly("SCHEMA_INVALID",
                "PARSE_ERROR", "XML_FORBIDDEN_CONSTRUCT", "ARTIFACT_UNREADABLE", "UNIT_INVALID", "INPUT_TOO_LARGE",
                "INTERNAL_ERROR");
    }
}
```

`review/domain/DraftStateTest.java`:

```java
package io.github.mjh5153.comply.review.domain;

import static io.github.mjh5153.comply.review.domain.DraftState.DRAFT_AI_PROPOSED;
import static io.github.mjh5153.comply.review.domain.DraftState.DRAFT_PARSED;
import static io.github.mjh5153.comply.review.domain.DraftState.HUMAN_APPROVED;
import static io.github.mjh5153.comply.review.domain.DraftState.PUBLISHED;
import static io.github.mjh5153.comply.review.domain.DraftState.REJECTED;
import static io.github.mjh5153.comply.review.domain.DraftState.SUPERSEDED;
import static io.github.mjh5153.comply.review.domain.DraftState.VALIDATED;
import static io.github.mjh5153.comply.review.domain.DraftState.WITHDRAWN;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-03", "AGT-02", "DATA-10"})
class DraftStateTest {
    @Test
    @Tag("NORM-03")
    @Tag("AGT-02")
    @Tag("DATA-10")
    void NORM03_AGT02_DATA10_draftTransitionsFollowTheUmbrellaMachineExactly() {
        assertThat(targets(DRAFT_PARSED)).containsExactlyInAnyOrder(DRAFT_AI_PROPOSED, VALIDATED, REJECTED);
        assertThat(targets(DRAFT_AI_PROPOSED)).containsExactlyInAnyOrder(VALIDATED, REJECTED);
        assertThat(targets(VALIDATED)).containsExactlyInAnyOrder(HUMAN_APPROVED, REJECTED);
        assertThat(targets(HUMAN_APPROVED)).containsExactlyInAnyOrder(PUBLISHED, REJECTED);
        assertThat(targets(PUBLISHED)).containsExactlyInAnyOrder(SUPERSEDED, WITHDRAWN);
        for (DraftState terminal : EnumSet.of(SUPERSEDED, WITHDRAWN, REJECTED)) {
            assertThat(terminal.isTerminal()).isTrue();
            assertThat(targets(terminal)).isEmpty();
        }
        assertThat(DRAFT_PARSED.canMoveTo(PUBLISHED)).isFalse();
        assertThat(DRAFT_AI_PROPOSED.canMoveTo(HUMAN_APPROVED)).isFalse();
    }

    private static Set<DraftState> targets(DraftState from) {
        Set<DraftState> result = EnumSet.noneOf(DraftState.class);
        for (DraftState to : DraftState.values()) {
            if (from.canMoveTo(to)) {
                result.add(to);
            }
        }
        return result;
    }
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='ParserIdTest,ReuseKeyTest,NormalizedUnitTest,NormalizedDocumentTest,NormalizationRunTest,DraftStateTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (the types do not exist).

- [ ] **Step 3: Implement the value types**

`normalization/domain/ParserId.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Arrays;
import java.util.Optional;

/**
 * One parser per source format, never a universal one (ARCH-10). The wire name is the registry's {@code parser:}
 * value. The version is bumped whenever the parser's or its builder's output changes, including the eCFR rule table.
 */
@Implements({"ARCH-10", "ING-18"})
public enum ParserId {
    OSCAL_CATALOG_JSON("oscal-catalog-json", 1),
    ECFR_FULL_XML("ecfr-full-xml", 1);

    private final String wireName;
    private final ParserVersion currentVersion;

    ParserId(String wireName, int currentVersion) {
        this.wireName = wireName;
        this.currentVersion = new ParserVersion(currentVersion);
    }

    public String wireName() {
        return wireName;
    }

    public ParserVersion currentVersion() {
        return currentVersion;
    }

    public static Optional<ParserId> fromWire(String wireName) {
        return Arrays.stream(values()).filter(id -> id.wireName.equals(wireName)).findFirst();
    }
}
```

`normalization/domain/ParserVersion.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"ING-18"})
public record ParserVersion(int value) {
    public ParserVersion {
        if (value < 1) {
            throw new IllegalArgumentException("parser version must be at least 1");
        }
    }
}
```

`normalization/domain/CanonicalSchemaVersion.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.regex.Pattern;

/** The version of the canonical unit schemas; part of the reuse key (ING-18). */
@Implements({"ING-18"})
public record CanonicalSchemaVersion(String value) {
    private static final Pattern FORMAT = Pattern.compile("^canonical/[1-9][0-9]{0,3}$");
    public static final CanonicalSchemaVersion CURRENT = new CanonicalSchemaVersion("canonical/1");

    public CanonicalSchemaVersion {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("schema version must match " + FORMAT.pattern());
        }
    }
}
```

`normalization/domain/ReuseKey.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Immutable input hash plus parser, parser version and canonical schema version (ING-18, DATA-40). Identical content
 * under the same versions is normalized once (INV-11, REL-07); any version change gives a new key, so new rows are
 * written and old ones stay (INV-12).
 */
@Implements({"ING-18", "DATA-40", "INV-11", "REL-07"})
public record ReuseKey(ContentHash contentHash, ParserId parserId, ParserVersion parserVersion,
        CanonicalSchemaVersion schemaVersion) {
    public ReuseKey {
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(parserId, "parserId");
        Objects.requireNonNull(parserVersion, "parserVersion");
        Objects.requireNonNull(schemaVersion, "schemaVersion");
    }

    public static ReuseKey current(ContentHash contentHash, ParserId parserId) {
        return new ReuseKey(contentHash, parserId, parserId.currentVersion(), CanonicalSchemaVersion.CURRENT);
    }

    /** The advisory lock for this key: the first 8 bytes of a SHA-256, in a namespace apart from ingestion's. */
    public LockKey lockKey() {
        String material = "comply-normalization|" + contentHash.value() + "|" + parserId.wireName() + "|"
                + parserVersion.value() + "|" + schemaVersion.value();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            return new LockKey(ByteBuffer.wrap(digest, 0, Long.BYTES).getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
```

`normalization/domain/UnitKind.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** The minimum record types (NORM-01, DOM-01), each emitted by exactly one parser. */
@Implements({"NORM-01", "DOM-01"})
public enum UnitKind {
    CONTROL(ParserId.OSCAL_CATALOG_JSON),
    CONTROL_ENHANCEMENT(ParserId.OSCAL_CATALOG_JSON),
    PARAMETER(ParserId.OSCAL_CATALOG_JSON),
    PART(null),
    SUBPART(ParserId.ECFR_FULL_XML),
    SECTION(ParserId.ECFR_FULL_XML),
    DEFINITION(ParserId.ECFR_FULL_XML),
    APPLICABILITY(ParserId.ECFR_FULL_XML),
    REQUIREMENT(ParserId.ECFR_FULL_XML),
    EXCEPTION(ParserId.ECFR_FULL_XML),
    NOTE(ParserId.ECFR_FULL_XML);

    private final ParserId only;

    UnitKind(ParserId only) {
        this.only = only;
    }

    /** PART is both an OSCAL control part and a CFR part; every other kind belongs to one parser. */
    public boolean emittedBy(ParserId parser) {
        return only == null || only == parser;
    }
}
```

`normalization/domain/UnitBody.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A unit's body as a neutral, deep-immutable tree with sorted keys, so output is deterministic (FR-04) and core needs
 * no JSON library. Values are String, Boolean, Long, List or Map only; adapters turn it into canonical JSON.
 */
@Implements({"FR-04", "DOM-01"})
public final class UnitBody {
    private UnitBody() {
    }

    public static Map<String, Object> of(Map<String, ?> body) {
        return copyMap(body);
    }

    private static Map<String, Object> copyMap(Map<?, ?> source) {
        TreeMap<String, Object> copy = new TreeMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("unit body keys must be strings");
            }
            copy.put(key, copyValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Object copyValue(Object value) {
        if (value instanceof String || value instanceof Boolean || value instanceof Long) {
            return value;
        }
        if (value instanceof Integer number) {
            return number.longValue();
        }
        if (value instanceof Map<?, ?> map) {
            return copyMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(copyValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException("unsupported unit body value: "
                + (value == null ? "null" : value.getClass().getSimpleName()));
    }
}
```

`normalization/domain/NormalizedUnit.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Map;
import java.util.Objects;

/**
 * One normalized unit. The locator is its exact, stable citation; the tree is kept by parent locator and 1-based
 * sibling ordinal, so prose stays per unit and is never flattened (NORM-01, NORM-06, NORM-08).
 */
@Implements({"NORM-01", "DOM-01"})
public record NormalizedUnit(String locator, String parentLocator, int ordinal, UnitKind kind,
        Map<String, Object> body) {
    public NormalizedUnit {
        if (locator == null || locator.isBlank() || locator.length() > 512) {
            throw new IllegalArgumentException("locator must be 1..512 characters");
        }
        if (locator.equals(parentLocator)) {
            throw new IllegalArgumentException("a unit cannot be its own parent");
        }
        if (ordinal < 1) {
            throw new IllegalArgumentException("ordinal is 1-based");
        }
        Objects.requireNonNull(kind, "kind");
        body = UnitBody.of(Objects.requireNonNull(body, "body"));
    }
}
```

`normalization/domain/NormalizedDocument.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A builder's output: units in document order (parents first), the source's own times and an edition note. */
@Implements({"FR-04", "NORM-10"})
public record NormalizedDocument(List<NormalizedUnit> units, SourcePublishedTime sourcePublished,
        SourceEffectiveTime sourceEffective, String editionNote) {
    public static final String ECFR_EDITION_NOTE = "eCFR editorial compilation; not the official legal edition";

    public NormalizedDocument {
        units = List.copyOf(units);
        Objects.requireNonNull(sourcePublished, "sourcePublished");
        Objects.requireNonNull(sourceEffective, "sourceEffective");
        if (units.isEmpty()) {
            throw new IllegalArgumentException("a document has at least one unit");
        }
        Set<String> seen = new HashSet<>();
        for (NormalizedUnit unit : units) {
            if (unit.parentLocator() != null && !seen.contains(unit.parentLocator())) {
                throw new IllegalArgumentException("parent must come before its child");
            }
            if (!seen.add(unit.locator())) {
                throw new IllegalArgumentException("duplicate locator");
            }
        }
    }

    public Map<UnitKind, Integer> countsByKind() {
        Map<UnitKind, Integer> counts = new EnumMap<>(UnitKind.class);
        for (NormalizedUnit unit : units) {
            counts.merge(unit.kind(), 1, Integer::sum);
        }
        return Collections.unmodifiableMap(counts);
    }
}
```

The two "duplicate"/"parent" messages carry no locator: they can end up in a failure path, and locators are document content.

`normalization/domain/NormalizationFailure.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** Fixed failure reasons; the only failure information ever stored or logged (OBS-03, OBS-07). */
@Implements({"OBS-07"})
public enum NormalizationFailure {
    SCHEMA_INVALID,
    PARSE_ERROR,
    XML_FORBIDDEN_CONSTRUCT,
    ARTIFACT_UNREADABLE,
    UNIT_INVALID,
    INPUT_TOO_LARGE,
    INTERNAL_ERROR
}
```

`normalization/domain/NormalizationException.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A normalization failure with its fixed reason. The message is the reason name only, never document content. */
@Implements({"OBS-07"})
public final class NormalizationException extends Exception {
    private final NormalizationFailure failure;

    public NormalizationException(NormalizationFailure failure) {
        super(Objects.requireNonNull(failure, "failure").name(), null, false, false);
        this.failure = failure;
    }

    public NormalizationFailure failure() {
        return failure;
    }
}
```

No cause is kept: a parser exception's message can quote the input (for example a Jackson location snippet).

`normalization/domain/NormalizationStatus.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"DOM-01"})
public enum NormalizationStatus {
    SUCCEEDED,
    FAILED
}
```

`normalization/domain/NormalizationOutcome.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** What happened to one artifact in one run; only SUCCEEDED and FAILED write a run row (OBS-07, REL-07). */
@Implements({"OBS-07", "REL-07"})
public enum NormalizationOutcome {
    SUCCEEDED,
    FAILED,
    REUSED,
    LOCKED_ELSEWHERE,
    UNRECORDED
}
```

`normalization/domain/NormalizationRun.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Objects;
import java.util.UUID;

/**
 * One normalization run of one stored artifact. Source times come only from the source; processedAt only from the
 * clock, and neither ever fills the other (NORM-02, INV-15, TEST-15). Lineage to the raw artifact is
 * (sourceId, requestKey, key.contentHash) (DATA-23).
 */
@Implements({"DOM-01", "NORM-02", "INV-15", "TEST-15", "DATA-23"})
public record NormalizationRun(UUID runId, SourceId sourceId, String requestKey, ReuseKey key,
        ContentHash registryHash, NormalizationStatus status, NormalizationFailure failureReason, int unitCount,
        SourcePublishedTime sourcePublished, SourceEffectiveTime sourceEffective, String editionNote,
        RecordedInstant processedAt) {
    private static final String NOT_NORMALIZED = "artifact not normalized";

    public NormalizationRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(registryHash, "registryHash");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(sourcePublished, "sourcePublished");
        Objects.requireNonNull(sourceEffective, "sourceEffective");
        Objects.requireNonNull(processedAt, "processedAt");
        if ((status == NormalizationStatus.FAILED) != (failureReason != null)) {
            throw new IllegalArgumentException("a reason is present exactly when the run failed");
        }
        if (status == NormalizationStatus.FAILED ? unitCount != 0 : unitCount < 1) {
            throw new IllegalArgumentException("a failed run has no units; a succeeded run has at least one");
        }
    }

    public static NormalizationRun succeeded(UUID runId, SourceId sourceId, String requestKey, ReuseKey key,
            ContentHash registryHash, NormalizedDocument document, RecordedInstant processedAt) {
        return new NormalizationRun(runId, sourceId, requestKey, key, registryHash, NormalizationStatus.SUCCEEDED,
                null, document.units().size(), document.sourcePublished(), document.sourceEffective(),
                document.editionNote(), processedAt);
    }

    public static NormalizationRun failed(UUID runId, SourceId sourceId, String requestKey, ReuseKey key,
            ContentHash registryHash, NormalizationFailure reason, RecordedInstant processedAt) {
        return new NormalizationRun(runId, sourceId, requestKey, key, registryHash, NormalizationStatus.FAILED,
                reason, 0, SourcePublishedTime.unknown(NOT_NORMALIZED), SourceEffectiveTime.unknown(NOT_NORMALIZED),
                null, processedAt);
    }
}
```

`SourceEffectiveTime` has the same `known(Instant)` / `unknown(String)` factories as `SourcePublishedTime`; check `shared/domain/SourceEffectiveTime.java` and use what is there.

`normalization/domain/CatalogDraft.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.Objects;
import java.util.UUID;

/** Workflow state for one run's units, kept apart from the immutable content (DATA-10, NORM-03). */
@Implements({"DATA-10", "NORM-03"})
public record CatalogDraft(UUID draftId, UUID runId, DraftState state, long version, RecordedInstant createdAt) {
    public CatalogDraft {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        if (version < 0) {
            throw new IllegalArgumentException("version must not be negative");
        }
    }
}
```

`review/domain/DraftState.java`:

```java
package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.EnumSet;
import java.util.Set;

/**
 * Umbrella §6.3: DRAFT_PARSED -> [DRAFT_AI_PROPOSED] -> VALIDATED -> HUMAN_APPROVED -> PUBLISHED -> SUPERSEDED |
 * WITHDRAWN; any pre-publish state -> REJECTED. Status lives on workflow records, never on content (NORM-03, DATA-10).
 * P2b only creates DRAFT_PARSED; the other transitions are used from P3 (AGT-02).
 */
@Implements({"NORM-03", "AGT-02", "DATA-10"})
public enum DraftState {
    DRAFT_PARSED,
    DRAFT_AI_PROPOSED,
    VALIDATED,
    HUMAN_APPROVED,
    PUBLISHED,
    SUPERSEDED,
    WITHDRAWN,
    REJECTED;

    public boolean canMoveTo(DraftState next) {
        return targets().contains(next);
    }

    public boolean isTerminal() {
        return targets().isEmpty();
    }

    private Set<DraftState> targets() {
        switch (this) {
            case DRAFT_PARSED:
                return EnumSet.of(DRAFT_AI_PROPOSED, VALIDATED, REJECTED);
            case DRAFT_AI_PROPOSED:
                return EnumSet.of(VALIDATED, REJECTED);
            case VALIDATED:
                return EnumSet.of(HUMAN_APPROVED, REJECTED);
            case HUMAN_APPROVED:
                return EnumSet.of(PUBLISHED, REJECTED);
            case PUBLISHED:
                return EnumSet.of(SUPERSEDED, WITHDRAWN);
            default:
                return EnumSet.noneOf(DraftState.class);
        }
    }
}
```

`normalization/domain/ParsedSource.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A parser's output as a neutral tree, so the record builders stay pure and framework-free (ARCH-10). JSON values are
 * Map (insertion order kept), List, String, Boolean, java.math.BigDecimal or null.
 */
@Implements({"ARCH-10"})
public sealed interface ParsedSource permits ParsedSource.JsonDocument, ParsedSource.XmlDocument {
    record JsonDocument(Object root) implements ParsedSource {
        public JsonDocument {
            Objects.requireNonNull(root, "root");
        }
    }

    record XmlDocument(XmlElement root) implements ParsedSource {
        public XmlDocument {
            Objects.requireNonNull(root, "root");
        }
    }

    sealed interface XmlNode permits XmlElement, XmlText {
    }

    record XmlElement(String name, Map<String, String> attributes, List<XmlNode> children) implements XmlNode {
        public XmlElement {
            Objects.requireNonNull(name, "name");
            attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
            children = List.copyOf(children);
        }

        public String attribute(String key) {
            return attributes.get(key);
        }

        public List<XmlElement> elements() {
            List<XmlElement> result = new ArrayList<>();
            for (XmlNode child : children) {
                if (child instanceof XmlElement element) {
                    result.add(element);
                }
            }
            return result;
        }
    }

    record XmlText(String text) implements XmlNode {
        public XmlText {
            Objects.requireNonNull(text, "text");
        }
    }
}
```

- [ ] **Step 4: Implement the ports and the report**

`normalization/application/port/ArtifactParser.java`:

```java
package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.InputStream;

/** Turns one artifact's bytes into a neutral tree; one implementation per source format (ARCH-10, FR-04). */
@Implements({"ARCH-10", "FR-04"})
public interface ArtifactParser {
    ParserId id();

    /** Reads and closes nothing it was not given; the caller closes {@code in}. */
    ParsedSource parse(InputStream in) throws NormalizationException;
}
```

`normalization/domain/DocumentBuilder.java` (decision 39: a domain interface, because ARCH-04 forbids the domain builders from depending on `..application..`):

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** Pure, deterministic tree-to-units mapping for one parser (FR-04). */
@Implements({"FR-04"})
public interface DocumentBuilder {
    ParserId id();

    NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException;
}
```

`normalization/domain/BuildContext.java` (decision 38: a top-level domain record, because ARCH-02 allows only interfaces in `..application.port..`):

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Objects;

/** What P2a recorded about the artifact: the source-stated time is the eCFR amendment date (NORM-10). */
@Implements({"FR-04"})
public record BuildContext(SourceId sourceId, String requestKey, SourcePublishedTime sourceStatedAt) {
    public BuildContext {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
    }
}
```

`normalization/application/port/CanonicalValidator.java`:

```java
package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParserId;

/** Validates every unit and the run metadata against the canonical schemas; fails with UNIT_INVALID (FR-05). */
@Implements({"FR-05"})
public interface CanonicalValidator {
    void validate(ParserId parser, NormalizedDocument document) throws NormalizationException;
}
```

`normalization/application/port/NormalizationRepository.java`:

```java
package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.Optional;
import java.util.UUID;

/** Runs, units and drafts. Implementations throw unchecked exceptions when the database fails. */
@Implements({"INV-11", "REL-07", "DATA-10", "DATA-23", "NORM-03"})
public interface NormalizationRepository {
    boolean hasSucceeded(ReuseKey key);

    /**
     * In one transaction: the SUCCEEDED run, every unit and a DRAFT_PARSED draft. Returns the draft, or empty when a
     * SUCCEEDED run with the same key already exists (another execution won; nothing was written).
     */
    Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document);

    void recordFailure(NormalizationRun run);

    /** Compare-and-set on the draft's version; false when the version or state moved, or the move is not allowed. */
    boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to);

    Optional<CatalogDraft> draftFor(UUID runId);
}
```

`normalization/application/port/NormalizationTelemetry.java`:

```java
package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import java.util.function.Supplier;

/**
 * Wraps one artifact's work in a span and records its meters (OBS-07). Must not throw, and must call {@code work}
 * exactly once and return its result.
 */
@Implements({"OBS-07"})
public interface NormalizationTelemetry {
    NormalizationReport observe(SourceDefinition source, String requestKey, Supplier<NormalizationReport> work);

    static NormalizationTelemetry none() {
        return (source, requestKey, work) -> work.get();
    }
}
```

`normalization/application/NormalizationReport.java`:

```java
package io.github.mjh5153.comply.normalization.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ParserVersion;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * One artifact's result for logs, spans and meters: identifiers, counts and fixed reasons only (OBS-03, OBS-07).
 * {@code errorType} is an exception's simple class name for INTERNAL_ERROR and UNRECORDED, never its message.
 */
@Implements({"OBS-07", "OBS-03"})
public record NormalizationReport(SourceId sourceId, String requestKey, ContentHash contentHash, ParserId parserId,
        ParserVersion parserVersion, NormalizationOutcome outcome, NormalizationFailure failure, int unitCount,
        Map<UnitKind, Integer> unitsByKind, Duration duration, String errorType) {
    public NormalizationReport {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(parserId, "parserId");
        Objects.requireNonNull(parserVersion, "parserVersion");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(duration, "duration");
        unitsByKind = Map.copyOf(unitsByKind);
    }
}
```

- [ ] **Step 5: Ban the observability module from core**

In `platform/comply-core/pom.xml`, in the enforcer `bannedDependencies` `<excludes>` list that already names the runtime modules, add after the `comply-scan-worker` entry:

```xml
                                        <exclude>io.github.mjh5153.comply:comply-observability</exclude>
```

(Match the indentation and element form of the neighbouring `comply-*` entries.)

- [ ] **Step 6: Run the tests to verify they pass**

Run: the Step 2 command.
Expected: 8 tests PASS, and the enforcer rule still passes.

- [ ] **Step 7: Register `normalization` as a core bounded context (Gate B decision 19)**

`ArchitectureTest.ARCH04_coreIsOrganizedByBoundedContextAndLayer` requires every core class to live in one of `CORE_PACKAGES`, which has no `normalization`. In `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java`, extend the array (an addition to an exact list; every other rule, including the cycle check across `ROOT.(*)..`, still applies to it):

```java
    static final String[] CORE_PACKAGES = {
        ROOT + ".shared..", ROOT + ".tenancy..", ROOT + ".catalog..", ROOT + ".rules..",
        ROOT + ".ingestion..", ROOT + ".review..", ROOT + ".scan..", ROOT + ".inference..",
        ROOT + ".audit..", ROOT + ".lifecycle..", ROOT + ".normalization.."
    };
```

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am package -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: every `ArchitectureTest` test PASSES. (Without this step `ARCH04_...` fails on `io.github.mjh5153.comply.normalization.domain.ParserId`.)

- [ ] **Step 8: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-core platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the core normalization domain, its ports and the draft state machine"
```

---

### Task 3: Record builders (NIST and HIPAA) and the eCFR designator rules

Pure core code: no I/O, no Jackson. The builders take the neutral trees from Task 2 (`ParsedSource`) and return a `NormalizedDocument`. Paths are relative to `platform/comply-core/src/main/java/io/github/mjh5153/comply/normalization/domain/` (main) and `platform/comply-core/src/test/java/io/github/mjh5153/comply/normalization/domain/` (test).

**Files:**
- Create (main): `UnitList.java` (package-private), `NistRecordBuilder.java`, `EcfrDesignators.java`, `HipaaRecordBuilder.java`
- Move (decision 39): `normalization/application/port/DocumentBuilder.java` (committed in Task 2) to `normalization/domain/DocumentBuilder.java`, changing only its package and imports
- Test: `NistRecordBuilderTest.java`, `EcfrDesignatorsTest.java`, `HipaaRecordBuilderTest.java`

**Interfaces:**
- Consumes (Task 2): `ParsedSource`, `XmlElement`, `XmlText`, `NormalizedUnit`, `NormalizedDocument`, `UnitKind`, `ParserId`, `NormalizationException`, `NormalizationFailure`, `DocumentBuilder` and the domain record `BuildContext` (decision 38).
- Produces:
  - `NistRecordBuilder implements DocumentBuilder` (`id()` = `OSCAL_CATALOG_JSON`), public no-arg constructor.
  - `HipaaRecordBuilder implements DocumentBuilder` (`id()` = `ECFR_FULL_XML`), public no-arg constructor.
  - `EcfrDesignators.leading(String)` → `Leading(List<String> tokens, String rest)`; `EcfrDesignators.embedded(String)` → `Optional<Embedded(String head, String token, String tail)>`; `new EcfrDesignators.Path()` with `int levelOf(String)`, `Placement place(String)` (`Placement(int level, Entry parent)`), `void push(String token, int level, String locator)`; level constants `ALPHA=1, NUMERIC=2, ROMAN=3, UPPER=4, ITALIC_NUMERIC=5, ITALIC_ROMAN=6`.
  - Unit bodies (Task 4's canonical schemas validate exactly these):
    - NIST `PART` `nist:catalog`: `name`="catalog", `uuid`, and whichever of `title`, `version`, `oscal-version`, `last-modified`, `published` the metadata has.
    - NIST `PART` `nist:group/<id>`: the group object without `controls` and `groups`, plus `name`="group".
    - NIST `CONTROL` / `CONTROL_ENHANCEMENT` `nist:<id>`: the control without `params`, `parts`, `controls`, plus `withdrawn` (boolean) and `group` (group id).
    - NIST `PARAMETER` `nist:<control-id>/<param-id>`: the whole param object.
    - NIST `PART` `nist:<control-id>/<part-id>` (or `<parent>/~<name>.<n>` without an id): the part without `parts`; its own `prose` only.
    - HIPAA `PART`: `title`="45", `part`, optional `heading`, `authority`, `source`. `SUBPART`: `subpart`, optional `heading`. `SECTION`: `section`, `heading` (may be "").
    - HIPAA paragraph kinds (`DEFINITION`, `APPLICABILITY`, `REQUIREMENT`, `EXCEPTION`): `text` (may be "" only when `implicit`), optional `designator` (`"(ii)"`), optional `heading`, optional `term` (definition anchors), optional `implicit`=true.
    - HIPAA `NOTE`: `element` (`CITA`, `NOTE` or `EDNOTE`), `text`.
  - JSON numbers become `Long` when integral, else their plain decimal `String`; JSON `null` members are dropped.

**The eCFR rule table (part of `ECFR_FULL_XML` parser version 1; any change bumps the version):**

| Rule | Input | Result |
|---|---|---|
| R1 | Root not `DIV5` with `TYPE="PART"` and an `N`; a `DIV6`, `DIV8` or `DIV9` without `N` | `PARSE_ERROR` |
| R2 | `DIV5` | `PART` `ecfr:45/<N>`; `HEAD`, `AUTH`, `SOURCE` text go in its body |
| R3 | `DIV6` | `SUBPART` `<part>/<N>` (`N` kept as written, e.g. `B-C`, whitespace becomes `-`) |
| R4 | `DIV7` | transparent: its children are read as if they were the parent's |
| R5 | `DIV8`, `DIV9` | `SECTION` `<subpart or part>/<N>` |
| R6 | Other elements outside a section | ignored |
| R7 | In a section: `HEAD` | the section heading; `XREF` (amendment link) ignored |
| R8 | `CITA` | `NOTE` `<section>(cita)`; `NOTE`, `EDNOTE` → `NOTE` `<section>(note<n>)` |
| R9 | `P`/`FP` starting with designators `(a)(1)…` | one unit per designator; levels by `EcfrDesignators.Path`; all but the last are `implicit` with empty text |
| R10 | After the last leading designator, `<head>—(x) <tail>` or `<head>: (x) <tail>` where `(x)` is one level deeper | split: the paragraph's text is `<head>`, a child `(x)` gets `<tail>` |
| R11 | Definitions section (heading ends with "Definition." or "Definitions."): `P` without designators that starts with an italic run | `DEFINITION` anchor `<section>(def:<Term>)`; later designated paragraphs nest under it until the next anchor; R10 applies to its text |
| R12 | `P` without designators (not R11), `EXTRACT` children, any other element in a section | undesignated paragraph `<section>(u<n>)`; designators are not read |
| R13 | Classification, first match wins: definitions section → `DEFINITION`; applicability section (heading ends with "Applicability.") → `APPLICABILITY`; text contains "applies to" or "apply to" → `APPLICABILITY`; text after the heading starts with "Except", or the heading contains "Exception" → `EXCEPTION`; otherwise `REQUIREMENT` |
| R14 | Italic | `I` elements and `E` with `T="03"` or `T="04"`; a paragraph's `heading` is the first italic text that its text starts with |
| R15 | Duplicate locator | suffix `~2`, `~3`, … |

Designator levels (CFR style): `(a)` 1, `(1)` 2, `(i)` 3, `(A)` 4, italic `(1)` 5, italic `(i)` 6. A lowercase roman token (`[ivxl]+`) is roman when a level-2 or deeper entry is open, unless it is exactly the letter after the open level-1 letter (`(h)` then `(i)` is a letter). A number is level 5 when it is `1` directly under a level-4 entry or a level-5 entry is open; otherwise level 2.

- [ ] **Step 1: Write the failing tests**

`EcfrDesignatorsTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-08"})
class EcfrDesignatorsTest {
    @Test
    @Tag("NORM-08")
    void NORM08_leadingDesignatorsAreReadInOrderAndOnlyAtTheStart() {
        EcfrDesignators.Leading compound = EcfrDesignators.leading("(1)(i) Standard: Security management process.");
        assertThat(compound.tokens()).containsExactly("1", "i");
        assertThat(compound.rest()).isEqualTo("Standard: Security management process.");
        assertThat(EcfrDesignators.leading("Act means the Social Security Act.").tokens()).isEmpty();
        assertThat(EcfrDesignators.leading("(Reserved)").tokens()).isEmpty();
        assertThat(EcfrDesignators.leading("(b)(1) Business associate contracts.").tokens()).containsExactly("b", "1");
    }

    @Test
    @Tag("NORM-08")
    void NORM08_levelsFollowCfrConventionsIncludingRomanAndItalicAmbiguity() {
        assertThat(levels("a", "1", "i", "A", "1", "2", "B", "2", "b")).containsExactly(1, 2, 3, 4, 5, 5, 4, 2, 1);
        assertThat(levels("h", "1", "i")).containsExactly(1, 2, 1);
        assertThat(levels("a", "1", "i", "ii", "v")).containsExactly(1, 2, 3, 3, 3);
        assertThat(levels("c", "1", "A", "B", "2")).containsExactly(1, 2, 4, 4, 2);
        assertThat(levels("1", "i")).containsExactly(2, 3);
    }

    @Test
    @Tag("NORM-08")
    void NORM08_anEmbeddedDesignatorAfterADashOrColonIsFound() {
        EcfrDesignators.Embedded dash = EcfrDesignators.embedded("Standard—(1) General rule. A covered entity shall")
                .orElseThrow();
        assertThat(dash.head()).isEqualTo("Standard");
        assertThat(dash.token()).isEqualTo("1");
        assertThat(dash.tail()).isEqualTo("General rule. A covered entity shall");
        EcfrDesignators.Embedded colon = EcfrDesignators.embedded("Business associate: (1) Except as provided")
                .orElseThrow();
        assertThat(colon.head()).isEqualTo("Business associate");
        assertThat(colon.tail()).isEqualTo("Except as provided");
        assertThat(EcfrDesignators.embedded("A covered entity must, in accordance with § 164.306:")).isEmpty();
        assertThat(EcfrDesignators.embedded("Written notice. (i) Written notification")).isEmpty();
    }

    private static List<Integer> levels(String... tokens) {
        EcfrDesignators.Path path = new EcfrDesignators.Path();
        List<Integer> result = new ArrayList<>();
        for (String token : tokens) {
            EcfrDesignators.Placement placement = path.place(token);
            path.push(token, placement.level(), token);
            result.add(placement.level());
        }
        return result;
    }
}
```

`NistRecordBuilderTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-05", "NORM-06", "FR-04", "ARCH-10"})
class NistRecordBuilderTest {
    private static final BuildContext CONTEXT = new BuildContext(SourceId.of("nist-sp-800-53-r5-oscal"), "catalog",
            SourcePublishedTime.unknown("not used by the NIST builder"));

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }

    private static ParsedSource.JsonDocument catalog() {
        Map<String, Object> enhancement = map("id", "ac-2.1", "class", "SP800-53-enhancement", "title",
                "Automated System Account Management", "parts", List.of(map("id", "ac-2.1_smt", "name", "statement",
                        "prose", "Support the management of system accounts.")));
        Map<String, Object> ac2 = map("id", "ac-2", "class", "SP800-53", "title", "Account Management",
                "params", List.of(map("id", "ac-02_odp.01", "props", List.of(map("name", "label", "value",
                        "AC-02_ODP[01]")), "guidelines", List.of(map("prose", "prerequisites are defined;")))),
                "props", List.of(map("name", "label", "value", "AC-2"), map("name", "sort-id", "value", "ac-02")),
                "links", List.of(map("href", "#ac-3", "rel", "related")),
                "parts", List.of(
                        map("id", "ac-2_smt", "name", "statement", "parts", List.of(
                                map("id", "ac-2_smt.a", "name", "item", "prose", "Define and document the types."),
                                map("id", "ac-2_smt.b", "name", "item", "prose", "Assign account managers."))),
                        map("id", "ac-2_asm-examine", "name", "assessment-method", "parts", List.of(
                                map("name", "assessment-objects", "prose", "Access control policy"),
                                map("name", "assessment-objects", "prose", "system security plan")))),
                "controls", List.of(enhancement));
        Map<String, Object> ac13 = map("id", "ac-13", "class", "SP800-53", "title", "Supervision and Review",
                "props", List.of(map("name", "status", "value", "withdrawn")),
                "links", List.of(map("href", "#ac-2", "rel", "incorporated-into")));
        Map<String, Object> group = map("id", "ac", "class", "family", "title", "Access Control",
                "controls", List.of(ac2, ac13));
        Map<String, Object> metadata = map("title", "NIST SP 800-53 Rev 5", "last-modified",
                "2026-10-22T07:30:00-04:00", "version", "5.2.0", "oscal-version", "1.2.3", "remarks", null,
                "revision", new BigDecimal("5"));
        return new ParsedSource.JsonDocument(map("catalog", map("uuid", "b0c7a8d6-0000-4000-8000-000000000001",
                "metadata", metadata, "groups", List.of(group))));
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test
    @Tag("NORM-05")
    @Tag("NORM-06")
    void NORM05_NORM06_controlsParamsLinksAndThePartsTreeAreKeptWithProsePerPart() throws Exception {
        NormalizedDocument document = new NistRecordBuilder().build(catalog(), CONTEXT);

        assertThat(document.units()).extracting(NormalizedUnit::locator).containsExactly("nist:catalog",
                "nist:group/ac", "nist:ac-2", "nist:ac-2/ac-02_odp.01", "nist:ac-2/ac-2_smt", "nist:ac-2/ac-2_smt.a",
                "nist:ac-2/ac-2_smt.b", "nist:ac-2/ac-2_asm-examine",
                "nist:ac-2/ac-2_asm-examine/~assessment-objects.1",
                "nist:ac-2/ac-2_asm-examine/~assessment-objects.2", "nist:ac-2.1", "nist:ac-2.1/ac-2.1_smt",
                "nist:ac-13");
        assertThat(document.units()).extracting(NormalizedUnit::parentLocator).containsExactly(null, "nist:catalog",
                "nist:group/ac", "nist:ac-2", "nist:ac-2", "nist:ac-2/ac-2_smt", "nist:ac-2/ac-2_smt", "nist:ac-2",
                "nist:ac-2/ac-2_asm-examine", "nist:ac-2/ac-2_asm-examine", "nist:ac-2", "nist:ac-2.1",
                "nist:group/ac");
        assertThat(document.units()).extracting(NormalizedUnit::kind).containsExactly(UnitKind.PART, UnitKind.PART,
                UnitKind.CONTROL, UnitKind.PARAMETER, UnitKind.PART, UnitKind.PART, UnitKind.PART, UnitKind.PART,
                UnitKind.PART, UnitKind.PART, UnitKind.CONTROL_ENHANCEMENT, UnitKind.PART, UnitKind.CONTROL);
        assertThat(document.units()).extracting(NormalizedUnit::ordinal).containsExactly(1, 1, 1, 1, 2, 1, 2, 3, 1,
                2, 4, 1, 2);

        NormalizedUnit ac2 = unit(document, "nist:ac-2");
        assertThat(ac2.body()).containsEntry("id", "ac-2").containsEntry("title", "Account Management")
                .containsEntry("withdrawn", false).containsEntry("group", "ac")
                .doesNotContainKeys("params", "parts", "controls");
        assertThat(ac2.body().get("links")).isEqualTo(List.of(Map.of("href", "#ac-3", "rel", "related")));
        assertThat(unit(document, "nist:ac-13").body()).containsEntry("withdrawn", true);
        assertThat(unit(document, "nist:ac-2/ac-02_odp.01").body().get("guidelines"))
                .isEqualTo(List.of(Map.of("prose", "prerequisites are defined;")));
        assertThat(unit(document, "nist:ac-2/ac-2_smt").body()).doesNotContainKeys("prose", "parts");
        assertThat(unit(document, "nist:ac-2/ac-2_smt.a").body()).containsEntry("prose",
                "Define and document the types.");
        assertThat(unit(document, "nist:ac-2/ac-2_smt.b").body()).containsEntry("prose", "Assign account managers.");
        assertThat(unit(document, "nist:catalog").body()).containsEntry("name", "catalog")
                .containsEntry("version", "5.2.0").containsEntry("oscal-version", "1.2.3")
                .doesNotContainKeys("remarks", "revision");
        assertThat(document.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-10-22T11:30:00Z")));
        assertThat(document.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(document.editionNote()).isNull();
    }

    @Test
    @Tag("ARCH-10")
    @Tag("FR-04")
    void ARCH10_FR04_theNistBuilderIsDeterministicAndAcceptsOnlyAnOscalCatalogTree() throws Exception {
        NistRecordBuilder builder = new NistRecordBuilder();

        assertThat(builder.id()).isEqualTo(ParserId.OSCAL_CATALOG_JSON);
        assertThat(builder.build(catalog(), CONTEXT)).isEqualTo(builder.build(catalog(), CONTEXT));
        assertThatThrownBy(() -> builder.build(new ParsedSource.XmlDocument(new ParsedSource.XmlElement("DIV5",
                Map.of(), List.of())), CONTEXT)).isInstanceOf(NormalizationException.class)
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThatThrownBy(() -> builder.build(new ParsedSource.JsonDocument(map("profile", map())), CONTEXT))
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThatThrownBy(() -> builder.build(new ParsedSource.JsonDocument(map("catalog", map("uuid", "u",
                "metadata", map("last-modified", "yesterday")))), CONTEXT))
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThatThrownBy(() -> builder.build(new ParsedSource.JsonDocument(map("catalog", map("uuid", "u",
                "metadata", map(), "controls", List.of(map("id", "ac-1", "title", "x"), map("id", "ac-1", "title",
                        "y"))))), CONTEXT))
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.UNIT_INVALID);
    }
}
```

`HipaaRecordBuilderTest.java`:

```java
package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlNode;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-08", "NORM-09", "NORM-10", "FR-04"})
class HipaaRecordBuilderTest {
    private static final BuildContext DATED = new BuildContext(SourceId.of("ecfr-title45-hipaa"), "part-164",
            SourcePublishedTime.known(Instant.parse("2026-11-19T00:00:00Z")));

    private static XmlElement el(String name, Map<String, String> attributes, Object... children) {
        List<XmlNode> nodes = new ArrayList<>();
        for (Object child : children) {
            nodes.add(child instanceof String text ? new XmlText(text) : (XmlNode) child);
        }
        return new XmlElement(name, attributes, nodes);
    }

    private static XmlElement el(String name, Object... children) {
        return el(name, Map.of(), children);
    }

    private static XmlElement div(String name, String n, String type, Object... children) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (n != null) {
            attributes.put("N", n);
        }
        attributes.put("TYPE", type);
        return el(name, attributes, children);
    }

    private static XmlElement i(String text) {
        return el("I", text);
    }

    static ParsedSource.XmlDocument part164() {
        XmlElement definitions = div("DIV8", "164.103", "SECTION", el("HEAD", "§ 164.103 Definitions."),
                el("P", "As used in this part, the following terms have the following meanings:"),
                el("P", i("Common control"), " means that an entity has the power to influence another."),
                el("P", i("Plan sponsor:"), " (1) Means a sponsor of a plan."),
                el("P", "(i) Includes a plan administrator."),
                el("P", "(2) Does not include an insurer."),
                el("CITA", Map.of("TYPE", "N"), "[68 FR 8374, Feb. 20, 2003]"));
        XmlElement applicability = div("DIV8", "164.104", "SECTION", el("HEAD", "§ 164.104 Applicability."),
                el("P", "(a) Except as otherwise provided, the standards apply to the following entities:"),
                el("P", "(1) A health plan."));
        XmlElement safeguards = div("DIV8", "164.308", "SECTION", el("HEAD", "§ 164.308 Administrative safeguards."),
                el("XREF", "Link to an amendment published at 91 FR 1."),
                el("P", "(a) A covered entity or business associate must, in accordance with § 164.306:"),
                el("P", "(1)(i) ", i("Standard: Security management process."), " Implement policies and procedures."),
                el("P", "(ii) ", i("Implementation specifications:")),
                el("P", "(A) ", i("Risk analysis (Required)."), " Conduct an accurate assessment."),
                el("P", "(2) ", i("Standard: Assigned security responsibility."), " Identify the security official."),
                el("P", "(b) ", i("Implementation specification: Timeliness."), " Except as provided in § 164.412, notify."),
                el("P", "(c) ", i("Standard"), "—(1) ", i("General rule."), " A covered entity shall notify."),
                el("P", "(2) ", el("E", Map.of("T", "03"), "Exception."), " A notice is not required here."),
                el("NOTE", "Editorial note: example."),
                el("CITA", Map.of("TYPE", "N"), "[68 FR 8376, Feb. 20, 2003]"));
        XmlElement loose = div("DIV8", "164.999", "SECTION", el("HEAD", "§ 164.999 Example."),
                el("P", "This undesignated text applies to covered entities."),
                el("EXTRACT", el("P", "(a) quoted text")));
        XmlElement root = div("DIV5", "164", "PART", el("HEAD", "PART 164—SECURITY AND PRIVACY"),
                el("AUTH", el("HED", "Authority:"), el("PSPACE", "42 U.S.C. 1302(a).")),
                div("DIV6", "A", "SUBPART", el("HEAD", "Subpart A—General Provisions"), definitions, applicability),
                div("DIV6", "C", "SUBPART", el("HEAD", "Subpart C—Security Standards"),
                        div("DIV7", null, "SUBJGRP", safeguards)),
                loose);
        return new ParsedSource.XmlDocument(root);
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    private static NormalizationFailure failureOf(ParsedSource source) {
        try {
            new HipaaRecordBuilder().build(source, DATED);
            throw new AssertionError("expected a failure");
        } catch (NormalizationException e) {
            return e.failure();
        }
    }

    @Test
    @Tag("NORM-08")
    void NORM08_locatorsFollowTitlePartSubpartSectionAndTheParagraphPath() throws Exception {
        NormalizedDocument document = new HipaaRecordBuilder().build(part164(), DATED);

        String a = "ecfr:45/164/A/";
        String c = "ecfr:45/164/C/164.308";
        assertThat(document.units()).extracting(NormalizedUnit::locator).containsExactly("ecfr:45/164",
                "ecfr:45/164/A", a + "164.103", a + "164.103(u1)", a + "164.103(def:Common-control)",
                a + "164.103(def:Plan-sponsor)", a + "164.103(def:Plan-sponsor)(1)",
                a + "164.103(def:Plan-sponsor)(1)(i)", a + "164.103(def:Plan-sponsor)(2)", a + "164.103(cita)",
                a + "164.104", a + "164.104(a)", a + "164.104(a)(1)", "ecfr:45/164/C", c, c + "(a)", c + "(a)(1)",
                c + "(a)(1)(i)", c + "(a)(1)(ii)", c + "(a)(1)(ii)(A)", c + "(a)(2)", c + "(b)", c + "(c)",
                c + "(c)(1)", c + "(c)(2)", c + "(note1)", c + "(cita)", "ecfr:45/164/164.999",
                "ecfr:45/164/164.999(u1)", "ecfr:45/164/164.999(u2)");
        assertThat(unit(document, c + "(a)(1)(ii)(A)").parentLocator()).isEqualTo(c + "(a)(1)(ii)");
        assertThat(unit(document, c + "(a)(2)").parentLocator()).isEqualTo(c + "(a)");
        assertThat(unit(document, c + "(a)(2)").ordinal()).isEqualTo(2);
        assertThat(unit(document, a + "164.103(def:Plan-sponsor)(1)(i)").parentLocator())
                .isEqualTo(a + "164.103(def:Plan-sponsor)(1)");
        assertThat(unit(document, a + "164.103(cita)").ordinal()).isEqualTo(4);
        assertThat(unit(document, c + "(a)(1)").body()).containsEntry("implicit", true).containsEntry("text", "")
                .containsEntry("designator", "(1)");
        assertThat(unit(document, c + "(a)(1)(i)").body())
                .containsEntry("heading", "Standard: Security management process.")
                .containsEntry("text", "Standard: Security management process. Implement policies and procedures.");
        assertThat(unit(document, c + "(c)").body()).containsEntry("text", "Standard");
        assertThat(unit(document, c + "(c)(1)").body()).containsEntry("heading", "General rule.")
                .containsEntry("text", "General rule. A covered entity shall notify.");
        assertThat(unit(document, "ecfr:45/164/164.999(u2)").body()).containsEntry("text", "(a) quoted text")
                .doesNotContainKey("designator");
        assertThat(unit(document, "ecfr:45/164").body()).containsEntry("title", "45").containsEntry("part", "164")
                .containsEntry("authority", "Authority: 42 U.S.C. 1302(a).");
        assertThat(unit(document, a + "164.103(def:Plan-sponsor)").body()).containsEntry("term", "Plan sponsor");
    }

    @Test
    @Tag("NORM-09")
    void NORM09_eachParagraphIsClassifiedByTheFixedRuleTable() throws Exception {
        NormalizedDocument document = new HipaaRecordBuilder().build(part164(), DATED);
        String a = "ecfr:45/164/A/";
        String c = "ecfr:45/164/C/164.308";

        assertThat(unit(document, a + "164.103(u1)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(document, a + "164.103(def:Common-control)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(document, a + "164.103(def:Plan-sponsor)(2)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(document, a + "164.104(a)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(document, a + "164.104(a)(1)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(document, c + "(a)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(document, c + "(a)(1)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(document, c + "(a)(1)(ii)(A)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(document, c + "(b)").kind()).isEqualTo(UnitKind.EXCEPTION);
        assertThat(unit(document, c + "(c)(2)").kind()).isEqualTo(UnitKind.EXCEPTION);
        assertThat(unit(document, c + "(c)(2)").body()).containsEntry("heading", "Exception.");
        assertThat(unit(document, c + "(note1)").kind()).isEqualTo(UnitKind.NOTE);
        assertThat(unit(document, c + "(note1)").body()).containsEntry("element", "NOTE");
        assertThat(unit(document, c + "(cita)").body()).containsEntry("element", "CITA")
                .containsEntry("text", "[68 FR 8376, Feb. 20, 2003]");
        assertThat(unit(document, "ecfr:45/164/164.999(u1)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(document, "ecfr:45/164/164.999(u2)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(document.units()).extracting(NormalizedUnit::kind)
                .allMatch(kind -> kind.emittedBy(ParserId.ECFR_FULL_XML));
    }

    @Test
    @Tag("NORM-10")
    void NORM10_theAmendmentDateIsTheAsOfDateAndEveryRunCarriesTheEditionNote() throws Exception {
        NormalizedDocument dated = new HipaaRecordBuilder().build(part164(), DATED);
        NormalizedDocument undated = new HipaaRecordBuilder().build(part164(), new BuildContext(
                SourceId.of("ecfr-title45-hipaa"), "part-164", SourcePublishedTime.unknown("no amendment date")));

        assertThat(dated.sourceEffective()).isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(dated.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(undated.sourceEffective().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(dated.editionNote()).isEqualTo("eCFR editorial compilation; not the official legal edition");
        assertThat(undated.editionNote()).isEqualTo(NormalizedDocument.ECFR_EDITION_NOTE);
    }

    @Test
    @Tag("FR-04")
    void FR04_theHipaaBuilderIsDeterministicAndRejectsAnythingButAPartTree() throws Exception {
        HipaaRecordBuilder builder = new HipaaRecordBuilder();

        assertThat(builder.id()).isEqualTo(ParserId.ECFR_FULL_XML);
        assertThat(builder.build(part164(), DATED)).isEqualTo(builder.build(part164(), DATED));
        assertThat(failureOf(new ParsedSource.JsonDocument(Map.of()))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(new ParsedSource.XmlDocument(div("DIV6", "A", "SUBPART"))))
                .isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(new ParsedSource.XmlDocument(div("DIV5", "164", "PART",
                div("DIV8", null, "SECTION", el("HEAD", "§ x")))))).isEqualTo(NormalizationFailure.PARSE_ERROR);
    }
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='EcfrDesignatorsTest,NistRecordBuilderTest,HipaaRecordBuilderTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (`NistRecordBuilder`, `EcfrDesignators`, `HipaaRecordBuilder` do not exist).

- [ ] **Step 3: Implement `UnitList`**

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Collects a builder's units in document order and numbers siblings from 1. */
@Implements({"FR-04"})
final class UnitList {
    private final List<NormalizedUnit> units = new ArrayList<>();
    private final Set<String> locators = new HashSet<>();
    private final Map<String, Integer> children = new HashMap<>();

    /** The locator itself, or the first free {@code ~2}, {@code ~3}, … variant (eCFR rule R15). */
    String unique(String locator) {
        if (!locators.contains(locator)) {
            return locator;
        }
        int n = 2;
        while (locators.contains(locator + "~" + n)) {
            n++;
        }
        return locator + "~" + n;
    }

    void add(String locator, String parentLocator, UnitKind kind, Map<String, Object> body)
            throws NormalizationException {
        if (!locators.add(locator)) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
        int ordinal = children.merge(parentLocator == null ? "" : parentLocator, 1, Integer::sum);
        try {
            units.add(new NormalizedUnit(locator, parentLocator, ordinal, kind, body));
        } catch (IllegalArgumentException e) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }

    NormalizedDocument document(SourcePublishedTime published, SourceEffectiveTime effective, String editionNote)
            throws NormalizationException {
        try {
            return new NormalizedDocument(units, published, effective, editionNote);
        } catch (IllegalArgumentException e) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }
}
```

- [ ] **Step 4: Implement `NistRecordBuilder`**

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OSCAL catalog tree to units (NORM-05): the catalog metadata, each group, each control and enhancement with its
 * parameters, links and parts tree. Each part keeps only its own prose (NORM-06). Source times come only from the
 * catalog metadata (NORM-02).
 */
@Implements({"NORM-05", "NORM-06", "FR-04", "ARCH-10", "DOM-01"})
public final class NistRecordBuilder implements DocumentBuilder {
    private static final String CATALOG = "nist:catalog";
    private static final List<String> METADATA = List.of("title", "version", "oscal-version", "last-modified",
            "published");

    @Override
    public ParserId id() {
        return ParserId.OSCAL_CATALOG_JSON;
    }

    @Override
    public NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException {
        if (!(source instanceof ParsedSource.JsonDocument json) || !(json.root() instanceof Map<?, ?> root)
                || !(root.get("catalog") instanceof Map<?, ?> catalog)) {
            throw parseError();
        }
        Map<?, ?> metadata = map(catalog.get("metadata"));
        UnitList units = new UnitList();
        Map<String, Object> catalogBody = new LinkedHashMap<>();
        catalogBody.put("name", "catalog");
        catalogBody.put("uuid", string(catalog.get("uuid")));
        for (String key : METADATA) {
            if (metadata.get(key) != null) {
                catalogBody.put(key, neutral(metadata.get(key)));
            }
        }
        units.add(CATALOG, null, UnitKind.PART, catalogBody);
        for (Object group : list(catalog.get("groups"))) {
            group(units, map(group), CATALOG);
        }
        for (Object control : list(catalog.get("controls"))) {
            control(units, map(control), CATALOG, null, UnitKind.CONTROL);
        }
        SourcePublishedTime published = metadata.get("published") == null
                ? SourcePublishedTime.unknown("catalog states no published time")
                : SourcePublishedTime.known(instant(metadata.get("published")));
        SourceEffectiveTime effective = metadata.get("last-modified") == null
                ? SourceEffectiveTime.unknown("catalog states no last-modified time")
                : SourceEffectiveTime.known(instant(metadata.get("last-modified")));
        return units.document(published, effective, null);
    }

    private void group(UnitList units, Map<?, ?> group, String parent) throws NormalizationException {
        String id = string(group.get("id"));
        String locator = "nist:group/" + id;
        Map<String, Object> body = without(group, Set.of("controls", "groups"));
        body.put("name", "group");
        units.add(locator, parent, UnitKind.PART, body);
        for (Object nested : list(group.get("groups"))) {
            group(units, map(nested), locator);
        }
        for (Object control : list(group.get("controls"))) {
            control(units, map(control), locator, id, UnitKind.CONTROL);
        }
    }

    private void control(UnitList units, Map<?, ?> control, String parent, String groupId, UnitKind kind)
            throws NormalizationException {
        String locator = "nist:" + string(control.get("id"));
        Map<String, Object> body = without(control, Set.of("params", "parts", "controls"));
        body.put("withdrawn", withdrawn(control));
        if (groupId != null) {
            body.put("group", groupId);
        }
        units.add(locator, parent, kind, body);
        for (Object param : list(control.get("params"))) {
            Map<?, ?> values = map(param);
            units.add(locator + "/" + string(values.get("id")), locator, UnitKind.PARAMETER, without(values, Set.of()));
        }
        Map<String, Integer> unnamed = new HashMap<>();
        for (Object part : list(control.get("parts"))) {
            part(units, map(part), locator, locator, unnamed);
        }
        for (Object enhancement : list(control.get("controls"))) {
            control(units, map(enhancement), locator, groupId, UnitKind.CONTROL_ENHANCEMENT);
        }
    }

    /** A part with an id is {@code <control>/<id>}; one without is {@code <parent>/~<name>.<n>} (n from 1). */
    private void part(UnitList units, Map<?, ?> part, String parent, String control, Map<String, Integer> unnamed)
            throws NormalizationException {
        String locator;
        if (part.get("id") != null) {
            locator = control + "/" + string(part.get("id"));
        } else {
            String name = string(part.get("name"));
            int n = unnamed.merge(parent + "|" + name, 1, Integer::sum);
            locator = parent + "/~" + name + "." + n;
        }
        units.add(locator, parent, UnitKind.PART, without(part, Set.of("parts")));
        for (Object child : list(part.get("parts"))) {
            part(units, map(child), locator, control, unnamed);
        }
    }

    private static boolean withdrawn(Map<?, ?> control) throws NormalizationException {
        for (Object prop : list(control.get("props"))) {
            Map<?, ?> values = map(prop);
            if ("status".equals(values.get("name")) && "withdrawn".equals(values.get("value"))) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> without(Map<?, ?> source, Set<String> excluded) throws NormalizationException {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!excluded.contains(entry.getKey()) && entry.getValue() != null) {
                result.put(string(entry.getKey()), neutral(entry.getValue()));
            }
        }
        return result;
    }

    private static Object neutral(Object value) throws NormalizationException {
        if (value instanceof String || value instanceof Boolean) {
            return value;
        }
        if (value instanceof BigDecimal number) {
            try {
                return number.longValueExact();
            } catch (ArithmeticException e) {
                return number.toPlainString();
            }
        }
        if (value instanceof Map<?, ?> map) {
            return without(map, Set.of());
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    result.add(neutral(item));
                }
            }
            return result;
        }
        throw parseError();
    }

    private static Instant instant(Object value) throws NormalizationException {
        try {
            return OffsetDateTime.parse(string(value)).toInstant();
        } catch (DateTimeParseException e) {
            throw parseError();
        }
    }

    private static Map<?, ?> map(Object value) throws NormalizationException {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw parseError();
    }

    private static List<?> list(Object value) throws NormalizationException {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return list;
        }
        throw parseError();
    }

    private static String string(Object value) throws NormalizationException {
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw parseError();
    }

    private static NormalizationException parseError() {
        return new NormalizationException(NormalizationFailure.PARSE_ERROR);
    }
}
```

- [ ] **Step 5: Implement `EcfrDesignators`**

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** CFR paragraph designators: reading them (rules R9, R10) and placing them in the paragraph tree (NORM-08). */
@Implements({"NORM-08"})
public final class EcfrDesignators {
    public static final int ALPHA = 1;
    public static final int NUMERIC = 2;
    public static final int ROMAN = 3;
    public static final int UPPER = 4;
    public static final int ITALIC_NUMERIC = 5;
    public static final int ITALIC_ROMAN = 6;

    private static final String TOKEN = "([a-z]{1,4}|[A-Z]{1,2}|[0-9]{1,3})";
    private static final Pattern LEADING = Pattern.compile("^\\(" + TOKEN + "\\)");
    private static final Pattern EMBEDDED = Pattern.compile("^(.{1,200}?)(?:—|:)\\s?\\(" + TOKEN + "\\)\\s+(.+)$",
            Pattern.DOTALL);
    private static final Pattern DIGITS = Pattern.compile("^[0-9]+$");
    private static final Pattern UPPERS = Pattern.compile("^[A-Z]+$");
    private static final Pattern ROMANS = Pattern.compile("^[ivxl]+$");

    private EcfrDesignators() {
    }

    public record Leading(List<String> tokens, String rest) {
        public Leading {
            tokens = List.copyOf(tokens);
        }
    }

    public record Embedded(String head, String token, String tail) {
    }

    public static Leading leading(String text) {
        List<String> tokens = new ArrayList<>();
        String rest = text;
        Matcher matcher = LEADING.matcher(rest);
        while (matcher.find()) {
            tokens.add(matcher.group(1));
            rest = rest.substring(matcher.end());
            matcher = LEADING.matcher(rest);
        }
        return new Leading(tokens, tokens.isEmpty() ? text : rest.strip());
    }

    public static Optional<Embedded> embedded(String text) {
        Matcher matcher = EMBEDDED.matcher(text);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new Embedded(matcher.group(1).strip(), matcher.group(2), matcher.group(3).strip()));
    }

    public record Entry(String token, int level, String locator) {
    }

    public record Placement(int level, Entry parent) {
    }

    /** The open designators of one section or definition, deepest last. */
    public static final class Path {
        private final Deque<Entry> stack = new ArrayDeque<>();

        public int levelOf(String token) {
            Entry top = stack.peek();
            if (DIGITS.matcher(token).matches()) {
                boolean firstUnderUpper = top != null && top.level() == UPPER && token.equals("1");
                return firstUnderUpper || isOpen(ITALIC_NUMERIC) ? ITALIC_NUMERIC : NUMERIC;
            }
            if (UPPERS.matcher(token).matches()) {
                return UPPER;
            }
            if (ROMANS.matcher(token).matches() && deepest() >= NUMERIC && !token.equals(nextLetter())) {
                return isOpen(ITALIC_NUMERIC) ? ITALIC_ROMAN : ROMAN;
            }
            return ALPHA;
        }

        /** Closes every open designator at the token's level or deeper and returns where the token goes. */
        public Placement place(String token) {
            int level = levelOf(token);
            while (!stack.isEmpty() && stack.peek().level() >= level) {
                stack.pop();
            }
            return new Placement(level, stack.peek());
        }

        public void push(String token, int level, String locator) {
            stack.push(new Entry(token, level, locator));
        }

        private boolean isOpen(int level) {
            for (Entry entry : stack) {
                if (entry.level() == level) {
                    return true;
                }
            }
            return false;
        }

        private int deepest() {
            int deepest = 0;
            for (Entry entry : stack) {
                deepest = Math.max(deepest, entry.level());
            }
            return deepest;
        }

        private String nextLetter() {
            for (Entry entry : stack) {
                if (entry.level() == ALPHA && entry.token().length() == 1) {
                    return String.valueOf((char) (entry.token().charAt(0) + 1));
                }
            }
            return null;
        }
    }
}
```

- [ ] **Step 6: Implement `HipaaRecordBuilder`**

```java
package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlNode;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * eCFR part tree to units with exact citations (NORM-08) and the fixed classification table R1..R15 (NORM-09), as
 * listed in the P2b plan, Task 3. The amendment date P2a recorded is the as-of date; every run carries the edition
 * note (NORM-10). Changing any rule bumps {@link ParserId#ECFR_FULL_XML}'s version.
 */
@Implements({"NORM-08", "NORM-09", "NORM-10", "FR-04", "ARCH-10", "DOM-01"})
public final class HipaaRecordBuilder implements DocumentBuilder {
    private static final String TITLE = "45";
    private static final Pattern DEFINITIONS = Pattern.compile("(?i)\\bdefinitions?\\.?$");
    private static final Pattern APPLICABILITY = Pattern.compile("(?i)\\bapplicability\\.?$");
    private static final Pattern APPLIES_TO = Pattern.compile("(?i)\\bappl(?:y|ies) to\\b");
    private static final Pattern EXCEPT = Pattern.compile("(?i)^except\\b");
    private static final Pattern EXCEPTION_HEADING = Pattern.compile("(?i)\\bexceptions?\\b");
    private static final Pattern TERM_END = Pattern.compile("[\\s:.,;]+$");
    private static final Pattern NOT_SLUG = Pattern.compile("[^A-Za-z0-9]+");

    @Override
    public ParserId id() {
        return ParserId.ECFR_FULL_XML;
    }

    @Override
    public NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException {
        if (!(source instanceof ParsedSource.XmlDocument xml) || !"DIV5".equals(xml.root().name())
                || !"PART".equals(xml.root().attribute("TYPE"))) {
            throw parseError();
        }
        XmlElement root = xml.root();
        String part = number(root);
        String locator = "ecfr:" + TITLE + "/" + segment(part);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", TITLE);
        body.put("part", part);
        putText(body, "heading", child(root, "HEAD"));
        putText(body, "authority", child(root, "AUTH"));
        putText(body, "source", child(root, "SOURCE"));
        UnitList units = new UnitList();
        units.add(locator, null, UnitKind.PART, body);
        container(units, root, locator);
        return units.document(SourcePublishedTime.unknown("eCFR states no publication time"), effective(context),
                NormalizedDocument.ECFR_EDITION_NOTE);
    }

    private void container(UnitList units, XmlElement container, String base) throws NormalizationException {
        for (XmlElement child : container.elements()) {
            String name = child.name();
            if (name.equals("DIV6")) {
                String subpart = number(child);
                String locator = base + "/" + segment(subpart);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("subpart", subpart);
                putText(body, "heading", child(child, "HEAD"));
                units.add(locator, base, UnitKind.SUBPART, body);
                container(units, child, locator);
            } else if (name.equals("DIV7")) {
                container(units, child, base);
            } else if (name.equals("DIV8") || name.equals("DIV9")) {
                section(units, child, base);
            }
        }
    }

    private void section(UnitList units, XmlElement element, String base) throws NormalizationException {
        String section = number(element);
        String heading = child(element, "HEAD").map(HipaaRecordBuilder::text).orElse("");
        Section state = new Section(base + "/" + segment(section), DEFINITIONS.matcher(heading).find(),
                APPLICABILITY.matcher(heading).find());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("section", section);
        body.put("heading", heading);
        units.add(state.locator, base, UnitKind.SECTION, body);
        for (XmlElement child : element.elements()) {
            String name = child.name();
            if (name.equals("HEAD") || name.equals("XREF")) {
                continue;
            }
            if (name.equals("CITA")) {
                note(units, state, units.unique(state.locator + "(cita)"), child);
            } else if (name.equals("NOTE") || name.equals("EDNOTE")) {
                state.notes++;
                note(units, state, units.unique(state.locator + "(note" + state.notes + ")"), child);
            } else if (name.equals("P") || name.equals("FP")) {
                paragraph(units, state, child);
            } else if (name.equals("EXTRACT")) {
                for (XmlElement quoted : child.elements()) {
                    undesignated(units, state, text(quoted), italics(quoted));
                }
            } else {
                undesignated(units, state, text(child), italics(child));
            }
        }
    }

    private void paragraph(UnitList units, Section state, XmlElement element) throws NormalizationException {
        String text = text(element);
        List<String> italics = italics(element);
        EcfrDesignators.Leading leading = EcfrDesignators.leading(text);
        if (!leading.tokens().isEmpty()) {
            designated(units, state, leading, italics);
        } else if (state.definitions && !italics.isEmpty() && text.startsWith(italics.get(0))) {
            definition(units, state, text, italics);
        } else {
            undesignated(units, state, text, italics);
        }
    }

    private void designated(UnitList units, Section state, EcfrDesignators.Leading leading, List<String> italics)
            throws NormalizationException {
        List<String> tokens = leading.tokens();
        UnitKind kind = classify(state, leading.rest(), heading(leading.rest(), italics));
        for (int i = 0; i < tokens.size() - 1; i++) {
            Map<String, Object> implicit = new LinkedHashMap<>();
            implicit.put("text", "");
            implicit.put("implicit", true);
            designator(units, state, tokens.get(i), kind, implicit);
        }
        String last = tokens.get(tokens.size() - 1);
        Optional<EcfrDesignators.Embedded> embedded = EcfrDesignators.embedded(leading.rest());
        if (embedded.isPresent() && splitsBelow(state, last, embedded.get().token())) {
            designator(units, state, last, classify(state, embedded.get().head(), heading(embedded.get().head(),
                    italics)), paragraphBody(embedded.get().head(), italics));
            tail(units, state, embedded.get(), italics);
        } else {
            designator(units, state, last, kind, paragraphBody(leading.rest(), italics));
        }
    }

    private void definition(UnitList units, Section state, String text, List<String> italics)
            throws NormalizationException {
        String term = TERM_END.matcher(italics.get(0)).replaceAll("");
        String slug = NOT_SLUG.matcher(term).replaceAll("-").replaceAll("^-+|-+$", "");
        String locator = units.unique(state.locator + "(def:" + (slug.isEmpty() ? "term" : slug) + ")");
        Optional<EcfrDesignators.Embedded> embedded = EcfrDesignators.embedded(text);
        Map<String, Object> body = paragraphBody(embedded.map(EcfrDesignators.Embedded::head).orElse(text), italics);
        body.put("term", term);
        units.add(locator, state.locator, UnitKind.DEFINITION, body);
        state.anchor = locator;
        state.path = new EcfrDesignators.Path();
        if (embedded.isPresent()) {
            tail(units, state, embedded.get(), italics);
        }
    }

    private void tail(UnitList units, Section state, EcfrDesignators.Embedded embedded, List<String> italics)
            throws NormalizationException {
        designator(units, state, embedded.token(), classify(state, embedded.tail(), heading(embedded.tail(),
                italics)), paragraphBody(embedded.tail(), italics));
    }

    private void undesignated(UnitList units, Section state, String text, List<String> italics)
            throws NormalizationException {
        if (text.isEmpty()) {
            return;
        }
        state.undesignated++;
        String locator = units.unique(state.locator + "(u" + state.undesignated + ")");
        units.add(locator, state.locator, classify(state, text, heading(text, italics)), paragraphBody(text, italics));
    }

    private void designator(UnitList units, Section state, String token, UnitKind kind, Map<String, Object> body)
            throws NormalizationException {
        EcfrDesignators.Placement placement = state.path.place(token);
        String parent = placement.parent() == null ? state.anchor : placement.parent().locator();
        String locator = units.unique(parent + "(" + token + ")");
        body.put("designator", "(" + token + ")");
        units.add(locator, parent, kind, body);
        state.path.push(token, placement.level(), locator);
    }

    /** R10 applies only when the embedded designator is one level deeper than the paragraph's own. */
    private static boolean splitsBelow(Section state, String own, String embedded) {
        int ownLevel = state.path.levelOf(own);
        EcfrDesignators.Path scratch = new EcfrDesignators.Path();
        scratch.push(own, ownLevel, own);
        return scratch.levelOf(embedded) > ownLevel;
    }

    private void note(UnitList units, Section state, String locator, XmlElement element)
            throws NormalizationException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("element", element.name());
        body.put("text", text(element));
        units.add(locator, state.locator, UnitKind.NOTE, body);
    }

    /** R13, first match wins. */
    private static UnitKind classify(Section state, String text, String heading) {
        if (state.definitions) {
            return UnitKind.DEFINITION;
        }
        if (state.applicability || APPLIES_TO.matcher(text).find()) {
            return UnitKind.APPLICABILITY;
        }
        String afterHeading = heading == null ? text : text.substring(heading.length()).strip();
        if (EXCEPT.matcher(afterHeading).find() || (heading != null && EXCEPTION_HEADING.matcher(heading).find())) {
            return UnitKind.EXCEPTION;
        }
        return UnitKind.REQUIREMENT;
    }

    private static Map<String, Object> paragraphBody(String text, List<String> italics) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", text);
        String heading = heading(text, italics);
        if (heading != null) {
            body.put("heading", heading);
        }
        return body;
    }

    /** R14: the first italic run the text starts with. */
    private static String heading(String text, List<String> italics) {
        for (String italic : italics) {
            if (!italic.isEmpty() && text.startsWith(italic)) {
                return italic;
            }
        }
        return null;
    }

    private static List<String> italics(XmlElement element) {
        List<String> result = new ArrayList<>();
        collectItalics(element, result);
        return result;
    }

    private static void collectItalics(XmlElement element, List<String> result) {
        for (XmlElement child : element.elements()) {
            String t = child.attribute("T");
            if (child.name().equals("I") || (child.name().equals("E") && ("03".equals(t) || "04".equals(t)))) {
                result.add(text(child));
            } else {
                collectItalics(child, result);
            }
        }
    }

    /** All descendant text, whitespace collapsed to single spaces, trimmed. */
    static String text(XmlElement element) {
        StringBuilder out = new StringBuilder();
        appendText(element, out);
        return out.toString().replaceAll("\\s+", " ").strip();
    }

    private static void appendText(XmlElement element, StringBuilder out) {
        for (XmlNode node : element.children()) {
            if (node instanceof XmlText text) {
                out.append(text.text());
            } else if (node instanceof XmlElement child) {
                if (!out.isEmpty() && isBlockSeparated(child)) {
                    out.append(' ');
                }
                appendText(child, out);
            }
        }
    }

    /** AUTH and SOURCE hold a HED label and a PSPACE body with no whitespace between them. */
    private static boolean isBlockSeparated(XmlElement element) {
        return element.name().equals("PSPACE") || element.name().equals("P");
    }

    private static Optional<XmlElement> child(XmlElement element, String name) {
        for (XmlElement child : element.elements()) {
            if (child.name().equals(name)) {
                return Optional.of(child);
            }
        }
        return Optional.empty();
    }

    private static void putText(Map<String, Object> body, String key, Optional<XmlElement> element) {
        element.map(HipaaRecordBuilder::text).filter(value -> !value.isEmpty()).ifPresent(value -> body.put(key, value));
    }

    private static String number(XmlElement element) throws NormalizationException {
        String n = element.attribute("N");
        if (n == null || n.isBlank()) {
            throw parseError();
        }
        return n.strip();
    }

    private static String segment(String n) {
        return n.replaceAll("\\s+", "-");
    }

    private static SourceEffectiveTime effective(BuildContext context) {
        if (context.sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> known) {
            return SourceEffectiveTime.known(known.value());
        }
        return SourceEffectiveTime.unknown("no amendment date recorded");
    }

    private static NormalizationException parseError() {
        return new NormalizationException(NormalizationFailure.PARSE_ERROR);
    }

    /** Per-section state: where designated paragraphs attach and the counters for R8 and R12. */
    private static final class Section {
        private final String locator;
        private final boolean definitions;
        private final boolean applicability;
        private String anchor;
        private EcfrDesignators.Path path = new EcfrDesignators.Path();
        private int undesignated;
        private int notes;

        private Section(String locator, boolean definitions, boolean applicability) {
            this.locator = locator;
            this.definitions = definitions;
            this.applicability = applicability;
            this.anchor = locator;
        }
    }
}
```

Notes for the implementer:
- `splitsBelow` compares the embedded token's level with the paragraph's own level by placing the own token alone in a scratch `Path`, so it never changes the section's real path (the test's `(c) Standard—(1)` case pins it).
- The `AUTH` text in the test is `Authority: 42 U.S.C. 1302(a).`: `HED` and `PSPACE` are joined with one space by `isBlockSeparated`. Real eCFR XML has a newline there, which the whitespace collapse turns into the same single space.
- A definition's `heading` is its term's italic run when its text starts with it (`Common control`). When R10 splits a definition (`Plan sponsor: (1) …`), the anchor's text is `Plan sponsor` and it has no `heading`; `term` (the run without trailing punctuation) is always set.
- Known limitation (recorded in `P2b-gate.md`, Task 11): designators inside running text, such as the `(i)` in 164.404(d)(1), stay text and are not split.

- [ ] **Step 7: Run the tests to verify they pass**

Run: the Step 2 command.
Expected: 9 tests PASS (3 + 2 + 4).

- [ ] **Step 8: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-core
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the NIST and HIPAA record builders and the eCFR designator rules"
```

---

### Task 4: Canonical schemas, canonical JSON and the schema validator

**Files:**
- Create: `platform/comply-adapters/src/main/resources/comply/schemas/canonical/1/nist-unit.schema.json`, `hipaa-unit.schema.json`, `run.schema.json`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/CanonicalJson.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/schema/NetworkntCanonicalValidator.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/CanonicalJsonTest.java`, `.../normalize/schema/NetworkntCanonicalValidatorTest.java`

**Interfaces:**
- Consumes: Task 1 `OfflineJsonSchemas.classpath(String)`; Task 2 `NormalizedDocument`, `NormalizedUnit`, `ParserId`, `UnitKind`, `CanonicalSchemaVersion.CURRENT`, `NormalizationException`, `NormalizationFailure`, `CanonicalValidator`; Task 3 unit bodies (listed in Task 3's Interfaces).
- Produces:
  - `CanonicalJson.unit(NormalizedUnit)` → `Map<String, Object>` with keys `locator`, `parentLocator` (null for a root), `ordinal`, `kind` (enum name), `body`.
  - `CanonicalJson.run(ParserId, NormalizedDocument)` → `Map<String, Object>` with `parserId` (wire name), `parserVersion`, `canonicalSchemaVersion`, `unitCount`, `unitsByKind` (kind name → count), `sourcePublished`, `sourceEffective` (each `{"known": true, "value": "<ISO-8601 instant>"}` or `{"known": false, "reason": "..."}`), `editionNote` (null for NIST).
  - `CanonicalJson.document(ParserId, NormalizedDocument)` → `{"run": run(...), "units": [unit(...), ...]}`.
  - `CanonicalJson.pretty(Object)` → `String`: keys sorted at every level, two-space indent, `\n` line ends, one trailing `\n`. The golden file format (Tasks 6, 7).
  - `CanonicalJson.compact(Object)` → `String`: keys sorted, no whitespace. The `jsonb` insert text (Task 5).
  - `CanonicalJson.tree(Object)` → Jackson `JsonNode`.
  - `new NetworkntCanonicalValidator()` implements `CanonicalValidator`; any schema error, or a kind the parser may not emit, throws `NormalizationException(UNIT_INVALID)`. Error messages are never logged or kept (they can quote unit text).

- [ ] **Step 1: Write the failing tests**

`CanonicalJsonTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-04", "TEST-02"})
class CanonicalJsonTest {
    private static NormalizedDocument document(Map<String, Object> body) {
        return new NormalizedDocument(List.of(
                new NormalizedUnit("nist:catalog", null, 1, UnitKind.PART, Map.of("name", "catalog", "uuid", "u")),
                new NormalizedUnit("nist:ac-1", "nist:catalog", 1, UnitKind.CONTROL, body)),
                SourcePublishedTime.unknown("catalog states no published time"),
                SourceEffectiveTime.known(Instant.parse("2026-10-22T11:30:00Z")), null);
    }

    @Test
    @Tag("FR-04")
    @Tag("TEST-02")
    void FR04_TEST02_theCanonicalFormIsTheSameWhateverTheInsertionOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("title", "Policy");
        first.put("id", "ac-1");
        first.put("withdrawn", false);
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("withdrawn", false);
        second.put("id", "ac-1");
        second.put("title", "Policy");

        String a = CanonicalJson.pretty(CanonicalJson.document(ParserId.OSCAL_CATALOG_JSON, document(first)));
        String b = CanonicalJson.pretty(CanonicalJson.document(ParserId.OSCAL_CATALOG_JSON, document(second)));

        assertThat(a).isEqualTo(b).endsWith("}\n").doesNotContain("\r");
        assertThat(a).contains("\"canonicalSchemaVersion\" : \"canonical/1\"")
                .contains("\"sourceEffective\" : {\n      \"known\" : true,\n      \"value\" : \"2026-10-22T11:30:00Z\"")
                .contains("\"reason\" : \"catalog states no published time\"")
                .contains("\"parentLocator\" : null");
        assertThat(a.indexOf("\"id\"")).isLessThan(a.indexOf("\"title\"")).isLessThan(a.indexOf("\"withdrawn\""));
        assertThat(CanonicalJson.compact(Map.of("b", 1, "a", List.of("x")))).isEqualTo("{\"a\":[\"x\"],\"b\":1}");
    }
}
```

`NetworkntCanonicalValidatorTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-05"})
class NetworkntCanonicalValidatorTest {
    private static final NetworkntCanonicalValidator VALIDATOR = new NetworkntCanonicalValidator();
    private static final SourceEffectiveTime AS_OF = SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z"));

    private static NormalizedDocument nist(NormalizedUnit... extra) {
        List<NormalizedUnit> units = new ArrayList<>(List.of(
                new NormalizedUnit("nist:catalog", null, 1, UnitKind.PART, Map.of("name", "catalog", "uuid", "u")),
                new NormalizedUnit("nist:ac-1", "nist:catalog", 1, UnitKind.CONTROL,
                        Map.of("id", "ac-1", "title", "Policy and Procedures", "withdrawn", false)),
                new NormalizedUnit("nist:ac-1/ac-01_odp.01", "nist:ac-1", 1, UnitKind.PARAMETER,
                        Map.of("id", "ac-01_odp.01")),
                new NormalizedUnit("nist:ac-1/ac-1_smt", "nist:ac-1", 2, UnitKind.PART,
                        Map.of("id", "ac-1_smt", "name", "statement"))));
        units.addAll(List.of(extra));
        return new NormalizedDocument(units, SourcePublishedTime.unknown("none"), AS_OF, null);
    }

    private static NormalizedDocument hipaa(String editionNote, NormalizedUnit... extra) {
        String s = "ecfr:45/164/C/164.308";
        List<NormalizedUnit> units = new ArrayList<>(List.of(
                new NormalizedUnit("ecfr:45/164", null, 1, UnitKind.PART, Map.of("title", "45", "part", "164")),
                new NormalizedUnit("ecfr:45/164/C", "ecfr:45/164", 1, UnitKind.SUBPART, Map.of("subpart", "C")),
                new NormalizedUnit(s, "ecfr:45/164/C", 1, UnitKind.SECTION,
                        Map.of("section", "164.308", "heading", "§ 164.308 Administrative safeguards.")),
                new NormalizedUnit(s + "(a)", s, 1, UnitKind.REQUIREMENT, Map.of("designator", "(a)", "text", "x")),
                new NormalizedUnit(s + "(a)(1)", s + "(a)", 1, UnitKind.REQUIREMENT,
                        Map.of("designator", "(1)", "text", "", "implicit", true)),
                new NormalizedUnit(s + "(cita)", s, 2, UnitKind.NOTE, Map.of("element", "CITA", "text", "[68 FR]"))));
        units.addAll(List.of(extra));
        return new NormalizedDocument(units, SourcePublishedTime.unknown("eCFR states no publication time"), AS_OF,
                editionNote);
    }

    private static NormalizationFailure failure(ParserId parser, NormalizedDocument document) {
        try {
            VALIDATOR.validate(parser, document);
            return null;
        } catch (NormalizationException e) {
            return e.failure();
        }
    }

    @Test
    @Tag("FR-05")
    void FR05_wellFormedNistAndHipaaDocumentsPass() {
        assertThatCode(() -> VALIDATOR.validate(ParserId.OSCAL_CATALOG_JSON, nist())).doesNotThrowAnyException();
        assertThatCode(() -> VALIDATOR.validate(ParserId.ECFR_FULL_XML, hipaa(NormalizedDocument.ECFR_EDITION_NOTE)))
                .doesNotThrowAnyException();
    }

    @Test
    @Tag("FR-05")
    void FR05_aUnitThatBreaksItsSchemaFailsUnitInvalid() {
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, nist(new NormalizedUnit("nist:ac-2", "nist:catalog", 2,
                UnitKind.CONTROL, Map.of("id", "ac-2", "withdrawn", false))))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, nist(new NormalizedUnit("ecfr:45/1", "nist:catalog", 2,
                UnitKind.PART, Map.of("name", "x"))))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.ECFR_FULL_XML, hipaa(NormalizedDocument.ECFR_EDITION_NOTE,
                new NormalizedUnit("ecfr:45/164/C/164.308(b)", "ecfr:45/164/C/164.308", 3, UnitKind.REQUIREMENT,
                        Map.of("designator", "(b)", "text", "")))))
                .isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.ECFR_FULL_XML, hipaa(NormalizedDocument.ECFR_EDITION_NOTE,
                new NormalizedUnit("ecfr:45/164/C/164.308(c)", "ecfr:45/164/C/164.308", 3, UnitKind.REQUIREMENT,
                        Map.of("designator", "c", "text", "y")))))
                .isEqualTo(NormalizationFailure.UNIT_INVALID);
    }

    @Test
    @Tag("FR-05")
    void FR05_aKindTheParserMayNotEmitOrAMissingEditionNoteFailsUnitInvalid() {
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, nist(new NormalizedUnit("nist:x", "nist:catalog", 2,
                UnitKind.REQUIREMENT, Map.of("text", "x"))))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.ECFR_FULL_XML, hipaa(null))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, new NormalizedDocument(nist().units(),
                SourcePublishedTime.unknown("none"), AS_OF, NormalizedDocument.ECFR_EDITION_NOTE)))
                .isEqualTo(NormalizationFailure.UNIT_INVALID);
    }
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='CanonicalJsonTest,NetworkntCanonicalValidatorTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (`CanonicalJson`, `NetworkntCanonicalValidator` do not exist).

- [ ] **Step 3: Write the canonical schemas**

`comply/schemas/canonical/1/nist-unit.schema.json`:

```json
{
  "$schema": "http://json-schema.org/draft-07/schema#",
  "$id": "https://comply.invalid/schemas/canonical/1/nist-unit.schema.json",
  "title": "Canonical NIST SP 800-53 unit (canonical/1)",
  "type": "object",
  "additionalProperties": false,
  "required": ["locator", "parentLocator", "ordinal", "kind", "body"],
  "properties": {
    "locator": {"type": "string", "pattern": "^nist:[A-Za-z0-9][A-Za-z0-9._/~-]*$", "maxLength": 512},
    "parentLocator": {"type": ["string", "null"], "pattern": "^nist:", "maxLength": 512},
    "ordinal": {"type": "integer", "minimum": 1},
    "kind": {"enum": ["CONTROL", "CONTROL_ENHANCEMENT", "PARAMETER", "PART"]},
    "body": {"type": "object"}
  },
  "allOf": [
    {
      "if": {"properties": {"kind": {"enum": ["CONTROL", "CONTROL_ENHANCEMENT"]}}},
      "then": {"properties": {"body": {
        "required": ["id", "title", "withdrawn"],
        "properties": {
          "id": {"type": "string", "minLength": 1},
          "title": {"type": "string", "minLength": 1},
          "withdrawn": {"type": "boolean"},
          "group": {"type": "string", "minLength": 1}
        }
      }}}
    },
    {
      "if": {"properties": {"kind": {"const": "PARAMETER"}}},
      "then": {"properties": {"body": {"required": ["id"], "properties": {"id": {"type": "string", "minLength": 1}}}}}
    },
    {
      "if": {"properties": {"kind": {"const": "PART"}}},
      "then": {"properties": {"body": {
        "required": ["name"],
        "properties": {"name": {"type": "string", "minLength": 1}, "prose": {"type": "string"}},
        "not": {"required": ["parts"]}
      }}}
    }
  ]
}
```

`comply/schemas/canonical/1/hipaa-unit.schema.json`:

```json
{
  "$schema": "http://json-schema.org/draft-07/schema#",
  "$id": "https://comply.invalid/schemas/canonical/1/hipaa-unit.schema.json",
  "title": "Canonical HIPAA eCFR unit (canonical/1)",
  "type": "object",
  "additionalProperties": false,
  "required": ["locator", "parentLocator", "ordinal", "kind", "body"],
  "properties": {
    "locator": {"type": "string", "pattern": "^ecfr:45/", "maxLength": 512},
    "parentLocator": {"type": ["string", "null"], "pattern": "^ecfr:45/", "maxLength": 512},
    "ordinal": {"type": "integer", "minimum": 1},
    "kind": {"enum": ["PART", "SUBPART", "SECTION", "DEFINITION", "APPLICABILITY", "REQUIREMENT", "EXCEPTION", "NOTE"]},
    "body": {"type": "object"}
  },
  "definitions": {
    "paragraph": {
      "type": "object",
      "additionalProperties": false,
      "required": ["text"],
      "properties": {
        "text": {"type": "string"},
        "designator": {"type": "string", "pattern": "^\\([A-Za-z0-9]{1,4}\\)$"},
        "heading": {"type": "string", "minLength": 1},
        "term": {"type": "string", "minLength": 1},
        "implicit": {"const": true}
      },
      "anyOf": [
        {"required": ["implicit", "designator"], "properties": {"text": {"const": ""}}},
        {"not": {"required": ["implicit"]}, "properties": {"text": {"minLength": 1}}}
      ]
    }
  },
  "allOf": [
    {
      "if": {"properties": {"kind": {"const": "PART"}}},
      "then": {"properties": {"body": {
        "additionalProperties": false,
        "required": ["title", "part"],
        "properties": {
          "title": {"const": "45"},
          "part": {"type": "string", "minLength": 1},
          "heading": {"type": "string"},
          "authority": {"type": "string"},
          "source": {"type": "string"}
        }
      }}}
    },
    {
      "if": {"properties": {"kind": {"const": "SUBPART"}}},
      "then": {"properties": {"body": {
        "additionalProperties": false,
        "required": ["subpart"],
        "properties": {"subpart": {"type": "string", "minLength": 1}, "heading": {"type": "string"}}
      }}}
    },
    {
      "if": {"properties": {"kind": {"const": "SECTION"}}},
      "then": {"properties": {"body": {
        "additionalProperties": false,
        "required": ["section", "heading"],
        "properties": {"section": {"type": "string", "minLength": 1}, "heading": {"type": "string"}}
      }}}
    },
    {
      "if": {"properties": {"kind": {"enum": ["DEFINITION", "APPLICABILITY", "REQUIREMENT", "EXCEPTION"]}}},
      "then": {"properties": {"body": {"$ref": "#/definitions/paragraph"}}}
    },
    {
      "if": {"properties": {"kind": {"const": "NOTE"}}},
      "then": {"properties": {"body": {
        "additionalProperties": false,
        "required": ["element", "text"],
        "properties": {"element": {"enum": ["CITA", "NOTE", "EDNOTE"]}, "text": {"type": "string", "minLength": 1}}
      }}}
    }
  ]
}
```

`comply/schemas/canonical/1/run.schema.json`:

```json
{
  "$schema": "http://json-schema.org/draft-07/schema#",
  "$id": "https://comply.invalid/schemas/canonical/1/run.schema.json",
  "title": "Canonical normalization run metadata (canonical/1)",
  "type": "object",
  "additionalProperties": false,
  "required": ["parserId", "parserVersion", "canonicalSchemaVersion", "unitCount", "unitsByKind", "sourcePublished",
    "sourceEffective", "editionNote"],
  "properties": {
    "parserId": {"enum": ["oscal-catalog-json", "ecfr-full-xml"]},
    "parserVersion": {"type": "integer", "minimum": 1},
    "canonicalSchemaVersion": {"const": "canonical/1"},
    "unitCount": {"type": "integer", "minimum": 1},
    "unitsByKind": {"type": "object", "additionalProperties": {"type": "integer", "minimum": 1}},
    "sourcePublished": {"$ref": "#/definitions/sourceTime"},
    "sourceEffective": {"$ref": "#/definitions/sourceTime"},
    "editionNote": {"type": ["string", "null"]}
  },
  "definitions": {
    "sourceTime": {
      "oneOf": [
        {"type": "object", "additionalProperties": false, "required": ["known", "value"],
          "properties": {"known": {"const": true}, "value": {"type": "string", "format": "date-time"}}},
        {"type": "object", "additionalProperties": false, "required": ["known", "reason"],
          "properties": {"known": {"const": false}, "reason": {"type": "string", "minLength": 1}}}
      ]
    }
  },
  "allOf": [
    {
      "if": {"properties": {"parserId": {"const": "ecfr-full-xml"}}},
      "then": {"properties": {"editionNote": {"const": "eCFR editorial compilation; not the official legal edition"}}},
      "else": {"properties": {"editionNote": {"type": "null"}}}
    }
  ]
}
```

The schemas are JSON and cannot carry an implements comment; `NetworkntCanonicalValidator` carries FR-05 for them.

- [ ] **Step 4: Implement `CanonicalJson`**

```java
package io.github.mjh5153.comply.adapters.normalize;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.CanonicalSchemaVersion;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The one JSON form of units and run metadata: keys sorted at every level, so the same document always gives the same
 * bytes (FR-04). Golden files use {@link #pretty}; the database body column uses {@link #compact} (TEST-02).
 */
@Implements({"FR-04", "TEST-02"})
public final class CanonicalJson {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final ObjectWriter PRETTY = MAPPER.writer(new DefaultPrettyPrinter()
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n")));
    private static final ObjectWriter COMPACT = MAPPER.writer();

    private CanonicalJson() {
    }

    public static Map<String, Object> unit(NormalizedUnit unit) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locator", unit.locator());
        result.put("parentLocator", unit.parentLocator());
        result.put("ordinal", unit.ordinal());
        result.put("kind", unit.kind().name());
        result.put("body", unit.body());
        return result;
    }

    public static Map<String, Object> run(ParserId parser, NormalizedDocument document) {
        Map<String, Object> byKind = new TreeMap<>();
        for (Map.Entry<UnitKind, Integer> entry : document.countsByKind().entrySet()) {
            byKind.put(entry.getKey().name(), entry.getValue());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("parserId", parser.wireName());
        result.put("parserVersion", parser.currentVersion().value());
        result.put("canonicalSchemaVersion", CanonicalSchemaVersion.CURRENT.value());
        result.put("unitCount", document.units().size());
        result.put("unitsByKind", byKind);
        result.put("sourcePublished", time(document.sourcePublished().value()));
        result.put("sourceEffective", time(document.sourceEffective().value()));
        result.put("editionNote", document.editionNote());
        return result;
    }

    public static Map<String, Object> document(ParserId parser, NormalizedDocument document) {
        List<Object> units = new ArrayList<>();
        for (NormalizedUnit unit : document.units()) {
            units.add(unit(unit));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("run", run(parser, document));
        result.put("units", units);
        return result;
    }

    public static String pretty(Object value) {
        try {
            return PRETTY.writeValueAsString(value).replace("\r\n", "\n") + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("canonical JSON cannot be written", e);
        }
    }

    public static String compact(Object value) {
        try {
            return COMPACT.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("canonical JSON cannot be written", e);
        }
    }

    public static JsonNode tree(Object value) {
        return MAPPER.valueToTree(value);
    }

    private static Map<String, Object> time(KnownOrUnknown<Instant> value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof KnownOrUnknown.Known<Instant> known) {
            result.put("known", true);
            result.put("value", known.value().toString());
        } else {
            result.put("known", false);
            result.put("reason", ((KnownOrUnknown.Unknown<Instant>) value).reason());
        }
        return result;
    }
}
```

`ORDER_MAP_ENTRIES_BY_KEYS` sorts the `LinkedHashMap`s built here as well as the bodies (already `TreeMap`s). `CanonicalSchemaVersion.value()` and `ParserVersion.value()` are the Task 2 accessors; `ParserVersion.value()` is an `int`.

- [ ] **Step 5: Implement `NetworkntCanonicalValidator`**

```java
package io.github.mjh5153.comply.adapters.normalize.schema;

import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.CanonicalJson;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;

/**
 * Validates every unit and the run metadata against the vendored canonical/1 schemas before anything is written
 * (FR-05). Schema messages can quote unit text, so they are dropped: the only result is UNIT_INVALID (OBS-03).
 */
@Implements({"FR-05", "OBS-03"})
public final class NetworkntCanonicalValidator implements CanonicalValidator {
    private static final String BASE = "comply/schemas/canonical/1/";

    private final JsonSchema nistUnit = OfflineJsonSchemas.classpath(BASE + "nist-unit.schema.json");
    private final JsonSchema hipaaUnit = OfflineJsonSchemas.classpath(BASE + "hipaa-unit.schema.json");
    private final JsonSchema run = OfflineJsonSchemas.classpath(BASE + "run.schema.json");

    @Override
    public void validate(ParserId parser, NormalizedDocument document) throws NormalizationException {
        JsonSchema unitSchema = parser == ParserId.OSCAL_CATALOG_JSON ? nistUnit : hipaaUnit;
        for (NormalizedUnit unit : document.units()) {
            if (!unit.kind().emittedBy(parser)
                    || !unitSchema.validate(CanonicalJson.tree(CanonicalJson.unit(unit))).isEmpty()) {
                throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
            }
        }
        if (!run.validate(CanonicalJson.tree(CanonicalJson.run(parser, document))).isEmpty()) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }
}
```

The `format: date-time` keyword is an annotation only under draft-07 defaults; the instant string comes from `Instant.toString()`, so it is always valid anyway.

- [ ] **Step 6: Run the tests to verify they pass**

Run: the Step 2 command.
Expected: 4 tests PASS. If a schema rejects a valid document, print the validator's messages **locally in the test run only** (a temporary `System.out` you remove before committing), fix the schema, and rerun.

- [ ] **Step 7: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-adapters/src/main/resources/comply/schemas/canonical platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the canonical/1 schemas, canonical JSON and the offline unit validator"
```

---

### Task 5: V6 migration, purpose register and the normalization repository

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V6__normalization.sql`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcNormalizationRepository.java`
- Modify: `platform/data-dictionary/purpose-register.yaml` (three classes, two indexes, four access paths, five log attributes)
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java:27` (declare the three shared tables)
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/PurposeRegisterIT.java` (`assertLogAttributesWithinAllowList` vocabulary, decision 13)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcNormalizationRepositoryIT.java`
- Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java:91` and `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:50` (expected `schemaVersion` `"5"` → `"6"`, as P2a's commit f706927 did for V5)

**Interfaces:**
- Consumes: Task 2 `NormalizationRepository`, `NormalizationRun` (`succeeded`, `failed`), `NormalizedDocument`, `NormalizedUnit`, `CatalogDraft`, `DraftState`, `ReuseKey.current`, `ParserId`, `NormalizationFailure`; Task 4 `CanonicalJson.compact(Object)`. Existing `comply.reject_mutation()`, `comply.content_hash`, `PostgresTestDatabase.loginAs("ingestion_rw")`, `SourceChecks.freshSource()`.
- Produces: `new JdbcNormalizationRepository(DataSource)` implementing every `NormalizationRepository` method; tables `comply.normalization_run`, `comply.normalized_unit`, `comply.catalog_draft`; index `normalization_run_reuse_key` (unique partial). Task 8 wires the repository; Task 10 reads the tables in `IngestionJobIT`.

SchemaIT's `SHARED_TABLES` gains the three new tables. This declares them shared-catalog tables (no `tenant_id`, no RLS) exactly as P2a did for `source_check`; every assertion stays as it is (PROC-04).

- [ ] **Step 1: Write the failing integration test**

`JdbcNormalizationRepositoryIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ParserVersion;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"INV-11", "INV-12", "REL-07", "DATA-40", "DATA-10", "NORM-03", "DATA-23", "TEST-15", "INV-15", "NORM-02",
        "FR-05"})
class JdbcNormalizationRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));
    static final RecordedInstant PROCESSED = new RecordedInstant(Instant.parse("2026-11-23T09:15:00Z"));
    static final Instant EFFECTIVE = Instant.parse("2026-11-19T00:00:00Z");

    final JdbcNormalizationRepository repository =
            new JdbcNormalizationRepository(DB.loginAs("ingestion_rw").dataSource());
    final JdbcClient ingestion = JdbcClient.create(DB.loginAs("ingestion_rw").dataSource());

    static ContentHash freshHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
    }

    static NormalizedDocument document() {
        return new NormalizedDocument(List.of(
                new NormalizedUnit("ecfr:45/164", null, 1, UnitKind.PART, Map.of("title", "45", "part", "164")),
                new NormalizedUnit("ecfr:45/164/C/164.308", "ecfr:45/164", 1, UnitKind.SECTION,
                        Map.of("section", "164.308", "heading", "§ 164.308 Administrative safeguards."))),
                SourcePublishedTime.unknown("eCFR states no publication time"), SourceEffectiveTime.known(EFFECTIVE),
                NormalizedDocument.ECFR_EDITION_NOTE);
    }

    static NormalizationRun succeeded(SourceId source, ReuseKey key) {
        return NormalizationRun.succeeded(UUID.randomUUID(), source, "part-164", key, REGISTRY, document(), PROCESSED);
    }

    @Test
    @Tag("INV-11")
    @Tag("REL-07")
    @Tag("DATA-40")
    void INV11_REL07_DATA40_aSucceededKeyIsWrittenOnceAndABumpedVersionIsANewKey() {
        SourceId source = SourceChecks.freshSource();
        ReuseKey key = ReuseKey.current(freshHash(), ParserId.ECFR_FULL_XML);
        assertThat(repository.hasSucceeded(key)).isFalse();

        Optional<CatalogDraft> first = repository.recordSuccess(succeeded(source, key), document());
        Optional<CatalogDraft> second = repository.recordSuccess(succeeded(source, key), document());
        ReuseKey bumped = new ReuseKey(key.contentHash(), key.parserId(), new ParserVersion(2), key.schemaVersion());

        assertThat(first).isPresent();
        assertThat(second).as("the same key is never written twice").isEmpty();
        assertThat(repository.hasSucceeded(key)).isTrue();
        assertThat(repository.hasSucceeded(bumped)).isFalse();
        assertThat(repository.recordSuccess(succeeded(source, bumped), document())).isPresent();
        assertThat(DB.admin().sql("select count(*) from comply.normalization_run where source_id = :s")
                .param("s", source.value()).query(Long.class).single()).isEqualTo(2L);
        assertThat(DB.admin().sql("select count(*) from comply.normalized_unit u join comply.normalization_run r"
                + " using (run_id) where r.source_id = :s").param("s", source.value()).query(Long.class).single())
                .as("the losing write left no units").isEqualTo(4L);
    }

    @Test
    @Tag("INV-12")
    void INV12_runsAndUnitsRejectUpdateDeleteAndTruncate() {
        repository.recordSuccess(succeeded(SourceChecks.freshSource(), ReuseKey.current(freshHash(),
                ParserId.ECFR_FULL_XML)), document());

        for (String sql : List.of(
                "update comply.normalization_run set unit_count = 9",
                "delete from comply.normalization_run",
                "truncate comply.normalization_run cascade",
                "update comply.normalized_unit set ordinal = 9",
                "delete from comply.normalized_unit",
                "truncate comply.normalized_unit")) {
            assertThatThrownBy(() -> DB.admin().sql(sql).update()).as(sql)
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
        }
    }

    @Test
    @Tag("INV-12")
    void INV12_theRuntimeRoleCannotEvenAttemptToChangeContent() {
        for (String sql : List.of(
                "update comply.normalization_run set unit_count = 9",
                "delete from comply.normalized_unit",
                "update comply.catalog_draft set run_id = gen_random_uuid()",
                "delete from comply.catalog_draft")) {
            assertThatThrownBy(() -> ingestion.sql(sql).update()).as(sql)
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
        }
    }

    @Test
    @Tag("DATA-10")
    @Tag("NORM-03")
    void DATA10_NORM03_aDraftMovesByCompareAndSetAndNeverTouchesUnits() {
        NormalizationRun run = succeeded(SourceChecks.freshSource(), ReuseKey.current(freshHash(),
                ParserId.ECFR_FULL_XML));
        CatalogDraft draft = repository.recordSuccess(run, document()).orElseThrow();
        String unitsBefore = DB.admin().sql("select string_agg(body::text, '|' order by locator)"
                + " from comply.normalized_unit where run_id = :r").param("r", run.runId()).query(String.class).single();

        assertThat(draft.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(draft.version()).isZero();
        assertThat(draft.runId()).isEqualTo(run.runId());
        assertThat(repository.advanceDraft(draft.draftId(), 0, DraftState.DRAFT_PARSED, DraftState.PUBLISHED))
                .as("not an allowed move").isFalse();
        assertThat(repository.advanceDraft(draft.draftId(), 0, DraftState.DRAFT_PARSED, DraftState.VALIDATED))
                .isTrue();
        assertThat(repository.advanceDraft(draft.draftId(), 0, DraftState.VALIDATED, DraftState.HUMAN_APPROVED))
                .as("stale version").isFalse();
        assertThat(repository.advanceDraft(draft.draftId(), 1, DraftState.DRAFT_PARSED, DraftState.VALIDATED))
                .as("stale state").isFalse();
        assertThat(repository.draftFor(run.runId())).get()
                .satisfies(d -> {
                    assertThat(d.state()).isEqualTo(DraftState.VALIDATED);
                    assertThat(d.version()).isEqualTo(1L);
                });
        assertThat(DB.admin().sql("select string_agg(body::text, '|' order by locator)"
                + " from comply.normalized_unit where run_id = :r").param("r", run.runId()).query(String.class).single())
                .isEqualTo(unitsBefore);
        assertThatThrownBy(() -> DB.admin().sql("update comply.catalog_draft set run_id = gen_random_uuid()"
                + " where draft_id = :d").param("d", draft.draftId()).update())
                .rootCause().hasMessageContaining("catalog_draft identity is immutable");
        assertThatThrownBy(() -> DB.admin().sql("delete from comply.catalog_draft where draft_id = :d")
                .param("d", draft.draftId()).update()).rootCause().hasMessageContaining("append-only");
    }

    @Test
    @Tag("DATA-23")
    void DATA23_aRunLeadsToItsRawArtifactAndEachUnitToItsRunWithoutCopiedContent() {
        SourceId source = SourceChecks.freshSource();
        ContentHash hash = freshHash();
        NormalizationRun run = succeeded(source, ReuseKey.current(hash, ParserId.ECFR_FULL_XML));
        repository.recordSuccess(run, document());

        Map<String, Object> row = DB.admin().sql("""
                select source_id, request_key, content_hash, parser_id, parser_version, canonical_schema_version,
                  registry_hash, unit_count from comply.normalization_run where run_id = :r""")
                .param("r", run.runId()).query().singleRow();
        List<String> unitRuns = DB.admin().sql("select distinct run_id::text from comply.normalized_unit"
                + " where run_id = :r").param("r", run.runId()).query(String.class).list();
        List<String> runColumns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'normalization_run'""").query(String.class).list();

        assertThat(row).containsEntry("source_id", source.value()).containsEntry("request_key", "part-164")
                .containsEntry("content_hash", hash.value()).containsEntry("parser_id", "ecfr-full-xml")
                .containsEntry("parser_version", 1).containsEntry("canonical_schema_version", "canonical/1")
                .containsEntry("registry_hash", REGISTRY.value()).containsEntry("unit_count", 2);
        assertThat(unitRuns).containsExactly(run.runId().toString());
        assertThat(runColumns).doesNotContain("body", "content", "bytes", "uri", "object_name");
    }

    @Test
    @Tag("TEST-15")
    @Tag("INV-15")
    @Tag("NORM-02")
    void TEST15_INV15_NORM02_sourceTimesAreStoredApartFromProcessingTimeAndUnknownStaysNull() {
        NormalizationRun run = succeeded(SourceChecks.freshSource(), ReuseKey.current(freshHash(),
                ParserId.ECFR_FULL_XML));
        NormalizationRun failed = NormalizationRun.failed(UUID.randomUUID(), SourceChecks.freshSource(), "part-164",
                ReuseKey.current(freshHash(), ParserId.ECFR_FULL_XML), REGISTRY, NormalizationFailure.PARSE_ERROR,
                PROCESSED);
        repository.recordSuccess(run, document());
        repository.recordFailure(failed);

        Map<String, Object> ok = DB.admin().sql("""
                select source_published, source_effective, edition_note, processed_at
                from comply.normalization_run where run_id = :r""").param("r", run.runId()).query().singleRow();
        Map<String, Object> bad = DB.admin().sql("""
                select status, failure_reason, unit_count, source_published, source_effective, processed_at
                from comply.normalization_run where run_id = :r""").param("r", failed.runId()).query().singleRow();

        assertThat(ok.get("source_published")).as("unknown is never filled from processing time").isNull();
        assertThat(((java.sql.Timestamp) ok.get("source_effective")).toInstant()).isEqualTo(EFFECTIVE);
        assertThat(((java.sql.Timestamp) ok.get("processed_at")).toInstant()).isEqualTo(PROCESSED.value());
        assertThat(ok.get("edition_note")).isEqualTo(NormalizedDocument.ECFR_EDITION_NOTE);
        assertThat(bad).containsEntry("status", "FAILED").containsEntry("failure_reason", "PARSE_ERROR")
                .containsEntry("unit_count", 0).containsEntry("source_published", null)
                .containsEntry("source_effective", null);
        assertThat(repository.draftFor(failed.runId())).as("a failed run has no draft").isEmpty();
    }

    @Test
    @Tag("FR-05")
    void FR05_theDatabaseRefusesRowsTheDomainWouldRefuse() {
        UUID runId = UUID.randomUUID();
        String insertRun = """
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                  parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                  processed_at)
                values (:r, 'it-schema', 'part-164', cast(:h as comply.content_hash), :parser, 1, 'canonical/1',
                  cast(:g as comply.content_hash), :status, :reason, :count, :at)""";

        assertThatThrownBy(() -> ingestion.sql(insertRun).param("r", runId).param("h", freshHash().value())
                .param("parser", "universal").param("g", REGISTRY.value()).param("status", "SUCCEEDED")
                .param("reason", null).param("count", 1).param("at", OffsetDateTime.now()).update())
                .rootCause().hasMessageContaining("normalization_run_parser_id_check");
        assertThatThrownBy(() -> ingestion.sql(insertRun).param("r", runId).param("h", freshHash().value())
                .param("parser", "ecfr-full-xml").param("g", REGISTRY.value()).param("status", "FAILED")
                .param("reason", null).param("count", 0).param("at", OffsetDateTime.now()).update())
                .rootCause().hasMessageContaining("normalization_run_reason_iff_failed");
        assertThatThrownBy(() -> ingestion.sql(insertRun).param("r", runId).param("h", freshHash().value())
                .param("parser", "ecfr-full-xml").param("g", REGISTRY.value()).param("status", "SUCCEEDED")
                .param("reason", null).param("count", 0).param("at", OffsetDateTime.now()).update())
                .rootCause().hasMessageContaining("normalization_run_units_match_status");
        assertThatThrownBy(() -> ingestion.sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (gen_random_uuid(), 'x', null, 1, 'CONTROL', '{}'::jsonb)""").update())
                .rootCause().hasMessageContaining("normalized_unit_run_id_fkey");
    }
}
```

`OffsetDateTime.now()` above is only a value for a row that is refused; no assertion reads it.

- [ ] **Step 2: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=JdbcNormalizationRepositoryIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure (`JdbcNormalizationRepository` does not exist).

- [ ] **Step 3: Write the migration**

`V6__normalization.sql`:

```sql
-- implements: INV-11, INV-12, REL-07, DATA-40, DATA-10, NORM-03, DATA-23, NORM-02, INV-15, FR-05
-- Shared-catalog normalization output: no tenant column, no RLS. Runs and units are immutable once written; a
-- different parser or schema version writes new rows and leaves the old ones (INV-12). Workflow state lives only in
-- catalog_draft, never on content (DATA-10, NORM-03).
CREATE TABLE comply.normalization_run (
    run_id                   uuid                PRIMARY KEY,
    source_id                text                NOT NULL CHECK (source_id ~ '^[a-z0-9][a-z0-9-]{1,62}$'),
    request_key              text                NOT NULL CHECK (request_key ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    -- Lineage to the raw artifact: (source_id, request_key, content_hash) (DATA-23).
    content_hash             comply.content_hash NOT NULL,
    parser_id                text                NOT NULL CHECK (parser_id IN ('oscal-catalog-json', 'ecfr-full-xml')),
    parser_version           integer             NOT NULL CHECK (parser_version >= 1),
    canonical_schema_version text                NOT NULL CHECK (canonical_schema_version ~ '^canonical/[1-9][0-9]{0,3}$'),
    registry_hash            comply.content_hash NOT NULL,
    status                   text                NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    failure_reason           text                CHECK (failure_reason IN ('SCHEMA_INVALID', 'PARSE_ERROR',
                                 'XML_FORBIDDEN_CONSTRUCT', 'ARTIFACT_UNREADABLE', 'UNIT_INVALID', 'INPUT_TOO_LARGE',
                                 'INTERNAL_ERROR')),
    unit_count               integer             NOT NULL CHECK (unit_count >= 0),
    -- From the source only; NULL when the source states none (NORM-02, INV-15).
    source_published         timestamptz,
    source_effective         timestamptz,
    edition_note             text                CHECK (length(edition_note) BETWEEN 1 AND 200),
    processed_at             timestamptz         NOT NULL,
    CONSTRAINT normalization_run_reason_iff_failed CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    CONSTRAINT normalization_run_units_match_status CHECK (
        (status = 'FAILED' AND unit_count = 0) OR (status = 'SUCCEEDED' AND unit_count >= 1))
);

-- One SUCCEEDED run per reuse key; failed attempts may repeat (INV-11, REL-07, DATA-40).
CREATE UNIQUE INDEX normalization_run_reuse_key ON comply.normalization_run
    (content_hash, parser_id, parser_version, canonical_schema_version) WHERE status = 'SUCCEEDED';

CREATE TABLE comply.normalized_unit (
    run_id         uuid    NOT NULL REFERENCES comply.normalization_run (run_id),
    locator        text    NOT NULL CHECK (length(locator) BETWEEN 1 AND 512),
    parent_locator text    CHECK (length(parent_locator) BETWEEN 1 AND 512),
    ordinal        integer NOT NULL CHECK (ordinal >= 1),
    kind           text    NOT NULL CHECK (kind IN ('CONTROL', 'CONTROL_ENHANCEMENT', 'PARAMETER', 'PART', 'SUBPART',
                               'SECTION', 'DEFINITION', 'APPLICABILITY', 'REQUIREMENT', 'EXCEPTION', 'NOTE')),
    body           jsonb   NOT NULL CHECK (jsonb_typeof(body) = 'object'),
    PRIMARY KEY (run_id, locator),
    CONSTRAINT normalized_unit_not_own_parent CHECK (parent_locator IS DISTINCT FROM locator)
);

CREATE TABLE comply.catalog_draft (
    draft_id   uuid        PRIMARY KEY,
    run_id     uuid        NOT NULL UNIQUE REFERENCES comply.normalization_run (run_id),
    state      text        NOT NULL CHECK (state IN ('DRAFT_PARSED', 'DRAFT_AI_PROPOSED', 'VALIDATED',
                               'HUMAN_APPROVED', 'PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED')),
    version    bigint      NOT NULL CHECK (version >= 0),
    created_at timestamptz NOT NULL
);

CREATE TRIGGER normalization_run_append_only
    BEFORE UPDATE OR DELETE ON comply.normalization_run
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER normalization_run_no_truncate
    BEFORE TRUNCATE ON comply.normalization_run
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER normalized_unit_append_only
    BEFORE UPDATE OR DELETE ON comply.normalized_unit
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER normalized_unit_no_truncate
    BEFORE TRUNCATE ON comply.normalized_unit
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

-- A draft's state and version may change; what it points at and when it was made may not.
CREATE FUNCTION comply.reject_draft_identity_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.draft_id IS DISTINCT FROM OLD.draft_id OR NEW.run_id IS DISTINCT FROM OLD.run_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'catalog_draft identity is immutable';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.reject_draft_identity_change() FROM PUBLIC;

CREATE TRIGGER catalog_draft_identity
    BEFORE UPDATE ON comply.catalog_draft
    FOR EACH ROW EXECUTE FUNCTION comply.reject_draft_identity_change();
CREATE TRIGGER catalog_draft_no_delete
    BEFORE DELETE ON comply.catalog_draft
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_draft_no_truncate
    BEFORE TRUNCATE ON comply.catalog_draft
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

GRANT SELECT, INSERT ON comply.normalization_run, comply.normalized_unit TO ingestion_rw;
GRANT SELECT, INSERT ON comply.catalog_draft TO ingestion_rw;
GRANT UPDATE (state, version) ON comply.catalog_draft TO ingestion_rw;
```

Before writing it, open `V1__roles_functions_domains.sql` and confirm the exact message `comply.reject_mutation()` raises; the tests assert it contains `append-only`. If the message differs, change the three `hasMessageContaining("append-only")` assertions to the real text — do not change the function. Trigger functions run with the table owner's rights only for the trigger itself; the `REVOKE EXECUTE` follows the V1 convention.

- [ ] **Step 4: Implement `JdbcNormalizationRepository`**

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.CanonicalJson;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Normalization runs, units and drafts. A success is one transaction; a second success for the same reuse key hits
 * the unique partial index with ON CONFLICT DO NOTHING and writes nothing (INV-11, REL-07). Unknown source times are
 * stored as SQL NULL and never filled from processed_at (NORM-02, INV-15). Drafts change only by compare-and-set on
 * version (DATA-10, NORM-03).
 */
@Implements({"INV-11", "REL-07", "DATA-40", "DATA-10", "NORM-03", "DATA-23", "NORM-02", "INV-15", "TEST-15"})
public final class JdbcNormalizationRepository implements NormalizationRepository {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcNormalizationRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Override
    public boolean hasSucceeded(ReuseKey key) {
        return jdbc.sql("""
                select exists (select 1 from comply.normalization_run
                where content_hash = :h and parser_id = :p and parser_version = :v
                  and canonical_schema_version = :c and status = 'SUCCEEDED')""")
                .param("h", key.contentHash().value()).param("p", key.parserId().wireName())
                .param("v", key.parserVersion().value()).param("c", key.schemaVersion().value())
                .query(Boolean.class).single();
    }

    @Override
    public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
        return transactions.execute(status -> {
            if (insertRun(run) == 0) {
                return Optional.<CatalogDraft>empty();
            }
            for (NormalizedUnit unit : document.units()) {
                jdbc.sql("""
                        insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                        values (:r, :l, :p, :o, :k, cast(:b as jsonb))""")
                        .param("r", run.runId()).param("l", unit.locator()).param("p", unit.parentLocator())
                        .param("o", unit.ordinal()).param("k", unit.kind().name())
                        .param("b", CanonicalJson.compact(unit.body()))
                        .update();
            }
            CatalogDraft draft = new CatalogDraft(UUID.randomUUID(), run.runId(), DraftState.DRAFT_PARSED, 0,
                    run.processedAt());
            jdbc.sql("""
                    insert into comply.catalog_draft (draft_id, run_id, state, version, created_at)
                    values (:d, :r, :s, :v, :at)""")
                    .param("d", draft.draftId()).param("r", draft.runId()).param("s", draft.state().name())
                    .param("v", draft.version()).param("at", utc(draft.createdAt().value()))
                    .update();
            return Optional.of(draft);
        });
    }

    @Override
    public void recordFailure(NormalizationRun run) {
        insertRun(run);
    }

    @Override
    public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        if (!from.canMoveTo(to)) {
            return false;
        }
        return jdbc.sql("""
                update comply.catalog_draft set state = :to, version = version + 1
                where draft_id = :d and version = :v and state = :from""")
                .param("to", to.name()).param("d", draftId).param("v", expectedVersion).param("from", from.name())
                .update() == 1;
    }

    @Override
    public Optional<CatalogDraft> draftFor(UUID runId) {
        return jdbc.sql("select draft_id, run_id, state, version, created_at from comply.catalog_draft"
                + " where run_id = :r")
                .param("r", runId)
                .query((rs, n) -> new CatalogDraft(rs.getObject("draft_id", UUID.class),
                        rs.getObject("run_id", UUID.class), DraftState.valueOf(rs.getString("state")),
                        rs.getLong("version"),
                        new RecordedInstant(rs.getObject("created_at", OffsetDateTime.class).toInstant())))
                .optional();
    }

    private int insertRun(NormalizationRun run) {
        return jdbc.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                  parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                  source_published, source_effective, edition_note, processed_at)
                values (:id, :s, :k, cast(:h as comply.content_hash), :p, :v, :c,
                  cast(:g as comply.content_hash), :status, :reason, :count, :published, :effective, :note, :at)
                on conflict (content_hash, parser_id, parser_version, canonical_schema_version)
                  where status = 'SUCCEEDED' do nothing""")
                .param("id", run.runId())
                .param("s", run.sourceId().value())
                .param("k", run.requestKey())
                .param("h", run.key().contentHash().value())
                .param("p", run.key().parserId().wireName())
                .param("v", run.key().parserVersion().value())
                .param("c", run.key().schemaVersion().value())
                .param("g", run.registryHash().value())
                .param("status", run.status().name())
                .param("reason", run.failureReason() == null ? null : run.failureReason().name())
                .param("count", run.unitCount())
                .param("published", known(run.sourcePublished().value()))
                .param("effective", known(run.sourceEffective().value()))
                .param("note", run.editionNote())
                .param("at", utc(run.processedAt().value()))
                .update();
    }

    private static OffsetDateTime known(KnownOrUnknown<Instant> value) {
        return value instanceof KnownOrUnknown.Known<Instant> known ? utc(known.value()) : null;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
```

The `on conflict ... where status = 'SUCCEEDED'` clause names the partial index's predicate, which PostgreSQL needs to infer that index. A FAILED row never conflicts, so a retry after a failure writes another FAILED row (decision 17).

- [ ] **Step 5: Register the new columns, indexes, access paths and log attributes**

In `purpose-register.yaml`:

1. Under `logAttributes`, after `parser_version`, add `parser_id`; after `source_id`, add `request_key`; after `error_type`, add `status`, `failure_reason` and `unit_count` (decision 13).
2. Under `indexes`, append:

```yaml
  - name: normalization_run_reuse_key
    table: normalization_run
    accessPath: is this reuse key already normalized, and the one-success-per-key conflict target (JdbcNormalizationRepository.hasSucceeded, recordSuccess)
```

3. Under `accessPaths`, append:

```yaml
  - name: normalization reuse check
    table: normalization_run
    predicate: content_hash = ? and parser_id = ? and parser_version = ? and canonical_schema_version = ? and status = 'SUCCEEDED'
    columns: [content_hash, parser_id, parser_version, canonical_schema_version]
    index: normalization_run_reuse_key
    reader: JdbcNormalizationRepository.hasSucceeded
  - name: normalized unit idempotent insert
    table: normalized_unit
    predicate: (run_id, locator) conflict check
    columns: [run_id, locator]
    index: normalized_unit_pkey
    reader: JdbcNormalizationRepository.recordSuccess
  - name: draft by run
    table: catalog_draft
    predicate: run_id = ?
    columns: [run_id]
    index: catalog_draft_run_id_key
    reader: JdbcNormalizationRepository.draftFor
  - name: draft compare-and-set
    table: catalog_draft
    predicate: draft_id = ? and version = ? and state = ?
    columns: [draft_id]
    index: catalog_draft_pkey
    reader: JdbcNormalizationRepository.advanceDraft
```

4. Under `classes`, after `source_check`, append:

```yaml
  - name: normalization_run
    table: comply.normalization_run
    consumers: [normalize-once reuse by content and versions (INV-11, REL-07, DATA-40), lineage from units to the raw artifact (DATA-23), normalization outcome review (OBS-07)]
    owner: platform-team
    systemOfRecord: true
    classification: derived
    scope: SHARED_CATALOG
    sensitivity: internal
    timeSemantics: processed_at is system-recorded; source_published and source_effective come only from the source and are NULL when the source states none (NORM-02, INV-15)
    lineage: inserted once per normalization attempt by the ingestion job from a CHANGED_STORED source_check artifact, joined by (source_id, request_key, content_hash); never updated or deleted (INV-12)
    # Provisional, like source_check: needs the owner's confirmation (spec §3.5, §9).
    dispositionPolicyId: POL-REG-EVIDENCE
    columns:
      run_id: {purpose: run identity and unit and draft join key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      source_id: {purpose: lineage to the registry source, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      request_key: {purpose: lineage to the request of the source, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      content_hash: {purpose: lineage to the raw artifact and reuse key, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      parser_id: {purpose: which parser produced the units (reuse key), missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      parser_version: {purpose: which parser version produced the units (reuse key), missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      canonical_schema_version: {purpose: which canonical schema the units satisfy (reuse key), missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      registry_hash: {purpose: which registry version governed the run, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      status: {purpose: succeeded or failed, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      failure_reason: {purpose: fixed reason for a failed run, missing: store SQL NULL, unknown: store SQL NULL, notApplicable: store SQL NULL, stale: not applicable}
      unit_count: {purpose: completeness check of the stored units, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      source_published: {purpose: source-stated publication time, missing: store SQL NULL, unknown: store SQL NULL, notApplicable: store SQL NULL, stale: not applicable}
      source_effective: {purpose: source-stated effective or amendment time, missing: store SQL NULL, unknown: store SQL NULL, notApplicable: store SQL NULL, stale: not applicable}
      edition_note: {purpose: marks eCFR output as an editorial compilation (NORM-10), missing: store SQL NULL, unknown: store SQL NULL, notApplicable: store SQL NULL, stale: not applicable}
      processed_at: {purpose: system-recorded processing time, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}

  - name: normalized_unit
    table: comply.normalized_unit
    consumers: [AI proposal and human review of parsed units (Phase 3; AGT-02), canonical catalog content (NORM-01)]
    owner: platform-team
    systemOfRecord: true
    classification: derived
    scope: SHARED_CATALOG
    sensitivity: internal
    timeSemantics: no time of its own; times are on the run
    lineage: inserted with its SUCCEEDED run in one transaction; unit to run by run_id (DATA-23); never updated or deleted (INV-12)
    # Provisional, like source_check: needs the owner's confirmation (spec §3.5, §9).
    dispositionPolicyId: POL-REG-EVIDENCE
    columns:
      run_id: {purpose: lineage to the run, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      locator: {purpose: stable address of the unit in its source, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      parent_locator: {purpose: hierarchy within the source, missing: store SQL NULL, unknown: store SQL NULL, notApplicable: store SQL NULL, stale: not applicable}
      ordinal: {purpose: source order among siblings, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      kind: {purpose: unit type, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      body: {purpose: the unit's canonical content, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}

  - name: catalog_draft
    table: comply.catalog_draft
    consumers: [review workflow state for one run's units (DATA-10, NORM-03, AGT-02)]
    owner: platform-team
    systemOfRecord: true
    classification: operational
    scope: SHARED_CATALOG
    sensitivity: internal
    timeSemantics: created_at is system-recorded; state is current workflow state only
    lineage: inserted DRAFT_PARSED with its SUCCEEDED run; only state and version change, by compare-and-set; never deleted
    # Provisional: POL-REG-EVIDENCE; a draft that is never published would fall under POL-OPS-ATTEMPT. The owner
    # confirms both (spec §3.5, §9).
    dispositionPolicyId: POL-REG-EVIDENCE
    columns:
      draft_id: {purpose: draft identity, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      run_id: {purpose: which run's units the draft governs, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
      state: {purpose: workflow state, missing: reject, unknown: reject, notApplicable: reject, stale: re-read before each change}
      version: {purpose: compare-and-set guard, missing: reject, unknown: reject, notApplicable: reject, stale: re-read before each change}
      created_at: {purpose: system-recorded creation time, missing: reject, unknown: reject, notApplicable: reject, stale: not applicable}
```

`derived` classes must not be systems of record, and must appear in `derivedCopies` (`assertDerivedClassesAreNeverSystemsOfRecord`). Normalized output is rebuilt from the raw artifacts, so set `systemOfRecord: false` on `normalization_run` and `normalized_unit`, and replace `derivedCopies: []` with:

```yaml
derivedCopies:
  - name: normalization_run
    rebuildFrom: raw artifact in the raw bucket (source_id, request_key, content_hash) and the parser at parser_version
    purgeBy: disposition of POL-REG-EVIDENCE; rows are never updated, so a purge is a migration-owned operation
  - name: normalized_unit
    rebuildFrom: its run's raw artifact and parser version
    purgeBy: with its run
```

(The two class blocks above show `systemOfRecord: true`; write `false` for these two. `catalog_draft` stays `true` and `operational`.)

5. Add the five keys from item 1 to the test-local set in `PurposeRegisterIT.assertLogAttributesWithinAllowList`:

```java
        Set<String> allowed = new TreeSet<>(Set.of("@timestamp", "level", "logger_name", "message", "stack_trace",
                "service", "span_id", "http_method", "http_route", "http_status", "duration_ms", "error_type",
                "event", "request_key", "parser_id", "status", "failure_reason", "unit_count"));
```

If any of the five is already a `CorrelationKey` (check `shared/domain/CorrelationKey.java`), leave it out of the set; the `Set.of` call throws on duplicates only within its own arguments, so this is about not repeating vocabulary, not a crash.

6. In `SchemaIT`, line 27:

```java
    static final Set<String> SHARED_TABLES = Set.of("catalog_audit_event", "flyway_schema_history", "source_check",
            "normalization_run", "normalized_unit", "catalog_draft");
```

- [ ] **Step 6: Bump the expected schema version in the two info tests**

`/actuator/info` reports the newest applied migration. In `ApiRuntimeIT.java:91` and `ApiInfoIT.java:50` change only the expected value:

```java
        assertThat((Map<String, Object>) info.get("comply")).containsEntry("schemaVersion", "6");
```

(`ApiInfoIT` reads `last.get("comply")`; keep its variable.) The assertion stays exact; only the version it pins moves with the new migration.

- [ ] **Step 7: Run the adapters integration tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify`
Then `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='ApiRuntimeIT,ApiInfoIT' -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false`.
Expected: BUILD SUCCESS. `JdbcNormalizationRepositoryIT` (7 tests), `SchemaIT`, `PurposeRegisterIT` and the existing JDBC ITs all pass. `PurposeRegisterIT` fails if a column is missing from the register, if an index is unregistered, or if an access path's columns do not lead its index; fix the register, not the test.

- [ ] **Step 8: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-adapters/src/main/resources/db/migration/V6__normalization.sql platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcNormalizationRepository.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc platform/data-dictionary/purpose-register.yaml platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the normalization tables, their register entries and the JDBC repository"
```

---

### Task 6: OSCAL catalog parser, the input bound, the parser contract and the NIST golden file

**Files:**
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/InputBound.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/oscal/OscalSchemas.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/oscal/OscalCatalogParser.java`
- Create (test): `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ParserContract.java`
- Create (test): `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/Goldens.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/oscal/OscalCatalogParserTest.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/OscalParserContractTest.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/NistGoldenTest.java`
- Create (generated, then reviewed): `platform/comply-adapters/src/test/resources/fixtures/normalize/golden/nist-catalog-excerpt.json`

**Interfaces:**
- Consumes: Task 1 `OfflineJsonSchemas.classpath(String)`, `Fixtures.bytes(String)`, `Fixtures.json(String)`, the fixture `nist/catalog-excerpt.json` and the vendored `comply/schemas/oscal/1.2.3/oscal_catalog_schema.json`; Task 2 `ArtifactParser`, `BuildContext` (`normalization.domain`, decision 38), `ParsedSource.JsonDocument`, `ParserId.OSCAL_CATALOG_JSON`, `NormalizationException.failure()`, `NormalizationFailure`, `NormalizedDocument`, `NormalizedUnit` (`locator()`, `parentLocator()`, `ordinal()`, `kind()`, `body()`), `UnitKind.emittedBy(ParserId)`; Task 3 `new NistRecordBuilder()`; Task 4 `CanonicalJson.document`, `CanonicalJson.pretty`, `CanonicalJson.compact`, `new NetworkntCanonicalValidator()`. Existing `io.github.mjh5153.comply.adapters.fetch.LimitedInputStream(InputStream, long, String)` and `LimitExceededException` (P2a).
- Produces:
  - `InputBound.MAX_INPUT_BYTES` = `209_715_200L`; `InputBound.bounded(InputStream in, long maxBytes)` → `InputStream` that throws `LimitExceededException` on the read that passes `maxBytes`; `InputBound.exceeded(Throwable)` → `true` when a `LimitExceededException` is anywhere in the cause chain (StAX wraps stream errors).
  - `new OscalCatalogParser()` implements `ArtifactParser` (`id()` = `OSCAL_CATALOG_JSON`); package-private `OscalCatalogParser(long maxBytes)` for tests. Its `JsonDocument` root is a `LinkedHashMap` tree of `Map`, `List`, `String`, `Boolean`, `BigDecimal` (every number) and `null`.
  - `OscalSchemas.forVersion(String oscalVersion)` → `Optional<JsonSchema>`; present only for `"1.2.3"`.
  - Test helpers (plain static classes in the adapters test package `io.github.mjh5153.comply.adapters.normalize`, no test-jar): `ParserContract.assertValid(ArtifactParser, DocumentBuilder, BuildContext, byte[])` → the built `NormalizedDocument`; `ParserContract.assertRejects(ArtifactParser, DocumentBuilder, BuildContext, byte[], NormalizationFailure)`; `Goldens.assertMatches(String name, ParserId parser, NormalizedDocument document)`. Task 7 uses all three; Task 8 wires `new OscalCatalogParser()`.

Error mapping in the parser (fixed reasons only; no exception is kept as a cause, OBS-03):

| Thrown while reading | Failure |
|---|---|
| `StreamConstraintsException` (depth, string, number or document length) | `INPUT_TOO_LARGE` |
| `LimitExceededException` anywhere in the cause chain | `INPUT_TOO_LARGE` |
| any other `JsonProcessingException` (syntax, duplicate key, trailing tokens) | `PARSE_ERROR` |
| any other `IOException` | `ARTIFACT_UNREADABLE` |
| root is not a JSON object | `PARSE_ERROR` |
| `catalog.metadata.oscal-version` missing, not `1.2.3`, or any schema error | `SCHEMA_INVALID` |

The size test is `TEST06_` only: SEC-17 is "Harden XML parsers against XXE and entity expansion" and applies to Task 7.

- [ ] **Step 1: Write the failing parser test**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/oscal/OscalCatalogParserTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.oscal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.Fixtures;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-04", "FR-05", "TEST-06"})
class OscalCatalogParserTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static NormalizationFailure failureOf(OscalCatalogParser parser, byte[] input) {
        NormalizationException e = catchThrowableOfType(NormalizationException.class,
                () -> parser.parse(new ByteArrayInputStream(input)));
        assertThat(e).as("the parser must fail").isNotNull();
        return e.failure();
    }

    private static NormalizationFailure failureOf(byte[] input) {
        return failureOf(new OscalCatalogParser(), input);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static ObjectNode fixture() {
        return (ObjectNode) Fixtures.json("nist/catalog-excerpt.json");
    }

    private static byte[] bytes(ObjectNode root) throws IOException {
        return JSON.writeValueAsBytes(root);
    }

    @Test
    @Tag("NORM-04")
    @Tag("FR-05")
    void NORM04_FR05_theFixtureValidatesAndACatalogThatBreaksTheSchemaFailsSchemaInvalid() throws Exception {
        ParsedSource source = new OscalCatalogParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("nist/catalog-excerpt.json")));

        assertThat(source).isInstanceOf(ParsedSource.JsonDocument.class);
        Object root = ((ParsedSource.JsonDocument) source).root();
        assertThat(root).isInstanceOf(LinkedHashMap.class);
        Map<?, ?> catalog = (Map<?, ?>) ((Map<?, ?>) root).get("catalog");
        assertThat(new ArrayList<>(catalog.keySet())).startsWith("uuid", "metadata", "groups");
        assertThat(((Map<?, ?>) catalog.get("metadata")).get("oscal-version")).isEqualTo("1.2.3");

        ObjectNode noUuid = fixture();
        ((ObjectNode) noUuid.get("catalog")).remove("uuid");
        assertThat(failureOf(bytes(noUuid))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);

        ObjectNode unknownProperty = fixture();
        ((ObjectNode) unknownProperty.get("catalog")).put("not-in-oscal", "x");
        assertThat(failureOf(bytes(unknownProperty))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);
    }

    @Test
    @Tag("NORM-04")
    void NORM04_onlyThePinnedOscalVersionIsAccepted() throws Exception {
        assertThat(new OscalCatalogParser().id()).isEqualTo(ParserId.OSCAL_CATALOG_JSON);
        assertThat(OscalSchemas.forVersion("1.2.3")).isPresent();
        assertThat(OscalSchemas.forVersion("1.1.2")).isEmpty();
        assertThat(OscalSchemas.forVersion(null)).isEmpty();

        ObjectNode older = fixture();
        ((ObjectNode) older.get("catalog").get("metadata")).put("oscal-version", "1.1.2");
        assertThat(failureOf(bytes(older))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);

        ObjectNode unstated = fixture();
        ((ObjectNode) unstated.get("catalog").get("metadata")).remove("oscal-version");
        assertThat(failureOf(bytes(unstated))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);

        assertThat(failureOf(utf8("{}"))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);
    }

    @Test
    @Tag("TEST-06")
    void TEST06_oversizedDeepLongOrAmbiguousJsonFailsWithAFixedReason() {
        assertThat(failureOf(new OscalCatalogParser(1024), Fixtures.bytes("nist/catalog-excerpt.json")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("{\"catalog\":{\"uuid\":\"" + "a".repeat(1_000_001) + "\"}}")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("[".repeat(65) + "]".repeat(65))))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("[".repeat(64) + "]".repeat(64))))
                .as("depth 64 is inside the limit; a non-object root is a parse error")
                .isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(utf8("{\"n\":1" + "0".repeat(100) + "}")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("{\"catalog\":{},\"catalog\":{}}"))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(utf8("{} {}"))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(utf8("{\"catalog\":"))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(new byte[0])).isEqualTo(NormalizationFailure.PARSE_ERROR);

        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk gone");
            }
        };
        NormalizationException unreadable = catchThrowableOfType(NormalizationException.class,
                () -> new OscalCatalogParser().parse(broken));
        assertThat(unreadable.failure()).isEqualTo(NormalizationFailure.ARTIFACT_UNREADABLE);
        assertThat(unreadable.getCause()).isNull();
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='OscalCatalogParserTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation FAILS: `cannot find symbol: class OscalCatalogParser` and `OscalSchemas`.

- [ ] **Step 3: Implement `InputBound`**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/InputBound.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.LimitExceededException;
import io.github.mjh5153.comply.adapters.fetch.LimitedInputStream;
import java.io.InputStream;

/**
 * The 200 MB bound on one artifact's decompressed bytes, the same bound P2a stores under (TEST-06). Reuses the P2a
 * {@link LimitedInputStream}, so an oversized artifact fails on the read that crosses the bound.
 */
@Implements({"TEST-06"})
public final class InputBound {
    public static final long MAX_INPUT_BYTES = 209_715_200L;

    private InputBound() {
    }

    public static InputStream bounded(InputStream in, long maxBytes) {
        return new LimitedInputStream(in, maxBytes, "normalization input");
    }

    /** True when the bound was crossed; parsers wrap stream errors, so the whole cause chain is searched. */
    public static boolean exceeded(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof LimitExceededException) {
                return true;
            }
        }
        return false;
    }
}
```

- [ ] **Step 4: Implement `OscalSchemas`**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/oscal/OscalSchemas.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.oscal;

import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import java.util.Optional;

/** The vendored OSCAL catalog schemas by the catalog's stated {@code oscal-version}; only 1.2.3 is pinned (NORM-04). */
@Implements({"NORM-04"})
public final class OscalSchemas {
    private static final String CATALOG_1_2_3 = "1.2.3";

    private OscalSchemas() {
    }

    public static Optional<JsonSchema> forVersion(String oscalVersion) {
        if (!CATALOG_1_2_3.equals(oscalVersion)) {
            return Optional.empty();
        }
        return Optional.of(Catalog123.SCHEMA);
    }

    /** Loaded on first use: the schema is large and the API and worker never parse OSCAL. */
    private static final class Catalog123 {
        static final JsonSchema SCHEMA =
                OfflineJsonSchemas.classpath("comply/schemas/oscal/1.2.3/oscal_catalog_schema.json");
    }
}
```

- [ ] **Step 5: Implement `OscalCatalogParser`**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/oscal/OscalCatalogParser.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.oscal;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.InputBound;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * OSCAL catalog JSON to a neutral tree (FR-04, ARCH-10). Reads with fixed Jackson limits and strict duplicate-key
 * detection, then validates the whole document against the vendored schema for its stated {@code oscal-version}
 * (NORM-04, FR-05). Every number becomes a {@code BigDecimal}, so nothing is rounded.
 */
@Implements({"NORM-04", "FR-04", "FR-05", "ARCH-10", "TEST-06"})
public final class OscalCatalogParser implements ArtifactParser {
    private final ObjectMapper mapper;
    private final long maxBytes;

    public OscalCatalogParser() {
        this(InputBound.MAX_INPUT_BYTES);
    }

    OscalCatalogParser(long maxBytes) {
        this.maxBytes = maxBytes;
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(64)
                        .maxStringLength(1_000_000)
                        .maxNumberLength(100)
                        .maxDocumentLength(InputBound.MAX_INPUT_BYTES)
                        .build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        this.mapper = JsonMapper.builder(factory)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .nodeFactory(JsonNodeFactory.withExactBigDecimals(true))
                .build();
    }

    @Override
    public ParserId id() {
        return ParserId.OSCAL_CATALOG_JSON;
    }

    @Override
    public ParsedSource parse(InputStream in) throws NormalizationException {
        JsonNode root = read(in);
        if (root == null || !root.isObject()) {
            throw new NormalizationException(NormalizationFailure.PARSE_ERROR);
        }
        JsonNode version = root.path("catalog").path("metadata").path("oscal-version");
        Optional<JsonSchema> schema = OscalSchemas.forVersion(version.isTextual() ? version.textValue() : null);
        if (schema.isEmpty() || !schema.get().validate(root).isEmpty()) {
            throw new NormalizationException(NormalizationFailure.SCHEMA_INVALID);
        }
        return new ParsedSource.JsonDocument(neutral(root));
    }

    private JsonNode read(InputStream in) throws NormalizationException {
        try {
            return mapper.readTree(InputBound.bounded(in, maxBytes));
        } catch (StreamConstraintsException e) {
            throw new NormalizationException(NormalizationFailure.INPUT_TOO_LARGE);
        } catch (JsonProcessingException e) {
            throw new NormalizationException(
                    InputBound.exceeded(e) ? NormalizationFailure.INPUT_TOO_LARGE : NormalizationFailure.PARSE_ERROR);
        } catch (IOException e) {
            throw new NormalizationException(InputBound.exceeded(e)
                    ? NormalizationFailure.INPUT_TOO_LARGE : NormalizationFailure.ARTIFACT_UNREADABLE);
        }
    }

    private static Object neutral(JsonNode node) {
        if (node.isObject()) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                result.put(entry.getKey(), neutral(entry.getValue()));
            }
            return result;
        }
        if (node.isArray()) {
            List<Object> result = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                result.add(neutral(item));
            }
            return result;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        return null;
    }
}
```

`readTree` returns a `MissingNode` (not `null`) for empty input; both fail `isObject()` and give `PARSE_ERROR`. Schema validation messages are discarded: they quote document values (OBS-03).

- [ ] **Step 6: Run the test to verify it passes**

Run: the Step 2 command.
Expected: 3 tests PASS. If the depth-64 assertion fails with `INPUT_TOO_LARGE`, Jackson counts depth differently from the spec's "64"; stop and report it, do not change the limit or the test.

- [ ] **Step 7: Write the parser contract and golden helpers**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ParserContract.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The source-adapter contract every parser and builder pair meets (TEST-05). A static helper, not an abstract test:
 * tagged tests in an abstract base never count as verified. Each parser has one tagged test that calls it.
 */
@Implements({"TEST-05"})
public final class ParserContract {
    private ParserContract() {
    }

    /**
     * Parses and builds {@code valid} twice and checks: same parser id on both sides; identical canonical output
     * (determinism); every unit valid against the canonical schemas; unique locators; each parent before its
     * children; ordinals 1, 2, 3... per parent in document order; only kinds this parser may emit.
     */
    public static NormalizedDocument assertValid(ArtifactParser parser, DocumentBuilder builder, BuildContext context,
            byte[] valid) throws NormalizationException {
        assertThat(builder.id()).isEqualTo(parser.id());
        NormalizedDocument first = parseAndBuild(parser, builder, context, valid);
        NormalizedDocument second = parseAndBuild(parser, builder, context, valid);
        assertThat(CanonicalJson.compact(CanonicalJson.document(parser.id(), second)))
                .as("two runs over the same bytes give the same canonical output")
                .isEqualTo(CanonicalJson.compact(CanonicalJson.document(parser.id(), first)));
        new NetworkntCanonicalValidator().validate(parser.id(), first);

        Set<String> seen = new HashSet<>();
        Map<String, Integer> nextOrdinal = new HashMap<>();
        for (NormalizedUnit unit : first.units()) {
            assertThat(seen.add(unit.locator())).as("locator %s is unique", unit.locator()).isTrue();
            String parent = unit.parentLocator();
            if (parent != null) {
                assertThat(seen).as("parent of %s appears before it", unit.locator()).contains(parent);
            }
            int expected = nextOrdinal.merge(parent == null ? "" : parent, 1, Integer::sum);
            assertThat(unit.ordinal()).as("ordinal of %s", unit.locator()).isEqualTo(expected);
            assertThat(unit.kind().emittedBy(parser.id())).as("kind of %s", unit.locator()).isTrue();
        }
        return first;
    }

    /** Malformed input fails with exactly {@code expected}, from the parser or the builder. */
    public static void assertRejects(ArtifactParser parser, DocumentBuilder builder, BuildContext context,
            byte[] input, NormalizationFailure expected) {
        NormalizationException e = catchThrowableOfType(NormalizationException.class,
                () -> parseAndBuild(parser, builder, context, input));
        assertThat(e).as("malformed input must fail").isNotNull();
        assertThat(e.failure()).isEqualTo(expected);
    }

    private static NormalizedDocument parseAndBuild(ArtifactParser parser, DocumentBuilder builder,
            BuildContext context, byte[] input) throws NormalizationException {
        return builder.build(parser.parse(new ByteArrayInputStream(input)), context);
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/Goldens.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Golden files (TEST-02): the pretty canonical JSON of a whole document, compared byte for byte. Regenerate only on
 * purpose with {@code -Dcomply.golden.update=true}, then review the diff before committing. Surefire runs with the
 * module directory as working directory and passes Maven user properties to the test JVM.
 */
@Implements({"TEST-02"})
public final class Goldens {
    private static final Path DIRECTORY = Path.of("src/test/resources/fixtures/normalize/golden");

    private Goldens() {
    }

    public static void assertMatches(String name, ParserId parser, NormalizedDocument document) throws IOException {
        String actual = CanonicalJson.pretty(CanonicalJson.document(parser, document));
        Path file = DIRECTORY.resolve(name);
        if (Boolean.getBoolean("comply.golden.update")) {
            Files.createDirectories(DIRECTORY);
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            return;
        }
        if (!Files.exists(file)) {
            fail("no golden file " + file + "; generate it with -Dcomply.golden.update=true and review it");
        }
        assertThat(actual).as("golden file %s", name).isEqualTo(Files.readString(file, StandardCharsets.UTF_8));
    }
}
```

- [ ] **Step 8: Write the failing contract and golden tests**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/OscalParserContractTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.oscal.OscalCatalogParser;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-05", "FR-04"})
class OscalParserContractTest {
    static final BuildContext CONTEXT = new BuildContext(SourceId.of("nist-sp-800-53-r5-oscal"), "catalog",
            SourcePublishedTime.unknown("a direct fetch states no time"));

    @Test
    @Tag("TEST-05")
    @Tag("FR-04")
    void TEST05_FR04_theOscalParserMeetsTheSourceAdapterContract() throws Exception {
        NormalizedDocument document = ParserContract.assertValid(new OscalCatalogParser(), new NistRecordBuilder(),
                CONTEXT, Fixtures.bytes("nist/catalog-excerpt.json"));

        assertThat(document.units()).extracting(NormalizedUnit::locator)
                .contains("nist:catalog", "nist:group/ac", "nist:ac-1", "nist:ac-2", "nist:ac-2.1", "nist:ac-13");
        ParserContract.assertRejects(new OscalCatalogParser(), new NistRecordBuilder(), CONTEXT,
                "{\"catalog\":".getBytes(StandardCharsets.UTF_8), NormalizationFailure.PARSE_ERROR);
        ParserContract.assertRejects(new OscalCatalogParser(), new NistRecordBuilder(), CONTEXT,
                "{\"catalog\":{}}".getBytes(StandardCharsets.UTF_8), NormalizationFailure.SCHEMA_INVALID);
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/NistGoldenTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.oscal.OscalCatalogParser;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-02", "AC-04", "NORM-05", "NORM-06"})
class NistGoldenTest {
    private static NormalizedDocument excerpt() throws Exception {
        NormalizedDocument document = new NistRecordBuilder().build(new OscalCatalogParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("nist/catalog-excerpt.json"))), OscalParserContractTest.CONTEXT);
        new NetworkntCanonicalValidator().validate(ParserId.OSCAL_CATALOG_JSON, document);
        return document;
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test
    @Tag("TEST-02")
    @Tag("AC-04")
    @Tag("NORM-05")
    @Tag("NORM-06")
    void TEST02_AC04_NORM05_NORM06_thePinnedExcerptMatchesItsGoldenFile() throws Exception {
        Goldens.assertMatches("nist-catalog-excerpt.json", ParserId.OSCAL_CATALOG_JSON, excerpt());
    }

    @Test
    @Tag("NORM-05")
    @Tag("NORM-06")
    void NORM05_NORM06_controlsEnhancementsParametersAndPartsKeepTheirCitationsAndOwnProse() throws Exception {
        NormalizedDocument document = excerpt();

        assertThat(unit(document, "nist:catalog").parentLocator()).isNull();
        assertThat(unit(document, "nist:catalog").body()).containsEntry("oscal-version", "1.2.3")
                .containsEntry("version", "5.2.0");
        assertThat(unit(document, "nist:group/ac").parentLocator()).isEqualTo("nist:catalog");
        assertThat(unit(document, "nist:group/ac").body()).containsEntry("title", "Access Control");

        NormalizedUnit ac2 = unit(document, "nist:ac-2");
        assertThat(ac2.kind()).isEqualTo(UnitKind.CONTROL);
        assertThat(ac2.parentLocator()).isEqualTo("nist:group/ac");
        assertThat(ac2.body()).containsEntry("title", "Account Management").containsEntry("group", "ac")
                .containsEntry("withdrawn", false).doesNotContainKeys("parts", "params", "controls");

        assertThat(unit(document, "nist:ac-2/ac-02_odp.01").kind()).isEqualTo(UnitKind.PARAMETER);
        assertThat(unit(document, "nist:ac-2/ac-02_odp.01").parentLocator()).isEqualTo("nist:ac-2");

        NormalizedUnit item = unit(document, "nist:ac-2/ac-2_smt.a");
        assertThat(item.kind()).isEqualTo(UnitKind.PART);
        assertThat(item.parentLocator()).isEqualTo("nist:ac-2/ac-2_smt");
        assertThat(item.body()).containsEntry("prose",
                "Define and document the types of accounts allowed and specifically prohibited for use within the "
                        + "system;").doesNotContainKey("parts");
        assertThat(unit(document, "nist:ac-2/ac-2_obj.a").parentLocator()).isEqualTo("nist:ac-2/ac-2_obj");

        NormalizedUnit enhancement = unit(document, "nist:ac-2.1");
        assertThat(enhancement.kind()).isEqualTo(UnitKind.CONTROL_ENHANCEMENT);
        assertThat(enhancement.parentLocator()).isEqualTo("nist:ac-2");
        assertThat(enhancement.body()).containsEntry("title", "Automated System Account Management");

        assertThat(unit(document, "nist:ac-13").body()).containsEntry("withdrawn", true);

        assertThat(document.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-10-22T11:30:00Z")));
        assertThat(document.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(document.editionNote()).isNull();
    }
}
```

The expected values come from the pinned catalog (oscal-content v1.6.0, SHA-256 `64ca6b41…`): catalog `version` 5.2.0, `last-modified` `2026-10-22T11:30:00.00000-00:00`, no `published`.

- [ ] **Step 9: Run them to verify they fail for the right reason**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='OscalParserContractTest,NistGoldenTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: `OscalParserContractTest` and `NistGoldenTest.NORM05_NORM06_...` PASS; `NistGoldenTest.TEST02_AC04_NORM05_NORM06_...` FAILS with `no golden file src/test/resources/fixtures/normalize/golden/nist-catalog-excerpt.json`. If the contract test fails, the builder or the canonical schema has a defect: fix it in the task that owns it (Task 3 or 4) under this task's commit, and report it.

- [ ] **Step 10: Generate the golden file and review it**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='NistGoldenTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.golden.update=true`
Run: `grep -c '"locator"' platform/comply-adapters/src/test/resources/fixtures/normalize/golden/nist-catalog-excerpt.json`
Run: `grep -n '"locator": "nist:ac-13"\|"locator": "nist:catalog"\|"locator": "nist:ac-2.1"' platform/comply-adapters/src/test/resources/fixtures/normalize/golden/nist-catalog-excerpt.json`
Run: `head -40 platform/comply-adapters/src/test/resources/fixtures/normalize/golden/nist-catalog-excerpt.json`
Expected: the file exists, starts with `"run"` (keys sorted: `run` before `units`), shows `"parserId": "oscal-catalog-json"`, `"canonicalSchemaVersion": "canonical/1"` and `"editionNote": null`; the three locators are present; the locator count equals `unitCount`. Report the unit count. Read the first and last control units: bodies hold no `parts`, `params` or `controls` (NORM-06).

- [ ] **Step 11: Run every Task 6 test without the update flag**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='OscalCatalogParserTest,OscalParserContractTest,NistGoldenTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: 6 tests PASS. Run it a second time: still PASS (the golden file is stable).

- [ ] **Step 12: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize platform/comply-adapters/src/test/resources/fixtures/normalize/golden
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the OSCAL catalog parser, the parser contract and the NIST golden file"
```

---
### Task 7: Hardened eCFR XML parser and the HIPAA golden files

**Files:**
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/ecfr/HardenedXmlInputFactory.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/ecfr/EcfrXmlParser.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ecfr/EcfrXmlParserTest.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/EcfrParserContractTest.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/HipaaGoldenTest.java`
- Create (generated, then reviewed): `platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-160.json`, `hipaa-part-162.json`, `hipaa-part-164.json`

**Interfaces:**
- Consumes: Task 1 `Fixtures.bytes(String)` and the fixtures `ecfr/part-160.xml` (section 160.103), `ecfr/part-162.xml` (162.100, 162.103), `ecfr/part-164.xml` (164.104, 164.308, 164.404); Task 2 `ArtifactParser`, `ParsedSource.XmlDocument`, `ParsedSource.XmlElement(String name, Map<String,String> attributes, List<Object> children)` with `attribute(String)` and `elements()`, `ParsedSource.XmlText(String text)`, `ParserId.ECFR_FULL_XML`, `NormalizationException`, `NormalizationFailure`, `UnitKind`, `NormalizedDocument.ECFR_EDITION_NOTE`; Task 3 `new HipaaRecordBuilder()`; Task 4 `new NetworkntCanonicalValidator()`; Task 6 `InputBound.bounded`, `InputBound.exceeded`, `InputBound.MAX_INPUT_BYTES`, `ParserContract.assertValid`, `ParserContract.assertRejects`, `Goldens.assertMatches`.
- Produces: `new EcfrXmlParser()` implements `ArtifactParser` (`id()` = `ECFR_FULL_XML`); package-private `EcfrXmlParser(long maxBytes)` for tests. `HardenedXmlInputFactory.create()` → a new `XMLInputFactory` with the fixed settings below. Task 8 wires `new EcfrXmlParser()`.

**The hardened settings (verified on the three full downloads: 814, 729 and 2011 elements read, all hostile samples stopped):**

| Property | Value |
|---|---|
| `XMLInputFactory.SUPPORT_DTD` | `false` |
| `XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES` | `false` |
| `XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES` | `false` |
| `jdk.xml.entityExpansionLimit` | `1` |
| `jdk.xml.maxGeneralEntitySizeLimit` | `1000000` |
| `jdk.xml.totalEntitySizeLimit` | `209715200` |
| `jdk.xml.elementAttributeLimit` | `50` |
| `jdk.xml.maxElementDepth` | `64` |

With `SUPPORT_DTD=false` the JDK reader does not throw on a DOCTYPE: it reports a `DTD` event and later `ENTITY_REFERENCE` events, unresolved. The parser itself rejects both, and `ENTITY_DECLARATION` and `NOTATION_DECLARATION`, with `XML_FORBIDDEN_CONSTRUCT` (SEC-17, NORM-07). The JDK's limit errors carry a `JAXP000` code (`JAXP00010006: The element "a" has a depth of "65" that exceeds the limit "64"`, `JAXP00010002: Element "r" has more than "50" attributes`); they map to `INPUT_TOO_LARGE`.

Tree rules: element and attribute names are local names (eCFR uses no namespaces); attribute order is document order; adjacent `CHARACTERS`, `CDATA` and `SPACE` events inside an element merge into one `XmlText`; `COMMENT` and `PROCESSING_INSTRUCTION` are dropped; text outside the root is dropped.

Error mapping (fixed reasons only, no cause kept, OBS-03):

| Condition | Failure |
|---|---|
| `DTD`, `ENTITY_REFERENCE`, `ENTITY_DECLARATION`, `NOTATION_DECLARATION` event | `XML_FORBIDDEN_CONSTRUCT` |
| `LimitExceededException` in the cause chain or nested exception | `INPUT_TOO_LARGE` |
| `XMLStreamException` whose message contains `JAXP000` | `INPUT_TOO_LARGE` |
| any other `XMLStreamException` (malformed, empty, two roots) | `PARSE_ERROR` |

- [ ] **Step 1: Write the failing parser test**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ecfr/EcfrXmlParserTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.ecfr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.Fixtures;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-17", "NORM-07", "TEST-06"})
class EcfrXmlParserTest {
    private static NormalizationFailure failureOf(EcfrXmlParser parser, byte[] input) {
        NormalizationException e = catchThrowableOfType(NormalizationException.class,
                () -> parser.parse(new ByteArrayInputStream(input)));
        assertThat(e).as("the parser must fail").isNotNull();
        assertThat(e.getCause()).isNull();
        return e.failure();
    }

    private static NormalizationFailure failureOf(String xml) {
        return failureOf(new EcfrXmlParser(), xml.getBytes(StandardCharsets.UTF_8));
    }

    private static XmlElement root(String xml) throws NormalizationException {
        ParsedSource source = new EcfrXmlParser().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        return ((ParsedSource.XmlDocument) source).root();
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_anExternalFileEntityIsRejectedAndNeverRead() {
        assertThat(failureOf("<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><r>&x;</r>"))
                .isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_anExternalNetworkEntityIsRejectedWithoutAConnection() throws Exception {
        try (ServerSocket listener = new ServerSocket(0)) {
            listener.setSoTimeout(200);
            AtomicBoolean connected = new AtomicBoolean();
            Thread watcher = Thread.ofVirtual().start(() -> {
                try (var ignored = listener.accept()) {
                    connected.set(true);
                } catch (IOException expected) {
                    // no connection within the timeout
                }
            });
            String xml = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"http://127.0.0.1:"
                    + listener.getLocalPort() + "/x\">]><r>&x;</r>";

            assertThat(failureOf(xml)).isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
            watcher.join();
            assertThat(connected).as("the parser must not open the entity URL").isFalse();
        }
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_nestedEntityExpansionIsRejected() {
        String laughs = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY a \"aaaaaaaaaa\">"
                + "<!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\"><!ENTITY c \"&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;\">]><r>&c;</r>";
        assertThat(failureOf(laughs)).isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    @Tag("NORM-07")
    void TEST06_SEC17_NORM07_anExternalDtdIsRejected() {
        assertThat(failureOf("<?xml version=\"1.0\"?><!DOCTYPE r SYSTEM \"http://127.0.0.1:1/r.dtd\"><r/>"))
                .isEqualTo(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }

    @Test
    @Tag("TEST-06")
    @Tag("SEC-17")
    void TEST06_SEC17_oversizedDeepWideOrMalformedXmlFailsWithAFixedReason() throws Exception {
        assertThat(failureOf(new EcfrXmlParser(1024), Fixtures.bytes("ecfr/part-164.xml")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf("<a>".repeat(65) + "</a>".repeat(65))).isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(root("<a>".repeat(64) + "</a>".repeat(64)).name()).isEqualTo("a");
        StringBuilder wide = new StringBuilder("<r");
        for (int i = 0; i < 51; i++) {
            wide.append(" a").append(i).append("=\"x\"");
        }
        assertThat(failureOf(wide.append("/>").toString())).isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf("<r><x></r>")).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf("<r/><s/>")).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf("")).isEqualTo(NormalizationFailure.PARSE_ERROR);

        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk gone");
            }
        };
        NormalizationException unreadable = catchThrowableOfType(NormalizationException.class,
                () -> new EcfrXmlParser().parse(broken));
        assertThat(unreadable.failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
    }

    @Test
    @Tag("NORM-07")
    void NORM07_theTreeKeepsNamesAttributesAndMergedTextInDocumentOrder() throws Exception {
        assertThat(new EcfrXmlParser().id()).isEqualTo(ParserId.ECFR_FULL_XML);

        XmlElement root = root("<?xml version=\"1.0\"?><!-- c --><DIV5 N=\"164\" TYPE=\"PART\">"
                + "<P>(a) <I>Standard</I>&#x2014;x &amp; <![CDATA[y]]><?pi z?> end</P></DIV5>");

        assertThat(root.name()).isEqualTo("DIV5");
        assertThat(root.attributes()).containsExactly(Map.entry("N", "164"), Map.entry("TYPE", "PART"));
        XmlElement p = root.elements().get(0);
        assertThat(p.children()).hasSize(3);
        assertThat(p.children().get(0)).isEqualTo(new XmlText("(a) "));
        assertThat(((XmlElement) p.children().get(1)).children()).isEqualTo(List.of(new XmlText("Standard")));
        assertThat(p.children().get(2)).isEqualTo(new XmlText("—x & y end"));

        XmlElement part164 = ((ParsedSource.XmlDocument) new EcfrXmlParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("ecfr/part-164.xml")))).root();
        assertThat(part164.name()).isEqualTo("DIV5");
        assertThat(part164.attribute("N")).isEqualTo("164");
        assertThat(part164.attribute("TYPE")).isEqualTo("PART");
    }
}
```

The broken stream maps to `PARSE_ERROR`, not `ARTIFACT_UNREADABLE`: the JDK reader wraps the read failure in an `XMLStreamException` with no stable marker, and the job never hands the parser a stream it has not opened (Task 8 maps a failed `open` to `ARTIFACT_UNREADABLE` before parsing). If the JDK turns out to expose the `IOException` in the cause chain, keep `PARSE_ERROR` anyway: one rule, no message matching.

- [ ] **Step 2: Run the test to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='EcfrXmlParserTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation FAILS: `cannot find symbol: class EcfrXmlParser`.

- [ ] **Step 3: Implement `HardenedXmlInputFactory`**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/ecfr/HardenedXmlInputFactory.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.ecfr;

import io.github.mjh5153.comply.Implements;
import javax.xml.stream.XMLInputFactory;

/**
 * The only way the platform builds an XML reader (SEC-17). No DTD, no external or replaced entities, and fixed JDK
 * limits. The JDK reader still reports a DOCTYPE as an event instead of failing, so {@link EcfrXmlParser} rejects
 * those events itself.
 */
@Implements({"SEC-17", "NORM-07"})
public final class HardenedXmlInputFactory {
    private HardenedXmlInputFactory() {
    }

    public static XMLInputFactory create() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty("jdk.xml.entityExpansionLimit", "1");
        factory.setProperty("jdk.xml.maxGeneralEntitySizeLimit", "1000000");
        factory.setProperty("jdk.xml.totalEntitySizeLimit", "209715200");
        factory.setProperty("jdk.xml.elementAttributeLimit", "50");
        factory.setProperty("jdk.xml.maxElementDepth", "64");
        return factory;
    }
}
```

`newDefaultFactory()` always returns the JDK's built-in reader, so a StAX implementation on the classpath (Woodstox, Aalto) can never replace it with different defaults.

- [ ] **Step 4: Implement `EcfrXmlParser`**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/ecfr/EcfrXmlParser.java`:

```java
package io.github.mjh5153.comply.adapters.normalize.ecfr;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.InputBound;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * eCFR full XML to a neutral element tree (FR-04, ARCH-10), read with {@link HardenedXmlInputFactory} (SEC-17).
 * DTDs and entity references are refused outright (NORM-07); the JDK limits stop deep, wide or oversized input.
 */
@Implements({"SEC-17", "NORM-07", "FR-04", "ARCH-10", "TEST-06"})
public final class EcfrXmlParser implements ArtifactParser {
    private static final String JDK_LIMIT_CODE = "JAXP000";

    private final long maxBytes;

    public EcfrXmlParser() {
        this(InputBound.MAX_INPUT_BYTES);
    }

    EcfrXmlParser(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    @Override
    public ParserId id() {
        return ParserId.ECFR_FULL_XML;
    }

    @Override
    public ParsedSource parse(InputStream in) throws NormalizationException {
        XMLStreamReader reader = null;
        try {
            reader = HardenedXmlInputFactory.create().createXMLStreamReader(InputBound.bounded(in, maxBytes));
            return new ParsedSource.XmlDocument(read(reader));
        } catch (XMLStreamException e) {
            throw new NormalizationException(classify(e));
        } finally {
            close(reader);
        }
    }

    private static XmlElement read(XMLStreamReader reader) throws XMLStreamException, NormalizationException {
        Deque<Frame> open = new ArrayDeque<>();
        XmlElement root = null;
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    if (!open.isEmpty()) {
                        open.peek().flushText();
                    }
                    Map<String, String> attributes = new LinkedHashMap<>();
                    for (int i = 0; i < reader.getAttributeCount(); i++) {
                        attributes.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
                    }
                    open.push(new Frame(reader.getLocalName(), attributes));
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (!open.isEmpty()) {
                        open.peek().text.append(reader.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    XmlElement element = open.pop().toElement();
                    if (open.isEmpty()) {
                        root = element;
                    } else {
                        open.peek().children.add(element);
                    }
                }
                case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE,
                        XMLStreamConstants.ENTITY_DECLARATION, XMLStreamConstants.NOTATION_DECLARATION ->
                        throw new NormalizationException(NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
                default -> {
                    // START_DOCUMENT, END_DOCUMENT, COMMENT, PROCESSING_INSTRUCTION carry no regulatory text
                }
            }
        }
        if (root == null) {
            throw new NormalizationException(NormalizationFailure.PARSE_ERROR);
        }
        return root;
    }

    private static NormalizationFailure classify(XMLStreamException e) {
        if (InputBound.exceeded(e) || InputBound.exceeded(e.getNestedException())) {
            return NormalizationFailure.INPUT_TOO_LARGE;
        }
        String message = e.getMessage();
        if (message != null && message.contains(JDK_LIMIT_CODE)) {
            return NormalizationFailure.INPUT_TOO_LARGE;
        }
        return NormalizationFailure.PARSE_ERROR;
    }

    private static void close(XMLStreamReader reader) {
        if (reader == null) {
            return;
        }
        try {
            reader.close();
        } catch (XMLStreamException ignored) {
            // the result is already decided; closing never changes it
        }
    }

    private static final class Frame {
        final String name;
        final Map<String, String> attributes;
        final List<ParsedSource.XmlNode> children = new ArrayList<>();
        final StringBuilder text = new StringBuilder();

        Frame(String name, Map<String, String> attributes) {
            this.name = name;
            this.attributes = attributes;
        }

        void flushText() {
            if (!text.isEmpty()) {
                children.add(new XmlText(text.toString()));
                text.setLength(0);
            }
        }

        XmlElement toElement() {
            flushText();
            return new XmlElement(name, attributes, children);
        }
    }
}
```

`XmlElement`'s compact constructor (Task 2) copies `attributes` and `children` into unmodifiable collections, so the frame's mutable lists never leak.

- [ ] **Step 5: Run the test to verify it passes**

Run: the Step 2 command.
Expected: 6 tests PASS. If an entity sample fails with `PARSE_ERROR` instead of `XML_FORBIDDEN_CONSTRUCT`, the JDK threw before reporting the `DTD` event: stop and report the sample and message; do not loosen the assertion. If the 1024-byte case gives `PARSE_ERROR`, the JDK hid the `LimitExceededException`: stop and report the exception chain.

- [ ] **Step 6: Write the failing contract and golden tests**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/EcfrParserContractTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.ecfr.EcfrXmlParser;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.HipaaRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-05", "FR-04"})
class EcfrParserContractTest {
    static BuildContext context(String part, String amendedOn) {
        return new BuildContext(SourceId.of("ecfr-title45-hipaa"), "part-" + part,
                SourcePublishedTime.known(Instant.parse(amendedOn + "T00:00:00Z")));
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @Tag("TEST-05")
    @Tag("FR-04")
    void TEST05_FR04_theEcfrParserMeetsTheSourceAdapterContract() throws Exception {
        BuildContext context = context("164", "2026-11-19");
        NormalizedDocument document = ParserContract.assertValid(new EcfrXmlParser(), new HipaaRecordBuilder(),
                context, Fixtures.bytes("ecfr/part-164.xml"));

        assertThat(document.units()).extracting(NormalizedUnit::locator).contains("ecfr:45/164", "ecfr:45/164/A",
                "ecfr:45/164/A/164.104", "ecfr:45/164/C/164.308", "ecfr:45/164/C/164.308(a)(1)(i)",
                "ecfr:45/164/D/164.404(a)(1)");
        ParserContract.assertRejects(new EcfrXmlParser(), new HipaaRecordBuilder(), context,
                utf8("<DIV5 N=\"164\" TYPE=\"PART\">"), NormalizationFailure.PARSE_ERROR);
        ParserContract.assertRejects(new EcfrXmlParser(), new HipaaRecordBuilder(), context,
                utf8("<DIV6 N=\"A\" TYPE=\"SUBPART\"/>"), NormalizationFailure.PARSE_ERROR);
        ParserContract.assertRejects(new EcfrXmlParser(), new HipaaRecordBuilder(), context,
                utf8("<!DOCTYPE DIV5 [<!ENTITY x \"y\">]><DIV5 N=\"164\" TYPE=\"PART\">&x;</DIV5>"),
                NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/HipaaGoldenTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.ecfr.EcfrXmlParser;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.domain.HipaaRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-02", "AC-04", "NORM-08", "NORM-09"})
class HipaaGoldenTest {
    private static NormalizedDocument part(String part, String amendedOn) throws Exception {
        NormalizedDocument document = new HipaaRecordBuilder().build(new EcfrXmlParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("ecfr/part-" + part + ".xml"))),
                EcfrParserContractTest.context(part, amendedOn));
        new NetworkntCanonicalValidator().validate(ParserId.ECFR_FULL_XML, document);
        return document;
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test
    @Tag("TEST-02")
    @Tag("AC-04")
    @Tag("NORM-08")
    @Tag("NORM-09")
    void TEST02_AC04_NORM08_NORM09_eachPinnedPartMatchesItsGoldenFile() throws Exception {
        Goldens.assertMatches("hipaa-part-160.json", ParserId.ECFR_FULL_XML, part("160", "2026-11-19"));
        Goldens.assertMatches("hipaa-part-162.json", ParserId.ECFR_FULL_XML, part("162", "2026-05-26"));
        Goldens.assertMatches("hipaa-part-164.json", ParserId.ECFR_FULL_XML, part("164", "2026-11-19"));
    }

    @Test
    @Tag("NORM-08")
    @Tag("NORM-09")
    void NORM08_NORM09_partsSectionsAndParagraphsKeepTheirCitationsAndClassification() throws Exception {
        NormalizedDocument p160 = part("160", "2026-11-19");
        assertThat(unit(p160, "ecfr:45/160").body()).containsEntry("title", "45").containsEntry("part", "160")
                .containsEntry("heading", "PART 160—GENERAL ADMINISTRATIVE REQUIREMENTS");
        assertThat(unit(p160, "ecfr:45/160/A").body()).containsEntry("heading", "Subpart A—General Provisions");
        assertThat(unit(p160, "ecfr:45/160/A/160.103").body()).containsEntry("heading", "§ 160.103 Definitions.");
        assertThat(unit(p160, "ecfr:45/160/A/160.103(u1)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(p160, "ecfr:45/160/A/160.103(u1)").body()).containsEntry("text",
                "Except as otherwise provided, the following definitions apply to this subchapter:");
        NormalizedUnit act = unit(p160, "ecfr:45/160/A/160.103(def:Act)");
        assertThat(act.kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(act.body()).containsEntry("term", "Act").containsEntry("text", "Act means the Social Security Act.");
        assertThat(unit(p160, "ecfr:45/160/A/160.103(cita)").kind()).isEqualTo(UnitKind.NOTE);
        assertThat(p160.units()).extracting(u -> u.body().get("text")).doesNotContain(
                "Link to an amendment published at 91 FR 74962, Nov. 19, 2026.");

        NormalizedDocument p162 = part("162", "2026-05-26");
        assertThat(unit(p162, "ecfr:45/162/A/162.100(u1)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(p162, "ecfr:45/162/A/162.103(def:Attachment-information)").body())
                .containsEntry("term", "Attachment information");
        assertThat(p162.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-05-26T00:00:00Z")));

        NormalizedDocument p164 = part("164", "2026-11-19");
        String safeguards = "ecfr:45/164/C/164.308";
        assertThat(unit(p164, "ecfr:45/164/A/164.104(a)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(p164, "ecfr:45/164/A/164.104(a)(1)").body()).containsEntry("text", "A health plan.");
        assertThat(unit(p164, safeguards + "(a)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(p164, safeguards + "(a)(1)").body()).containsEntry("implicit", true);
        NormalizedUnit management = unit(p164, safeguards + "(a)(1)(i)");
        assertThat(management.parentLocator()).isEqualTo(safeguards + "(a)(1)");
        assertThat(management.body()).containsEntry("designator", "(i)")
                .containsEntry("heading", "Standard: Security management process.");
        assertThat(unit(p164, safeguards + "(a)(1)(ii)(A)").parentLocator()).isEqualTo(safeguards + "(a)(1)(ii)");
        assertThat(unit(p164, "ecfr:45/164/D/164.404(a)").body()).containsEntry("text", "Standard");
        assertThat(unit(p164, "ecfr:45/164/D/164.404(a)(1)").body()).containsEntry("heading", "General rule.");
        assertThat(p164.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(p164.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(p164.editionNote()).isEqualTo(
                "eCFR editorial compilation; not the official legal edition");
    }
}
```

The expected strings were read from the pinned downloads (SHA-256 in `PROVENANCE.md`): the `160.103` `XREF` amendment link, the italic `Act` term, `<P>(1)(i) <I>Standard: Security management process.</I>`, and `<P>(a) <I>Standard</I>—(1) <I>General rule.</I>` in `164.404`.

- [ ] **Step 7: Run them to verify they fail for the right reason**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='EcfrParserContractTest,HipaaGoldenTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: `EcfrParserContractTest` and `HipaaGoldenTest.NORM08_NORM09_...` PASS; `HipaaGoldenTest.TEST02_AC04_NORM08_NORM09_...` FAILS with `no golden file …/hipaa-part-160.json`. A failing spot check means the Task 3 builder disagrees with the real text: stop and report the locator, the expected value and the actual body. Do not change the expectation to match.

- [ ] **Step 8: Generate the golden files and review them**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='HipaaGoldenTest' -Dsurefire.failIfNoSpecifiedTests=false -Dcomply.golden.update=true`
Run: `grep -c '"locator"' platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-160.json platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-162.json platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-164.json`
Run: `grep -c '"kind": "NOTE"\|"kind": "DEFINITION"\|"kind": "REQUIREMENT"\|"kind": "EXCEPTION"\|"kind": "APPLICABILITY"' platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-164.json`
Run: `grep -n '~2"' platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-160.json platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-162.json platform/comply-adapters/src/test/resources/fixtures/normalize/golden/hipaa-part-164.json`
Expected: three files; each locator count equals the file's `unitCount`; part 164 has paragraph units of several kinds. Report the three unit counts and every `~2` duplicate-suffix locator (R15): each one is either a real repeated designator in the source or a builder defect; read the source paragraph and say which. Report any paragraph whose `text` is empty without `"implicit": true`.

- [ ] **Step 9: Run every Task 7 test without the update flag**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='EcfrXmlParserTest,EcfrParserContractTest,HipaaGoldenTest,OscalCatalogParserTest,OscalParserContractTest,NistGoldenTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: 15 tests PASS.

- [ ] **Step 10: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/ecfr platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize platform/comply-adapters/src/test/resources/fixtures/normalize/golden
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the hardened eCFR XML parser and the HIPAA golden files"
```

---
### Task 8: `NormalizationService`, streaming `open`, and the P2a carry-overs

The service is the I/O-free orchestration in comply-core: for each stored artifact it checks the reuse key, takes the lock, streams, parses, builds, validates and records. The same task gives `RawArtifactStore` a streaming `open` and fixes the two P2a carry-overs from decision 18 in `IngestionRun` and `IngestionRunner`.

**Files:**
- Create (main): `platform/comply-core/src/main/java/io/github/mjh5153/comply/normalization/application/NormalizationService.java`
- Create (test): `platform/comply-core/src/test/java/io/github/mjh5153/comply/normalization/application/NormalizationFakes.java`, `…/normalization/application/NormalizationServiceTest.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application/port/RawArtifactStore.java` (default `open`)
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStore.java` (streaming `open`)
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStoreIT.java` (one test, `ING-14` added to `@Implements`)
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application/IngestionRun.java` (`Result.failures`, telemetry out of the per-request `try`)
- Modify: `platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/application/IngestionRunTest.java` (two tests added; no existing assertion changes)
- Modify: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionRunner.java` (`error_type` on the unrecorded log)

**Interfaces:**
- Consumes (Task 2): `ParserId.fromWire`, `ReuseKey.current(ContentHash, ParserId)` with `contentHash()`, `parserId()`, `parserVersion()`, `lockKey()`; `NormalizationRun.succeeded(...)` / `failed(...)`; `NormalizedDocument` with `units()`, `countsByKind()`, `ECFR_EDITION_NOTE`; `NormalizationException(NormalizationFailure)` (checked) with `failure()`; `CatalogDraft(UUID draftId, UUID runId, DraftState state, long version, RecordedInstant createdAt)`; the port `ArtifactParser`, the domain interface `DocumentBuilder` (decision 39; with the domain record `BuildContext(SourceId, String, SourcePublishedTime)`, decision 38), `CanonicalValidator`, `NormalizationRepository`, `NormalizationTelemetry`; `NormalizationReport`.
- Consumes (P2a, unchanged): `SourceRegistry.enabled()` and `hash()` (sources are sorted by id, so `ecfr-title45-hipaa` comes before `nist-sp-800-53-r5-oscal`); `SourceCheckRepository.lastStored(SourceId, String)` → `Optional<StoredCheck(sha256, etag, lastModified, sourceStatedAt)>`; `SourceLock.tryLock(LockKey)` → `Optional<Held>`; `ArtifactKey(authority, sourceId, sha256).artifactName()`; `ArtifactStoreException` (checked).
- Produces:
  - `RawArtifactStore.open(String objectName) throws ArtifactStoreException` → `Optional<InputStream>`; the caller closes the stream.
  - `NormalizationService(SourceRegistry registry, SourceCheckRepository checks, RawArtifactStore store, SourceLock lock, List<ArtifactParser> parsers, List<DocumentBuilder> builders, CanonicalValidator validator, NormalizationRepository repository, NormalizationTelemetry telemetry, Clock clock)`. The constructor throws `IllegalArgumentException` when an enabled source names an unknown parser or a parser or builder is missing or duplicated.
  - `NormalizationService.Result run()`, with `record Result(List<NormalizationReport> reports, List<Unread> unread)` and `record Unread(SourceId sourceId, String requestKey, String errorType)` (a request whose last stored check could not be read).
  - `IngestionRun.Result(List<CheckReport> reports, List<Unrecorded> failures, List<SourceId> lockedElsewhere)`, with `record Unrecorded(String check, String errorType)`. `unrecorded()` still returns `List<String>` (the check names) and `allRecorded()` is unchanged.

Outcomes per artifact (the report's `outcome`):

| Situation | Outcome | Written |
|---|---|---|
| A SUCCEEDED run with the reuse key exists (checked before and again under the lock) | `REUSED` | nothing |
| The reuse key's lock is held by another execution | `LOCKED_ELSEWHERE` | nothing |
| Parsed, built, validated, recorded | `SUCCEEDED` | run, units, `DRAFT_PARSED` draft |
| `recordSuccess` returns empty (another execution recorded the key first) | `REUSED` | nothing |
| Object missing or unreadable | `FAILED`, `ARTIFACT_UNREADABLE` | FAILED run |
| Parser, builder or validator throws `NormalizationException` | `FAILED`, its reason | FAILED run |
| Any other `RuntimeException`, including from `recordSuccess` | `FAILED`, `INTERNAL_ERROR`, `errorType` = simple class name | FAILED run |
| The FAILED row itself cannot be written, or the run table or lock cannot be read | `UNRECORDED`, `errorType` = simple class name | nothing |

- [ ] **Step 1: Write the test fakes**

`platform/comply-core/src/test/java/io/github/mjh5153/comply/normalization/application/NormalizationFakes.java`:

```java
package io.github.mjh5153.comply.normalization.application;

import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.License;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizationStatus;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** In-memory ports for NormalizationServiceTest. The JDBC and GCS adapters are verified in their own ITs. */
final class NormalizationFakes {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-23T08:00:00Z"), ZoneOffset.UTC);
    static final SourcePublishedTime UNSTATED = SourcePublishedTime.unknown("not stated in the test");

    private NormalizationFakes() {
    }

    static SourceDefinition nist() {
        return new SourceDefinition(SourceId.of("nist-sp-800-53-r5-oscal"), "nist", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "oscal-catalog-json", 6,
                List.of("application/json", "text/plain"),
                new AllowRule("raw.githubusercontent.com", 443, "/usnistgov/oscal-content/v1.6.0/", List.of()),
                List.of(new SourceRequest("catalog", RequestKind.DIRECT, URI.create(
                        "https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/"
                                + "json/NIST_SP-800-53_rev5_catalog.json"), null)));
    }

    /** The eCFR source with two parts, so one part can be missing or fail while the other still runs. */
    static SourceDefinition ecfr() {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"),
                new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=162", "part=164")),
                List.of(part("162"), part("164")));
    }

    private static SourceRequest part(String part) {
        return new SourceRequest("part-" + part, RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=" + part),
                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=" + part);
    }

    /** Only {@code lastStored} is used by the service. */
    static final class StoredChecks implements SourceCheckRepository {
        final Map<String, StoredCheck> latest = new HashMap<>();
        RuntimeException failReads;

        void put(SourceId sourceId, String requestKey, StoredCheck check) {
            latest.put(sourceId.value() + "/" + requestKey, check);
        }

        @Override
        public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
            if (failReads != null) {
                throw failReads;
            }
            return Optional.ofNullable(latest.get(sourceId.value() + "/" + requestKey));
        }

        @Override
        public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean record(SourceCheck check) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CheckHistory history(SourceId sourceId, String requestKey) {
            throw new UnsupportedOperationException();
        }
    }

    /** Read-only store; {@code open} is the interface default over {@code read}. */
    static final class ObjectStore implements RawArtifactStore {
        final Map<String, byte[]> objects = new HashMap<>();

        ContentHash put(SourceDefinition source, String content) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            ContentHash hash = ContentHash.of(bytes);
            objects.put(new ArtifactKey(source.authority(), source.sourceId(), hash).artifactName(), bytes);
            return hash;
        }

        @Override
        public Optional<byte[]> read(String objectName) {
            return Optional.ofNullable(objects.get(objectName)).map(byte[]::clone);
        }

        @Override
        public StoreWrite putArtifact(ArtifactKey key, StagedContent content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) {
            throw new UnsupportedOperationException();
        }
    }

    static final class Locks implements SourceLock {
        final Set<LockKey> heldElsewhere = new HashSet<>();
        final Set<LockKey> held = new HashSet<>();

        @Override
        public Optional<Held> tryLock(LockKey key) {
            if (heldElsewhere.contains(key) || !held.add(key)) {
                return Optional.empty();
            }
            return Optional.of(() -> held.remove(key));
        }
    }

    /** Reads the whole stream as text; the tree is that text. */
    static final class TextParser implements ArtifactParser {
        final ParserId id;
        final List<String> parsed = new ArrayList<>();

        TextParser(ParserId id) {
            this.id = id;
        }

        @Override
        public ParserId id() {
            return id;
        }

        @Override
        public ParsedSource parse(InputStream in) {
            try {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                parsed.add(text);
                return new ParsedSource.JsonDocument(text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Two units: a root and one child. Can be made to throw. */
    static final class TwoUnitBuilder implements DocumentBuilder {
        final ParserId id;
        final UnitKind kind;
        final List<BuildContext> contexts = new ArrayList<>();
        SourceEffectiveTime effective = SourceEffectiveTime.unknown("not stated in the test");
        String editionNote;
        RuntimeException throwWith;

        TwoUnitBuilder(ParserId id, UnitKind kind) {
            this.id = id;
            this.kind = kind;
        }

        @Override
        public ParserId id() {
            return id;
        }

        @Override
        public NormalizedDocument build(ParsedSource source, BuildContext context) {
            contexts.add(context);
            if (throwWith != null) {
                throw throwWith;
            }
            String text = (String) ((ParsedSource.JsonDocument) source).root();
            List<NormalizedUnit> units = List.of(
                    new NormalizedUnit("t:root", null, 1, kind, Map.of("text", text)),
                    new NormalizedUnit("t:root/1", "t:root", 1, kind, Map.of("text", "child")));
            return new NormalizedDocument(units, UNSTATED, effective, editionNote);
        }
    }

    static final class Validator implements CanonicalValidator {
        final List<ParserId> validated = new ArrayList<>();
        final Map<ParserId, NormalizationFailure> failFor = new HashMap<>();

        @Override
        public void validate(ParserId parser, NormalizedDocument document) throws NormalizationException {
            validated.add(parser);
            if (failFor.containsKey(parser)) {
                throw new NormalizationException(failFor.get(parser));
            }
        }
    }

    /** Insert-only, like the JDBC repository: nothing is ever replaced or removed. */
    static final class Repository implements NormalizationRepository {
        final List<NormalizationRun> runs = new ArrayList<>();
        final Map<UUID, List<NormalizedUnit>> units = new LinkedHashMap<>();
        final List<CatalogDraft> drafts = new ArrayList<>();
        RuntimeException failFailures;
        RuntimeException failSuccesses;
        boolean anotherExecutionWins;

        @Override
        public boolean hasSucceeded(ReuseKey key) {
            return runs.stream().anyMatch(r -> r.status() == NormalizationStatus.SUCCEEDED && r.key().equals(key));
        }

        @Override
        public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
            if (failSuccesses != null) {
                throw failSuccesses;
            }
            if (anotherExecutionWins || hasSucceeded(run.key())) {
                return Optional.empty();
            }
            runs.add(run);
            units.put(run.runId(), document.units());
            CatalogDraft draft = new CatalogDraft(UUID.randomUUID(), run.runId(), DraftState.DRAFT_PARSED, 0,
                    run.processedAt());
            drafts.add(draft);
            return Optional.of(draft);
        }

        @Override
        public void recordFailure(NormalizationRun run) {
            if (failFailures != null) {
                throw failFailures;
            }
            runs.add(run);
        }

        @Override
        public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
            throw new UnsupportedOperationException("the service never advances a draft in P2b");
        }

        @Override
        public Optional<CatalogDraft> draftFor(UUID runId) {
            return drafts.stream().filter(d -> d.runId().equals(runId)).findFirst();
        }
    }
}
```

- [ ] **Step 2: Write the failing service tests**

`platform/comply-core/src/test/java/io/github/mjh5153/comply/normalization/application/NormalizationServiceTest.java`:

```java
package io.github.mjh5153.comply.normalization.application;

import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.CLOCK;
import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.UNSTATED;
import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.ecfr;
import static io.github.mjh5153.comply.normalization.application.NormalizationFakes.nist;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.Locks;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.ObjectStore;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.Repository;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.StoredChecks;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.TextParser;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.TwoUnitBuilder;
import io.github.mjh5153.comply.normalization.application.NormalizationFakes.Validator;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizationStatus;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-02", "NORM-10", "FR-05", "ING-14", "REL-07", "INV-11", "INV-12"})
class NormalizationServiceTest {
    final StoredChecks checks = new StoredChecks();
    final ObjectStore store = new ObjectStore();
    final Locks lock = new Locks();
    final TextParser oscal = new TextParser(ParserId.OSCAL_CATALOG_JSON);
    final TextParser xml = new TextParser(ParserId.ECFR_FULL_XML);
    final TwoUnitBuilder nistBuilder = new TwoUnitBuilder(ParserId.OSCAL_CATALOG_JSON, UnitKind.CONTROL);
    final TwoUnitBuilder hipaaBuilder = new TwoUnitBuilder(ParserId.ECFR_FULL_XML, UnitKind.REQUIREMENT);
    final Validator validator = new Validator();
    final Repository repository = new Repository();
    final List<NormalizationReport> observed = new ArrayList<>();

    NormalizationService service(SourceDefinition... sources) {
        return new NormalizationService(SourceRegistry.of(List.of(sources)), checks, store, lock,
                List.of(oscal, xml), List.of(nistBuilder, hipaaBuilder), validator, repository,
                (source, requestKey, work) -> {
                    NormalizationReport report = work.get();
                    observed.add(report);
                    return report;
                }, CLOCK);
    }

    ContentHash stored(SourceDefinition source, String requestKey, String content, SourcePublishedTime statedAt) {
        ContentHash hash = store.put(source, content);
        checks.put(source.sourceId(), requestKey, new StoredCheck(hash, null, null, statedAt));
        return hash;
    }

    @Test
    @Tag("AGT-02")
    void AGT02_aStoredArtifactIsParsedBuiltValidatedAndRecordedWithADraftParsedDraft() {
        ContentHash hash = stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        SourceRegistry registry = SourceRegistry.of(List.of(nist()));

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.SUCCEEDED);
        NormalizationReport report = result.reports().get(0);
        assertThat(report.contentHash()).isEqualTo(hash);
        assertThat(report.parserId()).isEqualTo(ParserId.OSCAL_CATALOG_JSON);
        assertThat(report.unitCount()).isEqualTo(2);
        assertThat(report.unitsByKind()).isEqualTo(Map.of(UnitKind.CONTROL, 2));
        assertThat(report.failure()).isNull();
        assertThat(oscal.parsed).containsExactly("{\"catalog\":1}");
        assertThat(validator.validated).containsExactly(ParserId.OSCAL_CATALOG_JSON);
        NormalizationRun run = repository.runs.get(0);
        assertThat(run.status()).isEqualTo(NormalizationStatus.SUCCEEDED);
        assertThat(run.key()).isEqualTo(ReuseKey.current(hash, ParserId.OSCAL_CATALOG_JSON));
        assertThat(run.registryHash()).isEqualTo(registry.hash());
        assertThat(run.unitCount()).isEqualTo(2);
        assertThat(repository.units.get(run.runId())).hasSize(2);
        CatalogDraft draft = repository.draftFor(run.runId()).orElseThrow();
        assertThat(draft.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(draft.state().canMoveTo(DraftState.VALIDATED)).isTrue();
        assertThat(observed).containsExactlyElementsOf(result.reports());
        assertThat(lock.held).as("the lock is released").isEmpty();
    }

    @Test
    @Tag("NORM-10")
    void NORM10_theEcfrRunCarriesTheAmendmentDateAsEffectiveTimeAndTheEditionNote() {
        SourcePublishedTime amended = SourcePublishedTime.known(Instant.parse("2026-11-19T00:00:00Z"));
        stored(ecfr(), "part-164", "<part/>", amended);
        hipaaBuilder.effective = SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z"));
        hipaaBuilder.editionNote = NormalizedDocument.ECFR_EDITION_NOTE;

        service(ecfr()).run();

        assertThat(hipaaBuilder.contexts)
                .containsExactly(new BuildContext(ecfr().sourceId(), "part-164", amended));
        NormalizationRun run = repository.runs.get(0);
        assertThat(run.sourceEffective()).isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(run.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(run.editionNote()).isEqualTo("eCFR editorial compilation; not the official legal edition");
    }

    @Test
    @Tag("FR-05")
    void FR05_anInvalidDocumentRecordsOnlyAFailedRunAndNoUnitsOrDraft() {
        stored(nist(), "catalog", "{}", UNSTATED);
        validator.failFor.put(ParserId.OSCAL_CATALOG_JSON, NormalizationFailure.UNIT_INVALID);

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome, NormalizationReport::failure,
                NormalizationReport::unitCount)
                .containsExactly(tuple(NormalizationOutcome.FAILED, NormalizationFailure.UNIT_INVALID, 0));
        assertThat(repository.runs).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo(NormalizationStatus.FAILED);
            assertThat(run.failureReason()).isEqualTo(NormalizationFailure.UNIT_INVALID);
            assertThat(run.unitCount()).isZero();
        });
        assertThat(repository.units).isEmpty();
        assertThat(repository.drafts).isEmpty();
    }

    @Test
    @Tag("ING-14")
    @Tag("REL-07")
    @Tag("INV-11")
    void ING14_REL07_INV11_unchangedContentIsReusedAndNeitherParsedNorWrittenAgain() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        NormalizationService service = service(nist());
        service.run();

        NormalizationService.Result second = service.run();

        assertThat(second.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.REUSED);
        assertThat(second.reports().get(0).unitCount()).isZero();
        assertThat(oscal.parsed).hasSize(1);
        assertThat(repository.runs).hasSize(1);
        assertThat(repository.drafts).hasSize(1);
    }

    @Test
    @Tag("INV-11")
    void INV11_aKeyRecordedByAnotherExecutionFirstIsReportedReusedAndNothingIsWritten() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        repository.anotherExecutionWins = true;

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.REUSED);
        assertThat(repository.runs).isEmpty();
        assertThat(repository.drafts).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_eachEnabledSourcesLatestStoredArtifactIsNormalizedAndRequestsWithoutOneAreSkipped() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);

        NormalizationService.Result result = service(nist(), ecfr()).run();

        assertThat(result.reports()).extracting(r -> r.sourceId().value() + "/" + r.requestKey(),
                NormalizationReport::outcome)
                .containsExactly(tuple("ecfr-title45-hipaa/part-164", NormalizationOutcome.SUCCEEDED),
                        tuple("nist-sp-800-53-r5-oscal/catalog", NormalizationOutcome.SUCCEEDED));
        assertThat(xml.parsed).containsExactly("<part n=\"164\"/>");
        assertThat(result.unread()).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_eachFailureRecordsItsFixedReasonAndTheNextArtifactStillRuns() {
        checks.put(nist().sourceId(), "catalog", new StoredCheck(
                ContentHash.of("never stored".getBytes(java.nio.charset.StandardCharsets.UTF_8)), null, null,
                UNSTATED));
        stored(ecfr(), "part-162", "<part n=\"162\"/>", UNSTATED);
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);
        hipaaBuilder.throwWith = new IllegalStateException("remote text that must never be logged");

        NormalizationService.Result result = service(nist(), ecfr()).run();

        assertThat(result.reports()).extracting(NormalizationReport::requestKey, NormalizationReport::outcome,
                NormalizationReport::failure, NormalizationReport::errorType)
                .containsExactly(
                        tuple("part-162", NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR,
                                "IllegalStateException"),
                        tuple("part-164", NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR,
                                "IllegalStateException"),
                        tuple("catalog", NormalizationOutcome.FAILED, NormalizationFailure.ARTIFACT_UNREADABLE,
                                null));
        assertThat(repository.runs).extracting(NormalizationRun::failureReason)
                .containsExactly(NormalizationFailure.INTERNAL_ERROR, NormalizationFailure.INTERNAL_ERROR,
                        NormalizationFailure.ARTIFACT_UNREADABLE);
        assertThat(repository.drafts).isEmpty();
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("ING-14")
    void ING14_aFailureThatCannotBeRecordedIsReportedUnrecordedAndLaterArtifactsStillRun() {
        stored(ecfr(), "part-164", "<part n=\"164\"/>", UNSTATED);
        stored(nist(), "catalog", "{}", UNSTATED);
        validator.failFor.put(ParserId.ECFR_FULL_XML, NormalizationFailure.UNIT_INVALID);
        repository.failFailures = new IllegalStateException("database unavailable");

        NormalizationService.Result result = service(nist(), ecfr()).run();

        assertThat(result.reports()).extracting(NormalizationReport::requestKey, NormalizationReport::outcome,
                NormalizationReport::failure, NormalizationReport::errorType)
                .containsExactly(
                        tuple("part-164", NormalizationOutcome.UNRECORDED, NormalizationFailure.UNIT_INVALID,
                                "IllegalStateException"),
                        tuple("catalog", NormalizationOutcome.SUCCEEDED, null, null));
        assertThat(repository.runs).extracting(NormalizationRun::status)
                .containsExactly(NormalizationStatus.SUCCEEDED);

        checks.failReads = new IllegalStateException("database unavailable");
        NormalizationService.Result unread = service(nist()).run();

        assertThat(unread.reports()).isEmpty();
        assertThat(unread.unread()).containsExactly(
                new NormalizationService.Unread(nist().sourceId(), "catalog", "IllegalStateException"));
    }

    @Test
    @Tag("REL-07")
    void REL07_anArtifactLockedByAnotherExecutionIsSkippedAndNothingIsWritten() {
        ContentHash hash = stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        lock.heldElsewhere.add(ReuseKey.current(hash, ParserId.OSCAL_CATALOG_JSON).lockKey());

        NormalizationService.Result result = service(nist()).run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.LOCKED_ELSEWHERE);
        assertThat(oscal.parsed).isEmpty();
        assertThat(repository.runs).isEmpty();
    }

    @Test
    @Tag("REL-07")
    void REL07_aFailedArtifactIsRetriedOnTheNextRunAndTheFailedRowStays() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        validator.failFor.put(ParserId.OSCAL_CATALOG_JSON, NormalizationFailure.UNIT_INVALID);
        NormalizationService service = service(nist());
        service.run();
        validator.failFor.clear();

        NormalizationService.Result retry = service.run();

        assertThat(retry.reports()).extracting(NormalizationReport::outcome)
                .containsExactly(NormalizationOutcome.SUCCEEDED);
        assertThat(repository.runs).extracting(NormalizationRun::status)
                .containsExactly(NormalizationStatus.FAILED, NormalizationStatus.SUCCEEDED);
        assertThat(repository.runs.get(0).runId()).isNotEqualTo(repository.runs.get(1).runId());
    }

    @Test
    @Tag("INV-12")
    void INV12_newContentWritesANewRunAndLeavesTheEarlierRunAndDraftUntouched() {
        stored(nist(), "catalog", "{\"catalog\":1}", UNSTATED);
        NormalizationService service = service(nist());
        service.run();
        NormalizationRun firstRun = repository.runs.get(0);
        CatalogDraft firstDraft = repository.drafts.get(0);
        ContentHash newer = stored(nist(), "catalog", "{\"catalog\":2}", UNSTATED);

        NormalizationService.Result result = service.run();

        assertThat(result.reports()).extracting(NormalizationReport::outcome, NormalizationReport::contentHash)
                .containsExactly(tuple(NormalizationOutcome.SUCCEEDED, newer));
        assertThat(repository.runs).hasSize(2);
        assertThat(repository.runs.get(0)).isEqualTo(firstRun);
        assertThat(repository.drafts).hasSize(2);
        assertThat(repository.drafts.get(0)).isEqualTo(firstDraft);
        assertThat(repository.runs.get(1).key().contentHash()).isEqualTo(newer);
    }
}
```

- [ ] **Step 3: Run the tests to verify they fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core test -Dtest=NormalizationServiceTest`
Expected: compilation FAILS with `cannot find symbol: class NormalizationService`. (The fakes compile once Step 4 adds `open`, because `ObjectStore` relies on the default.)

- [ ] **Step 4: Add the default `open` to `RawArtifactStore`**

In `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application/port/RawArtifactStore.java`, add the imports `java.io.ByteArrayInputStream` and `java.io.InputStream`, and after `read`:

```java
    /**
     * The stored object as a stream, for normalization (ING-14); empty when absent. The caller closes it. The default
     * reads the whole object; adapters that can stream override it.
     */
    default Optional<InputStream> open(String objectName) throws ArtifactStoreException {
        return read(objectName).map(ByteArrayInputStream::new);
    }
```

Add `"ING-14"` to the interface's `@Implements` list.

- [ ] **Step 5: Write `NormalizationService`**

`platform/comply-core/src/main/java/io/github/mjh5153/comply/normalization/application/NormalizationService.java`:

```java
package io.github.mjh5153.comply.normalization.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.application.port.NormalizationTelemetry;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.DocumentBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Normalizes the latest stored artifact of every enabled source's requests, one at a time (ING-14). Unchanged content
 * under the same parser and schema version is reused, never reprocessed (REL-07, INV-11); new content or a new version
 * writes new rows and leaves old ones alone (INV-12). Every document is validated before anything is written (FR-05);
 * a success writes the run, its units and a {@code DRAFT_PARSED} draft in one transaction (AGT-02), and any failure
 * writes only a FAILED run with a fixed reason. No exception escapes {@link #run()}: one artifact's failure never
 * stops the next.
 */
@Implements({"ING-14", "REL-07", "INV-11", "INV-12", "FR-05", "NORM-10", "AGT-02"})
public final class NormalizationService {
    private final SourceRegistry registry;
    private final SourceCheckRepository checks;
    private final RawArtifactStore store;
    private final SourceLock lock;
    private final Map<ParserId, ArtifactParser> parsers;
    private final Map<ParserId, DocumentBuilder> builders;
    private final CanonicalValidator validator;
    private final NormalizationRepository repository;
    private final NormalizationTelemetry telemetry;
    private final Clock clock;

    public NormalizationService(SourceRegistry registry, SourceCheckRepository checks, RawArtifactStore store,
            SourceLock lock, List<ArtifactParser> parsers, List<DocumentBuilder> builders,
            CanonicalValidator validator, NormalizationRepository repository, NormalizationTelemetry telemetry,
            Clock clock) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.checks = Objects.requireNonNull(checks, "checks");
        this.store = Objects.requireNonNull(store, "store");
        this.lock = Objects.requireNonNull(lock, "lock");
        this.parsers = byId(parsers, ArtifactParser::id);
        this.builders = byId(builders, DocumentBuilder::id);
        this.validator = Objects.requireNonNull(validator, "validator");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.clock = Objects.requireNonNull(clock, "clock");
        for (SourceDefinition source : registry.enabled()) {
            ParserId id = parserOf(source);
            if (!this.parsers.containsKey(id) || !this.builders.containsKey(id)) {
                throw new IllegalArgumentException("no parser and builder for " + id.wireName());
            }
        }
    }

    /** A request whose last stored check could not be read; {@code errorType} is a simple class name. */
    public record Unread(SourceId sourceId, String requestKey, String errorType) {
    }

    public record Result(List<NormalizationReport> reports, List<Unread> unread) {
        public Result {
            reports = List.copyOf(reports);
            unread = List.copyOf(unread);
        }
    }

    public Result run() {
        List<NormalizationReport> reports = new ArrayList<>();
        List<Unread> unread = new ArrayList<>();
        for (SourceDefinition source : registry.enabled()) {
            ParserId parserId = parserOf(source);
            for (SourceRequest request : source.requests()) {
                Optional<StoredCheck> stored;
                try {
                    stored = checks.lastStored(source.sourceId(), request.key());
                } catch (RuntimeException e) {
                    unread.add(new Unread(source.sourceId(), request.key(), e.getClass().getSimpleName()));
                    continue;
                }
                if (stored.isEmpty()) {
                    continue; // nothing stored for this request yet
                }
                Artifact artifact = new Artifact(source, request.key(), stored.get(),
                        ReuseKey.current(stored.get().sha256(), parserId));
                reports.add(telemetry.observe(source, request.key(), artifact::process));
            }
        }
        return new Result(reports, unread);
    }

    private static ParserId parserOf(SourceDefinition source) {
        return ParserId.fromWire(source.parser()).orElseThrow(() -> new IllegalArgumentException(
                "unknown parser " + source.parser() + " for " + source.sourceId().value()));
    }

    private static <T> Map<ParserId, T> byId(List<T> items, Function<T, ParserId> id) {
        Map<ParserId, T> map = new EnumMap<>(ParserId.class);
        for (T item : items) {
            if (map.put(id.apply(item), item) != null) {
                throw new IllegalArgumentException("two implementations for " + id.apply(item).wireName());
            }
        }
        return map;
    }

    /** One stored artifact's work. */
    private final class Artifact {
        private final SourceDefinition source;
        private final String requestKey;
        private final StoredCheck stored;
        private final ReuseKey key;
        private Instant started;

        Artifact(SourceDefinition source, String requestKey, StoredCheck stored, ReuseKey key) {
            this.source = source;
            this.requestKey = requestKey;
            this.stored = stored;
            this.key = key;
        }

        NormalizationReport process() {
            started = clock.instant();
            try {
                if (repository.hasSucceeded(key)) {
                    return report(NormalizationOutcome.REUSED, null, null, null);
                }
                Optional<SourceLock.Held> held = lock.tryLock(key.lockKey());
                if (held.isEmpty()) {
                    return report(NormalizationOutcome.LOCKED_ELSEWHERE, null, null, null);
                }
                try (SourceLock.Held ignored = held.get()) {
                    // Re-read under the lock: another execution may have finished this key in between.
                    if (repository.hasSucceeded(key)) {
                        return report(NormalizationOutcome.REUSED, null, null, null);
                    }
                    return normalizeAndRecord();
                }
            } catch (RuntimeException e) {
                // The run table or the lock could not be read; nothing was written for this artifact.
                return report(NormalizationOutcome.UNRECORDED, null, null, e.getClass().getSimpleName());
            }
        }

        private NormalizationReport normalizeAndRecord() {
            UUID runId = UUID.randomUUID();
            NormalizedDocument document;
            try {
                document = normalize();
            } catch (NormalizationException e) {
                return recordFailure(runId, e.failure(), null);
            } catch (RuntimeException e) {
                return recordFailure(runId, NormalizationFailure.INTERNAL_ERROR, e.getClass().getSimpleName());
            }
            Optional<CatalogDraft> draft;
            try {
                NormalizationRun run = NormalizationRun.succeeded(runId, source.sourceId(), requestKey, key,
                        registry.hash(), document, RecordedInstant.now(clock));
                draft = repository.recordSuccess(run, document);
            } catch (RuntimeException e) {
                // The transaction rolled back. Reusing the run id means an ambiguous commit cannot also gain a
                // FAILED row: that insert would collide and be reported UNRECORDED.
                return recordFailure(runId, NormalizationFailure.INTERNAL_ERROR, e.getClass().getSimpleName());
            }
            if (draft.isEmpty()) {
                return report(NormalizationOutcome.REUSED, null, null, null); // another execution recorded it first
            }
            return report(NormalizationOutcome.SUCCEEDED, null, document, null);
        }

        private NormalizedDocument normalize() throws NormalizationException {
            ParserId parserId = key.parserId();
            Optional<InputStream> opened;
            try {
                opened = store.open(new ArtifactKey(source.authority(), source.sourceId(), key.contentHash())
                        .artifactName());
            } catch (ArtifactStoreException e) {
                throw new NormalizationException(NormalizationFailure.ARTIFACT_UNREADABLE);
            }
            if (opened.isEmpty()) {
                throw new NormalizationException(NormalizationFailure.ARTIFACT_UNREADABLE);
            }
            ParsedSource parsed;
            try (InputStream in = opened.get()) {
                parsed = parsers.get(parserId).parse(in);
            } catch (IOException e) {
                throw new NormalizationException(NormalizationFailure.ARTIFACT_UNREADABLE); // only close() lands here
            }
            NormalizedDocument document = builders.get(parserId).build(parsed,
                    new BuildContext(source.sourceId(), requestKey, stored.sourceStatedAt()));
            validator.validate(parserId, document);
            return document;
        }

        private NormalizationReport recordFailure(UUID runId, NormalizationFailure reason, String errorType) {
            try {
                repository.recordFailure(NormalizationRun.failed(runId, source.sourceId(), requestKey, key,
                        registry.hash(), reason, RecordedInstant.now(clock)));
            } catch (RuntimeException e) {
                return report(NormalizationOutcome.UNRECORDED, reason, null, e.getClass().getSimpleName());
            }
            return report(NormalizationOutcome.FAILED, reason, null, errorType);
        }

        private NormalizationReport report(NormalizationOutcome outcome, NormalizationFailure failure,
                NormalizedDocument document, String errorType) {
            return new NormalizationReport(source.sourceId(), requestKey, key.contentHash(), key.parserId(),
                    key.parserVersion(), outcome, failure, document == null ? 0 : document.units().size(),
                    document == null ? Map.of() : document.countsByKind(),
                    Duration.between(started, clock.instant()), errorType);
        }
    }
}
```

- [ ] **Step 6: Run the service tests to verify they pass**

Run: the Step 3 command.
Expected: 11 tests PASS.

- [ ] **Step 7: Write the failing GCS streaming test**

In `GcsRawArtifactStoreIT`, add `"ING-14"` to the class `@Implements` list, add the imports `java.io.InputStream`, `java.util.Optional` and `io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException` if missing, and add:

```java
    @Test
    @Tag("ING-14")
    void ING14_openStreamsAStoredObjectAndAMissingObjectIsEmpty() throws Exception {
        GcsRawArtifactStore store = new GcsRawArtifactStore(storage, BUCKET);
        byte[] content = "x".repeat(3 * 1024 * 1024).getBytes(StandardCharsets.UTF_8);
        storage.create(BlobInfo.newBuilder(BlobId.of(BUCKET, "probe/open")).build(), content);

        Optional<InputStream> opened = store.open("probe/open");

        assertThat(opened).isPresent();
        try (InputStream in = opened.get()) {
            assertThat(in).isNotInstanceOf(java.io.ByteArrayInputStream.class);
            assertThat(in.readAllBytes()).isEqualTo(content);
        }
        assertThat(store.open("probe/absent")).isEmpty();
    }
```

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters verify -am -Dit.test=GcsRawArtifactStoreIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL on `isNotInstanceOf(ByteArrayInputStream.class)` (the default reads the whole object).

- [ ] **Step 8: Override `open` in `GcsRawArtifactStore`**

Add the imports `com.google.cloud.storage.Blob` and `java.nio.channels.Channels`, add `"ING-14"` to the class `@Implements`, and after `read`:

```java
    /** Streams the object in chunks; the whole artifact is never held in memory (ING-14). */
    @Override
    public Optional<InputStream> open(String objectName) throws ArtifactStoreException {
        try {
            Blob blob = storage.get(BlobId.of(bucket, objectName));
            if (blob == null) {
                return Optional.empty();
            }
            // Pinned to the generation just looked up, so the stream cannot mix two objects.
            return Optional.of(Channels.newInputStream(storage.reader(blob.getBlobId())));
        } catch (StorageException e) {
            throw new ArtifactStoreException("cannot open " + objectName + ": HTTP " + e.getCode(), e);
        }
    }
```

A read error after `open` returns surfaces as an `IOException` from the stream, which both parsers map to `PARSE_ERROR` (Tasks 6 and 7).

Run: the Step 7 command.
Expected: 3 tests PASS.

- [ ] **Step 9: Write the failing `IngestionRun` carry-over tests**

In `IngestionRunTest`, add (no existing test or assertion changes):

```java
    @Test
    @Tag("DEC-ACK")
    void DECACK_aTelemetryFailureNeverMarksARecordedCheckUnrecorded() {
        IngestionRun brokenMeters = new IngestionRun(SourceRegistry.of(List.of(Sources.nist(), Sources.ecfr())),
                new CheckSource(fetcher, new FakeStore(), checks, new FakeMetadata(), CLOCK, Sources.REGISTRY),
                checks, lock, (source, report) -> {
                    throw new IllegalStateException("meter registry broken");
                });

        IngestionRun.Result result = brokenMeters.run(DAY);

        assertThat(result.allRecorded()).isTrue();
        assertThat(result.reports()).hasSize(2);
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_anUnrecordedCheckNamesTheExceptionClassOnly() {
        checks.failRecordsFor = Sources.ecfr().sourceId();

        IngestionRun.Result result = run.run(DAY);

        assertThat(result.failures()).containsExactly(
                new IngestionRun.Unrecorded("ecfr-title45-hipaa/part-164", "IllegalStateException"));
    }
```

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-core test -Dtest=IngestionRunTest`
Expected: compilation FAILS with `cannot find symbol: method failures()`.

- [ ] **Step 10: Change `IngestionRun`**

Replace the `Result` record with:

```java
    /** A check whose outcome could not be recorded; {@code errorType} is a simple class name, never a message. */
    public record Unrecorded(String check, String errorType) {
    }

    public record Result(List<CheckReport> reports, List<Unrecorded> failures, List<SourceId> lockedElsewhere) {
        public Result {
            reports = List.copyOf(reports);
            failures = List.copyOf(failures);
            lockedElsewhere = List.copyOf(lockedElsewhere);
        }

        /** The unrecorded checks as {@code <source>/<request>}. */
        public List<String> unrecorded() {
            return failures.stream().map(Unrecorded::check).toList();
        }

        public boolean allRecorded() {
            return failures.isEmpty();
        }
    }
```

Replace the body of `run` with:

```java
    public Result run(LocalDate scheduledDate) {
        List<CheckReport> reports = new ArrayList<>();
        List<Unrecorded> failures = new ArrayList<>();
        List<SourceId> lockedElsewhere = new ArrayList<>();
        for (SourceDefinition source : registry.enabled()) {
            String current = source.sourceId().value() + "/*";
            try {
                if (due(source, scheduledDate).isEmpty()) {
                    continue;
                }
                Optional<SourceLock.Held> held = lock.tryLock(LockKey.of(source.sourceId(), scheduledDate));
                if (held.isEmpty()) {
                    lockedElsewhere.add(source.sourceId());
                    continue;
                }
                try (SourceLock.Held ignored = held.get()) {
                    // Re-read under the lock: another run may have finished this source in between.
                    for (SourceRequest request : due(source, scheduledDate)) {
                        current = source.sourceId().value() + "/" + request.key();
                        Optional<CheckReport> report;
                        try {
                            report = checkSource.check(source, request, scheduledDate);
                        } catch (RuntimeException e) {
                            // Each request fails alone: only a failure to read or record lands here (DEC-ACK).
                            failures.add(new Unrecorded(current, e.getClass().getSimpleName()));
                            continue;
                        }
                        report.ifPresent(r -> {
                            reports.add(r);
                            observe(source, r);
                        });
                    }
                }
            } catch (RuntimeException e) {
                failures.add(new Unrecorded(current, e.getClass().getSimpleName()));
            }
        }
        return new Result(reports, failures, lockedElsewhere);
    }

    /** The port must not throw; if it does anyway, the check stays recorded and the run's outcome is unchanged. */
    private void observe(SourceDefinition source, CheckReport report) {
        try {
            telemetry.recorded(source, report);
        } catch (RuntimeException e) {
            // Deliberately ignored: metrics never decide whether an outcome was recorded (DEC-ACK).
        }
    }
```

Add `import io.github.mjh5153.comply.ingestion.domain.CheckReport;` if missing (it is already imported).

- [ ] **Step 11: Add `error_type` to the unrecorded log**

In `IngestionRunner.run`, replace the unrecorded loop with:

```java
        for (IngestionRun.Unrecorded failure : result.failures()) {
            LOG.error("source check unrecorded", kv("event", "source_check_unrecorded"),
                    kv("scheduled_date", scheduledDate.toString()), kv("check", failure.check()),
                    kv("error_type", failure.errorType()));
        }
```

`error_type` is already on the log-key allow-list (`purpose-register.yaml`).

- [ ] **Step 12: Run the core and ingestion tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core,comply-ingestion -am verify`
Expected: BUILD SUCCESS. `IngestionRunTest` runs 6 tests and `NormalizationServiceTest` 11; the existing `IngestionJobIT` still passes unchanged.

- [ ] **Step 13: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-core platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStore.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStoreIT.java platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionRunner.java
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add the normalization service and streaming artifact reads, and keep telemetry failures from marking checks unrecorded"
```

---
### Task 9: `comply-observability` and the internal management port

A new runtime-ring library that all three runtimes depend on. It owns the OpenTelemetry tracing bridge, the OTLP exporter, metrics export (OTLP, Prometheus or none), the JSON log format, the meter tag guard and `TenantRefHasher`. Actuator moves off the serving port to `management.server.port`; `/readyz` and `/livez` stay on the serving port for the Cloud Run probes (decision 20). The ingestion job's hand-made `SimpleMeterRegistry` bean goes away: Boot's registry replaces it (decision 16).

How the export switch works (`ObservabilityEnvironment`, an `EnvironmentPostProcessor` that runs right after config data is loaded). It adds one property source, **last** (lowest precedence), that only switches off the backends that were not chosen. Any explicit property, including the ones `@SpringBootTest` sets to keep tests from exporting, still wins.

| `comply.observability.metrics.export` | Sets | Resulting registry |
|---|---|---|
| `prometheus` | `management.otlp.metrics.export.enabled=false` | Prometheus |
| `otlp`, endpoint set | `management.prometheus.metrics.export.enabled=false`, `management.otlp.metrics.export.url=<endpoint>/v1/metrics` | OTLP push |
| `otlp`, no endpoint | Prometheus and OTLP both `false` | in-memory `SimpleMeterRegistry` (nothing leaves the process) |
| `none` or unset | Prometheus and OTLP both `false` | in-memory `SimpleMeterRegistry` |
| anything else | — | `IllegalStateException` at startup |

Tracing: when `OTEL_EXPORTER_OTLP_ENDPOINT` is set (read through the Environment, so a property or a command-line argument works too) it sets `management.otlp.tracing.endpoint=<endpoint>/v1/traces`. Boot creates the OTLP span exporter only when that property is present. An endpoint that is not an absolute `http` or `https` URL fails startup, and the message never echoes the value. Resource attributes: `service.name` = `spring.application.name`, and `service.version` = `build.version` from `META-INF/build-info.properties` (all three runtimes already run the `build-info` goal), else `dev`.

Runtime defaults: the API and the worker use `${COMPLY_METRICS_EXPORT:prometheus}`; the job uses `${COMPLY_METRICS_EXPORT:none}`. Deployed `otlp` is a deployment variable, recorded as a pre-deployment item in Task 11.

**Files:**
- Create: `platform/comply-observability/pom.xml`
- Create (main): `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/ObservabilityEnvironment.java`, `…/observability/ComplyMeterTagGuard.java`, `…/observability/ComplyObservabilityAutoConfiguration.java`
- Create: `platform/comply-observability/src/main/resources/META-INF/spring.factories`, `platform/comply-observability/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Create (test): `platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/ObservabilityEnvironmentTest.java`, `…/ComplyMeterTagGuardTest.java`, `…/ComplyObservabilityContextTest.java`
- Move (`git mv`, package line changed only): `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/observability/TenantRefHasher.java` → `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/TenantRefHasher.java`; `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/observability/TenantRefHasherTest.java` → `platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/TenantRefHasherTest.java`
- Move (`git mv`, unchanged): `platform/comply-adapters/src/main/resources/comply/logback-json.xml` → `platform/comply-observability/src/main/resources/comply/logback-json.xml`
- Modify: `platform/pom.xml` (module, dependencyManagement entry)
- Modify: `platform/comply-adapters/pom.xml` (drop `logstash-logback-encoder`)
- Modify: `platform/comply-api/pom.xml`, `platform/comply-scan-worker/pom.xml`, `platform/comply-ingestion/pom.xml`
- Modify: `platform/comply-api/src/main/resources/application.yaml`, `platform/comply-scan-worker/src/main/resources/application.yaml`, `platform/comply-ingestion/src/main/resources/application.yaml`
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/ObservabilityConfiguration.java:4`, `…/observability/RequestLoggingFilter.java:6` (import only)
- Modify: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionConfiguration.java:26-27,110-113` (remove the `SimpleMeterRegistry` bean)
- Modify (tests, the port only): `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java:58-90`, `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:30-50`, `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/ScanWorkerIT.java:66-80,144`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReactorStructureTest.java:15-22`, `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java`
- Modify (decision 20, text only, no plan or apply): `infra/terraform/modules/cloudrun-service/main.tf:125-137`, `infra/terraform/modules/comply-stack/main.tf:125`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (register: the `OBS-29` row, approved at Gate A, added before any test cites it)

**Interfaces:**
- Consumes: `io.github.mjh5153.comply.Implements` and `io.github.mjh5153.comply.shared.domain.TenantId` (comply-core).
- Produces:
  - Maven artifact `io.github.mjh5153.comply:comply-observability` (compile scope brings actuator, `micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp`, `micrometer-registry-otlp`, `micrometer-registry-prometheus`, `logstash-logback-encoder`).
  - `io.github.mjh5153.comply.observability.TenantRefHasher` (same API as before: `new TenantRefHasher(byte[])`, `fromConfiguredKey(String)`, `refFor(TenantId)`).
  - `ComplyMeterTagGuard.APPROVED_TAG_KEYS` = `source_id`, `outcome`, `status`, `reason`, `kind`, `error`. Any `comply.*` meter with another tag key is denied (never registered). Task 10's meters use only these keys.
  - Constants `ObservabilityEnvironment.EXPORT` (`comply.observability.metrics.export`) and `ObservabilityEnvironment.ENDPOINT` (`OTEL_EXPORTER_OTLP_ENDPOINT`).
  - Every runtime gets an `io.micrometer.tracing.Tracer` (OTel bridge), an `ObservationRegistry` and a `MeterRegistry` from Boot. In the job (`none`), that registry is an in-memory `SimpleMeterRegistry`.
  - The API and the worker serve actuator (`health`, `info`, `prometheus`) only on `management.server.port` (`${COMPLY_MANAGEMENT_PORT:8081}`), and serve `/readyz` and `/livez` on the serving port.

- [ ] **Step 1: Add the OBS-29 register row**

`TraceabilityIT` rule 5 fails the build when a test tag cites an ID the register does not know, so the row comes first. In the umbrella spec register, insert this row right after the `OBS-28` row (the P2b spec §2 approved it at Gate A):

```markdown
| OBS-29 | P2b | (session decision) | 14 | T | PLANNED |
```

Check: `grep -c "^| OBS-29 | P2b | (session decision) | 14 | T | PLANNED |$" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `1`.

The row's meaning lives in the P2b spec §2: "All runtimes emit OpenTelemetry traces and metrics through one shared library; the export backend is configuration." `(session decision)` is the register's marker for a row that no source document quotes, as for `OBS-28`.

- [ ] **Step 1a: Make the module list test fail**

In `ReactorStructureTest.java`, add `"comply-observability"` to `APPROVED_MODULES` right after `"comply-adapters"`; this matches the pom module order. The list becomes:

```java
    private static final List<String> APPROVED_MODULES = List.of(
            "comply-core",
            "comply-adapters",
            "comply-observability",
            "comply-api",
            "comply-ingestion",
            "comply-scan-worker",
            "comply-traceability-check");
```

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ReactorStructureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL, the actual module list is missing `comply-observability`.

- [ ] **Step 2: Create the module and move the shared pieces**

Root `platform/pom.xml`. Add the module after `comply-adapters`:

```xml
        <module>comply-adapters</module>
        <module>comply-observability</module>
```

Add this to `dependencyManagement`, right after the `comply-adapters` test-jar entry:

```xml
            <dependency>
                <groupId>io.github.mjh5153.comply</groupId>
                <artifactId>comply-observability</artifactId>
                <version>${project.version}</version>
            </dependency>
```

`platform/comply-observability/pom.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>io.github.mjh5153.comply</groupId>
        <artifactId>comply-platform</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </parent>
    <artifactId>comply-observability</artifactId>
    <name>comply-observability</name>

    <!-- implements: OBS-29, OBS-01 -->
    <!-- Runtime ring: tracing, metrics export, log format and tenant references shared by the API, worker and job. -->
    <dependencies>
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-core</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-actuator</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-tracing-bridge-otel</artifactId>
        </dependency>
        <dependency>
            <groupId>io.opentelemetry</groupId>
            <artifactId>opentelemetry-exporter-otlp</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-registry-otlp</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-registry-prometheus</artifactId>
        </dependency>
        <dependency>
            <groupId>net.logstash.logback</groupId>
            <artifactId>logstash-logback-encoder</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>
</project>
```

Move the files. Use literal paths and run from the worktree root:

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan mv platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/observability/TenantRefHasher.java platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/TenantRefHasher.java
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan mv platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/observability/TenantRefHasherTest.java platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/TenantRefHasherTest.java
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan mv platform/comply-adapters/src/main/resources/comply/logback-json.xml platform/comply-observability/src/main/resources/comply/logback-json.xml
```

`git mv` needs the target directories to exist. Create them first with the Write tool, for example by writing the new `ObservabilityEnvironment.java` from Step 5 into the main package, or with `mkdir -p` on the three literal directories.

In both moved Java files, change only the first line to `package io.github.mjh5153.comply.observability;`. Nothing else in them changes, including the FR-12 test.

Update the two API imports, `ObservabilityConfiguration.java:4` and `RequestLoggingFilter.java:6`:

```java
import io.github.mjh5153.comply.observability.TenantRefHasher;
```

`platform/comply-adapters/pom.xml`: delete the `logstash-logback-encoder` dependency (lines 82-85). Nothing in adapters uses it once `logback-json.xml` has moved; `grep -rln "net.logstash" platform/comply-adapters/src` prints nothing.

`platform/comply-core/pom.xml` needs no change: Task 2 already bans `comply-observability` in its enforcer `excludes`.

Runtime poms:

- `platform/comply-api/pom.xml` and `platform/comply-scan-worker/pom.xml`: remove the `spring-boot-starter-actuator`, `micrometer-registry-prometheus` and `micrometer-tracing-bridge-otel` dependencies, and add this right after the `comply-adapters` compile dependency:

```xml
        <dependency>
            <groupId>io.github.mjh5153.comply</groupId>
            <artifactId>comply-observability</artifactId>
        </dependency>
```

- `platform/comply-ingestion/pom.xml`: add the same dependency after `comply-adapters`, and keep `micrometer-core`. `IngestionRunner`'s `kv` import now comes from `logstash-logback-encoder` through `comply-observability`.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='ReactorStructureTest,TenantRefHasherTest,LoggingConfigurationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS. `LoggingConfigurationTest` loads `comply/logback-json.xml` from the classpath, so it passes unchanged from its new module.

- [ ] **Step 3: Make the architecture rules fail on the new package**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL in `ARCH04_coreIsOrganizedByBoundedContextAndLayer`, because `io.github.mjh5153.comply.observability.TenantRefHasher` is outside the core packages and outside `..domain..`/`..application..`.

- [ ] **Step 4: Carve out the observability ring (decision 20)**

In `ArchitectureTest.java`, add the constant next to `ADAPTERS`, `RUNTIMES` and `TOOLING`:

```java
    static final String OBSERVABILITY = ROOT + ".observability..";
```

In `ARCH01_ARCH05_ARCH06_TEST11_AC13_coreHasNoFrameworkPersistenceOrAdapterDependencies`, ban it for core:

```java
                        "com.fasterxml..", ADAPTERS, RUNTIMES, TOOLING, OBSERVABILITY)
```

In `ARCH04_coreIsOrganizedByBoundedContextAndLayer`, exclude it like the other rings:

```java
                .and().resideOutsideOfPackages(ADAPTERS, RUNTIMES, TOOLING, OBSERVABILITY)
```

In `ARCH02_portsAreInterfacesAndAdaptersNeverReachIntoRuntimes`, add this before the slice rule:

```java
        noClasses().that().resideInAPackage(OBSERVABILITY)
                .should().dependOnClassesThat().resideInAnyPackage(ADAPTERS, RUNTIMES)
                .check(classes);
```

Every existing assertion stays. The edit adds one ban, one new rule and one excluded package; `P2b-gate.md` records the exclusion as decision 20. The new rule cannot pass vacuously, because the existing `failOnEmptyShould` setting (TEST-11) fails any rule that matches no class.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 5: Write the failing environment and tag-guard tests**

`platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/ObservabilityEnvironmentTest.java`:

```java
package io.github.mjh5153.comply.observability;

import static io.github.mjh5153.comply.observability.ObservabilityEnvironment.ENDPOINT;
import static io.github.mjh5153.comply.observability.ObservabilityEnvironment.EXPORT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

class ObservabilityEnvironmentTest {

    static final String PROMETHEUS = "management.prometheus.metrics.export.enabled";
    static final String OTLP_METRICS = "management.otlp.metrics.export.enabled";
    static final String OTLP_METRICS_URL = "management.otlp.metrics.export.url";
    static final String OTLP_TRACES = "management.otlp.tracing.endpoint";
    static final String SERVICE_NAME = "management.opentelemetry.resource-attributes[service.name]";
    static final String SERVICE_VERSION = "management.opentelemetry.resource-attributes[service.version]";

    /** Only the given properties: the real process environment (which may set the endpoint) is left out. */
    static ConfigurableEnvironment environment(Map<String, Object> properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("test", properties));
        return environment;
    }

    static ConfigurableEnvironment processed(Map<String, Object> properties) {
        ConfigurableEnvironment environment = environment(properties);
        new ObservabilityEnvironment().postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }

    /** OBS-29: one switch picks the metrics backend; every other backend is off, and an unknown value stops startup. */
    @Test
    @Tag("OBS-29")
    void OBS29_theExportChoiceSwitchesOffEveryOtherBackendAndAnUnknownChoiceFailsStartup() {
        ConfigurableEnvironment prometheus = processed(Map.of(EXPORT, "prometheus"));
        assertThat(prometheus.getProperty(OTLP_METRICS)).isEqualTo("false");
        assertThat(prometheus.getProperty(PROMETHEUS)).isNull();

        ConfigurableEnvironment otlp = processed(Map.of(EXPORT, "otlp", ENDPOINT, "http://collector:4318/"));
        assertThat(otlp.getProperty(PROMETHEUS)).isEqualTo("false");
        assertThat(otlp.getProperty(OTLP_METRICS)).isNull();
        assertThat(otlp.getProperty(OTLP_METRICS_URL)).isEqualTo("http://collector:4318/v1/metrics");

        for (ConfigurableEnvironment none : new ConfigurableEnvironment[] {
                processed(Map.of(EXPORT, "none")), processed(Map.of())}) {
            assertThat(none.getProperty(PROMETHEUS)).isEqualTo("false");
            assertThat(none.getProperty(OTLP_METRICS)).isEqualTo("false");
        }

        assertThatThrownBy(() -> processed(Map.of(EXPORT, "statsd")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(EXPORT);
    }

    /**
     * OBS-29: spans and metrics leave the process only when an OTLP endpoint is set; a bad endpoint stops startup
     * without echoing it; the switch is a default, so an explicit property (as tests set) still wins.
     */
    @Test
    @Tag("OBS-29")
    void OBS29_nothingIsExportedWithoutAnEndpointAndExplicitPropertiesStillWin() {
        ConfigurableEnvironment noEndpoint = processed(Map.of(EXPORT, "otlp"));
        assertThat(noEndpoint.getProperty(OTLP_TRACES)).isNull();
        assertThat(noEndpoint.getProperty(OTLP_METRICS)).isEqualTo("false");
        assertThat(noEndpoint.getProperty(PROMETHEUS)).isEqualTo("false");

        ConfigurableEnvironment blank = processed(Map.of(EXPORT, "otlp", ENDPOINT, " "));
        assertThat(blank.getProperty(OTLP_TRACES)).isNull();

        ConfigurableEnvironment traces = processed(Map.of(EXPORT, "none", ENDPOINT, "https://collector.internal"));
        assertThat(traces.getProperty(OTLP_TRACES)).isEqualTo("https://collector.internal/v1/traces");
        assertThat(traces.getProperty(OTLP_METRICS)).isEqualTo("false");

        ConfigurableEnvironment explicit = processed(Map.of(EXPORT, "none", PROMETHEUS, "true"));
        assertThat(explicit.getProperty(PROMETHEUS)).isEqualTo("true");

        assertThatThrownBy(() -> processed(Map.of(ENDPOINT, "file:///SECRET-PATH-5c1e")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(ENDPOINT)
                .hasMessageNotContaining("SECRET-PATH-5c1e");
        assertThatThrownBy(() -> processed(Map.of(ENDPOINT, "http://[bad SECRET-HOST-77d2")))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("SECRET-HOST-77d2");
    }

    /** OBS-29: every span and metric names its service and the build that produced it. */
    @Test
    @Tag("OBS-29")
    void OBS29_resourceAttributesNameTheServiceAndItsBuildVersion(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("META-INF"));
        Files.writeString(dir.resolve("META-INF/build-info.properties"), "build.version=1.2.3\n");

        try (URLClassLoader built = new URLClassLoader(new URL[] {dir.toUri().toURL()}, null);
                URLClassLoader unbuilt = new URLClassLoader(new URL[0], null)) {
            ConfigurableEnvironment withBuild = processedWith(built);
            ConfigurableEnvironment withoutBuild = processedWith(unbuilt);

            assertThat(withBuild.getProperty(SERVICE_NAME)).isEqualTo("comply-ingestion");
            assertThat(withBuild.getProperty(SERVICE_VERSION)).isEqualTo("1.2.3");
            assertThat(withoutBuild.getProperty(SERVICE_VERSION)).isEqualTo("dev");
        }
    }

    private static ConfigurableEnvironment processedWith(ClassLoader loader) {
        SpringApplication application = new SpringApplication();
        application.setResourceLoader(new DefaultResourceLoader(loader));
        ConfigurableEnvironment environment = environment(Map.of("spring.application.name", "comply-ingestion"));
        new ObservabilityEnvironment().postProcessEnvironment(environment, application);
        return environment;
    }
}
```

`platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/ComplyMeterTagGuardTest.java`:

```java
package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ComplyMeterTagGuardTest {

    /** OBS-29, decision 21: a comply meter tagged with anything but the approved low-cardinality keys never exists. */
    @Test
    @Tag("OBS-29")
    void OBS29_aComplyMeterWithAnUnapprovedTagKeyIsNeverRegistered() {
        MeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(new ComplyMeterTagGuard());

        registry.counter("comply.normalization.runs", "source_id", "nist", "status", "succeeded", "reason", "none")
                .increment();
        registry.counter("comply.normalization.runs", "source_id", "nist", "artifact_hash", "sha256:ab12").increment();
        registry.counter("comply.normalization.units", "source_id", "nist", "kind", "CONTROL", "error", "none")
                .increment();
        registry.counter("http.server.requests", "uri", "/v1/me").increment();

        assertThat(registry.get("comply.normalization.runs")
                .tags("source_id", "nist", "status", "succeeded", "reason", "none").counter().count()).isEqualTo(1.0);
        assertThat(registry.find("comply.normalization.runs").tagKeys("artifact_hash").meters()).isEmpty();
        assertThat(registry.get("comply.normalization.units").tag("kind", "CONTROL").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("http.server.requests").counter().count())
                .as("only comply.* meters are guarded").isEqualTo(1.0);
    }
}
```

`platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/ComplyObservabilityContextTest.java`:

```java
package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class ComplyObservabilityContextTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Minimal {}

    /** Command-line arguments outrank the real process environment, so a developer's own endpoint cannot leak in. */
    static ConfigurableApplicationContext run(String export, String endpoint) {
        return new SpringApplicationBuilder(Minimal.class).web(WebApplicationType.NONE)
                .run("--spring.application.name=comply-observability-test",
                        "--" + ObservabilityEnvironment.EXPORT + "=" + export,
                        "--" + ObservabilityEnvironment.ENDPOINT + "=" + endpoint);
    }

    /**
     * OBS-29: any runtime that depends on the library traces through OpenTelemetry, guards its comply meters, keeps
     * metrics in memory and creates no OTLP exporter while no endpoint is set; with an endpoint, spans get one.
     */
    @Test
    @Tag("OBS-29")
    void OBS29_theLibraryTracesWithOpenTelemetryAndCreatesAnExporterOnlyForAnEndpoint() {
        try (ConfigurableApplicationContext context = run("otlp", "")) {
            assertThat(context.getBean(Tracer.class)).isInstanceOf(OtelTracer.class);
            assertThat(context.getBeansOfType(ComplyMeterTagGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).isEmpty();
            assertThat(context.getBeansOfType(OtlpMeterRegistry.class)).isEmpty();
            assertThat(context.getBean(MeterRegistry.class)).isInstanceOf(SimpleMeterRegistry.class);
        }
        try (ConfigurableApplicationContext context = run("none", "http://localhost:4318")) {
            assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).hasSize(1);
            assertThat(context.getBeansOfType(OtlpMeterRegistry.class)).isEmpty();
        }
    }
}
```

The second context records no spans and its metrics stay in memory, so closing it sends nothing (the test JVM resolves only `localhost` in any case).

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-observability -am test -Dtest='ObservabilityEnvironmentTest,ComplyMeterTagGuardTest,ComplyObservabilityContextTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation FAILS, because `ObservabilityEnvironment` and `ComplyMeterTagGuard` do not exist yet.

- [ ] **Step 6: Implement the environment post-processor, the guard and the auto-configuration**

`platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/ObservabilityEnvironment.java`:

```java
package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Turns comply.observability.metrics.export and OTEL_EXPORTER_OTLP_ENDPOINT into Boot's management properties
 * (OBS-29). The source is added last, so it only switches off what was not chosen: every explicit property wins.
 */
@Implements({"OBS-29"})
public final class ObservabilityEnvironment implements EnvironmentPostProcessor, Ordered {

    public static final String EXPORT = "comply.observability.metrics.export";
    public static final String ENDPOINT = "OTEL_EXPORTER_OTLP_ENDPOINT";
    static final String SOURCE = "comply-observability";
    static final String BUILD_INFO = "META-INF/build-info.properties";
    private static final String ATTRIBUTES = "management.opentelemetry.resource-attributes";

    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String export = environment.getProperty(EXPORT, "none").strip().toLowerCase(Locale.ROOT);
        String endpoint = endpoint(environment.getProperty(ENDPOINT));
        Map<String, Object> defaults = new LinkedHashMap<>();

        if (export.equals("prometheus")) {
            defaults.put("management.otlp.metrics.export.enabled", "false");
        } else if (export.equals("otlp") && endpoint != null) {
            defaults.put("management.prometheus.metrics.export.enabled", "false");
            defaults.put("management.otlp.metrics.export.url", endpoint + "/v1/metrics");
        } else if (export.equals("otlp") || export.equals("none")) {
            defaults.put("management.prometheus.metrics.export.enabled", "false");
            defaults.put("management.otlp.metrics.export.enabled", "false");
        } else {
            throw new IllegalStateException(EXPORT + " must be one of otlp, prometheus or none");
        }
        if (endpoint != null) {
            defaults.put("management.otlp.tracing.endpoint", endpoint + "/v1/traces");
        }

        String name = environment.getProperty("spring.application.name");
        if (name != null) {
            defaults.put(ATTRIBUTES + "[service.name]", name);
        }
        defaults.put(ATTRIBUTES + "[service.version]", serviceVersion(application.getClassLoader()));

        environment.getPropertySources().addLast(new MapPropertySource(SOURCE, defaults));
    }

    /** Null when unset or blank. The value is never put in a message: it may carry credentials. */
    static String endpoint(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(ENDPOINT + " is not a valid URL");
        }
        boolean web = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
        if (!web || uri.getHost() == null) {
            throw new IllegalStateException(ENDPOINT + " must be an absolute http or https URL");
        }
        return trimmed;
    }

    static String serviceVersion(ClassLoader loader) {
        try (InputStream in = loader == null ? null : loader.getResourceAsStream(BUILD_INFO)) {
            if (in == null) {
                return "dev";
            }
            Properties build = new Properties();
            build.load(in);
            return build.getProperty("build.version", "dev");
        } catch (IOException e) {
            return "dev";
        }
    }
}
```

`platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/ComplyMeterTagGuard.java`:

```java
package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.config.MeterFilterReply;
import java.util.Set;

/** Denies any comply.* meter tagged with a key outside the approved low-cardinality set (OBS-29, decision 21). */
@Implements({"OBS-29"})
public final class ComplyMeterTagGuard implements MeterFilter {

    static final Set<String> APPROVED_TAG_KEYS = Set.of("source_id", "outcome", "status", "reason", "kind", "error");

    @Override
    public MeterFilterReply accept(Meter.Id id) {
        if (!id.getName().startsWith("comply.")) {
            return MeterFilterReply.NEUTRAL;
        }
        for (Tag tag : id.getTagsAsIterable()) {
            if (!APPROVED_TAG_KEYS.contains(tag.getKey())) {
                return MeterFilterReply.DENY;
            }
        }
        return MeterFilterReply.NEUTRAL;
    }
}
```

`platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/ComplyObservabilityAutoConfiguration.java`:

```java
package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Boot applies every MeterFilter bean to every MeterRegistry before any meter is registered. */
@AutoConfiguration
@Implements({"OBS-29"})
public class ComplyObservabilityAutoConfiguration {

    @Bean
    ComplyMeterTagGuard complyMeterTagGuard() {
        return new ComplyMeterTagGuard();
    }
}
```

`platform/comply-observability/src/main/resources/META-INF/spring.factories`:

```properties
org.springframework.boot.env.EnvironmentPostProcessor=io.github.mjh5153.comply.observability.ObservabilityEnvironment
```

`platform/comply-observability/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`:

```text
io.github.mjh5153.comply.observability.ComplyObservabilityAutoConfiguration
```

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-observability -am test -Dtest='ObservabilityEnvironmentTest,ComplyMeterTagGuardTest,ComplyObservabilityContextTest,TenantRefHasherTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (6 tests).

- [ ] **Step 7: Make the TF-07 tests call the management port and fail**

These edits change only the port the tests call and add assertions. No assertion is removed.

`ApiRuntimeIT.java`: add the imports `org.springframework.boot.test.web.server.LocalManagementPort` and `org.springframework.boot.test.web.server.LocalServerPort`, then these fields and helper next to `http`:

```java
    @LocalManagementPort
    int managementPort;

    @LocalServerPort
    int serverPort;

    /** Actuator listens only on the internal management port (TF-07, decision 20). */
    private String management(String path) {
        return "http://localhost:" + managementPort + path;
    }
```

Replace the TF-07 test and its helper with:

```java
    @Test
    @Tag("TF-07")
    void TF07_healthAndPrometheusEndpointsAreExposed() {
        ResponseEntity<String> health = http.getForEntity(management("/actuator/health"), String.class);
        ResponseEntity<String> metrics = http.getForEntity(management("/actuator/prometheus"), String.class);

        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"UP\"");
        assertThat(metrics.getStatusCode().value()).isEqualTo(200);
        assertThat(metrics.getBody()).contains("hikaricp_connections_max");
        assertNothingBeyondHealthInfoAndPrometheusIsExposedAndHealthShowsNoDetails();
        assertActuatorIsOffTheServingPortAndOnlyTheProbesRemain();
    }

    // Helper, not a test: no register ID covers "expose nothing beyond health, info and prometheus" (TF-07 only
    // requires health/metrics to be exposed) and the traceability rules reject untagged tests. It runs from the
    // TF-07 test as the closest honest home: it pins what the health endpoint reveals and the surrounding exposure set.
    private void assertNothingBeyondHealthInfoAndPrometheusIsExposedAndHealthShowsNoDetails() {
        for (String path : new String[] {"env", "beans", "configprops", "heapdump", "threaddump", "loggers", "mappings"}) {
            assertThat(http.getForEntity(management("/actuator/" + path), String.class).getStatusCode().value())
                    .as("/actuator/%s", path).isEqualTo(404);
        }

        String health = http.getForEntity(management("/actuator/health"), String.class).getBody();

        assertThat(health).doesNotContain("components").doesNotContain("details");
    }

    // Helper, not a test (same reason): Cloud Run routes only the serving port, which keeps just the two probes.
    private void assertActuatorIsOffTheServingPortAndOnlyTheProbesRemain() {
        assertThat(managementPort).isPositive().isNotEqualTo(serverPort);
        for (String path : new String[] {"health", "info", "prometheus"}) {
            assertThat(http.getForEntity("/actuator/" + path, String.class).getStatusCode().value())
                    .as("serving port /actuator/%s", path).isEqualTo(404);
        }
        for (String probe : new String[] {"/readyz", "/livez"}) {
            ResponseEntity<String> response = http.getForEntity(probe, String.class);
            assertThat(response.getStatusCode().value()).as(probe).isEqualTo(200);
            assertThat(response.getBody()).as(probe).isEqualTo("{\"status\":\"UP\"}");
        }
    }
```

In `ARCH22_infoBindsBuildAndSchemaVersionsAndMigrationsUseSeparateCredentials`, change only the URL: `http.getForObject(management("/actuator/info"), Map.class)`.

`ApiInfoIT.java`: add the import `org.springframework.boot.test.web.server.LocalManagementPort` and the field

```java
    @LocalManagementPort
    int managementPort;
```

and change the loop's call to `http.getForObject("http://localhost:" + managementPort + "/actuator/info", Map.class)`.

`ScanWorkerIT.java`: add the import `org.springframework.boot.test.web.server.LocalManagementPort` and `org.springframework.boot.test.web.server.LocalServerPort`, the same `managementPort`/`serverPort` fields and `management(String)` helper as `ApiRuntimeIT`, and replace the TF-07 test with:

```java
    @Test
    @Tag("TF-07")
    void TF07_scanWorkerExposesHealthWithoutDetailsAndPrometheusAndNothingElse() {
        ResponseEntity<String> health = http.getForEntity(management("/actuator/health"), String.class);
        ResponseEntity<String> metrics = http.getForEntity(management("/actuator/prometheus"), String.class);

        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"UP\"").doesNotContain("components").doesNotContain("details");
        assertThat(metrics.getStatusCode().value()).isEqualTo(200);
        assertThat(metrics.getBody()).contains("hikaricp_connections_max");
        for (String path : new String[] {"env", "beans", "configprops", "heapdump"}) {
            assertThat(http.getForEntity(management("/actuator/" + path), String.class).getStatusCode().value())
                    .as("/actuator/%s", path).isEqualTo(404);
        }
        assertThat(managementPort).isPositive().isNotEqualTo(serverPort);
        for (String path : new String[] {"health", "info", "prometheus"}) {
            assertThat(http.getForEntity("/actuator/" + path, String.class).getStatusCode().value())
                    .as("serving port /actuator/%s", path).isEqualTo(404);
        }
        for (String probe : new String[] {"/readyz", "/livez"}) {
            ResponseEntity<String> response = http.getForEntity(probe, String.class);
            assertThat(response.getStatusCode().value()).as(probe).isEqualTo(200);
            assertThat(response.getBody()).as(probe).isEqualTo("{\"status\":\"UP\"}");
        }
    }
```

In `OBS01_TF11_everyWorkerLogLineIsJsonOnStdoutNamingItsServiceAndTracingIsOpenTelemetry`, change only line 144's URL to `management("/actuator/health")`. The `LEAKPATH` call on line 145 stays on the serving port.

`ObservabilityIT` is unchanged: its raw-socket checks call the serving port, and `/v1/me/../../actuator/health` must still be 404 there.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api,comply-scan-worker -am verify -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='ApiRuntimeIT,ApiInfoIT,ScanWorkerIT' -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: FAIL. Context startup fails, because `@LocalManagementPort` cannot resolve while management shares the serving port.

- [ ] **Step 8: Move actuator to the management port and set the export defaults**

`platform/comply-api/src/main/resources/application.yaml`. Add `OBS-29` to the first-line `# implements:` comment. Add `observability` under the existing `comply:` key:

```yaml
comply:
  http:
    max-body-bytes: 65536
  tenant-ref-key: ${COMPLY_TENANT_REF_KEY}
  observability:
    metrics:
      # OBS-29: otlp | prometheus | none. Deployed services set COMPLY_METRICS_EXPORT=otlp.
      export: ${COMPLY_METRICS_EXPORT:prometheus}
```

Give `management` a `server` block and extend the probes. The rest of the block is unchanged:

```yaml
management:
  server:
    # TF-07: actuator listens on an internal port that Cloud Run does not route; the probes stay on the serving port.
    port: ${COMPLY_MANAGEMENT_PORT:8081}
  endpoints:
    web:
      exposure:
        include: health,prometheus,info
  endpoint:
    health:
      probes:
        enabled: true
        # /readyz and /livez on the serving port, for the Cloud Run startup and liveness probes.
        add-additional-paths: true
```

`platform/comply-scan-worker/src/main/resources/application.yaml`: add `OBS-29` to the first-line comment, the same `management.server` block, and `add-additional-paths: true` under `probes`. Then add a top-level `comply:` block, since the worker has none:

```yaml
comply:
  observability:
    metrics:
      # OBS-29: otlp | prometheus | none. Deployed services set COMPLY_METRICS_EXPORT=otlp.
      export: ${COMPLY_METRICS_EXPORT:prometheus}
```

`platform/comply-ingestion/src/main/resources/application.yaml`: add `OBS-29` to the first-line comment and this under `comply:`:

```yaml
  observability:
    metrics:
      # OBS-29: the job keeps metrics in memory unless COMPLY_METRICS_EXPORT=otlp and an OTLP endpoint are set.
      export: ${COMPLY_METRICS_EXPORT:none}
```

`IngestionConfiguration.java`: delete the `meterRegistry()` bean (lines 110-113) and the now-unused `SimpleMeterRegistry` import. `ingestionTelemetry(MeterRegistry)` keeps its parameter and now receives Boot's registry.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api,comply-scan-worker -am verify -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='ApiRuntimeIT,ApiInfoIT,ScanWorkerIT,ObservabilityIT' -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: PASS.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -am verify -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=IngestionJobIT -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: PASS. `OBS04_OBS05_OBS06_checksAndFetchesAreMeasuredPerSource` now reads Boot's in-memory registry, and every P2a meter's tags are on the guard's approved list.

- [ ] **Step 9: Point the Cloud Run probes at the serving-port paths (decision 20)**

This is a text edit only: no `terraform plan`, no `apply`, no `fmt` against a backend.

In `infra/terraform/modules/cloudrun-service/main.tf`, change the two probe paths:

```hcl
      startup_probe {
        period_seconds    = 5
        failure_threshold = 24
        http_get {
          path = "/readyz"
        }
      }

      liveness_probe {
        http_get {
          path = "/livez"
        }
      }
```

In `infra/terraform/modules/comply-stack/main.tf:125`, replace the comment line `# /actuator/prometheus and /actuator/info are unauthenticated in the app on the serving port; not redesigned here.` with:

```hcl
# Actuator (health, info, prometheus) listens on the internal management port (COMPLY_MANAGEMENT_PORT, default 8081),
# which Cloud Run does not route; the startup and liveness probes use /readyz and /livez on the serving port.
```

If the human rejects this part of decision 20 at Gate B, skip this step. Task 11 then records the probe paths as a pre-deployment item, because without the change the probes would hit 404 on the serving port.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='InfraPolicyTest,RepositoryHygieneTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 10: Run the module, architecture and phase checks**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a`
Expected: BUILD SUCCESS. The enforcer accepts `comply-core`, `ReactorStructureTest` and `ArchitectureTest` pass, and so do all of the API, worker and job tests. `TraceabilityIT` knows `OBS-29` from Step 1 and reports it `open` until Task 10's job tests exist; an open row does not fail a non-gate build.

- [ ] **Step 11: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/pom.xml platform/comply-observability platform/comply-adapters platform/comply-api platform/comply-scan-worker platform/comply-ingestion/pom.xml platform/comply-ingestion/src/main platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ReactorStructureTest.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java infra/terraform/modules/cloudrun-service/main.tf infra/terraform/modules/comply-stack/main.tf docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Add comply-observability: OTel tracing, metrics export switch, meter tag guard, actuator on the management port"
```

Do not stage `infra/terraform/env/dev/.terraform.lock.hcl` or `infra/terraform/env/prod/.terraform.lock.hcl` (the user's uncommitted changes).

### Task 10: Normalization in the ingestion job, its telemetry, and the end-to-end tests

This task runs normalization inside the existing job, right after the source checks (ING-14). It wires the parsers, builders, validator and repository from Tasks 5–8 into `NormalizationService`, and adds `MicrometerNormalizationTelemetry` (span `comply.normalize` plus the OBS-07 meters). It also rewrites `MicrometerIngestionTelemetry` on the Observation API, so each recorded check emits a `comply.source.check` span, and keeps its meters unchanged. The runner then logs one `normalization_result` per artifact and decides the exit code from the checks alone (DEC-ACK).

The job tests now serve the real fixtures from Task 1 instead of the synthetic bodies. Each test appends its own trailing whitespace, which every parser ignores. The appended bytes change the artifact hashes, so each test's first run normalizes from scratch (`SUCCEEDED`) and no test depends on another test's rows. The reuse key is global by content hash, so without this the tests would depend on their run order.

**Files:**
- Create: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/MicrometerNormalizationTelemetry.java`
- Modify: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/MicrometerIngestionTelemetry.java` (Observation API)
- Modify: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionConfiguration.java` (normalization beans)
- Modify: `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionRunner.java` (normalization step and logs)
- Modify: `platform/comply-ingestion/src/main/resources/application.yaml` (sampling 1.0)
- Create (test): `platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/MicrometerNormalizationTelemetryTest.java`, `…/RecordingSpanExporter.java`, `…/FailingNormalizations.java`
- Modify (test): `…/IngestionFixture.java`, `…/IngestionTestBeans.java`, `…/UpstreamStubs.java`, `…/IngestionJobIT.java` (the `@BeforeEach` order, new helpers and new tests; no existing assertion changes)

**Interfaces:**
- Consumes:
  - Task 8:
    - `NormalizationService(SourceRegistry, SourceCheckRepository, RawArtifactStore, SourceLock, List<ArtifactParser>, List<DocumentBuilder>, CanonicalValidator, NormalizationRepository, NormalizationTelemetry, Clock)`;
    - `NormalizationService.Result run()` with `reports()` and `unread()`;
    - `NormalizationService.Unread(SourceId sourceId, String requestKey, String errorType)`.
  - Task 3: `NormalizationReport` (accessors `sourceId`, `requestKey`, `contentHash`, `parserId`, `parserVersion`, `outcome`, `failure`, `unitCount`, `unitsByKind`, `duration`, `errorType`); `NormalizationTelemetry.observe(SourceDefinition, String, Supplier<NormalizationReport>)`; `NormalizationRepository`.
  - Tasks 4, 5, 6, 7: `new NistRecordBuilder()`, `new HipaaRecordBuilder()`, `new NetworkntCanonicalValidator()`, `new JdbcNormalizationRepository(DataSource)`, `new OscalCatalogParser()`, `new EcfrXmlParser()`.
  - Task 1, Task 7: `io.github.mjh5153.comply.adapters.normalize.Fixtures.bytes(String)` and `json(String)`, and the four goldens under `fixtures/normalize/golden/`.
  - Task 9: Boot's `ObservationRegistry`, `MeterRegistry` and OTel `SdkTracerProvider`, with every `SpanExporter` bean wired into Boot's batch span processor. `ComplyMeterTagGuard` approves only the tag keys `source_id`, `outcome`, `status`, `reason`, `kind` and `error`.
- Produces:
  - `MicrometerNormalizationTelemetry(ObservationRegistry, MeterRegistry)`.
  - `MicrometerIngestionTelemetry(ObservationRegistry, MeterRegistry)`.
  - `IngestionRunner(IngestionRun, NormalizationService, Clock)`.
  - Log events `normalization_result`, `normalization_unrecorded` and `normalization_run_failed`, which Task 11's runbook documents.

Telemetry shape (decision 13 keys; `status` and `failure_reason` are lower case on spans and meters, upper case in logs, matching P2a's `outcome`):

| Signal | Name | Keys |
|---|---|---|
| span (low cardinality, also tags on Boot's observation timer) | `comply.normalize` | `source_id`, `status` |
| span (high cardinality, span only) | `comply.normalize` | `request_key`, `artifact_hash`, `parser_id`, `parser_version`, `failure_reason`, `unit_count`, `error_type` (only when set) |
| counter | `comply.normalization.runs` | `source_id`, `status`, `reason` (`none` when not failed) |
| counter | `comply.normalization.units` | `source_id`, `kind` (lower case), incremented by the unit count |
| timer | `comply.normalization.duration` | `source_id` |
| span | `comply.source.check` | low: `source_id`, `outcome`; high: `request_key` |

Every meter tag key is in the guard's approved set. Every other key goes in as high cardinality, so it reaches the span and never becomes a meter tag. The check span is a point span recorded when the check is recorded: `IngestionTelemetry.recorded` runs after the fact. Wrapping the check would change P2a's core `IngestionRun` (decision 22). Its duration stays the existing `comply.fetch.duration` timer.

- [ ] **Step 1: Write the failing telemetry unit test**

`platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/MicrometerNormalizationTelemetryTest.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.micrometer.common.KeyValue;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class MicrometerNormalizationTelemetryTest {
    static final SourceDefinition NIST = SourceRegistryLoader.fromClasspath().enabled().stream()
            .filter(source -> source.sourceId().value().equals("nist-sp-800-53-r5-oscal")).findFirst().orElseThrow();
    static final ContentHash HASH = ContentHash.of("catalog bytes".getBytes(StandardCharsets.UTF_8));

    final MeterRegistry meters = new SimpleMeterRegistry();
    final List<Observation.Context> stopped = new ArrayList<>();
    final ObservationRegistry observations = ObservationRegistry.create();

    MicrometerNormalizationTelemetryTest() {
        observations.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStop(Observation.Context context) {
                stopped.add(context);
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
    }

    static NormalizationReport report(NormalizationOutcome outcome, NormalizationFailure failure, int units,
            String errorType) {
        return new NormalizationReport(NIST.sourceId(), "catalog", HASH, ParserId.OSCAL_CATALOG_JSON,
                ParserId.OSCAL_CATALOG_JSON.currentVersion(), outcome, failure, units,
                units == 0 ? Map.of() : Map.of(UnitKind.CONTROL, units - 1, UnitKind.PART, 1),
                Duration.ofMillis(40), errorType);
    }

    static Map<String, String> keyValues(Observation.Context context) {
        return StreamSupport.stream(context.getAllKeyValues().spliterator(), false)
                .collect(Collectors.toMap(KeyValue::getKey, KeyValue::getValue));
    }

    @Test
    @Tag("OBS-07")
    void OBS07_aNormalizedArtifactGetsOneObservationAndItsMetersFromAllowListedKeysOnly() {
        AtomicInteger calls = new AtomicInteger();
        NormalizationReport expected = report(NormalizationOutcome.SUCCEEDED, null, 5, null);

        NormalizationReport actual = new MicrometerNormalizationTelemetry(observations, meters)
                .observe(NIST, "catalog", () -> {
                    calls.incrementAndGet();
                    return expected;
                });

        assertThat(actual).isSameAs(expected);
        assertThat(calls).hasValue(1);
        assertThat(stopped).singleElement().satisfies(context -> {
            assertThat(context.getName()).isEqualTo("comply.normalize");
            assertThat(keyValues(context)).containsOnly(
                    Map.entry("source_id", "nist-sp-800-53-r5-oscal"), Map.entry("status", "succeeded"),
                    Map.entry("request_key", "catalog"), Map.entry("artifact_hash", HASH.value().substring(0, 19)),
                    Map.entry("parser_id", "oscal-catalog-json"), Map.entry("parser_version", "1"),
                    Map.entry("failure_reason", "none"), Map.entry("unit_count", "5"));
            assertThat(context.getLowCardinalityKeyValues().stream().map(KeyValue::getKey))
                    .containsExactlyInAnyOrder("source_id", "status");
        });
        assertThat(meters.get("comply.normalization.runs")
                .tags("source_id", "nist-sp-800-53-r5-oscal", "status", "succeeded", "reason", "none")
                .counter().count()).isEqualTo(1.0);
        assertThat(meters.get("comply.normalization.units").tags("source_id", "nist-sp-800-53-r5-oscal",
                "kind", "control").counter().count()).isEqualTo(4.0);
        assertThat(meters.get("comply.normalization.units").tags("source_id", "nist-sp-800-53-r5-oscal",
                "kind", "part").counter().count()).isEqualTo(1.0);
        assertThat(meters.get("comply.normalization.duration").tag("source_id", "nist-sp-800-53-r5-oscal")
                .timer().count()).isEqualTo(1);
    }

    @Test
    @Tag("OBS-07")
    void OBS07_aFailedArtifactCarriesItsReasonAndErrorTypeButNoUnits() {
        new MicrometerNormalizationTelemetry(observations, meters).observe(NIST, "catalog",
                () -> report(NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR, 0,
                        "IllegalStateException"));

        assertThat(keyValues(stopped.get(0))).containsEntry("status", "failed")
                .containsEntry("failure_reason", "internal_error").containsEntry("error_type", "IllegalStateException");
        assertThat(meters.get("comply.normalization.runs").tags("status", "failed", "reason", "internal_error")
                .counter().count()).isEqualTo(1.0);
        assertThat(meters.find("comply.normalization.units").counters()).isEmpty();
    }

    @Test
    @Tag("OBS-07")
    void OBS07_aBrokenTelemetryBackendNeitherFailsNorRepeatsTheWork() {
        ObservationRegistry broken = ObservationRegistry.create();
        broken.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStart(Observation.Context context) {
                throw new IllegalStateException("handler down");
            }

            @Override
            public void onStop(Observation.Context context) {
                throw new IllegalStateException("handler down");
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
        AtomicInteger calls = new AtomicInteger();
        NormalizationReport expected = report(NormalizationOutcome.REUSED, null, 0, null);

        NormalizationReport actual = new MicrometerNormalizationTelemetry(broken, meters).observe(NIST, "catalog",
                () -> {
                    calls.incrementAndGet();
                    return expected;
                });

        assertThat(actual).isSameAs(expected);
        assertThat(calls).hasValue(1);
    }

    @Test
    @Tag("OBS-07")
    void OBS07_anExceptionFromTheWorkIsRethrownAfterOneRunAndEndsTheObservation() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> new MicrometerNormalizationTelemetry(observations, meters).observe(NIST, "catalog",
                () -> {
                    calls.incrementAndGet();
                    throw new IllegalArgumentException("boom");
                })).isInstanceOf(IllegalArgumentException.class);

        assertThat(calls).hasValue(1);
        assertThat(stopped).singleElement()
                .satisfies(context -> assertThat(context.getError()).isInstanceOf(IllegalArgumentException.class));
        assertThat(meters.find("comply.normalization.runs").counters()).isEmpty();
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -am test -Dtest=MicrometerNormalizationTelemetryTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: COMPILATION ERROR, `cannot find symbol: class MicrometerNormalizationTelemetry`.

- [ ] **Step 3: Write `MicrometerNormalizationTelemetry`**

`platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/MicrometerNormalizationTelemetry.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import io.github.mjh5153.comply.normalization.application.port.NormalizationTelemetry;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One {@code comply.normalize} observation and the OBS-07 meters per stored artifact. Meter tags use only the
 * approved low-cardinality keys (decision 21); everything else is a high-cardinality key value, so it reaches the
 * span and never a meter. No value comes from document content (OBS-03). A telemetry failure is logged by type and
 * swallowed: it never fails the artifact or runs the work a second time.
 */
@Implements({"OBS-07", "OBS-29"})
public final class MicrometerNormalizationTelemetry implements NormalizationTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(MicrometerNormalizationTelemetry.class);
    private static final int HASH_PREFIX = "sha256:".length() + 12;
    private final ObservationRegistry observations;
    private final MeterRegistry registry;

    public MicrometerNormalizationTelemetry(ObservationRegistry observations, MeterRegistry registry) {
        this.observations = observations;
        this.registry = registry;
    }

    @Override
    public NormalizationReport observe(SourceDefinition source, String requestKey,
            Supplier<NormalizationReport> work) {
        Observation observation = start(source);
        NormalizationReport report;
        try {
            report = work.get();
        } catch (RuntimeException e) {
            quietly(() -> observation.error(e).stop());
            throw e;
        }
        quietly(() -> record(observation, report));
        return report;
    }

    private Observation start(SourceDefinition source) {
        try {
            return Observation.createNotStarted("comply.normalize", observations)
                    .lowCardinalityKeyValue("source_id", source.sourceId().value()).start();
        } catch (RuntimeException e) {
            failed(e);
            return Observation.NOOP;
        }
    }

    private void record(Observation observation, NormalizationReport report) {
        String sourceId = report.sourceId().value();
        String status = report.outcome().name().toLowerCase(Locale.ROOT);
        String reason = report.failure() == null ? "none" : report.failure().name().toLowerCase(Locale.ROOT);
        observation.lowCardinalityKeyValue("status", status)
                .highCardinalityKeyValue("request_key", report.requestKey())
                .highCardinalityKeyValue("artifact_hash", report.contentHash().value().substring(0, HASH_PREFIX))
                .highCardinalityKeyValue("parser_id", report.parserId().wireName())
                .highCardinalityKeyValue("parser_version", String.valueOf(report.parserVersion().value()))
                .highCardinalityKeyValue("failure_reason", reason)
                .highCardinalityKeyValue("unit_count", String.valueOf(report.unitCount()));
        if (report.errorType() != null) {
            observation.highCardinalityKeyValue("error_type", report.errorType());
        }
        try {
            observation.stop();
        } finally {
            Counter.builder("comply.normalization.runs").tag("source_id", sourceId).tag("status", status)
                    .tag("reason", reason).register(registry).increment();
            for (Map.Entry<UnitKind, Integer> entry : report.unitsByKind().entrySet()) {
                Counter.builder("comply.normalization.units").tag("source_id", sourceId)
                        .tag("kind", entry.getKey().name().toLowerCase(Locale.ROOT)).register(registry)
                        .increment(entry.getValue());
            }
            Timer.builder("comply.normalization.duration").tag("source_id", sourceId).register(registry)
                    .record(report.duration());
        }
    }

    private static void quietly(Runnable telemetry) {
        try {
            telemetry.run();
        } catch (RuntimeException e) {
            failed(e);
        }
    }

    private static void failed(RuntimeException e) {
        LOG.warn("normalization telemetry failed", kv("event", "normalization_telemetry_failed"),
                kv("error_type", e.getClass().getSimpleName()));
    }
}
```

The `finally` records the meters even when a span handler fails in `stop()`. The test with a broken handler shows that the work still runs exactly once.

- [ ] **Step 4: Run the unit test to verify it passes**

Run: the Step 2 command.
Expected: 4 tests PASS.

- [ ] **Step 5: Rewrite `MicrometerIngestionTelemetry` on the Observation API**

Replace the class body's constructor and the start of `recorded` in `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/MicrometerIngestionTelemetry.java`. The meter calls stay exactly as they are.

```java
@Implements({"OBS-04", "OBS-05", "OBS-06", "OBS-29"})
public final class MicrometerIngestionTelemetry implements IngestionTelemetry {
    private final ObservationRegistry observations;
    private final MeterRegistry registry;
    private final ConcurrentMap<SourceId, AtomicLong> lastSuccess = new ConcurrentHashMap<>();

    public MicrometerIngestionTelemetry(ObservationRegistry observations, MeterRegistry registry) {
        this.observations = observations;
        this.registry = registry;
    }

    @Override
    public void recorded(SourceDefinition source, CheckReport report) {
        String id = source.sourceId().value();
        SourceCheck check = report.check();
        FetchStats stats = report.stats();
        String outcome = check.outcome().name().toLowerCase(Locale.ROOT);
        // A point span when the outcome is recorded (decision 22): the check's duration is comply.fetch.duration.
        Observation.createNotStarted("comply.source.check", observations).lowCardinalityKeyValue("source_id", id)
                .lowCardinalityKeyValue("outcome", outcome).highCardinalityKeyValue("request_key", check.requestKey())
                .observe(() -> { });
        Counter.builder("comply.source.checks").tag("source_id", id).tag("outcome", outcome).register(registry)
                .increment();
        // ... the remaining meter calls (last-success gauge, fetch bytes, duration, retries, rate-limited) unchanged
    }
}
```

The `// ...` line stands for the existing code from `if (check.outcome() != CheckOutcome.FAILED) {` through the `comply.fetch.rate.limited` increment, kept verbatim. Add `import io.micrometer.observation.Observation;` and `import io.micrometer.observation.ObservationRegistry;`. Add to the Javadoc list: `<li>a {@code comply.source.check} span per recorded check, with {@code source_id}, {@code outcome} and {@code request_key}.</li>`.

- [ ] **Step 6: Wire normalization into the job configuration**

In `IngestionConfiguration.java`, change the telemetry bean and add four beans after it:

```java
    @Bean
    IngestionTelemetry ingestionTelemetry(ObservationRegistry observations, MeterRegistry meterRegistry) {
        return new MicrometerIngestionTelemetry(observations, meterRegistry);
    }

    @Bean
    NormalizationTelemetry normalizationTelemetry(ObservationRegistry observations, MeterRegistry meterRegistry) {
        return new MicrometerNormalizationTelemetry(observations, meterRegistry);
    }

    @Bean
    NormalizationRepository normalizationRepository(DataSource dataSource) {
        return new JdbcNormalizationRepository(dataSource);
    }

    @Bean
    CanonicalValidator canonicalValidator() {
        return new NetworkntCanonicalValidator();
    }

    @Bean
    NormalizationService normalizationService(SourceRegistry registry, SourceCheckRepository checks,
            RawArtifactStore store, SourceLock lock, CanonicalValidator validator,
            NormalizationRepository repository, NormalizationTelemetry telemetry, Clock clock) {
        return new NormalizationService(registry, checks, store, lock,
                List.of(new OscalCatalogParser(), new EcfrXmlParser()),
                List.of(new NistRecordBuilder(), new HipaaRecordBuilder()), validator, repository, telemetry, clock);
    }
```

Imports to add:

```java
import io.github.mjh5153.comply.adapters.jdbc.JdbcNormalizationRepository;
import io.github.mjh5153.comply.adapters.normalize.ecfr.EcfrXmlParser;
import io.github.mjh5153.comply.adapters.normalize.oscal.OscalCatalogParser;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.application.NormalizationService;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.application.port.NormalizationTelemetry;
import io.github.mjh5153.comply.normalization.domain.HipaaRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
```

The `RawArtifactStore` parameter is the existing lazy GCS bean. Tests replace it with `@Primary`, so the GCS client is still never created in a test.

- [ ] **Step 7: Sample every job trace**

In `platform/comply-ingestion/src/main/resources/application.yaml`, add `OBS-29` to the first-line `# implements:` comment. Then add under the existing `management:` key from Task 9, or create the key if Task 9 put the job's settings elsewhere:

```yaml
management:
  tracing:
    sampling:
      # OBS-29: Boot samples 10% by default; the job runs once a day and every span is wanted.
      probability: 1.0
```

- [ ] **Step 8: Add the normalization step and its logs to the runner**

Replace the body of `platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/IngestionRunner.java` from the class Javadoc to `getExitCode()` with:

```java
/**
 * One ingestion run for today's UTC date, then normalization of every stored artifact (ING-14). Exit 0 when every
 * due check has a recorded outcome, FAILED included; exit 1 when any outcome could not be recorded, so Cloud Run
 * retries the task (DEC-ACK). Normalization never changes the exit code: a draft has its own run status (umbrella
 * §11.2). Command-line arguments are ignored: what to fetch comes only from the registry (SEC-09, NG-02). The log
 * carries no failure detail, response body, header or document content; those stay in the database rows.
 */
@Component
@Implements({"TF-06", "DEC-ACK", "OBS-28", "OBS-03", "ING-14", "OBS-07"})
public class IngestionRunner implements CommandLineRunner, ExitCodeGenerator {
    private static final Logger LOG = LoggerFactory.getLogger(IngestionRunner.class);
    private static final int HASH_PREFIX = "sha256:".length() + 12;
    private final IngestionRun run;
    private final NormalizationService normalization;
    private final Clock clock;
    private volatile int exitCode = 1;

    public IngestionRunner(IngestionRun run, NormalizationService normalization, Clock clock) {
        this.run = run;
        this.normalization = normalization;
        this.clock = clock;
    }

    @Override
    public void run(String... args) {
        LocalDate scheduledDate = LocalDate.now(clock);
        IngestionRun.Result result = run.run(scheduledDate);
        for (CheckReport report : result.reports()) {
            log(report);
        }
        for (IngestionRun.Unrecorded failure : result.failures()) {
            LOG.error("source check unrecorded", kv("event", "source_check_unrecorded"),
                    kv("scheduled_date", scheduledDate.toString()), kv("check", failure.check()),
                    kv("error_type", failure.errorType()));
        }
        for (SourceId source : result.lockedElsewhere()) {
            LOG.info("source locked by another run", kv("event", "source_locked_elsewhere"),
                    kv("source_id", source.value()), kv("scheduled_date", scheduledDate.toString()));
        }
        normalize();
        if (result.allRecorded()) {
            LOG.info("ingestion run completed", kv("event", "ingestion_run_completed"),
                    kv("scheduled_date", scheduledDate.toString()), kv("checks", result.reports().size()));
            exitCode = 0;
        } else {
            LOG.error("ingestion run incomplete", kv("event", "ingestion_run_incomplete"),
                    kv("scheduled_date", scheduledDate.toString()), kv("unrecorded", result.unrecorded().size()));
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    /** Every artifact's result is logged; nothing here can change the exit code (DEC-ACK). */
    private void normalize() {
        NormalizationService.Result result;
        try {
            result = normalization.run();
        } catch (RuntimeException e) {
            LOG.error("normalization run failed", kv("event", "normalization_run_failed"),
                    kv("error_type", e.getClass().getSimpleName()));
            return;
        }
        for (NormalizationReport report : result.reports()) {
            log(report);
        }
        for (NormalizationService.Unread unread : result.unread()) {
            LOG.error("normalization unrecorded", kv("event", "normalization_unrecorded"),
                    kv("source_id", unread.sourceId().value()), kv("request_key", unread.requestKey()),
                    kv("error_type", unread.errorType()));
        }
    }

    private static void log(NormalizationReport report) {
        String hash = report.contentHash().value().substring(0, HASH_PREFIX);
        if (report.outcome() == NormalizationOutcome.UNRECORDED) {
            LOG.error("normalization unrecorded", kv("event", "normalization_unrecorded"),
                    kv("source_id", report.sourceId().value()), kv("request_key", report.requestKey()),
                    kv("artifact_hash", hash), kv("parser_id", report.parserId().wireName()),
                    kv("parser_version", report.parserVersion().value()), kv("error_type", report.errorType()));
            return;
        }
        Object[] fields = {kv("event", "normalization_result"), kv("source_id", report.sourceId().value()),
                kv("request_key", report.requestKey()), kv("artifact_hash", hash),
                kv("parser_id", report.parserId().wireName()), kv("parser_version", report.parserVersion().value()),
                kv("status", report.outcome().name()),
                kv("failure_reason", report.failure() == null ? null : report.failure().name()),
                kv("unit_count", report.unitCount()), kv("duration_ms", report.duration().toMillis()),
                kv("error_type", report.errorType())};
        if (report.outcome() == NormalizationOutcome.FAILED) {
            LOG.warn("artifact normalized", fields);
        } else {
            LOG.info("artifact normalized", fields);
        }
    }
```

Keep the existing `private static void log(CheckReport report)` method unchanged below it; the two `log` methods overload on the parameter type. Add the imports:

```java
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import io.github.mjh5153.comply.normalization.application.NormalizationService;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
```

`InfraPolicyTest` reads this file for `"source_check_recorded"`, `"consecutive_failures"`, `"stale"`, `"source_id"`, `"ingestion_run_completed"`, `"fetch_policy_rejected"` and `"security"`; all of them stay.

- [ ] **Step 9: Run the unit tests and compile the job**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -am test -Dtest='MicrometerNormalizationTelemetryTest,RegistryHostsDoNotResolveTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: BUILD SUCCESS, 4 + the existing registry tests PASS.

- [ ] **Step 10: Add the test helpers**

`platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/RecordingSpanExporter.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Keeps every exported span in memory. Boot's batch processor calls {@link #shutdown()} only after its final flush,
 * so a recorded shutdown proves the spans were flushed when the job closed (OBS-29). Unlike the SDK's in-memory
 * exporter it keeps the spans after shutdown, so a test can read them once the job has exited.
 */
final class RecordingSpanExporter implements SpanExporter {
    private final List<SpanData> spans = new CopyOnWriteArrayList<>();
    private volatile boolean shutDown;

    @Override
    public CompletableResultCode export(Collection<SpanData> batch) {
        spans.addAll(batch);
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode flush() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
        shutDown = true;
        return CompletableResultCode.ofSuccess();
    }

    List<SpanData> spans() {
        return List.copyOf(spans);
    }

    boolean isShutDown() {
        return shutDown;
    }
}
```

`platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/FailingNormalizations.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.dao.DataAccessResourceFailureException;

/** The real repository, except that every call fails while the switch is on, as a lost connection would. */
final class FailingNormalizations implements NormalizationRepository {
    private final NormalizationRepository delegate;
    private final AtomicBoolean failing;

    FailingNormalizations(NormalizationRepository delegate, AtomicBoolean failing) {
        this.delegate = delegate;
        this.failing = failing;
    }

    private void check() {
        if (failing.get()) {
            throw new DataAccessResourceFailureException("injected normalization repository failure");
        }
    }

    @Override
    public boolean hasSucceeded(ReuseKey key) {
        check();
        return delegate.hasSucceeded(key);
    }

    @Override
    public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
        check();
        return delegate.recordSuccess(run, document);
    }

    @Override
    public void recordFailure(NormalizationRun run) {
        check();
        delegate.recordFailure(run);
    }

    @Override
    public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        check();
        return delegate.advanceDraft(draftId, expectedVersion, from, to);
    }

    @Override
    public Optional<CatalogDraft> draftFor(UUID runId) {
        check();
        return delegate.draftFor(runId);
    }
}
```

In `IngestionFixture.java`, add these fields after `failRecordsFor`, plus the imports `java.util.concurrent.atomic.AtomicBoolean`:

```java
    final AtomicBoolean failNormalizations = new AtomicBoolean();
    final RecordingSpanExporter spans = new RecordingSpanExporter();
```

and this method after `nextDay()`:

```java
    /**
     * Whitespace that every parser skips, unique to this fixture: appended to the served artifacts, it gives this
     * test its own content hashes, so its first run normalizes from scratch whatever other tests stored.
     */
    String trailingWhitespace() {
        StringBuilder out = new StringBuilder("\n");
        for (char c : suffix.toCharArray()) {
            int nibble = Character.digit(c, 16);
            for (int bit = 3; bit >= 0; bit--) {
                out.append((nibble >> bit & 1) == 1 ? '\t' : ' ');
            }
        }
        return out.append('\n').toString();
    }
```

(`suffix` is the first 8 characters of a random UUID, all hexadecimal.)

In `IngestionTestBeans.java`, add two beans and the imports `io.github.mjh5153.comply.adapters.jdbc.JdbcNormalizationRepository`, `io.github.mjh5153.comply.normalization.application.port.NormalizationRepository` and `io.opentelemetry.sdk.trace.export.SpanExporter`:

```java
    @Bean
    @Primary
    NormalizationRepository testNormalizations(DataSource dataSource) {
        return new FailingNormalizations(new JdbcNormalizationRepository(dataSource), fixture().failNormalizations);
    }

    /** Joins Boot's batch span processor next to any configured exporter; never replaces one. */
    @Bean
    SpanExporter testSpanExporter() {
        return fixture().spans;
    }
```

In `UpstreamStubs.java`, delete the `OSCAL` constant and change `stubAll` to serve the Task 1 fixtures. Each artifact gets the test's trailing whitespace appended. Replace the class Javadoc's first sentence with "Upstream answers at the registry's real paths, with the pinned real fixtures as bodies (the hosts are routed to WireMock by TlsUpstreams)." Keep the rest of the Javadoc.

```java
    static void stubAll(WireMockServer wireMock, String trailingWhitespace) {
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(5)
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withHeader("ETag", NIST_ETAG)
                        .withBody(withTrailing(Fixtures.bytes("nist/catalog-excerpt.json"), trailingWhitespace))));
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(2).withHeader("If-None-Match", equalTo(NIST_ETAG))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", NIST_ETAG)));
        for (String part : PARTS) {
            wireMock.stubFor(get(urlPathEqualTo(VERSIONS_PATH)).withQueryParam("part", equalTo(part))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                            .withBody("{\"content_versions\": [], \"meta\": {\"title\": \"45\","
                                    + " \"latest_amendment_date\": \"2026-10-01\"}}")));
            wireMock.stubFor(get(urlPathEqualTo(CONTENT_PATH)).withQueryParam("part", equalTo(part))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/xml")
                            .withBody(withTrailing(Fixtures.bytes("ecfr/part-" + part + ".xml"),
                                    trailingWhitespace))));
        }
    }

    private static byte[] withTrailing(byte[] body, String whitespace) {
        byte[] tail = whitespace.getBytes(StandardCharsets.US_ASCII);
        byte[] out = Arrays.copyOf(body, body.length + tail.length);
        System.arraycopy(tail, 0, out, body.length, tail.length);
        return out;
    }
```

Imports: `io.github.mjh5153.comply.adapters.normalize.Fixtures`, `java.nio.charset.StandardCharsets`, `java.util.Arrays`.

In `IngestionJobIT.freshFixture()`, create the fixture before stubbing:

```java
    @BeforeEach
    void freshFixture() {
        upstreams.reset();
        fixture = new IngestionFixture(upstreams);
        UpstreamStubs.stubAll(upstreams.wireMock(), fixture.trailingWhitespace());
        IngestionTestBeans.use(fixture);
        ingestion = PostgresTestDatabase.get().loginAs("ingestion_rw");
    }
```

- [ ] **Step 11: Run the existing job tests on the real fixtures**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -am verify -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=IngestionJobIT -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: BUILD SUCCESS. Every existing `IngestionJobIT` test passes unchanged (PROC-04). The tests that use `nistBody()` (`{"catalog":{}}`) now also record a `SCHEMA_INVALID` FAILED normalization run, and their exit code is still 0.

- [ ] **Step 12: Write the end-to-end tests**

Add to `IngestionJobIT.java` these imports, plus any of `java.util.ArrayList`, `java.util.List`, `java.util.Map`, `java.nio.file.Files` and `java.nio.file.Path` it does not already have. Do not import Micrometer's `Tag`: it clashes with JUnit's `@Tag`, and the tests reach meter tags only through `Meter.Id::getTags`.

```java
import io.github.mjh5153.comply.adapters.normalize.Fixtures;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.Set;
import org.yaml.snakeyaml.Yaml;
```

`snakeyaml` comes with Spring Boot. `Fixtures` (public, Task 1) comes from the comply-adapters test-jar, which `platform/comply-ingestion/pom.xml` already depends on in test scope.

Add these helpers after `events(...)`:

```java
    static final Map<String, String> GOLDENS = Map.of("catalog", "golden/nist-catalog-excerpt.json",
            "part-160", "golden/hipaa-part-160.json", "part-162", "golden/hipaa-part-162.json",
            "part-164", "golden/hipaa-part-164.json");
    static final Set<String> TEXT_FIELDS = Set.of("title", "prose", "heading", "text");
    static final Set<String> SPAN_KEYS = Set.of("source_id", "status", "request_key", "artifact_hash", "parser_id",
            "parser_version", "failure_reason", "unit_count", "error_type", "outcome", "error");

    /** The successful run, its draft and its units for each stored artifact of a source, by request key. */
    List<Map<String, Object>> drafts(SourceId source) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select c.request_key, r.run_id, r.unit_count, r.edition_note, r.canonical_schema_version,"
                        + " d.state, (select count(*) from comply.normalized_unit u where u.run_id = r.run_id) units"
                        + " from comply.source_check c"
                        + " join comply.normalization_run r on r.content_hash = c.sha256 and r.status = 'SUCCEEDED'"
                        + " join comply.catalog_draft d on d.run_id = r.run_id"
                        + " where c.source_id = ? and c.outcome = 'CHANGED_STORED' order by c.request_key")
                .param(source.value()).query().listOfRows();
    }

    List<String> locators(Object runId) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select locator from comply.normalized_unit where run_id = ?").param(runId)
                .query(String.class).list();
    }

    /** Runs, units and drafts for every artifact this test's sources stored. */
    Map<String, Object> normalizationRowCounts() {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select (select count(*) from comply.normalization_run r where r.content_hash in (select sha256"
                        + "   from comply.source_check where source_id in (?, ?))) runs,"
                        + " (select count(*) from comply.normalized_unit u join comply.normalization_run r using"
                        + "   (run_id) where r.content_hash in (select sha256 from comply.source_check"
                        + "   where source_id in (?, ?))) units,"
                        + " (select count(*) from comply.catalog_draft d join comply.normalization_run r using"
                        + "   (run_id) where r.content_hash in (select sha256 from comply.source_check"
                        + "   where source_id in (?, ?))) drafts")
                .params(fixture.nist().value(), fixture.ecfr().value(), fixture.nist().value(),
                        fixture.ecfr().value(), fixture.nist().value(), fixture.ecfr().value())
                .query().singleRow();
    }

    /** Every title, prose, heading and text value of 16 or more characters in the goldens: document content. */
    static List<String> contentMarkers() {
        List<String> markers = new ArrayList<>();
        for (String golden : GOLDENS.values()) {
            for (JsonNode unit : Fixtures.json(golden).path("units")) {
                collectText(unit.path("body"), markers);
            }
        }
        assertThat(markers).as("content markers from the goldens").hasSizeGreaterThan(20);
        return markers;
    }

    private static void collectText(JsonNode node, List<String> markers) {
        if (node.isArray()) {
            node.forEach(element -> collectText(element, markers));
            return;
        }
        node.fields().forEachRemaining(field -> {
            JsonNode value = field.getValue();
            if (value.isTextual() && TEXT_FIELDS.contains(field.getKey()) && value.asText().length() >= 16) {
                markers.add(value.asText());
            } else if (value.isContainerNode()) {
                collectText(value, markers);
            }
        });
    }

    @SuppressWarnings("unchecked")
    static Set<String> registerLogAttributes() throws Exception {
        Map<String, Object> register = new Yaml().load(
                Files.readString(Path.of("..", "data-dictionary", "purpose-register.yaml")));
        return Set.copyOf((List<String>) register.get("logAttributes"));
    }
```

Add the tests at the end of the class:

```java
    /**
     * ING-14, AC-04: one run fetches, stores and normalizes. It ends with a DRAFT_PARSED draft for the NIST catalog
     * and for each HIPAA part, holding exactly the golden units; every eCFR run carries the edition note.
     */
    @Test
    @Tag("ING-14")
    @Tag("AC-04")
    void ING14_AC04_aRunEndsWithAParsedDraftForTheNistCatalogAndEachHipaaPart(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        List<Map<String, Object>> drafts = new ArrayList<>(drafts(fixture.nist()));
        drafts.addAll(drafts(fixture.ecfr()));
        assertThat(drafts).extracting(row -> row.get("request_key"))
                .containsExactly("catalog", "part-160", "part-162", "part-164");
        for (Map<String, Object> row : drafts) {
            JsonNode golden = Fixtures.json(GOLDENS.get((String) row.get("request_key")));
            assertThat(row).containsEntry("state", "DRAFT_PARSED")
                    .containsEntry("canonical_schema_version", "canonical/1");
            assertThat(((Number) row.get("unit_count")).intValue()).isEqualTo(golden.path("run").path("unitCount")
                    .asInt());
            assertThat(((Number) row.get("units")).intValue()).isEqualTo(golden.path("run").path("unitCount")
                    .asInt());
            assertThat(row.get("edition_note")).isEqualTo(golden.path("run").path("editionNote").isNull() ? null
                    : golden.path("run").path("editionNote").asText());
            List<String> expected = new ArrayList<>();
            golden.path("units").forEach(unit -> expected.add(unit.path("locator").asText()));
            assertThat(locators(row.get("run_id"))).containsExactlyInAnyOrderElementsOf(expected);
        }
        assertThat(drafts.subList(1, 4)).allSatisfy(row -> assertThat(row)
                .containsEntry("edition_note", "eCFR editorial compilation; not the official legal edition"));
        assertThat(events(output, from, "normalization_result")).hasSize(4)
                .allSatisfy(event -> assertThat(event.path("status").asText()).isEqualTo("SUCCEEDED"));
    }

    /**
     * INV-11, REL-07: the next day's run finds the same artifacts, reuses every normalization and writes no run,
     * unit or draft row.
     */
    @Test
    @Tag("INV-11")
    @Tag("REL-07")
    void INV11_REL07_aRerunReusesEveryNormalizedArtifactAndWritesNoRows(CapturedOutput output) throws Exception {
        assertThat(runJob()).isZero();
        Map<String, Object> before = normalizationRowCounts();
        assertThat(((Number) before.get("drafts")).intValue()).isEqualTo(4);

        fixture.nextDay();
        int from = output.getOut().length();
        assertThat(runJob()).isZero();

        assertThat(normalizationRowCounts()).isEqualTo(before);
        assertThat(events(output, from, "normalization_result")).hasSize(4).allSatisfy(event -> {
            assertThat(event.path("status").asText()).isEqualTo("REUSED");
            assertThat(event.path("unit_count").asInt()).isZero();
        });
    }

    /**
     * OBS-07, OBS-29: each artifact gets one comply.normalize span and each check one comply.source.check span,
     * with allow-listed keys only. The OBS-07 meters count runs and units per source. No document text appears in
     * any span attribute or meter tag.
     */
    @Test
    @Tag("OBS-07")
    @Tag("OBS-29")
    void OBS07_OBS29_artifactsAndChecksAreTracedAndMeasuredWithAllowListedKeysAndNoContent() throws Exception {
        ConfigurableApplicationContext context = job(ingestion).run();
        MeterRegistry meters = context.getBean(MeterRegistry.class);
        String nist = fixture.nist().value();
        String ecfr = fixture.ecfr().value();
        List<String> markers = contentMarkers();

        assertThat(meters.get("comply.normalization.runs").tags("source_id", nist, "status", "succeeded",
                "reason", "none").counter().count()).isEqualTo(1.0);
        assertThat(meters.get("comply.normalization.runs").tags("source_id", ecfr, "status", "succeeded",
                "reason", "none").counter().count()).isEqualTo(3.0);
        assertThat(meters.find("comply.normalization.units").tag("source_id", nist).counters().stream()
                .mapToDouble(Counter::count).sum())
                .isEqualTo(Fixtures.json(GOLDENS.get("catalog")).path("run").path("unitCount").asDouble());
        double hipaaUnits = 0;
        for (String part : List.of("part-160", "part-162", "part-164")) {
            hipaaUnits += Fixtures.json(GOLDENS.get(part)).path("run").path("unitCount").asDouble();
        }
        assertThat(meters.find("comply.normalization.units").tag("source_id", ecfr).counters().stream()
                .mapToDouble(Counter::count).sum()).isEqualTo(hipaaUnits);
        assertThat(meters.get("comply.normalization.duration").tag("source_id", ecfr).timer().count()).isEqualTo(3);
        List<String> tagValues = meters.getMeters().stream().map(Meter::getId)
                .flatMap(id -> id.getTags().stream()).map(tag -> tag.getValue()).toList();
        assertThat(String.join("\n", tagValues)).doesNotContain(markers.toArray(String[]::new));
        assertThat(SpringApplication.exit(context)).isZero();

        List<SpanData> spans = fixture.spans.spans();
        assertThat(spans).filteredOn(span -> span.getName().equals("comply.normalize")).hasSize(4)
                .allSatisfy(span -> {
                    assertThat(span.getAttributes().asMap().keySet()).extracting(AttributeKey::getKey)
                            .isSubsetOf(SPAN_KEYS);
                    assertThat(span.getAttributes().get(AttributeKey.stringKey("status"))).isEqualTo("succeeded");
                    assertThat(span.getAttributes().get(AttributeKey.stringKey("artifact_hash")))
                            .matches("sha256:[0-9a-f]{12}");
                })
                .extracting(span -> span.getAttributes().get(AttributeKey.stringKey("request_key")))
                .containsExactlyInAnyOrder("catalog", "part-160", "part-162", "part-164");
        assertThat(spans).filteredOn(span -> span.getName().equals("comply.source.check")).hasSize(4)
                .allSatisfy(span -> assertThat(span.getAttributes().asMap().keySet())
                        .extracting(AttributeKey::getKey).isSubsetOf(SPAN_KEYS));
        String attributes = spans.stream().map(span -> span.getAttributes().asMap().values().toString())
                .reduce("", String::concat);
        assertThat(attributes).doesNotContain(markers.toArray(String[]::new));
    }

    /**
     * OBS-07, OBS-03: one normalization_result line per artifact, whose every key is on the register's log
     * allow-list (DATA-21). The artifact hash is a 12-hex-digit prefix, and no document text reaches stdout.
     */
    @Test
    @Tag("OBS-07")
    @Tag("OBS-03")
    void OBS07_OBS03_eachArtifactLogsOneAllowListedNormalizationResultAndNoDocumentText(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();
        Set<String> allowed = registerLogAttributes();

        assertThat(runJob()).isZero();

        List<JsonNode> results = events(output, from, "normalization_result");
        assertThat(results).hasSize(4).allSatisfy(event -> {
            event.fieldNames().forEachRemaining(key -> assertThat(allowed).as("log key %s", key).contains(key));
            assertThat(event.path("level").asText()).isEqualTo("INFO");
            assertThat(event.path("artifact_hash").asText()).matches("sha256:[0-9a-f]{12}");
            assertThat(event.path("parser_id").asText()).isIn("oscal-catalog-json", "ecfr-full-xml");
            assertThat(event.path("parser_version").asInt()).isEqualTo(1);
            assertThat(event.path("unit_count").asInt()).isPositive();
            assertThat(event.path("duration_ms").asLong()).isNotNegative();
            assertThat(event.get("failure_reason") == null || event.get("failure_reason").isNull()).isTrue();
        });
        assertThat(output.getOut().substring(from)).doesNotContain(contentMarkers().toArray(String[]::new));
    }

    /**
     * DEC-ACK: a catalog that fails its schema gets a FAILED run with its fixed reason and no draft. The other
     * artifacts still normalize, and the job exits 0, because a draft has its own run status.
     */
    @Test
    @Tag("DEC-ACK")
    void DECACK_aFailedNormalizationIsRecordedAndTheJobStillExitsZero(CapturedOutput output) throws Exception {
        nistReplies(nistBody());
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        assertThat(JdbcClient.create(ingestion.dataSource())
                .sql("select status, failure_reason, unit_count from comply.normalization_run where source_id = ?")
                .param(fixture.nist().value()).query().listOfRows()).singleElement().satisfies(row -> assertThat(row)
                        .containsEntry("status", "FAILED").containsEntry("failure_reason", "SCHEMA_INVALID")
                        .containsEntry("unit_count", 0));
        assertThat(drafts(fixture.nist())).isEmpty();
        assertThat(drafts(fixture.ecfr())).hasSize(3);
        assertThat(events(output, from, "normalization_result"))
                .filteredOn(event -> event.path("source_id").asText().equals(fixture.nist().value()))
                .singleElement().satisfies(event -> {
                    assertThat(event.path("level").asText()).isEqualTo("WARN");
                    assertThat(event.path("status").asText()).isEqualTo("FAILED");
                    assertThat(event.path("failure_reason").asText()).isEqualTo("SCHEMA_INVALID");
                });
    }

    /**
     * DEC-ACK: when the normalization tables cannot be reached, each artifact is logged as unrecorded with its
     * error type only. Nothing is written, and the job still exits 0: its checks were all recorded.
     */
    @Test
    @Tag("DEC-ACK")
    void DECACK_anUnrecordedNormalizationIsLoggedAndTheJobStillExitsZero(CapturedOutput output) throws Exception {
        fixture.failNormalizations.set(true);
        int from = output.getOut().length();

        assertThat(runJob()).isZero();

        assertThat(normalizationRowCounts()).containsEntry("runs", 0L).containsEntry("drafts", 0L);
        assertThat(events(output, from, "normalization_unrecorded")).hasSize(4).allSatisfy(event -> {
            assertThat(event.path("level").asText()).isEqualTo("ERROR");
            assertThat(event.path("error_type").asText()).isEqualTo("DataAccessResourceFailureException");
        });
        assertThat(events(output, from, "normalization_result")).isEmpty();
        assertThat(events(output, from, "ingestion_run_completed")).hasSize(1);
    }

    /**
     * OBS-29: without OTEL_EXPORTER_OTLP_ENDPOINT nothing leaves the process (no OTLP exporter, an in-memory
     * registry). The spans recorded during the run are flushed when the job closes, before it exits.
     */
    @Test
    @Tag("OBS-29")
    void OBS29_withoutAnEndpointNothingIsExportedAndTheJobFlushesItsSpansAtShutdown() {
        ConfigurableApplicationContext context = job(ingestion).run();

        assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).isEmpty();
        assertThat(context.getBean(MeterRegistry.class)).isInstanceOf(SimpleMeterRegistry.class);
        assertThat(fixture.spans.isShutDown()).isFalse();

        assertThat(SpringApplication.exit(context)).isZero();

        assertThat(fixture.spans.isShutDown()).as("the batch processor shut down, after its final flush").isTrue();
        assertThat(fixture.spans.spans()).extracting(SpanData::getName)
                .contains("comply.normalize", "comply.source.check");
    }
```

Notes for the implementer:
- `normalizationRowCounts()` returns `Long` for `count(*)`, so compare with `0L`.
- `drafts(...)` orders by `request_key`. Adding the NIST row first gives `catalog, part-160, part-162, part-164`.
- In `DECACK_aFailed...`, the NIST check is `CHANGED_STORED` with the `{"catalog":{}}` body. The FAILED run's `content_hash` is that body's hash. The `normalization_run.source_id` column holds this test's NIST id.
- If Boot wraps the registry in a `CompositeMeterRegistry`, `OBS29_` fails on the `isInstanceOf` line. Don't loosen that line. Instead, assert that every registry in `((CompositeMeterRegistry) registry).getRegistries()` is a `SimpleMeterRegistry`. Record the change in the task report. Task 9's `ComplyObservabilityContextTest` fixes which one Boot creates under `none`.

- [ ] **Step 13: Run the job tests to verify the new ones pass**

Run: the Step 11 command.
Expected: BUILD SUCCESS. `IngestionJobIT` runs every existing test plus 7 new ones: `ING14_AC04_`, `INV11_REL07_`, `OBS07_OBS29_`, `OBS07_OBS03_`, two `DECACK_` and `OBS29_`.

- [ ] **Step 14: Run the module and the traceability checks**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion,comply-traceability-check -am verify -DskipTests=false`
Expected: BUILD SUCCESS. `InfraPolicyTest`, `LiveHostIsolationTest` and `ArchitectureTest` pass unchanged.

- [ ] **Step 15: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-ingestion
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Normalize stored artifacts in the ingestion job with spans, meters and result logs"
```
### Task 11: TEST-06 tags, TEST-17 row, runbook, secret scan record and the P2b gate

This task writes no production code. It tags the existing security tests TEST-06 (decision 4), adds the TEST-17 register row that Gate A split off TEST-05, documents normalization in the ingestion runbook, records the P2b gate evidence and marks the verified P2b rows implemented. Two of its steps need the human: the gitleaks scan (Step 5) and the approval (Step 10). Stop at each one. Silence is not approval.

**Files:**
- Modify (test names and tags only, decision 4):
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherPolicyTest.java:76`
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/BlockedAddressesTest.java:33`
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherLimitsTest.java:108`
  - `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiSecurityIT.java:175`
  - `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcAdaptersIT.java:108`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (register: the new `TEST-17` row; P2b rows that the checker reports `ready` become `IMPLEMENTED`)
- Modify: `docs/runbooks/ingestion.md` (new `## Normalization` section)
- Create: `docs/superpowers/evidence/P2b-gate.md`
- Modify (git-ignored, never staged): `.superpowers/sdd/2026-11-23-phase-2b-normalize/progress.md`

**Interfaces:**
- Consumes: everything from Tasks 1 to 10. The `OBS-29` register row from Task 9 Step 1. The log events from Task 10 (`normalization_result`, `normalization_unrecorded`, `normalization_run_failed`, `normalization_telemetry_failed`). The V6 tables from Task 5 (`comply.normalization_run`, `comply.normalized_unit`, `comply.catalog_draft`, readable by `ingestion_rw` only). The matrix the build writes to `platform/target/traceability/matrix.md` (columns `ID | Phase | Source quote | Spec § | Verification | Status | State | Tests | Code`; State is `open`, `ready`, `verified`, `pending`, or `deferred`).
- Produces: the P2b gate evidence and a register where all 32 P2b rows (the 31 in the umbrella register plus `OBS-29`) are `IMPLEMENTED` and verified.

- [ ] **Step 1: Tag the five existing TEST-06 tests**

`TraceabilityIT` rule 4 requires a test's uppercase name prefix to equal its `@Tag` set, so each test gets one more `@Tag("TEST-06")` line under its existing tags and a `TEST06_` token at the end of its ID prefix. Change nothing else: no assertion, no body, no other annotation (PROC-04). Each covers one item from the TEST-06 source list:

| File:line | Covers | Old name | New name |
|---|---|---|---|
| `SecureFetcherPolicyTest.java:76` | SSRF redirects | `ING06_SEC11_SEC12_redirectsAreFollowedOnlyInsideTheAllowRuleAndAtMostThreeTimes` | `ING06_SEC11_SEC12_TEST06_redirectsAreFollowedOnlyInsideTheAllowRuleAndAtMostThreeTimes` |
| `BlockedAddressesTest.java:33` | private IPs | `ING07_SEC13_everyPrivateLoopbackLinkLocalMetadataAndReservedClassIsBlocked` | `ING07_SEC13_TEST06_everyPrivateLoopbackLinkLocalMetadataAndReservedClassIsBlocked` |
| `SecureFetcherLimitsTest.java:108` | decompression bombs | `ING10_SEC15_oversizedDeclaredStreamedAndDecompressedBodiesAreRejected` | `ING10_SEC15_TEST06_oversizedDeclaredStreamedAndDecompressedBodiesAreRejected` |
| `ApiSecurityIT.java:175` | cross-tenant access (API) | `SEC08_INV07_aTokenForOneTenantNeverReachesAnotherTenantsData` | `SEC08_INV07_TEST06_aTokenForOneTenantNeverReachesAnotherTenantsData` |
| `JdbcAdaptersIT.java:108` | cross-tenant access (database writers) | `SEC03_SEC08_writersRejectAnotherTenantsRecordsBeforeTheDatabase` | `SEC03_SEC08_TEST06_writersRejectAnotherTenantsRecordsBeforeTheDatabase` |

For example, `BlockedAddressesTest.java` lines 30–33 become:

```java
    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    @Tag("TEST-06")
    void ING07_SEC13_TEST06_everyPrivateLoopbackLinkLocalMetadataAndReservedClassIsBlocked() throws Exception {
```

The other four follow the same pattern: append `@Tag("TEST-06")` after the last existing `@Tag` and insert `TEST06_` before the lowerCamel description. XXE and oversized XML/JSON input are covered by the new Task 6 and Task 7 tests, which already carry `TEST-06`.

Check: `grep -rn "TEST06_" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/platform --include='*Test.java' --include='*IT.java' | grep -c "void "`
Expected: the five names above plus the Task 6 and Task 7 `TEST06_` tests (`TEST06_oversizedDeepLongOrAmbiguousJsonFailsWithAFixedReason`, the four `TEST06_SEC17_NORM07_` entity and DTD tests, and `TEST06_SEC17_oversizedDeepWideOrMalformedXmlFailsWithAFixedReason`): `11`.

The earlier plans (`2026-11-07-...` and `2026-11-22-...`) still quote the old names. They are historical records; leave them unchanged.

- [ ] **Step 2: Add the TEST-17 register row**

Gate A split TEST-05 (P2b spec §2): TEST-05 covers the source-adapter contract tests in P2b, and a new row covers REST/OpenAPI contract tests in P3, where the admin APIs arrive. TEST-05 keeps its source quote unchanged (quotes are verbatim). In the umbrella spec register, insert this row right after the `TEST-16` row:

```markdown
| TEST-17 | P3 | (session decision) | 15.2 | T | PLANNED |
```

Check: `grep -c "^| TEST-17 | P3 | (session decision) | 15.2 | T | PLANNED |$" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `1`. The row is not due until P3, so no plan, test or code has to cite it yet. The P3 plan must name it (rule 7).

- [ ] **Step 3: Add the normalization section to the runbook**

In `docs/runbooks/ingestion.md`, insert this section immediately before the `## Adding or changing a source` heading. Leave the rest of the runbook unchanged.

````markdown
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
retrieval or processing time. eCFR runs carry an `edition_note` that says the text is the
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
````

Check the event and meter names against the code before you commit:

Run: `grep -rn "normalization_result\|normalization_unrecorded\|normalization_run_failed\|normalization_telemetry_failed\|comply.normalization.runs\|comply.normalization.units\|comply.normalization.duration\|\"comply.normalize\"\|\"comply.source.check\"" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/platform --include='*.java' -l`
Expected: `IngestionRunner.java`, `MicrometerNormalizationTelemetry.java` and `MicrometerIngestionTelemetry.java` among the main files. If a name in the runbook does not appear in the code, fix the runbook, not the code.

- [ ] **Step 4: Run the phase check and confirm every P2b row is ready**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2b`
Expected: BUILD SUCCESS.

Then list the P2b rows and their states:

Run: `grep "| P2b |" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/platform/target/traceability/matrix.md | cut -d'|' -f2,6,8`
Expected: 32 lines, every one `ready`: DOM-01, FR-04, FR-05, DATA-10, DATA-23, DATA-40, ARCH-10, ING-14, ING-18, NORM-01, NORM-02, NORM-03, NORM-04, NORM-05, NORM-06, NORM-07, NORM-08, NORM-09, NORM-10, AGT-02, SEC-17, REL-07, OBS-07, OBS-29, TEST-02, TEST-05, TEST-06, TEST-15, AC-04, INV-11, INV-12, INV-15. All are `T` rows. A row that is `open`: STOP and report the row with the checker's reason (`no test`, `no @Implements/implements: location`, or a test that did not pass). Do not mark it implemented and do not change its verification kind.

Also confirm every earlier row is still verified:

Run: `grep -E "^\| [A-Z0-9-]+ \| (P0|P1|P1\+|P2a) \|" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/platform/target/traceability/matrix.md | grep -v "| verified |" | grep -vc "| deferred |"`
Expected: `0`. The TEST-06 renames change the test keys of five P2a and P1 tests, so this check proves those rows still find their tests.

- [ ] **Step 5: Secret scan (the human runs it)**

Ask the human to run this one command (gitleaks v8.28.0, the version CI pins), from the worktree root:

```
gitleaks git --config .gitleaks.toml --gitleaks-ignore-path .gitleaksignore --redact --no-banner --log-opts="--all" --report-format json --report-path /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/gitleaks-p2b.json .
```

Wait for the human to say it has run. Then read only these fields from the report, never `Secret` or `Match`: `RuleID`, `File`, `StartLine`, the first 7 characters of `Commit`, `Fingerprint`.

- No findings: record "0 findings, full history, all refs" with the gitleaks version and the HEAD commit in the SEC-19 section of `P2b-gate.md`.
- Findings: STOP. List each one as rule, file:line and commit prefix. The vendored OSCAL schema and the downloaded fixtures (Task 1) are new large files, so check whether a finding sits in them, but do not decide for the human. Do not add `.gitleaksignore` or allowlist entries; each needs an explicit human decision, and the DEC-CRED credential is never added. Record the human's decision per finding, then ask for the scan to be run again.

- [ ] **Step 6: Write the P2b gate record**

`docs/superpowers/evidence/P2b-gate.md`, following the `P2a-gate.md` layout. Fill each section from what Steps 4, 5 and 8 actually printed. Never write a number that a command did not print:

```markdown
# P2b gate evidence

This gate covers the 32 register rows with Phase `P2b`: the 31 rows in the umbrella register
and `OBS-29`, added by human decision at Gate A (2026-11-23) together with the TEST-05 split
(new row `TEST-17`, phase P3, for REST/OpenAPI contract tests).

## Build results (<date>)
- Phase check: `<Step 4 command>` at HEAD <short sha>: <BUILD SUCCESS>. Unit tests <n> (<per module>), integration tests <n> (<per module>), 0 failures, 0 errors, 0 skipped.
- Gate: `<Step 8 command>` at HEAD <short sha>: <result>.
- Prototype: root `mvn -B verify`: <result> (DEC-PROTO; root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` and `.github` not modified in P2b).
- Terraform: text-only edit to `infra/terraform/modules/cloudrun-service/main.tf` and `infra/terraform/modules/comply-stack/main.tf` (management port 8081, probes on `/livez` and `/readyz`; decision 20). No plan or apply (PRE-05).

## PROC-01: sources of truth
Spec `docs/superpowers/specs/2026-11-23-phase-2b-normalize-design.md` (governed by the
umbrella spec) and plan `docs/superpowers/plans/2026-11-23-phase-2b-normalize.md`.
Deviations, each with its decision (log: `.superpowers/sdd/2026-11-23-phase-2b-normalize/progress.md`):
- <one line per numbered decision in the plan's Decisions list, marked "human" where the human decided it>
- <one line per deviation decided during execution, or "None during execution">

## PROC-04: no weakened tests
- Five existing tests gained the `TEST-06` tag and the `TEST06_` name token (decision 4); no assertion changed.
- `ApiRuntimeIT`, `ApiInfoIT` and `ScanWorkerIT`: only the port the actuator checks call changed (decision 6). `ObservabilityIT` is unchanged.
- `ApiRuntimeIT` and `ApiInfoIT`: the expected `schemaVersion` changed from 5 to 6 with the V6 migration.
- <each other test change the human approved, or "No other assertion was removed or loosened.">

## SEC-19: secret scan
<Step 5 result: gitleaks version, refs scanned, finding count, per-finding decisions by rule, file:line and commit prefix only.>

## Known limitations
- A FAILED artifact is retried on every run until it succeeds or new content arrives; each retry writes another FAILED row (decision 17). No alert fires on a FAILED normalization; the runbook gives the query.
- Retention dispositions are provisional: runs, units and drafts use `POL-REG-EVIDENCE`. A draft that is never published should become `POL-OPS-ATTEMPT`, which needs P3 review state to express (decision 7).
- eCFR designators inside running text, such as the `(i)` in 164.404(d)(1), stay text and are not split into their own units.
- Traces and metrics leave the process only when `COMPLY_METRICS_EXPORT=otlp` and `OTEL_EXPORTER_OTLP_ENDPOINT` are set. Neither is set in any deployed environment yet.
- The management port (8081) and the `/livez` and `/readyz` probe paths exist in the Terraform modules as text only; they take effect at the first deployment, which needs human approval (PRE-05).
- Final review M-2 (P2a, before first deployment) grows: normalization runs inside the same job, under the same 1800 s timeout, after the source checks.
- Final review M-3 (P2a, before first deployment): no alert on `source_check_unrecorded`; the same holds for `normalization_unrecorded`.
- Application logs carry `level`, not `severity` (P2a known limitation, unchanged).
- The `.terraform.lock.hcl` changes in `infra/terraform/env/dev` and `env/prod` are left uncommitted pending a human decision.

## Still open (human-owned)
- Credential rotation before the first deployment (DEC-CRED).
- The three deviations marked PENDING in `P1-gate.md`.
- The `source_check` purpose-register disposition (P2a Task 8, PENDING).
```

- [ ] **Step 7: Mark the ready P2b rows implemented**

In the umbrella spec register, change the Status column from `PLANNED` to `IMPLEMENTED` for every P2b row that Step 4 reported `ready`. Change only that column, one row per ID, for exactly the 32 P2b IDs: DOM-01, FR-04, FR-05, DATA-10, DATA-23, DATA-40, ARCH-10, ING-14, ING-18, NORM-01, NORM-02, NORM-03, NORM-04, NORM-05, NORM-06, NORM-07, NORM-08, NORM-09, NORM-10, AGT-02, SEC-17, REL-07, OBS-07, OBS-29, TEST-02, TEST-05, TEST-06, TEST-15, AC-04, INV-11, INV-12, INV-15. Do not touch `TEST-17` (P3).

Check: `grep -c "| P2b | .* | IMPLEMENTED |$" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `32`.

Check: `grep -c "| P2b | .* | PLANNED |$" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `0`.

- [ ] **Step 8: Run the gate**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2b -Dcomply.gate=true`
Expected: BUILD SUCCESS, and every P0, P1, P1+, P2a and P2b row is `verified` in `matrix.md` (rerun the Step 4 `grep` commands). A `gate:` or `rule 6:` error names the row: put that row back to `PLANNED`, STOP and report it.

Also run the prototype build: `mvn -B verify` from the worktree root. Expected: BUILD SUCCESS. Then fill in the Step 6 build lines from the actual output.

- [ ] **Step 9: Commit**

```bash
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherPolicyTest.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/BlockedAddressesTest.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherLimitsTest.java platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiSecurityIT.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcAdaptersIT.java docs/runbooks/ingestion.md docs/superpowers/evidence/P2b-gate.md docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git -C /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan commit -m "Record Phase 2b evidence, tag the TEST-06 security tests, document normalization and mark verified requirements implemented"
```

Do not stage `infra/terraform/env/dev/.terraform.lock.hcl` or `infra/terraform/env/prod/.terraform.lock.hcl`. Update `progress.md` with the gate result and the commit.

- [ ] **Step 10: STOP for Phase 2b approval**

Report to the human: the gate result, the SEC-19 result, every deviation, the known limitations and the open items (credential rotation before the first deployment, the three PENDING P1 deviations, the `source_check` disposition, the uncommitted `.terraform.lock.hcl` changes, and the pre-deployment items: `COMPLY_METRICS_EXPORT=otlp`, `OTEL_EXPORTER_OTLP_ENDPOINT`, the management port, the probe paths, M-2 and M-3). Do not start P3 until the human approves Phase 2b in writing. Record the approval (date, commit, the human's words) under `## PROC-08: Phase 2b approval` in `P2b-gate.md` and commit it.
