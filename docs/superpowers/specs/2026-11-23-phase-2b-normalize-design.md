# Phase 2b — Normalize: Design Specification

- Date: 2026-11-23
- Status: Approved at Gate A (human, 2026-11-23, "Approved"; TEST-05 split as assumed in §2)
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec). This spec narrows it for slice P2b and does not override it. Where
  the two disagree, the umbrella spec governs and this spec is corrected.
- Decision: DEC-P2-SPLIT (2026-11-22, human). P2a (fetch and store) was approved on
  2026-11-23 (PROC-08 in `docs/superpowers/evidence/P2a-gate.md`). This is P2b.
- Branch: `worktree-comply-crawler-normalizer-scan`, on top of the approved P2a work
  (human decision 2026-11-23).

## 1. Goal and scope

Turn each raw artifact that P2a stored into deterministic, schema-validated records with
exact citations: NIST SP 800-53 Rev. 5 controls from OSCAL JSON, and HIPAA (45 CFR Parts
160, 162, 164) units from eCFR XML. Each successful normalization becomes a draft in state
`DRAFT_PARSED`. Also: one shared observability library so every runtime emits OpenTelemetry
traces and metrics.

In scope: the two normalizers, canonical JSON Schemas, normalization runs and reuse keys,
normalized units, draft workflow records, golden tests on pinned real fixtures, XML
hardening, the shared `comply-observability` library for all three runtimes, and the
actuator move to a management port.

Out of scope:

- Diffing between versions and change-impact rescans (FUT-01). No P2b row asks for it.
- Review, validation, approval and publication (`VALIDATED` onward, P3).
- AI proposals (P3, flag off).
- An event-driven normalizer (outbox, Pub/Sub). It can be added later without changing
  parsers, builders or tables (human decision 2026-11-23: in-process).
- OTLP collector or endpoint provisioning, any `terraform plan`/`apply` (PRE-05).
- New alert policies.

## 2. Requirements in this slice

The 31 register rows with Phase `P2b`, plus one new row:

| Area | IDs |
|---|---|
| Domain and records | DOM-01, NORM-01, NORM-02, NORM-03, DATA-10, DATA-23, AGT-02 |
| Normalizers | FR-04, ARCH-10, NORM-04, NORM-05, NORM-06, NORM-07, NORM-08, NORM-09, NORM-10, SEC-17 |
| Validation | FR-05 |
| Reuse and versions | ING-14, ING-18, DATA-40, REL-07, INV-11, INV-12 |
| Time | INV-15, TEST-15 |
| Observability | OBS-07, OBS-29 (new) |
| Testing | TEST-02, TEST-05, TEST-06, AC-04 |

New row (human decision 2026-11-23), added to the umbrella register with Phase `P2b`:

| ID | Phase | Requirement | Section |
|---|---|---|---|
| OBS-29 | P2b | All runtimes emit OpenTelemetry traces and metrics through one shared library; the export backend is configuration. | 14 |

The gate count is therefore 32.

Gate: `./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2b -Dcomply.gate=true`
passes with every P0, P1, P1+, P2a and P2b row `verified`.

**TEST-06** lists SSRF redirects, private IPs, decompression bombs, XXE, oversized inputs and
cross-tenant access. P2a and P1 already test all but XXE and oversized XML/JSON input. Those
existing tests gain the `TEST-06` tag (a tag is added, nothing is changed); P2b adds the XXE
and oversized-input tests.

**TEST-05** reads "Contract tests for source adapters and REST/OpenAPI." P2b builds the
source-adapter contract test. P2b has no REST endpoint and the platform has no OpenAPI
document yet, so the REST/OpenAPI half cannot be verified in P2b. **Open for the human at
Gate A:** split the row (TEST-05 for source adapters in P2b; a new row for REST/OpenAPI
contracts in P3, where the admin APIs arrive), or move TEST-05 whole to P3 and keep the
adapter contract test under FR-04. This spec assumes the split until told otherwise.

## 3. Components

Byte parsing lives in adapters; record building is pure core (umbrella §8.4). Core stays
free of I/O, OpenTelemetry and Micrometer (the existing enforcer rule).

### 3.1 Normalization domain (`comply-core/normalization`)

- `ParserId` (`oscal-catalog-json`, `ecfr-full-xml`, the values already in
  `sources/*.yaml`) and `ParserVersion` (an integer, starting at 1).
- `CanonicalSchemaVersion` (`canonical/1`).
- `ReuseKey(ContentHash, ParserId, ParserVersion, CanonicalSchemaVersion)` (ING-18, DATA-40).
- `NormalizedUnit(locator, parentLocator, ordinal, kind, body)`. `kind` is
  `CONTROL | CONTROL_ENHANCEMENT | PARAMETER | PART` for NIST and
  `PART | SUBPART | SECTION | DEFINITION | APPLICABILITY | REQUIREMENT | EXCEPTION | NOTE`
  for HIPAA. These cover NORM-01's minimum record types: Requirement, Control,
  Definition and EvidenceLocator (a unit's locator is its evidence locator).
- `NormalizationRun` with status `SUCCEEDED | FAILED` and a `NormalizationFailure` enum:
  `SCHEMA_INVALID`, `PARSE_ERROR`, `XML_FORBIDDEN_CONSTRUCT`, `ARTIFACT_UNREADABLE`,
  `UNIT_INVALID`, `INPUT_TOO_LARGE`, `INTERNAL_ERROR`.
- `DraftState`: the full umbrella §6.3 machine (`DRAFT_PARSED`, `DRAFT_AI_PROPOSED`,
  `VALIDATED`, `HUMAN_APPROVED`, `PUBLISHED`, `SUPERSEDED`, `WITHDRAWN`, `REJECTED`) with
  its legal transitions. P2b only ever creates `DRAFT_PARSED` (AGT-02, NORM-03).
- Source times use the existing DEC-TIME types: `SourcePublishedTime` and
  `SourceEffectiveTime` are `Known | Unknown`; `ProcessedAt` comes from the `Clock` port.
  No conversion from retrieval time exists (INV-15, NORM-02).
- `NistRecordBuilder` and `HipaaRecordBuilder` turn a parser's neutral tree into units.
  Pure functions: same input, same output, same order (FR-04, ARCH-10).
- `NormalizationService` (application): picks the work, checks the reuse key, calls the
  parser and builder, validates, and writes through the `NormalizationRepository` port.
- Ports: `ArtifactParser` (one per `ParserId`), `CanonicalValidator`,
  `NormalizationRepository`, `NormalizationTelemetry` (must not throw).

### 3.2 NIST OSCAL parser (`comply-adapters/normalize/oscal`)

- Reads the artifact as a stream from `RawArtifactStore`.
- Validates the document against the vendored official OSCAL catalog JSON Schema, at the
  version named by the catalog's `metadata.oscal-version` (NORM-04). Invalid ⇒
  `SCHEMA_INVALID`.
- Jackson with explicit `StreamReadConstraints` (nesting depth, string length, number
  length) and the P2a 200 MB decompressed bound ⇒ `INPUT_TOO_LARGE` when exceeded.
- Keeps stable control IDs, parameters, related-control links, the parts tree with prose per
  part, and catalog metadata (NORM-05). Prose is never joined into one string (NORM-06).
- Source times: `metadata.published` ⇒ `SourcePublishedTime`, `metadata.last-modified` ⇒
  `SourceEffectiveTime`; absent ⇒ `Unknown`.
- Locators: `nist:<control-id>` (for example `nist:ac-2.4`), parts
  `nist:<control-id>/<part-id>`, parameters `nist:<control-id>/<param-id>`.

### 3.3 HIPAA eCFR parser (`comply-adapters/normalize/ecfr`)

- StAX with `SUPPORT_DTD=false`, `IS_SUPPORTING_EXTERNAL_ENTITIES=false` and
  `IS_REPLACING_ENTITY_REFERENCES=false`, plus explicit JDK entity and size limits
  (`jdk.xml.entityExpansionLimit`, `jdk.xml.maxGeneralEntitySizeLimit`,
  `jdk.xml.totalEntitySizeLimit`, `jdk.xml.elementAttributeLimit`) (NORM-07, SEC-17).
  Any DTD or entity reference fails the run with `XML_FORBIDDEN_CONSTRUCT`.
- Keeps the Title/Part/Subpart/Section/paragraph hierarchy and exact locators (NORM-08):
  `ecfr:45/<part>/<subpart>/<section><paragraph path>`, for example
  `ecfr:45/164/C/164.308(a)(1)(ii)(A)`.
- Classifies each paragraph as `DEFINITION | APPLICABILITY | REQUIREMENT | EXCEPTION |
  NOTE` (NORM-09) by fixed, tested rules on section and paragraph structure (for example
  the definitions sections, "applies to", "except", editorial notes). The rule table is
  part of the parser version: changing it bumps `ParserVersion`.
- Source time: the amendment date already recorded by P2a (`source_check.source_stated_at`)
  ⇒ `SourceEffectiveTime` as the as-of date. Every run carries the fixed edition note
  "eCFR editorial compilation; not the official legal edition" (NORM-10).

### 3.4 Canonical schemas (`comply-adapters/src/main/resources/comply/schemas/canonical/1/`)

One JSON Schema per unit kind group (NIST unit, HIPAA unit) and one for the run metadata.
Every unit is validated before anything is written (FR-05). Validation uses the
`networknt` JSON Schema validator, run offline (no remote `$ref` resolution).

### 3.5 Storage (`V6__normalization.sql`, adapters JDBC)

- `normalization_run` (insert-only): `run_id`, `source_id`, `request_key`, `content_hash`,
  `parser_id`, `parser_version`, `canonical_schema_version`, `registry_hash`, `status`,
  `failure_reason` (only when FAILED), `unit_count`, `source_published`,
  `source_effective`, `edition_note`, `processed_at`.
  Reuse key: unique partial index on `(content_hash, parser_id, parser_version,
  canonical_schema_version) WHERE status = 'SUCCEEDED'` (INV-11).
- `normalized_unit` (insert-only): `run_id`, `locator` (unique within the run),
  `parent_locator`, `ordinal`, `kind`, `body jsonb`.
- `catalog_draft`: `draft_id`, `run_id` (unique), `state`, `version`, `created_at`.
  Workflow state only; state changes are compare-and-set on `version` (DATA-10, NORM-03).
- Insert-only tables use the existing `comply.reject_mutation()` triggers for UPDATE,
  DELETE and TRUNCATE (INV-12). `catalog_draft` rejects DELETE and any UPDATE that changes
  `run_id`.
- Lineage (DATA-23): run ⇒ raw artifact by `(source_id, request_key, content_hash)`; unit
  ⇒ run. No content is copied between stages.
- Grants: `ingestion_rw` gets `SELECT, INSERT` on the two insert-only tables and
  `SELECT, INSERT, UPDATE (state, version)` on `catalog_draft`.
- Purpose register: every new column is registered (DATA-02). Disposition is provisional
  and needs the human's confirmation, like `source_check`: units, runs and drafts
  `POL-REG-EVIDENCE`; drafts never published `POL-OPS-ATTEMPT`.

### 3.6 Shared observability (`platform/comply-observability`, new module)

Human decisions 2026-11-23: one shared, decoupled implementation for all runtimes; OTLP
push everywhere; actuator on an internal management port.

- A runtime-ring library (Spring auto-configuration). Core does not depend on it.
- Micrometer Tracing with the OpenTelemetry bridge and an OTLP exporter. The endpoint
  comes from `OTEL_EXPORTER_OTLP_ENDPOINT` at deployment; when unset, nothing is exported.
- Metrics backend by configuration: `comply.observability.metrics.export =
  otlp | prometheus | none`. Deployed profiles: `otlp` for all three runtimes. Local and
  test default: `prometheus` for the services, `none` for the job.
- The job flushes metrics and spans in a shutdown hook before exit.
- Shared: `service.name` and `service.version` resource attributes, `trace_id`/`span_id`
  in the JSON logs (OBS-02), the log-key allow-list (DATA-21), the high-cardinality guard,
  and `TenantRefHasher` (moved from `comply-adapters/observability`).
- `comply-api` keeps only `RequestLoggingFilter` and the route-template observation filter.
- Actuator (`health`, `info`, `prometheus`) moves to `management.server.port`, a separate
  port Cloud Run does not expose. TF-07 still holds; the unauthenticated public endpoint
  (noted at `comply-stack/main.tf:125`) is closed. The two TF-07 tests change only the port
  they call (human-approved test change under PROC-04, recorded in the gate file).
- `MicrometerIngestionTelemetry` is rewritten on the Observation API: one span plus meters
  per source check (OBS-04..OBS-06) and per normalized artifact (OBS-07).

## 4. Data flow

Inside the existing ingestion job, after every due source's checks are recorded (umbrella
§8.2 step 6, ING-14):

1. For each enabled source and each request key, find the latest `CHANGED_STORED` row in
   `source_check`. For eCFR this is the XML content; the versions JSON is never stored or
   normalized.
2. Build the `ReuseKey` from its hash and the source's parser. A `SUCCEEDED` run with that
   key exists ⇒ record `REUSED` in telemetry and stop (REL-07, INV-11).
3. Take `pg_try_advisory_lock` on the key; not acquired ⇒ skip (another execution has it).
4. Stream the artifact from GCS, parse, build units, validate every unit.
5. Success ⇒ one transaction inserts the units, a `DRAFT_PARSED` draft and a `SUCCEEDED`
   run. Any failure ⇒ only a `FAILED` run with its fixed reason (no partial drafts).
6. Next artifact. A parser or schema version bump changes the key, so unchanged content is
   reprocessed into new rows and old rows stay (INV-12).

The job's exit code is unchanged: it depends only on the source checks (DEC-ACK, umbrella
§11.2 "Draft normalized (own run status)"). Artifacts are processed one at a time.

## 5. Failure handling

- One artifact's failure records a FAILED run and the job continues with the next (same
  choice as P2a, "Record FAILED, continue").
- An unexpected exception ⇒ `INTERNAL_ERROR`; the log carries the exception's simple class
  name, never its message.
- If even the FAILED row cannot be written, the job logs `normalization_unrecorded` and
  continues; the exit code is still unaffected.
- No unit text, prose or document content appears in logs, spans, metrics or failure
  fields (OBS-03).

## 6. Observability

- One `normalization_result` JSON log event per artifact: source, request key, content-hash
  prefix, parser and version, status, reason, unit count, duration. Every key goes on the
  allow-list.
- Span `comply.normalize` per artifact, attributes from the same allow-list.
- Meters (OBS-07): `comply.normalization.runs` (tags: source, status, reason),
  `comply.normalization.units` (tags: source, kind), `comply.normalization.duration`.
- The P2a log-based alerts keep working; no new alert policy (see §9).

## 7. Testing

Every test is named and tagged by requirement ID (DEC-TRACE). No test touches the network.

**Fixtures** (human decision 2026-11-23: download once, trim). One download during the plan's
first task:

- NIST catalog from the pinned v1.6.0 URL in `nist-sp-800-53-r5-oscal.yaml`.
- The official OSCAL catalog JSON Schema for the catalog's `metadata.oscal-version`, from
  the usnistgov/OSCAL release of that version.
- eCFR versions JSON and full XML for Parts 160, 162 and 164 at one fixed amendment date.

Checked in: trimmed excerpts only, under `platform/comply-adapters/src/test/resources/fixtures/`.
NIST keeps catalog metadata, AC-1, AC-2 with its enhancements, one withdrawn control,
parameters, nested parts and related-control links. eCFR keeps §160.103 (definitions),
§164.104 (applicability), §164.308 (requirements), one exception paragraph and one note.
The OSCAL schema is checked in whole. `fixtures/PROVENANCE.md` records, for each file: URL,
download date, original SHA-256 and size, and exactly how it was trimmed.

**Tests:**

- Golden (TEST-02, AC-04, NORM-05, NORM-06, NORM-08, NORM-09): each fixture is parsed and the
  canonical output compared byte-for-byte with a checked-in expected JSON. Expected files
  are regenerated only with an explicit `-Dcomply.golden.update=true` and reviewed as a diff.
- Schemas (FR-05, NORM-04): an invalid OSCAL document fails `SCHEMA_INVALID`; a unit that
  breaks the canonical schema fails `UNIT_INVALID` and writes no draft.
- Contract (TEST-05): one abstract contract test both parsers extend: determinism, ordered
  output, unique locators, every unit's parent exists, failures map to the fixed reasons.
- Security (TEST-06, SEC-17, NORM-07): external-entity file reference, external-entity URL,
  billion-laughs expansion, a DTD declaration and an oversized document each fail closed,
  with no file read and no network call. Plus the TEST-06 tags on the existing P2a and P1
  tests (§2).
- Versions (INV-11, INV-12, REL-07, DATA-40, ING-18): the same key is reused; a bumped parser
  version writes a new run and leaves the old one untouched; UPDATE, DELETE and TRUNCATE on
  the insert-only tables are rejected.
- Time (TEST-15, INV-15, NORM-02, NORM-10): a missing source date stays `Unknown`; source,
  retrieval and processing times are kept apart; every eCFR run carries the edition note.
- Drafts (DATA-10, NORM-03, AGT-02): `DraftState` transitions; a draft's state changes by
  compare-and-set and never touches units.
- End to end: `IngestionJobIT` runs the job against fake GCS and WireMock and ends with
  `DRAFT_PARSED` drafts for NIST and all three HIPAA parts, then reruns and reuses them.
- Observability (OBS-07, OBS-29): in-memory span and metric exporters prove names,
  attributes and the absence of content; no export happens without an endpoint; the job
  flushes at shutdown. The Phase 1 observability tests pass unchanged apart from the TF-07
  port.
- Register (DATA-02): the new columns are registered.

## 8. Infrastructure and operations

- No Terraform changes. Setting the OTLP endpoint (collector or Google's OTLP endpoint) and
  exposing the management port only internally are deployment steps.
- `docs/runbooks/ingestion.md` gains a normalization section: reading `normalization_result`,
  the failure reasons, reprocessing by parser version bump.
- The M-2 timeout concern grows: normalization shares the job's 1800 s timeout.

## 9. Known limitations and pre-deployment items

- No alert on a FAILED normalization or on `normalization_unrecorded` (alongside M-3).
- OTLP endpoint and collector choice are not made; until then nothing is exported.
- The management port must not be exposed publicly; checked on first deployment (PRE-05).
- Job timeout (M-2) now also covers normalization.
- Disposition policies for the three new tables are provisional (§3.5).

## 10. Phase 2a carry-overs

Only the deferred minor findings in code this phase touches (`IngestionRun`, ingestion
telemetry) are fixed here. The rest stay listed in
`.superpowers/sdd/2026-11-22-phase-2a-fetch-and-store/final-review.md`.

Still open and human-owned: credential rotation before first deployment (DEC-CRED), the
three PENDING deviations in `P1-gate.md`, the `source_check` disposition, and the
uncommitted `.terraform.lock.hcl` changes.

## 11. Risks

- **OSCAL schema version.** The catalog may name an OSCAL version whose schema rejects it
  or uses a JSON Schema draft the validator handles differently. Checked right after the
  download, before the parser is written; a mismatch is a human decision.
- **eCFR classification.** Fixed rules can misclassify unusual paragraphs. Golden tests
  pin the behaviour on real excerpts; P3 human review is the backstop, and a rule change is
  a parser version bump.
- **Shared observability churn.** Moving the API and worker can change Phase 1 behaviour.
  Mitigation: the Phase 1 tests run unchanged (only the TF-07 port changes) and the move is
  its own reviewed task.
- **Dependency risk.** New libraries (OTel bridge, OTLP exporter, JSON Schema validator)
  are pinned through the existing BOMs and the enforcer; versions are checked for known CVEs
  when added.
