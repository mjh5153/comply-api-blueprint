# Phase 2a — Fetch and Store Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Check the allow-listed NIST SP 800-53 (OSCAL) and HIPAA (eCFR Title 45 Parts 160/162/164) sources once a day, store changed content as immutable content-addressed artifacts with a retrieval manifest, and record every check's outcome.

**Architecture:** Core holds the I/O-free domain (registry, retry policy, check records, the `CheckSource` use case) behind port interfaces. Adapters implement the ports: an OkHttp `SecureFetcher` (the only outbound HTTP path), a GCS raw store, JDBC `source_check` repository and advisory lock, and a Jackson registry loader. The `comply-ingestion` Cloud Run Job wires them, runs once, writes one structured log line per check, and exits 0 when every due check has a recorded outcome (DEC-ACK).

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, OkHttp 5.5.1 (`okhttp-jvm`), okhttp-tls 5.5.1 (tests), WireMock 3.13.2 (`wiremock-standalone`, tests), Google Cloud `libraries-bom` 26.94.0 (`google-cloud-storage`), `fsouza/fake-gcs-server:1.56.1` and PostgreSQL in Testcontainers, Micrometer (Boot-managed), Jackson 2.19.2 (Boot-managed) with `jackson-dataformat-yaml`, Flyway, ArchUnit 1.4.1, Terraform (fmt/validate only).

**Specs:** `docs/superpowers/specs/2026-11-22-phase-2a-fetch-and-store-design.md` (P2a, Gate A approved 2026-11-22), governed by `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (umbrella). Where they disagree the umbrella governs.

## Global Constraints

- Java 17 language level: no pattern-matching `switch`, no record patterns; `instanceof` patterns are fine.
- Every requirement has an ID. A test method's name starts with the ID(s) without hyphens (`ING06_...`) and carries one `@Tag("ING-06")` per ID. An untagged `@Test` is forbidden.
- Every implementing class or file carries `@Implements({...})` (Java, including test Java) or a first-line `# implements:` / `-- implements:` comment (`.yaml`, `.yml`, `.sql`, `.tf`, `.toml`, `.xml`).
- Verification kinds: `T` needs a passing tagged test **and** an implements location; `C` needs a location or a test; `P` needs a mention in `docs/superpowers/evidence/*`. A skipped or not-run mapped test blocks `verified`, so never use JUnit assumptions on a tagged test.
- Test keys are `declaringClass#method`. Do not put tagged `@Test` methods in an abstract base class: the inherited copy reports under the subclass and the declaring key stays `NOT RUN`. Shared test logic lives in static helper methods.
- No test contacts a live authority (PRE-06, TEST-16). Every fetch in a test goes through `TlsUpstreams` (WireMock over HTTPS with a test CA, stub DNS, routing socket factory).
- No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning (PRE-05). Terraform is `fmt -check`, `init -backend=false` and `validate` only.
- Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Never add the DEC-CRED credential to any allowlist or ignore file. New `.gitleaksignore` or allowlist entries need an explicit human decision.
- The Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `.github` except append-only `ci.yml`) is not touched.
- Per-task local commits on `worktree-comply-crawler-normalizer-scan`. Never push. No `Co-Authored-By` or "Generated with" trailers. No destructive git and no bare `git stash`.
- Build commands (run from the worktree root):
  - Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P1`
  - Phase check while building P2a (reports, does not fail on open rows): same with `-Dcomply.phase=P2a`
  - Gate (Task 12 only): same with `-Dcomply.phase=P2a -Dcomply.gate=true`
  - Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=SourceDefinitionTest -Dsurefire.failIfNoSpecifiedTests=false`
  - Integration test: replace `test -Dtest=` with `verify -Dit.test=` and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`.
- `User-Agent`: `ComplyIngestion/<version> (+https://github.com/mjh5153/comply-api-blueprint)`. No personal contact data.
- Upstream URIs (verified during planning, 2026-11-22):
  - NIST: `https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json`, served as `text/plain` or `application/json`; stated time is `catalog.metadata.last-modified`.
  - eCFR versions: `https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=NNN` (JSON with `content_versions` and `meta.latest_amendment_date`, `meta.latest_issue_date`).
  - eCFR content: `https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=NNN`, served as `application/xml`.
- Fetch limits (SEC-15, ING-10): connect 10 s, read 60 s, total 5 min, 50 MB compressed, 200 MB decompressed. Retries (REL-03..05): at most 3 attempts, full-jitter exponential backoff (base 1 s, cap 30 s), `Retry-After` honored, all inside the 5-minute budget.
- Cloud Monitoring metric-absence conditions allow at most 23.5 hours (verified: docs.cloud.google.com/monitoring/alerts/metric-absence). The run-absence alert therefore uses `84600s`, and the scheduler runs every 8 hours (`0 */8 * * *`, UTC); the first run each UTC day does the work and later runs find every check already recorded.

## Spec corrections made with this plan

These change the P2a spec in the same commit as this plan, and are flagged at Gate B:

1. §3.4: `source_check` also has `request_key`, and the unique key is `(source_id, request_key, scheduled_date)`. eCFR has three requests per source (one per part), and each needs its own daily outcome.
2. §6: the run-absence alert is 23.5 hours (`84600s`), not 26 hours. 26 hours exceeds the documented maximum.
3. §8: the job's service account is `comply-ingestion` (the existing `iam` module naming, `comply-${key}`), not `sa-comply-ingestion`; the scheduler runs every 8 hours, not once a day (see Global Constraints).

Two further deviations are recorded in the gate evidence rather than in the spec:

4. §7 says the fixtures are "trimmed excerpts". The plan uses small synthetic fixtures shaped like the upstream documents, because no live retrieval is allowed during implementation. The fixture README says so.
5. §9 orders the gitleaks fingerprints first. They are commit-specific, so the plan runs that step once, in Task 12, after the last P2a code commit; one human-run scan then covers Phase 1 and P2a.

## File Structure

Core (`platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/`):

| File | Responsibility |
|---|---|
| `domain/License.java` | Allowed source licenses (NG-04) |
| `domain/RequestKind.java` | `DIRECT` or `ECFR_VERSIONED` |
| `domain/AllowRule.java` | Exact host, port 443, path prefix, allowed queries; `permits(URI)` |
| `domain/SourceRequest.java` | One fixed request of a source; eCFR content URI template |
| `domain/SourceDefinition.java` | A validated registry entry |
| `domain/SourceRegistry.java` | All sources plus the canonical registry hash |
| `domain/FailureClass.java`, `domain/CheckOutcome.java`, `domain/StoreWrite.java` | Enums |
| `domain/FailureClassifier.java` | HTTP status to failure class |
| `domain/RetryPolicy.java` | Attempts and full-jitter backoff |
| `domain/LockKey.java` | Advisory lock key from source and scheduled date |
| `domain/ArtifactKey.java` | `{authority}/{sourceId}/{hex}/artifact|manifest.json` |
| `domain/StagedContent.java` | Handle to fetched bytes (hash, sizes, stream) |
| `domain/FetchRequest.java`, `domain/FetchStats.java`, `domain/FetchResult.java`, `domain/FetchFailedException.java` | Fetcher contract types |
| `domain/ArtifactStoreException.java` | Store failure other than "already exists" |
| `domain/RetrievalManifest.java` | Manifest content (DATA-07) |
| `domain/SourceCheck.java` | One recorded check outcome (DEC-TIME) |
| `domain/StoredCheck.java` | The last `CHANGED_STORED` check: hash and validators (ING-16) |
| `domain/CheckHistory.java` | Last non-failed time and failure streak; `staleAt` (OBS-17, OBS-18) |
| `domain/CheckReport.java` | A recorded check plus fetch stats, stale flag, failure streak |
| `application/port/SourceFetcher.java`, `RawArtifactStore.java` (changed), `SourceCheckRepository.java`, `SourceLock.java`, `SourceMetadataReader.java`, `IngestionTelemetry.java` | Ports |
| `application/CheckSource.java` | The per-request flow (§4 of the P2a spec) |
| `application/IngestionRun.java` | Iterates enabled sources and requests for a scheduled date |

Core tests (`platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/`): `domain/AllowRuleTest`, `SourceDefinitionTest`, `SourceRegistryTest`, `FailureClassifierTest`, `RetryPolicyTest`, `ArtifactKeyTest`, `SourceCheckTest`, `LockKeyTest`, `CheckHistoryTest`; `application/CheckSourceTest`, `IngestionRunTest` and the fakes `BytesStagedContent`, `FakeFetcher`, `FakeStore`, `FakeMetadata`, `InMemorySourceChecks`, `FakeLock`, `Sources`.

Adapters (`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/`):

| File | Responsibility |
|---|---|
| `registry/SourceRegistryLoader.java` | Strict YAML to `SourceRegistry` |
| `fetch/FetcherNetwork.java` | DNS, socket factories, trust manager (system default in production) |
| `fetch/BlockedAddresses.java`, `fetch/BlockedAddressException.java`, `fetch/ValidatingDns.java` | Address checks (SEC-13) |
| `fetch/FetchLimits.java`, `fetch/Sleeper.java`, `fetch/HostRateLimiter.java` | Limits, sleeping, per-host token bucket |
| `fetch/LimitedInputStream.java`, `fetch/LimitExceededException.java` | Byte limits on the compressed and decompressed streams (ING-10) |
| `fetch/TempFileStagedContent.java` | Temp-file `StagedContent` |
| `fetch/SecureFetcher.java` | The fetcher |
| `metadata/JacksonSourceMetadataReader.java` | eCFR amendment date, OSCAL `last-modified` |
| `store/ManifestJson.java` | Manifest serialization with an explicit field list |
| `store/GcsRawArtifactStore.java` | Create-only GCS writes |
| `jdbc/JdbcSourceCheckRepository.java`, `jdbc/JdbcSourceLock.java` | `source_check` and advisory lock |
| `resources/db/migration/V5__source_check.sql` | Table and grants |

Adapters test-jar (`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/`): `fetch/testing/TlsUpstreams.java`, `store/testing/InMemoryRawArtifactStore.java`, `store/testing/RawArtifactStoreContract.java` (static assertions only).

Adapters tests (same root): `registry/SourceRegistryLoaderTest`; `fetch/FetcherFixtures`, `MutableClock`, `HostRateLimiterTest`, `BlockedAddressesTest`, `TempFileStagedContentTest`, `SecureFetcherPolicyTest`, `SecureFetcherLimitsTest`, `SecureFetcherRetryTest`; `store/StoreFixtures`, `ManifestJsonTest`, `InMemoryRawArtifactStoreTest`, `GcsRawArtifactStoreIT`; `metadata/JacksonSourceMetadataReaderTest`; `jdbc/SourceChecks`, `JdbcSourceCheckRepositoryIT`, `JdbcSourceLockIT`, `SchemaIT` (changed). Fixtures: `src/test/resources/fixtures/` (README, eCFR and OSCAL synthetic documents).

Runtime (`platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/`): `IngestionConfiguration.java`, `MicrometerIngestionTelemetry.java`, `IngestionRunner.java` (rewritten), `ComplyIngestionApplication.java` (testable `execute` overload). Resources: `sources/nist-sp-800-53-r5-oscal.yaml`, `sources/ecfr-title45-hipaa.yaml`, `application.yaml` (bucket property). Tests (same package under `src/test`): `IngestionJobIT` (changed), `IngestionFixture`, `IngestionTestBeans`, `FailingSourceChecks`, `UpstreamStubs`.

Traceability check tests (`platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/`): `ArchitectureTest` (changed), `InfraPolicyTest` (changed), `LiveHostIsolationTest` (new).

Terraform (`infra/terraform/`): new modules `gcs-raw`, `cloudrun-job`, `scheduler`; changed `monitoring`, `project-services`, `iam`, `comply-stack`, `env/dev`, `env/prod`.

Docs: `docs/runbooks/ingestion.md`, `docs/superpowers/evidence/P2a-gate.md`, fixture README, ADR-003 note, ADR-011 wording, umbrella spec line 594, P2a spec corrections.

## Requirement map

Every P2a row, the task that implements it, its implements location, and the tests that verify it.

| ID | Task | Implements location | Verifying test |
|---|---|---|---|
| FR-01 | 1 | `SourceDefinition`, both source YAMLs | `SourceDefinitionTest.FR01_ING01_SEC10_...` |
| ING-01 | 1 | `SourceDefinition`, `SourceRegistryLoader` | `SourceDefinitionTest.ING01_...`, `SourceRegistryLoaderTest.ING01_...` (two) |
| ING-02 | 1 | `AllowRule` (query allow-list), eCFR YAML | `AllowRuleTest.ING02_...`, `SourceRegistryLoaderTest.ING02_...` |
| SEC-10 | 1 | `SourceRegistryLoader` | `SourceRegistryLoaderTest.SEC10_...` |
| DATA-06 | 1, 8 | `SourceRegistryLoader`, `SourceRegistry` | `SchemaIT.DATA06_DECREGISTRY_...` |
| ARCH-11 | 1 | Source YAML comments | `SourceRegistryLoaderTest.ARCH11_...` |
| NG-04 | 1 | `License` | `SourceRegistryLoaderTest.NG04_...` |
| DEC-REGISTRY | 1, 8 | `SourceRegistry` | `SourceRegistryTest.DECREGISTRY_...`, `SchemaIT.DATA06_DECREGISTRY_...` |
| REL-03 | 2, 5 | `FailureClassifier`, `RetryPolicy`, `SecureFetcher` | `FailureClassifierTest.REL03_...`, `RetryPolicyTest.REL03_...`, `SecureFetcherRetryTest.REL03_...` |
| REL-04 | 2, 5 | `RetryPolicy`, `SecureFetcher` | `RetryPolicyTest.REL04_...`, `SecureFetcherRetryTest.REL04_...` |
| REL-05 | 2, 5 | `RetryPolicy`, `SecureFetcher` | `RetryPolicyTest.REL05_...`, `SecureFetcherRetryTest.REL05_...` |
| ING-06 | 1, 3 | `AllowRule`, `SecureFetcher` | `AllowRuleTest.ING06_SEC11_...`, `SecureFetcherPolicyTest.ING06_SEC11_SEC12_...` |
| SEC-11 | 1, 3 | `AllowRule`, `SecureFetcher` | `AllowRuleTest.ING06_SEC11_...`, `AllowRuleTest.SEC11_...`, `SecureFetcherPolicyTest.ING06_SEC11_SEC12_...` |
| SEC-12 | 1, 3 | `AllowRule`, `SecureFetcher` | `AllowRuleTest.SEC12_...`, `SecureFetcherPolicyTest.ING06_SEC11_SEC12_...` |
| ING-07, SEC-13 | 3 | `ValidatingDns`, `BlockedAddresses`, `SecureFetcher` | `BlockedAddressesTest.ING07_SEC13_...` (two), `SecureFetcherPolicyTest.ING07_SEC13_...` |
| ING-08, SEC-14 | 3 | `SecureFetcher` | `SecureFetcherPolicyTest.ING08_SEC14_...` |
| SEC-09, NG-02 | 3, 10 | `SourceFetcher` port, `SecureFetcher`, `ArchitectureTest` rule | `ArchitectureTest.SEC09_NG02_...` |
| ING-09 | 3 | `HostRateLimiter` | `HostRateLimiterTest.ING09_...` |
| ING-10, SEC-15 | 4 | `FetchLimits`, `LimitedInputStream`, `SecureFetcher` | `SecureFetcherLimitsTest.ING10_SEC15_...` (four) |
| ING-11 | 3 | `TempFileStagedContent`, `SecureFetcher` | `TempFileStagedContentTest.ING11_...` (two) |
| SEC-16, NG-01, DEC-CRAWL-SCOPE | 3 | `SecureFetcher` | `SecureFetcherPolicyTest.SEC16_NG01_DECCRAWLSCOPE_...` |
| ING-13 | 6, 7 | `RawArtifactStore` port, both stores | `InMemoryRawArtifactStoreTest.ING13_ING17_DATA09_AC02_...`, `GcsRawArtifactStoreIT.ING13_ING17_DATA08_DATA09_AC02_...`, `GcsRawArtifactStoreIT.ING13_...` |
| DATA-08 | 7 | `GcsRawArtifactStore` | `GcsRawArtifactStoreIT.ING13_ING17_DATA08_DATA09_AC02_...` |
| ING-15 | 6 | `ArtifactKey` | `ArtifactKeyTest.ING15_...` |
| ING-17, DATA-09, AC-02 | 6, 7 | `RawArtifactStore` port, both stores | `InMemoryRawArtifactStoreTest.ING13_ING17_DATA09_AC02_...`, `InMemoryRawArtifactStoreTest.ING17_...`, `GcsRawArtifactStoreIT.ING13_ING17_DATA08_DATA09_AC02_...` |
| DATA-07 | 6 | `RetrievalManifest`, `ManifestJson` | `ManifestJsonTest.DATA07_DECTIME_...` |
| GCP-06 | 11 | `gcs-raw` module | `InfraPolicyTest.GCP06_...` |
| REL-08 | 9, 10 | `CheckSource` | `CheckSourceTest.REL08_...`, `IngestionJobIT.REL08_...` |
| FR-03 | 9 | `CheckSource` | `CheckSourceTest.FR03_...` |
| ING-16 | 8, 9 | `JdbcSourceCheckRepository.lastStored`, `CheckSource` | `JdbcSourceCheckRepositoryIT.ING16_...`, `CheckSourceTest.ING16_...` |
| FR-02 | 9, 10 | `CheckSource`, `JacksonSourceMetadataReader` | `CheckSourceTest.FR02_...` (two), `JacksonSourceMetadataReaderTest.FR02_...`, `IngestionJobIT.FR02_...` |
| ING-04 | 8, 9, 10 | `JdbcSourceCheckRepository`, `IngestionRun`, `CheckSource` | `JdbcSourceCheckRepositoryIT.ING04_REL01_...`, `CheckSourceTest.ING04_...`, `IngestionRunTest.ING04_...`, `IngestionJobIT.ING04_...` |
| ING-05 | 8, 9 | `JdbcSourceLock`, `LockKey`, `IngestionRun` | `LockKeyTest.ING05_...`, `JdbcSourceLockIT.ING05_ARCH12_...`, `IngestionRunTest.ING05_...` |
| ING-12 | 9 | `CheckSource` | `CheckSourceTest.ING12_...` |
| REL-01 | 8, 10 | `V5__source_check.sql`, `JdbcSourceCheckRepository`, `IngestionRun` | `JdbcSourceCheckRepositoryIT.ING04_REL01_...`, `JdbcSourceCheckRepositoryIT.REL01_...`, `IngestionJobIT.REL01_ARCH12_...` |
| ARCH-12 | 8, 10 | `JdbcSourceLock`, `IngestionRun` | `JdbcSourceLockIT.ING05_ARCH12_...`, `IngestionJobIT.REL01_ARCH12_...` |
| GCP-02 | 11 | `cloudrun-job` and `scheduler` modules | `InfraPolicyTest.GCP02_...` |
| DEC-ACK | 9, 10 | `IngestionRun`, `IngestionRunner`, `ComplyIngestionApplication` | `IngestionRunTest.DECACK_...`, `IngestionJobIT.DECACK_...` |
| DEC-TIME | 6, 8, 9 | `SourceCheck`, `RetrievalManifest`, `JdbcSourceCheckRepository`, `JacksonSourceMetadataReader` | `SourceCheckTest.DECTIME_...` (three), `ManifestJsonTest.DATA07_DECTIME_...`, `JdbcSourceCheckRepositoryIT.DECTIME_...`, `JacksonSourceMetadataReaderTest.DECTIME_...` |
| AC-01 | 10 | `IngestionRun`, `IngestionRunner` | `IngestionJobIT.AC01_...` |
| OBS-04, OBS-05, OBS-06 | 10 | `MicrometerIngestionTelemetry` | `IngestionJobIT.OBS04_OBS05_OBS06_...` |
| OBS-28 | 10, 11 | `IngestionRunner` (`fetch_policy_rejected` security event), `monitoring` module alert | `IngestionJobIT.OBS28_OBS03_...`, `InfraPolicyTest.OBS28_...` (row added by human decision on 2026-11-23: log every fetch POLICY_REJECTED as a security event, no remote-controlled text, and alert on it; the register quote is `(session decision)`) |
| OBS-17, OBS-18 | 8, 9, 11 | `CheckHistory`, `CheckSource` (stale, streak), `monitoring` module | `CheckHistoryTest.OBS17_OBS18_...`, `JdbcSourceCheckRepositoryIT.OBS17_OBS18_...`, `CheckSourceTest.OBS17_OBS18_...`, `InfraPolicyTest.OBS17_OBS18_...` |
| TEST-16, PRE-06 | 10 | `TlsUpstreams` (local-only upstreams) | `LiveHostIsolationTest.TEST16_PRE06_...` |
| DEC-P2-SPLIT | 12 | `docs/superpowers/evidence/P2a-gate.md` | evidence mention (P) |

Carry-over rows touched by Task 0 (already verified in Phase 1, kept green): TEST-11, ARCH-01, ARCH-04, ARCH-05, ARCH-06, ARCH-24, SEC-04, AC-13, CUR-02, SEC-19.

---

### Task 0: Phase 1 carry-overs (ArchUnit non-vacuity and doc fixes)

**Files:**
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java` (every `.allowEmptyShould(true)`, lines 80–235; comment at lines 182–184; new test)
- Modify: `docs/adr/ADR-011-*.md` lines 15, 17, 28, 30 (find the exact file with `ls docs/adr | grep ADR-011`)
- Modify: `docs/adr/ADR-003-rls-plus-application-tenant-filters.md` (append a note)
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md:594`
- Modify: `docs/superpowers/evidence/P1-gate.md` (known-limitations bullet about line 594; append a re-recorded build line)

**Interfaces:**
- Consumes: nothing new.
- Produces: an ArchitectureTest in which every rule fails when it matches no class. Later tasks add rules without `allowEmptyShould`.

- [ ] **Step 1: Confirm there is no global ArchUnit override**

Run: `grep -rn "failOnEmptyShould\|archunit.properties" platform --exclude-dir=target`
Expected: no output. If a file sets `archRule.failOnEmptyShould=false`, delete that line as part of this task.

- [ ] **Step 2: Write the failing non-vacuity test**

Add to `ArchitectureTest` (add `TEST-11` is already in the class `@Implements`):

```java
    @Test
    @Tag("TEST-11")
    void TEST11_aRuleThatMatchesNoClassFailsInsteadOfPassingVacuously() {
        assertThatThrownBy(() -> noClasses().that().resideInAPackage(ROOT + ".doesnotexist..")
                .should().dependOnClassesThat().resideInAPackage("java.sql..")
                .check(classes))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("failed to check any classes");
    }
```

Add the import `import static org.assertj.core.api.Assertions.assertThatThrownBy;` if it is not present.

- [ ] **Step 3: Run it**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the new test PASSES (ArchUnit's default `failOnEmptyShould=true` already throws). It is the guard that keeps the default on. All other tests pass.

- [ ] **Step 4: Remove every `allowEmptyShould(true)`**

Delete each `.allowEmptyShould(true)` line in `ArchitectureTest.java`. Then run: `grep -n allowEmptyShould platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java`
Expected: no output.

- [ ] **Step 5: Run ArchitectureTest again**

Run the Step 3 command.
Expected: PASS. If a rule now fails with "failed to check any classes", do not restore `allowEmptyShould`. Stop and report the rule and its subject package as BLOCKED: an empty subject set means the rule protects nothing and needs a decision.

- [ ] **Step 6: Fix the misleading comment (final review M-3)**

Replace the comment at lines 182–184 with:

```java
        // Rule (c) rejects TenantId-typed parameters and record components under runtime.api, so tenant identity
        // never enters the API layer as a domain type. GET /v1/me echoes the caller's own tenant id as a plain
        // String (MeResponse.tenantId); that is the one deliberate echo, and it does not use TenantId.
```

- [ ] **Step 7: Fix ADR-011 wording (M-1)**

In the ADR-011 file, change each "(Task 16)" and "(to be added in Task 16)" to past tense. Use these replacements exactly where they occur:
- "(to be added in Task 16)" → "(added in Task 16; `InfraPolicyTest` enforces it)"
- "(Task 16)" → "(set in Terraform by Task 16)"

Run: `grep -n "Task 16" docs/adr/ADR-011*`
Expected: every remaining match is past tense.

- [ ] **Step 8: Record the role-membership fact in ADR-003 (M-2)**

`V1__roles_functions_domains.sql:2` says "deployment users (Terraform, Task 16) are granted membership". Do not edit V1: Flyway checksums would break. Append to `docs/adr/ADR-003-rls-plus-application-tenant-filters.md`:

```markdown

## Note (2026-11-22): who creates database logins

Terraform creates no database logins and grants no role membership. The comment on line 2 of
`V1__roles_functions_domains.sql` predates that decision and is kept unchanged because editing an applied
migration changes its Flyway checksum. Login users and their membership in the NOLOGIN group roles
(`api_rw`, `worker_rw`, `ingestion_rw`, `publisher`, `migrator`) are a human provisioning step before the
first deployment, recorded in the deployment runbook.
```

- [ ] **Step 9: Fix the umbrella spec wording (M-4)**

At `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md:594`, change "`firebase.tenant` claim only" to "`firebase.tenant` field only". In `docs/superpowers/evidence/P1-gate.md`, change the Known-limitations bullet that begins "The spec still words the tenant source" to:

```markdown
- The spec worded the tenant source as "the `firebase.tenant` claim" (spec line 594). It was corrected to "field" on 2026-11-22 (Phase 2a Task 0), matching ADR-004.
```

- [ ] **Step 10: Re-record the P1 gate run at this commit (M-5)**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P1 -Dcomply.gate=true`
Expected: BUILD SUCCESS. Append under `## Build results` in `P1-gate.md`:

```markdown
- Re-recorded in gate mode (2026-11-22, Phase 2a Task 0, after the ArchUnit non-vacuity change): `... clean verify -Dcomply.phase=P1 -Dcomply.gate=true` → BUILD SUCCESS. Tests: <unit total> unit, <integration total> integration, 0 failures, 0 errors, 0 skipped.
```

Replace the two `<...>` with the numbers the Surefire and Failsafe summaries print. Do not commit with angle brackets left in the file.

- [ ] **Step 11: Commit**

```bash
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java docs/adr docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md docs/superpowers/evidence/P1-gate.md
git commit -m "Make every ArchUnit rule fail when it matches no class and fix Phase 1 doc minors"
```

---

### Task 1: Source registry (domain, loader, YAMLs)

**Files:**
- Create (core, `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/domain/`): `License.java`, `RequestKind.java`, `AllowRule.java`, `SourceRequest.java`, `SourceDefinition.java`, `SourceRegistry.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/registry/SourceRegistryLoader.java`
- Create: `platform/comply-ingestion/src/main/resources/sources/nist-sp-800-53-r5-oscal.yaml`, `platform/comply-ingestion/src/main/resources/sources/ecfr-title45-hipaa.yaml`
- Modify: `platform/pom.xml` (dependencyManagement), `platform/comply-adapters/pom.xml` (Jackson)
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/domain/AllowRuleTest.java`, `SourceDefinitionTest.java`, `SourceRegistryTest.java`; `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/registry/SourceRegistryLoaderTest.java`

**Interfaces:**
- Consumes: `SourceId`, `ContentHash` (core kernel).
- Produces:
  - `AllowRule(String host, int port, String pathPrefix, List<String> allowedQueries)` with `boolean permits(URI uri)`.
  - `SourceRequest(String key, RequestKind kind, URI uri, String contentTemplate)` with `URI contentUri(LocalDate date)` (ECFR_VERSIONED only).
  - `SourceDefinition(SourceId sourceId, String authority, boolean enabled, String owner, Duration cadence, Duration freshnessPolicy, License license, String parser, int maxRequestsPerMinute, List<String> mimeTypes, AllowRule allow, List<SourceRequest> requests)`.
  - `SourceRegistry.of(List<SourceDefinition>)`, `sources()`, `hash()` (`ContentHash`), `enabled()`.
  - `SourceRegistryLoader.fromClasspath()` (reads `classpath*:sources/*.yaml`) and `SourceRegistryLoader.fromYaml(Map<String, String> yamlByFileName)`.

- [ ] **Step 1: Add dependency management for all of Phase 2a**

In `platform/pom.xml`, add to `<properties>`:

```xml
        <okhttp.version>5.5.1</okhttp.version>
        <wiremock.version>3.13.2</wiremock.version>
        <google-cloud-libraries-bom.version>26.94.0</google-cloud-libraries-bom.version>
```

Add to `<dependencyManagement><dependencies>`:

```xml
            <dependency>
                <groupId>com.google.cloud</groupId>
                <artifactId>libraries-bom</artifactId>
                <version>${google-cloud-libraries-bom.version}</version>
                <type>pom</type>
                <scope>import</scope>
            </dependency>
            <dependency>
                <groupId>com.squareup.okhttp3</groupId>
                <artifactId>okhttp-jvm</artifactId>
                <version>${okhttp.version}</version>
            </dependency>
            <dependency>
                <groupId>com.squareup.okhttp3</groupId>
                <artifactId>okhttp-tls</artifactId>
                <version>${okhttp.version}</version>
            </dependency>
            <dependency>
                <groupId>org.wiremock</groupId>
                <artifactId>wiremock-standalone</artifactId>
                <version>${wiremock.version}</version>
            </dependency>
```

The `okhttp.version` property also overrides Spring Boot's own OkHttp management, so one version is used everywhere.

In `platform/comply-adapters/pom.xml`, add (Boot manages the versions; starter-jdbc brings no Jackson):

```xml
        <dependency>
            <groupId>com.fasterxml.jackson.core</groupId>
            <artifactId>jackson-databind</artifactId>
        </dependency>
        <dependency>
            <groupId>com.fasterxml.jackson.dataformat</groupId>
            <artifactId>jackson-dataformat-yaml</artifactId>
        </dependency>
```

- [ ] **Step 2: Write the failing `AllowRule` tests**

`platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/domain/AllowRuleTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-06", "SEC-11", "SEC-12", "ING-02"})
class AllowRuleTest {

    static final AllowRule ECFR = new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/",
            List.of("part=160", "part=162", "part=164"));

    @Test
    @Tag("ING-06")
    @Tag("SEC-11")
    void ING06_SEC11_onlyHttpsOnTheExactHostPort443AndPathPrefixIsPermitted() {
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164")))
                .isTrue();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov:443/api/versioner/v1/full/2024-01-01/title-45.xml?part=160")))
                .isTrue();
        assertThat(ECFR.permits(URI.create("http://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164")))
                .as("scheme").isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov:8443/api/versioner/v1/versions/title-45.json?part=164")))
                .as("port").isFalse();
        assertThat(ECFR.permits(URI.create("https://ecfr.gov/api/versioner/v1/versions/title-45.json?part=164")))
                .as("host must be exact").isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov.evil.example/api/versioner/v1/x?part=164")))
                .as("suffix host").isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/search/v1/results?part=164")))
                .as("path prefix").isFalse();
    }

    @Test
    @Tag("SEC-12")
    void SEC12_traversalUserInfoFragmentsAndEncodedSeparatorsAreRejected() {
        for (String uri : List.of(
                "https://www.ecfr.gov/api/versioner/v1/../admin?part=160",
                "https://www.ecfr.gov/api/versioner/v1/./x?part=160",
                "https://www.ecfr.gov/api/versioner/v1/%2e%2e/admin?part=160",
                "https://www.ecfr.gov/api/versioner/v1/a%2Fb?part=160",
                "https://user:pw@www.ecfr.gov/api/versioner/v1/x?part=160",
                "https://www.ecfr.gov/api/versioner/v1/x?part=160#frag",
                "https:///api/versioner/v1/x")) {
            assertThat(ECFR.permits(URI.create(uri))).as(uri).isFalse();
        }
    }

    @Test
    @Tag("ING-02")
    void ING02_onlyTheListedQueriesArePermittedAndNoQueryMeansNoneAllowed() {
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164"))).isTrue();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=170"))).isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164&part=170"))).isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x"))).isFalse();
        AllowRule noQueries = new AllowRule("raw.githubusercontent.com", 443, "/usnistgov/oscal-content/v1.6.0/", List.of());
        assertThat(noQueries.permits(URI.create("https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/a.json")))
                .isTrue();
        assertThat(noQueries.permits(URI.create("https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/a.json?x=1")))
                .isFalse();
    }

    @Test
    @Tag("SEC-11")
    void SEC11_wildcardHostsOtherPortsAndUnanchoredPrefixesAreRejectedAtConstruction() {
        assertThatThrownBy(() -> new AllowRule("*.ecfr.gov", 443, "/api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 8443, "/api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 443, "api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 443, "/api", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("WWW.ECFR.GOV", 443, "/api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
```

- [ ] **Step 3: Run to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=AllowRuleTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class AllowRule`.

- [ ] **Step 4: Implement `AllowRule`, `License`, `RequestKind`**

`License.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;

/** Licenses a source may carry. Anything else fails registry loading (NG-04: no restricted or paywalled content). */
@Implements({"NG-04"})
public enum License {
    PUBLIC_DOMAIN_US_GOV
}
```

`RequestKind.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

/** DIRECT fetches the URI. ECFR_VERSIONED first reads the eCFR versions URI, then the dated full-content URI (FR-02). */
public enum RequestKind {
    DIRECT,
    ECFR_VERSIONED
}
```

`AllowRule.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The only place a source may be fetched from: https, the exact host, port 443, under the path prefix, and either no
 * query or exactly one of the listed queries. Checked before every request and after every redirect.
 */
@Implements({"ING-06", "SEC-11", "SEC-12", "ING-02"})
public record AllowRule(String host, int port, String pathPrefix, List<String> allowedQueries) {
    private static final Pattern HOST =
            Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$");
    private static final Pattern QUERY = Pattern.compile("^[a-z0-9_-]+=[A-Za-z0-9_.-]+$");

    public AllowRule {
        if (host == null || !HOST.matcher(host).matches()) {
            throw new IllegalArgumentException("allow host must be an exact lowercase host name: " + host);
        }
        if (port != 443) {
            throw new IllegalArgumentException("allow port must be 443");
        }
        if (pathPrefix == null || !pathPrefix.startsWith("/") || !pathPrefix.endsWith("/")
                || hasDotSegmentOrEncodedSeparator(pathPrefix)) {
            throw new IllegalArgumentException("allow pathPrefix must start and end with / and be normalized");
        }
        allowedQueries = List.copyOf(Objects.requireNonNull(allowedQueries, "allowedQueries"));
        for (String query : allowedQueries) {
            if (!QUERY.matcher(query).matches()) {
                throw new IllegalArgumentException("allowed query must be a single key=value pair: " + query);
            }
        }
    }

    public boolean permits(URI uri) {
        if (uri == null || !uri.isAbsolute() || uri.isOpaque()) {
            return false;
        }
        if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            return false;
        }
        if (uri.getHost() == null || !host.equals(uri.getHost().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            return false;
        }
        String rawPath = uri.getRawPath();
        if (rawPath == null || hasDotSegmentOrEncodedSeparator(rawPath) || !rawPath.startsWith(pathPrefix)) {
            return false;
        }
        String query = uri.getRawQuery();
        return allowedQueries.isEmpty() ? query == null : query != null && allowedQueries.contains(query);
    }

    private static boolean hasDotSegmentOrEncodedSeparator(String rawPath) {
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("\\")) {
            return true;
        }
        for (String segment : rawPath.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return true;
            }
        }
        return false;
    }
}
```

- [ ] **Step 5: Run `AllowRuleTest`**

Run the Step 3 command.
Expected: PASS (4 tests).

- [ ] **Step 6: Write the failing `SourceDefinition` and `SourceRegistry` tests**

`SourceDefinitionTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-01", "ING-01", "SEC-10"})
class SourceDefinitionTest {

    static final AllowRule ECFR_ALLOW = new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=164"));

    static SourceRequest ecfr164() {
        return new SourceRequest("part-164", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164"),
                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=164");
    }

    static SourceDefinition ecfr(List<SourceRequest> requests, AllowRule allow) {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"), allow, requests);
    }

    @Test
    @Tag("FR-01")
    @Tag("ING-01")
    @Tag("SEC-10")
    void FR01_ING01_SEC10_aSourceIsAFixedListOfAllowedRequestsAndEveryUriMustMatchItsAllowRule() {
        SourceDefinition source = ecfr(List.of(ecfr164()), ECFR_ALLOW);
        assertThat(source.requests()).extracting(SourceRequest::key).containsExactly("part-164");
        assertThat(source.requests().get(0).contentUri(LocalDate.of(2024, 12, 12)))
                .hasToString("https://www.ecfr.gov/api/versioner/v1/full/2024-12-12/title-45.xml?part=164");

        SourceRequest offList = new SourceRequest("part-170", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=170"),
                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=170");
        assertThatThrownBy(() -> ecfr(List.of(offList), ECFR_ALLOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("part-170");

        SourceRequest badTemplate = new SourceRequest("part-164", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164"),
                "https://evil.example/api/versioner/v1/full/{date}/title-45.xml?part=164");
        assertThatThrownBy(() -> ecfr(List.of(badTemplate), ECFR_ALLOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("ING-01")
    void ING01_invalidRegistryEntriesFailConstruction() {
        assertThatThrownBy(() -> ecfr(List.of(), ECFR_ALLOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ecfr(List.of(ecfr164(), ecfr164()), ECFR_ALLOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate");
        assertThatThrownBy(() -> new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 0,
                List.of("application/xml"), ECFR_ALLOW, List.of(ecfr164())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceRequest("part-164", RequestKind.DIRECT,
                URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164"), "https://www.ecfr.gov/{date}"))
                .as("DIRECT requests carry no template").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceRequest("part-164", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164"), "https://www.ecfr.gov/no-date"))
                .as("template needs {date}").isInstanceOf(IllegalArgumentException.class);
    }
}
```

`SourceRegistryTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-REGISTRY"})
class SourceRegistryTest {

    @Test
    @Tag("DEC-REGISTRY")
    void DECREGISTRY_theRegistryHashDependsOnContentNotOrderAndSourceIdsAreUnique() {
        SourceDefinition ecfr = SourceDefinitionTest.ecfr(List.of(SourceDefinitionTest.ecfr164()),
                SourceDefinitionTest.ECFR_ALLOW);
        SourceRegistry one = SourceRegistry.of(List.of(ecfr));
        SourceRegistry same = SourceRegistry.of(List.of(SourceDefinitionTest.ecfr(
                List.of(SourceDefinitionTest.ecfr164()), SourceDefinitionTest.ECFR_ALLOW)));
        assertThat(one.hash()).isEqualTo(same.hash());
        assertThat(one.hash().value()).startsWith("sha256:");

        SourceDefinition disabled = new SourceDefinition(ecfr.sourceId(), ecfr.authority(), false, ecfr.owner(),
                ecfr.cadence(), ecfr.freshnessPolicy(), ecfr.license(), ecfr.parser(), ecfr.maxRequestsPerMinute(),
                ecfr.mimeTypes(), ecfr.allow(), ecfr.requests());
        assertThat(SourceRegistry.of(List.of(disabled)).hash()).isNotEqualTo(one.hash());
        assertThat(SourceRegistry.of(List.of(disabled)).enabled()).isEmpty();

        assertThatThrownBy(() -> SourceRegistry.of(List.of(ecfr, ecfr)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate source");
    }
}
```

- [ ] **Step 7: Run to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='SourceDefinitionTest,SourceRegistryTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class SourceRequest`.

- [ ] **Step 8: Implement `SourceRequest`, `SourceDefinition`, `SourceRegistry`**

`SourceRequest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One fixed request of a source. For ECFR_VERSIONED, {@code uri} is the versions endpoint and {@code contentTemplate}
 * is the full-content URI with a {@code {date}} placeholder; DIRECT requests have no template.
 */
@Implements({"FR-01", "ING-01"})
public record SourceRequest(String key, RequestKind kind, URI uri, String contentTemplate) {
    private static final Pattern KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    static final LocalDate SAMPLE_DATE = LocalDate.of(2000, 1, 1);

    public SourceRequest {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("request key must match " + KEY.pattern());
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(uri, "uri");
        if (kind == RequestKind.DIRECT && contentTemplate != null) {
            throw new IllegalArgumentException("DIRECT request " + key + " must not have a contentTemplate");
        }
        if (kind == RequestKind.ECFR_VERSIONED
                && (contentTemplate == null || !contentTemplate.contains("{date}"))) {
            throw new IllegalArgumentException("ECFR_VERSIONED request " + key + " needs a contentTemplate with {date}");
        }
    }

    /** The dated full-content URI. Only valid for ECFR_VERSIONED requests. */
    public URI contentUri(LocalDate date) {
        if (kind != RequestKind.ECFR_VERSIONED) {
            throw new IllegalStateException("request " + key + " has no content template");
        }
        return URI.create(contentTemplate.replace("{date}", date.toString()));
    }
}
```

`SourceDefinition.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A reviewed registry entry (FR-01, ING-01). Every request URI, and every dated content URI a template can produce,
 * must be permitted by the source's allow rule, so adding or widening a source is always a reviewed change (SEC-10).
 */
@Implements({"FR-01", "ING-01", "SEC-10"})
public record SourceDefinition(SourceId sourceId, String authority, boolean enabled, String owner, Duration cadence,
        Duration freshnessPolicy, License license, String parser, int maxRequestsPerMinute, List<String> mimeTypes,
        AllowRule allow, List<SourceRequest> requests) {
    private static final Pattern TOKEN = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    private static final Pattern MIME = Pattern.compile("^[a-z]+/[a-z0-9.+-]+$");

    public SourceDefinition {
        Objects.requireNonNull(sourceId, "sourceId");
        requireToken("authority", authority);
        requireToken("owner", owner);
        requireToken("parser", parser);
        Objects.requireNonNull(license, "license");
        Objects.requireNonNull(allow, "allow");
        if (cadence == null || cadence.isNegative() || cadence.isZero()) {
            throw new IllegalArgumentException("cadence must be a positive duration");
        }
        if (freshnessPolicy == null || freshnessPolicy.compareTo(cadence) < 0) {
            throw new IllegalArgumentException("freshnessPolicy must be at least the cadence");
        }
        if (maxRequestsPerMinute < 1 || maxRequestsPerMinute > 60) {
            throw new IllegalArgumentException("maxRequestsPerMinute must be between 1 and 60");
        }
        mimeTypes = List.copyOf(Objects.requireNonNull(mimeTypes, "mimeTypes"));
        if (mimeTypes.isEmpty() || !mimeTypes.stream().allMatch(m -> MIME.matcher(m).matches())) {
            throw new IllegalArgumentException("mimeTypes must be a non-empty list of lowercase type/subtype values");
        }
        requests = List.copyOf(Objects.requireNonNull(requests, "requests"));
        if (requests.isEmpty()) {
            throw new IllegalArgumentException("source " + sourceId.value() + " has no requests");
        }
        Set<String> keys = new HashSet<>();
        for (SourceRequest request : requests) {
            if (!keys.add(request.key())) {
                throw new IllegalArgumentException("duplicate request key " + request.key());
            }
            if (!allow.permits(request.uri())) {
                throw new IllegalArgumentException("request " + request.key() + " is not permitted by the allow rule");
            }
            if (request.kind() == RequestKind.ECFR_VERSIONED
                    && !allow.permits(request.contentUri(SourceRequest.SAMPLE_DATE))) {
                throw new IllegalArgumentException("content template of " + request.key() + " is not permitted");
            }
        }
    }

    private static void requireToken(String field, String value) {
        if (value == null || !TOKEN.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must match " + TOKEN.pattern());
        }
    }
}
```

`SourceRegistry.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All reviewed sources. The registry lives only in reviewed files, never in the database (DEC-REGISTRY, DATA-06).
 * The hash is SHA-256 over a canonical rendering of the parsed definitions, so key order, comments and whitespace in
 * the files do not change it; every run records it.
 */
@Implements({"DEC-REGISTRY", "DATA-06", "ING-01"})
public record SourceRegistry(List<SourceDefinition> sources, ContentHash hash) {

    public SourceRegistry {
        sources = List.copyOf(sources);
    }

    public static SourceRegistry of(List<SourceDefinition> definitions) {
        Set<String> ids = new HashSet<>();
        for (SourceDefinition definition : definitions) {
            if (!ids.add(definition.sourceId().value())) {
                throw new IllegalArgumentException("duplicate source " + definition.sourceId().value());
            }
        }
        List<SourceDefinition> sorted = definitions.stream()
                .sorted(Comparator.comparing(d -> d.sourceId().value())).toList();
        return new SourceRegistry(sorted, ContentHash.of(canonical(sorted).getBytes(StandardCharsets.UTF_8)));
    }

    public List<SourceDefinition> enabled() {
        return sources.stream().filter(SourceDefinition::enabled).toList();
    }

    private static String canonical(List<SourceDefinition> sorted) {
        StringBuilder out = new StringBuilder();
        for (SourceDefinition d : sorted) {
            out.append("source=").append(d.sourceId().value()).append('\n')
                    .append("authority=").append(d.authority()).append('\n')
                    .append("enabled=").append(d.enabled()).append('\n')
                    .append("owner=").append(d.owner()).append('\n')
                    .append("cadence=").append(d.cadence()).append('\n')
                    .append("freshnessPolicy=").append(d.freshnessPolicy()).append('\n')
                    .append("license=").append(d.license()).append('\n')
                    .append("parser=").append(d.parser()).append('\n')
                    .append("maxRequestsPerMinute=").append(d.maxRequestsPerMinute()).append('\n')
                    .append("mimeTypes=").append(String.join(",", d.mimeTypes().stream().sorted().toList())).append('\n')
                    .append("allow=").append(d.allow().host()).append(':').append(d.allow().port())
                    .append(d.allow().pathPrefix()).append('?')
                    .append(String.join("&", d.allow().allowedQueries().stream().sorted().toList())).append('\n');
            d.requests().stream().sorted(Comparator.comparing(SourceRequest::key)).forEach(r -> out
                    .append("request=").append(r.key()).append('|').append(r.kind()).append('|').append(r.uri())
                    .append('|').append(r.contentTemplate() == null ? "" : r.contentTemplate()).append('\n'));
        }
        return out.toString();
    }
}
```

- [ ] **Step 9: Run the core registry tests**

Run the Step 7 command.
Expected: PASS (3 tests).

- [ ] **Step 10: Write the two source YAMLs**

`platform/comply-ingestion/src/main/resources/sources/nist-sp-800-53-r5-oscal.yaml`:

```yaml
# implements: FR-01, ING-01, SEC-10, ARCH-11
# NIST SP 800-53 Rev. 5 control catalog in OSCAL JSON, from the official usnistgov/oscal-content repository,
# pinned to release tag v1.6.0 (tag and path verified 2026-11-22). A pinned tag never changes, so after the first
# store every check is UNCHANGED; moving to a newer tag is a reviewed change to this file (SEC-10).
# raw.githubusercontent.com serves .json as text/plain, so both media types are allowed.
sourceId: nist-sp-800-53-r5-oscal
authority: nist
enabled: true
owner: platform-team
cadence: P1D
freshnessPolicy: P2D
license: PUBLIC_DOMAIN_US_GOV
parser: oscal-catalog-json
maxRequestsPerMinute: 6
mimeTypes: [application/json, text/plain]
allow:
  host: raw.githubusercontent.com
  port: 443
  pathPrefix: /usnistgov/oscal-content/v1.6.0/
  queries: []
requests:
  - key: catalog
    kind: DIRECT
    uri: https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json
```

`platform/comply-ingestion/src/main/resources/sources/ecfr-title45-hipaa.yaml`:

```yaml
# implements: FR-01, ING-01, ING-02, SEC-10, ARCH-11
# HIPAA rules in the eCFR: Title 45 Parts 160, 162 and 164 only (ING-02). Each part is checked through the versioner
# API: the versions endpoint gives the latest amendment date, and the full XML for that date is fetched only when the
# date is newer than the last stored one (FR-02). The allowed queries pin the three parts; no other part or query
# can be requested even through a redirect.
sourceId: ecfr-title45-hipaa
authority: ecfr
enabled: true
owner: platform-team
cadence: P1D
freshnessPolicy: P2D
license: PUBLIC_DOMAIN_US_GOV
parser: ecfr-full-xml
maxRequestsPerMinute: 6
mimeTypes: [application/json, application/xml]
allow:
  host: www.ecfr.gov
  port: 443
  pathPrefix: /api/versioner/v1/
  queries: [part=160, part=162, part=164]
requests:
  - key: part-160
    kind: ECFR_VERSIONED
    uri: https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=160
    contentTemplate: https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=160
  - key: part-162
    kind: ECFR_VERSIONED
    uri: https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=162
    contentTemplate: https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=162
  - key: part-164
    kind: ECFR_VERSIONED
    uri: https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164
    contentTemplate: https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=164
```

- [ ] **Step 11: Write the failing loader tests**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/registry/SourceRegistryLoaderTest.java`. The test reads the two real YAMLs from the ingestion module's source tree, so the files under review are the files tested:

```java
package io.github.mjh5153.comply.adapters.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-01", "ING-02", "SEC-10", "NG-04", "ARCH-11"})
class SourceRegistryLoaderTest {

    static final Path SOURCES = Path.of("../comply-ingestion/src/main/resources/sources");

    static Map<String, String> realFiles() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        for (String name : List.of("nist-sp-800-53-r5-oscal.yaml", "ecfr-title45-hipaa.yaml")) {
            files.put(name, Files.readString(SOURCES.resolve(name)));
        }
        return files;
    }

    static Map<String, String> withEcfr(String transformed) throws Exception {
        Map<String, String> files = realFiles();
        files.put("ecfr-title45-hipaa.yaml", transformed);
        return files;
    }

    @Test
    @Tag("ING-01")
    void ING01_theReviewedRegistryLoadsBothSourcesWithAStableHash() throws Exception {
        SourceRegistry registry = SourceRegistryLoader.fromYaml(realFiles());
        assertThat(registry.sources()).extracting(d -> d.sourceId().value())
                .containsExactly("ecfr-title45-hipaa", "nist-sp-800-53-r5-oscal");

        Map<String, String> reformatted = realFiles();
        reformatted.put("ecfr-title45-hipaa.yaml", "# a new comment\n"
                + reformatted.get("ecfr-title45-hipaa.yaml").replace("enabled: true\nowner: platform-team",
                        "owner:   platform-team\nenabled: true"));
        assertThat(SourceRegistryLoader.fromYaml(reformatted).hash()).isEqualTo(registry.hash());
    }

    @Test
    @Tag("ING-02")
    void ING02_theHipaaSourceRequestsOnlyTitle45Parts160_162_164() throws Exception {
        SourceDefinition ecfr = SourceRegistryLoader.fromYaml(realFiles()).sources().get(0);
        assertThat(ecfr.allow().allowedQueries()).containsExactlyInAnyOrder("part=160", "part=162", "part=164");
        assertThat(ecfr.requests()).extracting(r -> r.uri().getRawQuery())
                .containsExactlyInAnyOrder("part=160", "part=162", "part=164");
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(realFiles().get("ecfr-title45-hipaa.yaml")
                .replace("versions/title-45.json?part=164", "versions/title-45.json?part=170"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SEC-10")
    void SEC10_unknownFieldsWildcardHostsOtherPortsAndMismatchedFileNamesFailStartup() throws Exception {
        String ecfr = realFiles().get("ecfr-title45-hipaa.yaml");
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr + "extraField: true\n")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ecfr-title45-hipaa.yaml");
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr.replace("host: www.ecfr.gov",
                "host: \"*.ecfr.gov\"")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr.replace("port: 443", "port: 8443"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr.replace("enabled: true",
                "enabled: true\nenabled: false")))).as("duplicate key").isInstanceOf(IllegalArgumentException.class);
        Map<String, String> renamed = realFiles();
        renamed.put("other-name.yaml", renamed.remove("ecfr-title45-hipaa.yaml"));
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(renamed))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("file name");
    }

    @Test
    @Tag("NG-04")
    void NG04_aSourceWithAnyLicenseOtherThanUsGovernmentPublicDomainFailsStartup() throws Exception {
        String ecfr = realFiles().get("ecfr-title45-hipaa.yaml");
        for (String license : List.of("PROPRIETARY", "CC_BY_NC", "PAYWALLED", "")) {
            assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(
                    ecfr.replace("license: PUBLIC_DOMAIN_US_GOV", "license: " + license))))
                    .as(license).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @Tag("ARCH-11")
    void ARCH11_everySourceFileExplainsItsChoicesInReviewedComments() throws Exception {
        for (Map.Entry<String, String> file : realFiles().entrySet()) {
            List<String> comments = file.getValue().lines().filter(l -> l.startsWith("#")).toList();
            assertThat(comments.get(0)).as(file.getKey()).startsWith("# implements:");
            assertThat(comments.size()).as(file.getKey() + " explains why").isGreaterThanOrEqualTo(3);
        }
    }

    @Test
    @Tag("ING-01")
    void ING01_theClasspathLoaderFindsNoSourcesWhenNoneArePackagedHere() {
        assertThatThrownBy(SourceRegistryLoader::fromClasspath)
                .as("the adapters module packages no sources; an empty registry must fail, not run with nothing")
                .isInstanceOf(IllegalStateException.class);
    }
}
```

- [ ] **Step 12: Run to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=SourceRegistryLoaderTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class SourceRegistryLoader`.

- [ ] **Step 13: Implement `SourceRegistryLoader`**

```java
package io.github.mjh5153.comply.adapters.registry;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.License;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Loads the reviewed source files strictly: unknown or duplicate fields, missing fields, an unknown license, a file
 * name that differs from the source id, or any URI outside the allow rule fails startup (ING-01, SEC-10, NG-04).
 * The registry is read from packaged files only; there is no database copy (DATA-06, DEC-REGISTRY).
 */
@Implements({"ING-01", "SEC-10", "NG-04", "DATA-06", "DEC-REGISTRY"})
public final class SourceRegistryLoader {
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    record SourceFile(String sourceId, String authority, Boolean enabled, String owner, String cadence,
            String freshnessPolicy, String license, String parser, Integer maxRequestsPerMinute,
            List<String> mimeTypes, AllowFile allow, List<RequestFile> requests) {
    }

    record AllowFile(String host, Integer port, String pathPrefix, List<String> queries) {
    }

    record RequestFile(String key, String kind, String uri, String contentTemplate) {
    }

    private SourceRegistryLoader() {
    }

    public static SourceRegistry fromClasspath() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:sources/*.yaml");
            Map<String, String> files = new LinkedHashMap<>();
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    files.put(resource.getFilename(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            if (files.isEmpty()) {
                throw new IllegalStateException("no source files found at classpath*:sources/*.yaml");
            }
            return fromYaml(files);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read source registry", e);
        }
    }

    public static SourceRegistry fromYaml(Map<String, String> yamlByFileName) {
        List<SourceDefinition> definitions = new ArrayList<>();
        for (Map.Entry<String, String> file : yamlByFileName.entrySet()) {
            try {
                SourceDefinition definition = toDefinition(YAML.readValue(file.getValue(), SourceFile.class));
                if (!file.getKey().equals(definition.sourceId().value() + ".yaml")) {
                    throw new IllegalArgumentException("file name must be <sourceId>.yaml");
                }
                definitions.add(definition);
            } catch (IOException | RuntimeException e) {
                throw new IllegalArgumentException("invalid source file " + file.getKey() + ": " + e.getMessage(), e);
            }
        }
        return SourceRegistry.of(definitions);
    }

    private static SourceDefinition toDefinition(SourceFile f) {
        AllowFile a = required("allow", f.allow());
        List<SourceRequest> requests = new ArrayList<>();
        for (RequestFile r : required("requests", f.requests())) {
            requests.add(new SourceRequest(required("key", r.key()), RequestKind.valueOf(required("kind", r.kind())),
                    URI.create(required("uri", r.uri())), r.contentTemplate()));
        }
        return new SourceDefinition(SourceId.of(required("sourceId", f.sourceId())), required("authority", f.authority()),
                required("enabled", f.enabled()), required("owner", f.owner()),
                Duration.parse(required("cadence", f.cadence())),
                Duration.parse(required("freshnessPolicy", f.freshnessPolicy())),
                License.valueOf(required("license", f.license())), required("parser", f.parser()),
                required("maxRequestsPerMinute", f.maxRequestsPerMinute()), required("mimeTypes", f.mimeTypes()),
                new AllowRule(required("allow.host", a.host()), required("allow.port", a.port()),
                        required("allow.pathPrefix", a.pathPrefix()), required("allow.queries", a.queries())),
                requests);
    }

    private static <T> T required(String field, T value) {
        if (value == null) {
            throw new IllegalArgumentException("missing field " + field);
        }
        return value;
    }
}
```

`License.valueOf("")` and unknown values throw `IllegalArgumentException`, which the loader wraps with the file name.

- [ ] **Step 14: Run the loader tests**

Run the Step 12 command.
Expected: PASS (6 tests). If `ARCH11` fails because Jackson treats `#` comments differently, fix the YAML, not the test.

- [ ] **Step 15: Commit**

```bash
git add platform/pom.xml platform/comply-adapters/pom.xml platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/domain platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/domain platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/registry platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/registry platform/comply-ingestion/src/main/resources/sources
git commit -m "Add the reviewed source registry with strict loading and a canonical hash"
```

---

### Task 2: Failure classes and the retry policy (core)

**Files:**
- Create (core, `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/domain/`): `FailureClass.java`, `CheckOutcome.java`, `StoreWrite.java`, `FailureClassifier.java`, `RetryPolicy.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/domain/FailureClassifierTest.java`, `RetryPolicyTest.java`

**Interfaces:**
- Consumes: nothing new.
- Produces:
  - `enum FailureClass { TRANSIENT, POLICY_REJECTED, LIMIT_EXCEEDED, UPSTREAM_ERROR, STORAGE_ERROR }`
  - `enum CheckOutcome { UNCHANGED, CHANGED_STORED, FAILED }`
  - `enum StoreWrite { CREATED, ALREADY_PRESENT }`
  - `FailureClassifier.forStatus(int status)` returns `FailureClass`; throws `IllegalArgumentException` for 200, 304, redirects and values outside 100–599.
  - `RetryPolicy(int maxAttempts, Duration base, Duration cap, Random random)`, `RetryPolicy.standard(Random)`, `int maxAttempts()`, `boolean shouldRetry(FailureClass failure, int attemptsMade)`, `Duration backoff(int retryNumber, Duration retryAfter)` (`retryAfter` may be null), `static Optional<Duration> parseRetryAfter(String header, Instant now)`.

- [ ] **Step 1: Write the failing tests**

`FailureClassifierTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"REL-03"})
class FailureClassifierTest {

    @Test
    @Tag("REL-03")
    void REL03_onlyRateLimitAndGatewayStatusesAreTransient() {
        for (int status : List.of(429, 502, 503, 504)) {
            assertThat(FailureClassifier.forStatus(status)).as("" + status).isEqualTo(FailureClass.TRANSIENT);
        }
        for (int status : List.of(400, 401, 403, 404, 410, 418, 500, 501, 505)) {
            assertThat(FailureClassifier.forStatus(status)).as("" + status).isEqualTo(FailureClass.UPSTREAM_ERROR);
        }
        for (int status : List.of(200, 304, 301, 302, 303, 307, 308, 99, 600)) {
            assertThatThrownBy(() -> FailureClassifier.forStatus(status)).as("" + status)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
```

`RetryPolicyTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"REL-03", "REL-04", "REL-05"})
class RetryPolicyTest {

    @Test
    @Tag("REL-03")
    void REL03_onlyTransientFailuresAreRetriedAndAtMostThreeAttemptsAreMade() {
        RetryPolicy policy = RetryPolicy.standard(new Random(7));
        assertThat(policy.maxAttempts()).isEqualTo(3);
        assertThat(policy.shouldRetry(FailureClass.TRANSIENT, 1)).isTrue();
        assertThat(policy.shouldRetry(FailureClass.TRANSIENT, 2)).isTrue();
        assertThat(policy.shouldRetry(FailureClass.TRANSIENT, 3)).isFalse();
        for (FailureClass other : FailureClass.values()) {
            if (other != FailureClass.TRANSIENT) {
                assertThat(policy.shouldRetry(other, 1)).as(other.name()).isFalse();
            }
        }
        assertThatThrownBy(() -> new RetryPolicy(0, Duration.ofSeconds(1), Duration.ofSeconds(30), new Random(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(3, Duration.ofSeconds(31), Duration.ofSeconds(30), new Random(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("REL-04")
    void REL04_backoffIsFullJitterExponentialAndCapped() {
        RetryPolicy policy = RetryPolicy.standard(new Random(42));
        for (int retry = 1; retry <= 8; retry++) {
            long ceiling = Math.min(30_000L, 1_000L << (retry - 1));
            Set<Long> seen = new HashSet<>();
            for (int i = 0; i < 500; i++) {
                long millis = policy.backoff(retry, null).toMillis();
                assertThat(millis).as("retry " + retry).isBetween(0L, ceiling);
                seen.add(millis);
            }
            assertThat(seen.size()).as("jitter, retry " + retry).isGreaterThan(50);
        }
        RetryPolicy same = RetryPolicy.standard(new Random(42));
        RetryPolicy again = RetryPolicy.standard(new Random(42));
        assertThat(same.backoff(3, null)).isEqualTo(again.backoff(3, null));
        assertThatThrownBy(() -> policy.backoff(0, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("REL-05")
    void REL05_retryAfterIsAFloorAndParsesSecondsAndHttpDates() {
        RetryPolicy policy = RetryPolicy.standard(new Random(1));
        for (int i = 0; i < 100; i++) {
            assertThat(policy.backoff(1, Duration.ofSeconds(7))).isGreaterThanOrEqualTo(Duration.ofSeconds(7));
        }
        Instant now = Instant.parse("2026-11-22T10:00:00Z");
        assertThat(RetryPolicy.parseRetryAfter("7", now)).contains(Duration.ofSeconds(7));
        assertThat(RetryPolicy.parseRetryAfter(" 120 ", now)).contains(Duration.ofSeconds(120));
        assertThat(RetryPolicy.parseRetryAfter("Sun, 22 Nov 2026 10:00:30 GMT", now)).contains(Duration.ofSeconds(30));
        assertThat(RetryPolicy.parseRetryAfter("Sun, 22 Nov 2026 09:00:00 GMT", now)).contains(Duration.ZERO);
        assertThat(RetryPolicy.parseRetryAfter(null, now)).isEmpty();
        assertThat(RetryPolicy.parseRetryAfter("-5", now)).isEmpty();
        assertThat(RetryPolicy.parseRetryAfter("soon", now)).isEmpty();
    }
}
```

- [ ] **Step 2: Run to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='FailureClassifierTest,RetryPolicyTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class FailureClassifier`.

- [ ] **Step 3: Implement the enums, the classifier and the policy**

`FailureClass.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;

/** Why a check failed (P2a spec §5). Only TRANSIENT is retried within a run (REL-03). */
@Implements({"REL-03"})
public enum FailureClass {
    TRANSIENT,
    POLICY_REJECTED,
    LIMIT_EXCEEDED,
    UPSTREAM_ERROR,
    STORAGE_ERROR
}
```

`CheckOutcome.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

/** The recorded result of one check. FAILED is a finished outcome for the day (DEC-ACK). */
public enum CheckOutcome {
    UNCHANGED,
    CHANGED_STORED,
    FAILED
}
```

`StoreWrite.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

/** Result of a create-only store write. ALREADY_PRESENT is a success: the same key means the same bytes (ING-13). */
public enum StoreWrite {
    CREATED,
    ALREADY_PRESENT
}
```

`FailureClassifier.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Set;

/** Maps a final HTTP status to a failure class. 429 and gateway errors are transient; any other error is not. */
@Implements({"REL-03"})
public final class FailureClassifier {
    private static final Set<Integer> TRANSIENT = Set.of(429, 502, 503, 504);
    private static final Set<Integer> NOT_FAILURES = Set.of(200, 304, 301, 302, 303, 307, 308);

    private FailureClassifier() {
    }

    public static FailureClass forStatus(int status) {
        if (status < 100 || status > 599 || NOT_FAILURES.contains(status)) {
            throw new IllegalArgumentException("status " + status + " is not a failure status");
        }
        return TRANSIENT.contains(status) ? FailureClass.TRANSIENT : FailureClass.UPSTREAM_ERROR;
    }
}
```

`RetryPolicy.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * At most {@code maxAttempts} attempts, only for TRANSIENT failures (REL-03). The wait before retry n is uniform in
 * [0, min(cap, base * 2^(n-1))] ("full jitter", REL-04), and a server's Retry-After is a floor on it (REL-05). The
 * caller keeps every wait inside the fetch's total time budget.
 */
@Implements({"REL-03", "REL-04", "REL-05"})
public final class RetryPolicy {
    private final int maxAttempts;
    private final Duration base;
    private final Duration cap;
    private final Random random;

    public RetryPolicy(int maxAttempts, Duration base, Duration cap, Random random) {
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalArgumentException("maxAttempts must be between 1 and 10");
        }
        if (base == null || base.isNegative() || base.isZero() || cap == null || cap.compareTo(base) < 0) {
            throw new IllegalArgumentException("base must be positive and cap at least base");
        }
        this.maxAttempts = maxAttempts;
        this.base = base;
        this.cap = cap;
        this.random = Objects.requireNonNull(random, "random");
    }

    public static RetryPolicy standard(Random random) {
        return new RetryPolicy(3, Duration.ofSeconds(1), Duration.ofSeconds(30), random);
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public boolean shouldRetry(FailureClass failure, int attemptsMade) {
        return failure == FailureClass.TRANSIENT && attemptsMade < maxAttempts;
    }

    public Duration backoff(int retryNumber, Duration retryAfter) {
        if (retryNumber < 1) {
            throw new IllegalArgumentException("retryNumber starts at 1");
        }
        long exponential = base.toMillis() << Math.min(retryNumber - 1, 20);
        long ceiling = Math.min(cap.toMillis(), exponential);
        Duration jittered = Duration.ofMillis((long) (random.nextDouble() * (ceiling + 1)));
        if (retryAfter != null && retryAfter.compareTo(jittered) > 0) {
            return retryAfter;
        }
        return jittered;
    }

    /** Delta-seconds or an HTTP date; a date in the past means "now". Anything else is ignored. */
    public static Optional<Duration> parseRetryAfter(String header, Instant now) {
        if (header == null) {
            return Optional.empty();
        }
        String value = header.trim();
        if (value.matches("^[0-9]{1,9}$")) {
            return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
        }
        try {
            Instant at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return Optional.of(at.isAfter(now) ? Duration.between(now, at) : Duration.ZERO);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
```

`(long) (nextDouble() * (ceiling + 1))` is uniform over `[0, ceiling]` milliseconds; `nextDouble()` is below 1, so the result never exceeds `ceiling`.

- [ ] **Step 4: Run the tests**

Run the Step 2 command.
Expected: PASS (4 tests).

- [ ] **Step 5: Commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/domain platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/domain
git commit -m "Add failure classes and the full-jitter retry policy"
```

---

### Task 3: Secure fetcher — allow rule, redirects, DNS and TLS checks

**Files:**
- Modify: `platform/pom.xml` (only if Step 1 finds a Kotlin mismatch), `platform/comply-adapters/pom.xml`
- Create (core, `.../comply/ingestion/domain/`): `StagedContent.java`, `FetchRequest.java`, `FetchStats.java`, `FetchResult.java`, `FetchFailedException.java`
- Create (core): `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application/port/SourceFetcher.java`
- Create (adapters, `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/`): `FetchLimits.java`, `Sleeper.java`, `HostRateLimiter.java`, `BlockedAddresses.java`, `BlockedAddressException.java`, `ValidatingDns.java`, `FetcherNetwork.java`, `TempFileStagedContent.java`, `SecureFetcher.java`
- Create (adapters test-jar): `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/testing/TlsUpstreams.java`
- Test (`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/`): `FetcherFixtures.java`, `MutableClock.java`, `HostRateLimiterTest.java`, `BlockedAddressesTest.java`, `TempFileStagedContentTest.java`, `SecureFetcherPolicyTest.java`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java` (new rule)

**Interfaces:**
- Consumes: `AllowRule`, `SourceDefinition` (Task 1); `FailureClass`, `FailureClassifier` (Task 2); `ContentHash`.
- Produces:
  - `interface StagedContent extends AutoCloseable { ContentHash sha256(); long bytes(); long compressedBytes(); String contentType(); InputStream open() throws IOException; void close(); }`
  - `FetchRequest(URI uri, AllowRule allow, List<String> mimeTypes, int maxRequestsPerMinute, String etag, String lastModified)`, `FetchRequest.of(SourceDefinition source, URI uri, String etag, String lastModified)`.
  - `FetchStats(int attempts, int retries, int rateLimitedWaits, long compressedBytes, Duration duration)`, `FetchStats.none()`.
  - `FetchResult(int httpStatus, URI finalUri, String etag, String lastModified, StagedContent content, FetchStats stats) implements AutoCloseable`, `boolean notModified()`, `void close()`.
  - `FetchFailedException(FailureClass failureClass, String detail, Integer httpStatus, FetchStats stats, Throwable cause)` (checked), accessors `failureClass()`, `httpStatus()`, `stats()`, `withStats(FetchStats)`.
  - Port `SourceFetcher { FetchResult fetch(FetchRequest request) throws FetchFailedException; }`
  - `FetchLimits(Duration connect, Duration read, Duration total, long maxCompressedBytes, long maxDecompressedBytes, int maxRedirects)`, `FetchLimits.production()`.
  - `interface Sleeper { void sleep(Duration d) throws InterruptedException; static Sleeper system(); }`
  - `HostRateLimiter(Clock clock, Sleeper sleeper)`, `Duration acquire(String host, int maxPerMinute) throws InterruptedException`.
  - `FetcherNetwork(Dns dns, SocketFactory socketFactory, SSLSocketFactory sslSocketFactory, X509TrustManager trustManager)`, `FetcherNetwork.system()`.
  - `TempFileStagedContent.stage(Path dir, InputStream body, String contentType, LongSupplier compressedBytes)` (`compressedBytes` null means "same as bytes").
  - `SecureFetcher(FetcherNetwork network, FetchLimits limits, HostRateLimiter rateLimiter, Clock clock, String userAgent, Path tempDir)`, `SecureFetcher.VERSION = "secure-fetcher/1"`. Task 5 changes the constructor; every test builds it through `FetcherFixtures.fetcher(...)` so only that helper changes.
  - Test-jar `TlsUpstreams.start()`, `wireMock()` (`WireMockServer`), `network()`, `networkResolvingTo(String... addresses)`, `untrustedNetwork()`, `lookups()`, `connections()`, `close()`; constant `TlsUpstreams.TEST_ADDRESS = "203.0.113.10"`.

- [ ] **Step 1: Check the Kotlin standard library version OkHttp needs**

OkHttp 5 is written in Kotlin. Spring Boot's parent manages `kotlin.version`, which can pull `kotlin-stdlib` below what OkHttp was built against.

Add the adapters dependencies first (Step 2), then run:
`./platform/mvnw -B -f platform/pom.xml -pl comply-adapters dependency:tree -Dincludes=org.jetbrains.kotlin`
and: `grep -A2 "kotlin-stdlib" ~/.m2/repository/com/squareup/okhttp3/okhttp-jvm/5.5.1/okhttp-jvm-5.5.1.pom`

Expected: the tree shows `kotlin-stdlib` at a version, possibly marked "managed from" the OkHttp version. If the resolved version is lower than the version in OkHttp's pom, add to `<properties>` in `platform/pom.xml`:

```xml
        <!-- OkHttp 5.5.1 needs this kotlin-stdlib; Spring Boot's managed default is older. -->
        <kotlin.version>VERSION_FROM_THE_OKHTTP_POM</kotlin.version>
```

Write the actual version from the pom, not the placeholder. Rerun the tree command; expected: `kotlin-stdlib` at that version. If the two already match, change nothing and note it in the commit message.

- [ ] **Step 2: Add the fetcher dependencies**

In `platform/comply-adapters/pom.xml`, add:

```xml
        <dependency>
            <groupId>com.squareup.okhttp3</groupId>
            <artifactId>okhttp-jvm</artifactId>
        </dependency>
        <dependency>
            <groupId>com.squareup.okhttp3</groupId>
            <artifactId>okhttp-tls</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>org.wiremock</groupId>
            <artifactId>wiremock-standalone</artifactId>
            <scope>test</scope>
        </dependency>
```

- [ ] **Step 3: Write the core contract types**

These are plain records with validation; the fetcher tests below exercise them.

`StagedContent.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.io.InputStream;

/**
 * Fetched bytes staged outside the heap with their SHA-256 computed while streaming (ING-11). Closing it deletes the
 * staged copy. The bytes are never parsed, rendered or scanned for links here (SEC-16, NG-01).
 */
@Implements({"ING-11"})
public interface StagedContent extends AutoCloseable {
    ContentHash sha256();

    long bytes();

    long compressedBytes();

    String contentType();

    InputStream open() throws IOException;

    @Override
    void close();
}
```

`FetchRequest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.util.List;
import java.util.Objects;

/** One request to the fetcher. Conditional values come from the last stored check of the same request (ING-08). */
@Implements({"ING-06", "ING-08"})
public record FetchRequest(URI uri, AllowRule allow, List<String> mimeTypes, int maxRequestsPerMinute, String etag,
        String lastModified) {

    public FetchRequest {
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(allow, "allow");
        mimeTypes = List.copyOf(Objects.requireNonNull(mimeTypes, "mimeTypes"));
        if (mimeTypes.isEmpty()) {
            throw new IllegalArgumentException("mimeTypes must not be empty");
        }
        if (maxRequestsPerMinute < 1 || maxRequestsPerMinute > 600) {
            throw new IllegalArgumentException("maxRequestsPerMinute must be between 1 and 600");
        }
        requireHeaderValue("etag", etag);
        requireHeaderValue("lastModified", lastModified);
    }

    public static FetchRequest of(SourceDefinition source, URI uri, String etag, String lastModified) {
        return new FetchRequest(uri, source.allow(), source.mimeTypes(), source.maxRequestsPerMinute(), etag,
                lastModified);
    }

    private static void requireHeaderValue(String field, String value) {
        if (value != null && (value.length() > 512 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)) {
            throw new IllegalArgumentException(field + " must be a single header line of at most 512 characters");
        }
    }
}
```

`FetchStats.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import java.time.Duration;
import java.util.Objects;

/** Counters for one fetch, reported as metrics (OBS-06) whether or not the fetch succeeded. */
public record FetchStats(int attempts, int retries, int rateLimitedWaits, long compressedBytes, Duration duration) {

    public FetchStats {
        if (attempts < 0 || retries < 0 || rateLimitedWaits < 0 || compressedBytes < 0) {
            throw new IllegalArgumentException("fetch counters must not be negative");
        }
        Objects.requireNonNull(duration, "duration");
    }

    public static FetchStats none() {
        return new FetchStats(0, 0, 0, 0, Duration.ZERO);
    }
}
```

`FetchResult.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import java.net.URI;
import java.util.Objects;

/** A finished fetch: 200 with staged content, or 304 with none. Closing it deletes the staged content. */
public record FetchResult(int httpStatus, URI finalUri, String etag, String lastModified, StagedContent content,
        FetchStats stats) implements AutoCloseable {

    public FetchResult {
        Objects.requireNonNull(finalUri, "finalUri");
        Objects.requireNonNull(stats, "stats");
        if (httpStatus == 200 && content == null) {
            throw new IllegalArgumentException("a 200 result needs content");
        }
        if (httpStatus == 304 && content != null) {
            throw new IllegalArgumentException("a 304 result has no content");
        }
        if (httpStatus != 200 && httpStatus != 304) {
            throw new IllegalArgumentException("a fetch result is 200 or 304, not " + httpStatus);
        }
    }

    public boolean notModified() {
        return httpStatus == 304;
    }

    @Override
    public void close() {
        if (content != null) {
            content.close();
        }
    }
}
```

`FetchFailedException.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A classified fetch failure. The detail is bounded and single-line; it never holds body bytes or headers. */
@Implements({"REL-03"})
public final class FetchFailedException extends Exception {
    private static final long serialVersionUID = 1L;
    private static final int MAX_DETAIL = 500;

    private final FailureClass failureClass;
    private final Integer httpStatus;
    private final transient FetchStats stats;

    public FetchFailedException(FailureClass failureClass, String detail, Integer httpStatus, FetchStats stats,
            Throwable cause) {
        super(bounded(detail), cause);
        this.failureClass = Objects.requireNonNull(failureClass, "failureClass");
        this.httpStatus = httpStatus;
        this.stats = Objects.requireNonNull(stats, "stats");
    }

    public FailureClass failureClass() {
        return failureClass;
    }

    public Integer httpStatus() {
        return httpStatus;
    }

    public FetchStats stats() {
        return stats;
    }

    public FetchFailedException withStats(FetchStats newStats) {
        return new FetchFailedException(failureClass, getMessage(), httpStatus, newStats, getCause());
    }

    static String bounded(String detail) {
        String single = detail == null || detail.isBlank() ? "no detail" : detail.replaceAll("[\\r\\n\\t]+", " ");
        return single.length() <= MAX_DETAIL ? single : single.substring(0, MAX_DETAIL);
    }
}
```

`platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application/port/SourceFetcher.java`:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;

/** The only way core reaches the network. The adapter is the only outbound HTTP path in the platform (SEC-09). */
@Implements({"ING-06", "SEC-09"})
public interface SourceFetcher {
    FetchResult fetch(FetchRequest request) throws FetchFailedException;
}
```

- [ ] **Step 4: Write the test helpers and the shared TLS upstream**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/testing/TlsUpstreams.java`:

```java
package io.github.mjh5153.comply.adapters.fetch.testing;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.net.SocketFactory;
import okhttp3.Dns;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;

/**
 * Upstreams for tests, so no test ever contacts a live authority (PRE-06, TEST-16). WireMock serves HTTPS on
 * 127.0.0.1 with a certificate from a test CA for the two registry host names. The fetcher under test gets a stub
 * DNS (registry names resolve to {@link #TEST_ADDRESS}, a documentation address) and a socket factory that records
 * the address the fetcher asked for and connects to WireMock instead. TLS still verifies the certificate chain and
 * the host name against the test CA.
 */
@Implements({"TEST-16", "PRE-06"})
public final class TlsUpstreams implements AutoCloseable {
    public static final String TEST_ADDRESS = "203.0.113.10";
    private static final char[] PASSWORD = "test-only-keystore".toCharArray();

    private final HeldCertificate root;
    private final WireMockServer server;
    private final Path keystore;
    private final List<String> lookups = Collections.synchronizedList(new ArrayList<>());
    private final List<InetSocketAddress> connections = Collections.synchronizedList(new ArrayList<>());

    private TlsUpstreams(HeldCertificate root, WireMockServer server, Path keystore) {
        this.root = root;
        this.server = server;
        this.keystore = keystore;
    }

    public static TlsUpstreams start() {
        try {
            HeldCertificate root = new HeldCertificate.Builder().certificateAuthority(0)
                    .commonName("comply test root").build();
            HeldCertificate leaf = new HeldCertificate.Builder().commonName("comply test upstream")
                    .addSubjectAlternativeName("raw.githubusercontent.com")
                    .addSubjectAlternativeName("www.ecfr.gov")
                    .signedBy(root).build();
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            store.setKeyEntry("upstream", leaf.keyPair().getPrivate(), PASSWORD,
                    new Certificate[] {leaf.certificate(), root.certificate()});
            Path keystore = Files.createTempFile("comply-upstream-", ".p12");
            try (OutputStream out = Files.newOutputStream(keystore)) {
                store.store(out, PASSWORD);
            }
            WireMockServer server = new WireMockServer(WireMockConfiguration.options()
                    .httpDisabled(true)
                    .dynamicHttpsPort()
                    .bindAddress("127.0.0.1")
                    .gzipDisabled(true)
                    .keystoreType("PKCS12")
                    .keystorePath(keystore.toString())
                    .keystorePassword(new String(PASSWORD))
                    .keyManagerPassword(new String(PASSWORD)));
            server.start();
            return new TlsUpstreams(root, server, keystore);
        } catch (Exception e) {
            throw new IllegalStateException("cannot start TLS upstreams", e);
        }
    }

    public WireMockServer wireMock() {
        return server;
    }

    /** Every name resolves to the documentation address; connections go to WireMock; the test CA is trusted. */
    public FetcherNetwork network() {
        return networkResolvingTo(TEST_ADDRESS);
    }

    /** DNS answers with exactly these addresses (literals), for blocked-address tests. */
    public FetcherNetwork networkResolvingTo(String... addresses) {
        HandshakeCertificates trusted = new HandshakeCertificates.Builder()
                .addTrustedCertificate(root.certificate()).build();
        return new FetcherNetwork(stubDns(addresses), new RoutingSocketFactory(),
                trusted.sslSocketFactory(), trusted.trustManager());
    }

    /** Trusts a different CA, so the WireMock certificate fails verification. */
    public FetcherNetwork untrustedNetwork() {
        HeldCertificate otherRoot = new HeldCertificate.Builder().certificateAuthority(0)
                .commonName("some other root").build();
        HandshakeCertificates trusted = new HandshakeCertificates.Builder()
                .addTrustedCertificate(otherRoot.certificate()).build();
        return new FetcherNetwork(stubDns(TEST_ADDRESS), new RoutingSocketFactory(),
                trusted.sslSocketFactory(), trusted.trustManager());
    }

    /** Host names the fetcher asked DNS for, in order. */
    public List<String> lookups() {
        return List.copyOf(lookups);
    }

    /** Addresses the fetcher tried to connect to (before routing to WireMock), in order. */
    public List<InetSocketAddress> connections() {
        return List.copyOf(connections);
    }

    /** Forgets recorded lookups, connections and WireMock requests and stubs. */
    public void reset() {
        lookups.clear();
        connections.clear();
        server.resetAll();
    }

    @Override
    public void close() {
        server.stop();
        try {
            Files.deleteIfExists(keystore);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Dns stubDns(String... addresses) {
        return hostname -> {
            lookups.add(hostname);
            List<InetAddress> answer = new ArrayList<>();
            for (String literal : addresses) {
                try {
                    answer.add(InetAddress.getByAddress(hostname, InetAddress.getByName(literal).getAddress()));
                } catch (UnknownHostException e) {
                    throw new IllegalArgumentException("not an address literal: " + literal, e);
                }
            }
            return answer;
        };
    }

    private final class RoutingSocketFactory extends SocketFactory {
        @Override
        public Socket createSocket() {
            return new Socket() {
                @Override
                public void connect(SocketAddress endpoint, int timeout) throws IOException {
                    connections.add((InetSocketAddress) endpoint);
                    super.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.httpsPort()), timeout);
                }
            };
        }

        @Override
        public Socket createSocket(String host, int port) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }

        @Override
        public Socket createSocket(InetAddress host, int port) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
            throw new UnsupportedOperationException("the fetcher must create unconnected sockets");
        }
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/MutableClock.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock tests move by hand. */
public final class MutableClock extends Clock {
    private Instant now;

    public MutableClock(Instant start) {
        this.now = start;
    }

    public synchronized void advance(Duration by) {
        now = now.plus(by);
    }

    @Override
    public synchronized Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException();
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/FetcherFixtures.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/** Shared builders for fetcher tests. Only {@link #fetcher} knows the SecureFetcher constructor. */
final class FetcherFixtures {
    static final String USER_AGENT = "ComplyIngestion/test (+https://github.com/mjh5153/comply-api-blueprint)";
    static final String BASE = "https://www.ecfr.gov/api/versioner/v1/";
    static final AllowRule ECFR = new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/",
            List.of("part=160", "part=162", "part=164"));
    static final List<String> MIME = List.of("application/json", "application/xml");

    private FetcherFixtures() {
    }

    static FetchRequest request(String pathAndQuery) {
        return new FetchRequest(URI.create(BASE + pathAndQuery), ECFR, MIME, 600, null, null);
    }

    static FetchLimits small() {
        return new FetchLimits(Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(5), 1024, 4096, 3);
    }

    static SecureFetcher fetcher(FetcherNetwork network, FetchLimits limits, Path tempDir) {
        return new SecureFetcher(network, limits, new HostRateLimiter(Clock.systemUTC(), Sleeper.system()),
                Clock.systemUTC(), USER_AGENT, tempDir);
    }

    static FetchFailedException failureOf(SecureFetcher fetcher, FetchRequest request) {
        try (FetchResult result = fetcher.fetch(request)) {
            throw new AssertionError("expected a failure, got HTTP " + result.httpStatus());
        } catch (FetchFailedException e) {
            return e;
        }
    }
}
```

- [ ] **Step 5: Write the failing unit tests for the rate limiter, address checks and staging**

`HostRateLimiterTest.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-09"})
class HostRateLimiterTest {

    @Test
    @Tag("ING-09")
    void ING09_requestsToOneHostAreSpacedByTheSourceRateAndHostsAreIndependent() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T00:00:00Z"));
        List<Duration> slept = new ArrayList<>();
        HostRateLimiter limiter = new HostRateLimiter(clock, d -> {
            slept.add(d);
            clock.advance(d);
        });

        assertThat(limiter.acquire("www.ecfr.gov", 6)).isEqualTo(Duration.ZERO);
        assertThat(limiter.acquire("www.ecfr.gov", 6)).isEqualTo(Duration.ofSeconds(10));
        assertThat(limiter.acquire("raw.githubusercontent.com", 6)).isEqualTo(Duration.ZERO);
        clock.advance(Duration.ofSeconds(30));
        assertThat(limiter.acquire("www.ecfr.gov", 6)).isEqualTo(Duration.ZERO);
        assertThat(limiter.acquire("www.ecfr.gov", 60)).isEqualTo(Duration.ofSeconds(10));
        assertThat(slept).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(10));
    }
}
```

The last call waits 10 s because the previous request on that host reserved a 10-second slot at 6 per minute; the new rate applies from the next slot on.

`BlockedAddressesTest.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.net.InetAddress;
import java.util.List;
import okhttp3.Dns;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-07", "SEC-13"})
class BlockedAddressesTest {

    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    void ING07_SEC13_everyPrivateLoopbackLinkLocalMetadataAndReservedClassIsBlocked() throws Exception {
        for (String blocked : List.of("0.0.0.0", "127.0.0.1", "127.255.255.254", "10.1.2.3", "172.16.0.1",
                "172.31.255.255", "192.168.1.1", "100.64.0.1", "169.254.169.254", "192.0.0.8", "198.18.0.1",
                "224.0.0.1", "240.0.0.1", "255.255.255.255", "::", "::1", "fe80::1", "fc00::1", "fd00:ec2::254",
                "ff02::1", "fec0::1", "::ffff:127.0.0.1", "::ffff:169.254.169.254", "64:ff9b::a9fe:a9fe",
                "::7f00:1", "2002:a9fe:a9fe::1")) {
            assertThat(BlockedAddresses.isBlocked(InetAddress.getByName(blocked))).as(blocked).isTrue();
        }
        for (String allowed : List.of("203.0.113.10", "8.8.8.8", "172.32.0.1", "100.128.0.1",
                "2606:4700:4700::1111", "64:ff9b::808:808")) {
            assertThat(BlockedAddresses.isBlocked(InetAddress.getByName(allowed))).as(allowed).isFalse();
        }
        for (String name : List.of("localhost", "LOCALHOST.", "x.localhost", "metadata.google.internal",
                "anything.internal")) {
            assertThat(BlockedAddresses.isBlockedName(name)).as(name).isTrue();
        }
        assertThat(BlockedAddresses.isBlockedName("www.ecfr.gov")).isFalse();
    }

    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    void ING07_SEC13_validatingDnsRejectsTheWholeAnswerWhenAnyAddressIsBlocked() throws Exception {
        Dns mixed = host -> List.of(InetAddress.getByName("203.0.113.10"), InetAddress.getByName("10.0.0.1"));
        assertThatThrownBy(() -> new ValidatingDns(mixed).lookup("www.ecfr.gov"))
                .isInstanceOf(BlockedAddressException.class);
        Dns clean = host -> List.of(InetAddress.getByName("203.0.113.10"));
        assertThat(new ValidatingDns(clean).lookup("www.ecfr.gov")).hasSize(1);
        assertThatThrownBy(() -> new ValidatingDns(clean).lookup("metadata.google.internal"))
                .isInstanceOf(BlockedAddressException.class);
        assertThatThrownBy(() -> new ValidatingDns(host -> List.of()).lookup("www.ecfr.gov"))
                .isInstanceOf(java.net.UnknownHostException.class);
    }
}
```

Documentation ranges (`192.0.2.0/24`, `198.51.100.0/24`, `203.0.113.0/24`) are not blocked: they are never routed on the internet, and the tests need one unblocked address that is guaranteed not to be a real host.

`TempFileStagedContentTest.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-11"})
class TempFileStagedContentTest {

    @TempDir
    Path dir;

    @Test
    @Tag("ING-11")
    void ING11_bytesStreamToAPrivateTempFileWhileTheirHashIsComputedAndCloseDeletesIt() throws Exception {
        byte[] body = "<part>164</part>".getBytes(StandardCharsets.UTF_8);
        TempFileStagedContent staged = TempFileStagedContent.stage(dir, new ByteArrayInputStream(body),
                "application/xml", null);
        assertThat(staged.sha256()).isEqualTo(ContentHash.of(body));
        assertThat(staged.bytes()).isEqualTo(body.length);
        assertThat(staged.compressedBytes()).isEqualTo(body.length);
        assertThat(staged.contentType()).isEqualTo("application/xml");
        try (InputStream in = staged.open()) {
            assertThat(in.readAllBytes()).isEqualTo(body);
        }
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(staged.path()))).isEqualTo("rw-------");
        staged.close();
        assertThat(staged.path()).doesNotExist();
    }

    @Test
    @Tag("ING-11")
    void ING11_aFailedStreamLeavesNoTempFile() {
        InputStream failing = new InputStream() {
            private int left = 100;

            @Override
            public int read() throws IOException {
                if (left-- == 0) {
                    throw new IOException("connection reset");
                }
                return 'x';
            }
        };
        assertThatThrownBy(() -> TempFileStagedContent.stage(dir, failing, "application/xml", null))
                .isInstanceOf(IOException.class);
        try (Stream<Path> left = Files.list(dir)) {
            assertThat(left).isEmpty();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
```

- [ ] **Step 6: Write the failing fetcher policy test**

`SecureFetcherPolicyTest.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.failureOf;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.fetcher;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-06", "ING-07", "ING-08", "SEC-11", "SEC-12", "SEC-13", "SEC-14", "SEC-16", "NG-01",
        "DEC-CRAWL-SCOPE", "TEST-16", "PRE-06"})
class SecureFetcherPolicyTest {

    static TlsUpstreams upstreams;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void start() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stop() {
        upstreams.close();
    }

    @BeforeEach
    void reset() {
        upstreams.reset();
    }

    SecureFetcher fetcher() {
        return FetcherFixtures.fetcher(upstreams.network(), FetchLimits.production(), tempDir);
    }

    void redirect(String path, String location) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(path))
                .willReturn(aResponse().withStatus(302).withHeader("Location", location)
                        .withHeader("Set-Cookie", "session=abc; Path=/")));
    }

    void xml(String path, String body) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(path))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/xml")
                        .withHeader("ETag", "\"v2\"").withBody(body)));
    }

    @Test
    @Tag("ING-06")
    @Tag("SEC-11")
    @Tag("SEC-12")
    void ING06_SEC11_SEC12_redirectsAreFollowedOnlyInsideTheAllowRuleAndAtMostThreeTimes() throws Exception {
        redirect("/api/versioner/v1/a", "/api/versioner/v1/b?part=160");
        xml("/api/versioner/v1/b", "<ok/>");
        try (FetchResult result = fetcher().fetch(request("a?part=160"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
            assertThat(result.finalUri()).hasToString(FetcherFixtures.BASE + "b?part=160");
        }

        for (String escape : List.of(
                "http://www.ecfr.gov/api/versioner/v1/b?part=160",
                "https://evil.example/api/versioner/v1/b?part=160",
                "https://www.ecfr.gov:8443/api/versioner/v1/b?part=160",
                "https://www.ecfr.gov/api/search/v1/b?part=160",
                "https://www.ecfr.gov/api/versioner/v1/b?part=170",
                "https://www.ecfr.gov/api/versioner/v1/%2e%2e/admin?part=160")) {
            upstreams.reset();
            redirect("/api/versioner/v1/a", escape);
            assertThat(failureOf(fetcher(), request("a?part=160")).failureClass()).as(escape)
                    .isEqualTo(FailureClass.POLICY_REJECTED);
            assertThat(upstreams.wireMock().getAllServeEvents()).as(escape).hasSize(1);
            assertThat(upstreams.lookups()).as(escape).containsOnly("www.ecfr.gov");
        }

        upstreams.reset();
        redirect("/api/versioner/v1/r1", "/api/versioner/v1/r2?part=160");
        redirect("/api/versioner/v1/r2", "/api/versioner/v1/r3?part=160");
        redirect("/api/versioner/v1/r3", "/api/versioner/v1/r4?part=160");
        redirect("/api/versioner/v1/r4", "/api/versioner/v1/r5?part=160");
        xml("/api/versioner/v1/r5", "<ok/>");
        assertThat(failureOf(fetcher(), request("r1?part=160")).failureClass())
                .isEqualTo(FailureClass.POLICY_REJECTED);
        assertThat(upstreams.wireMock().getAllServeEvents()).as("initial request plus 3 redirects").hasSize(4);
    }

    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    void ING07_SEC13_blockedAnswersIpLiteralsAndBadCertificatesAreRejectedAndOnlyTheValidatedAddressIsUsed()
            throws Exception {
        for (String blocked : List.of("127.0.0.1", "10.1.2.3", "169.254.169.254", "::1", "fd00:ec2::254",
                "100.64.0.1")) {
            upstreams.reset();
            SecureFetcher fetcher = FetcherFixtures.fetcher(upstreams.networkResolvingTo(blocked),
                    FetchLimits.production(), tempDir);
            assertThat(failureOf(fetcher, request("x?part=160")).failureClass()).as(blocked)
                    .isEqualTo(FailureClass.POLICY_REJECTED);
            assertThat(upstreams.connections()).as(blocked).isEmpty();
        }

        upstreams.reset();
        AllowRule literal = new AllowRule("127.0.0.1", 443, "/x/", List.of());
        FetchRequest toLiteral = new FetchRequest(URI.create("https://127.0.0.1/x/y"), literal, FetcherFixtures.MIME,
                600, null, null);
        assertThat(failureOf(fetcher(), toLiteral).failureClass()).isEqualTo(FailureClass.POLICY_REJECTED);
        assertThat(upstreams.lookups()).isEmpty();
        assertThat(upstreams.connections()).isEmpty();

        upstreams.reset();
        xml("/api/versioner/v1/x", "<ok/>");
        SecureFetcher untrusted = FetcherFixtures.fetcher(upstreams.untrustedNetwork(), FetchLimits.production(),
                tempDir);
        assertThat(failureOf(untrusted, request("x?part=160")).failureClass())
                .as("certificate from an untrusted CA").isEqualTo(FailureClass.POLICY_REJECTED);

        AllowRule otherHost = new AllowRule("www.federalregister.gov", 443, "/api/", List.of());
        FetchRequest wrongName = new FetchRequest(URI.create("https://www.federalregister.gov/api/x"), otherHost,
                FetcherFixtures.MIME, 600, null, null);
        assertThat(failureOf(fetcher(), wrongName).failureClass())
                .as("certificate valid, but not for this host name").isEqualTo(FailureClass.POLICY_REJECTED);

        upstreams.reset();
        xml("/api/versioner/v1/x", "<ok/>");
        try (FetchResult ok = fetcher().fetch(request("x?part=160"))) {
            assertThat(ok.httpStatus()).isEqualTo(200);
        }
        assertThat(upstreams.connections()).extracting(InetSocketAddress::getAddress)
                .extracting(a -> a.getHostAddress()).containsOnly(TlsUpstreams.TEST_ADDRESS);
        assertThat(upstreams.connections()).extracting(InetSocketAddress::getPort).containsOnly(443);
    }

    @Test
    @Tag("ING-08")
    @Tag("SEC-14")
    void ING08_SEC14_everyHopCarriesTheExactUserAgentAndNoCookieOrAuthorizationAnd304IsNotModified()
            throws Exception {
        redirect("/api/versioner/v1/a", "/api/versioner/v1/b?part=160");
        upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/b"))
                .withHeader("If-None-Match", equalTo("\"v1\""))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", "\"v1\"")));
        FetchRequest conditional = new FetchRequest(URI.create(FetcherFixtures.BASE + "a?part=160"),
                FetcherFixtures.ECFR, FetcherFixtures.MIME, 600, "\"v1\"", "Fri, 20 Nov 2026 00:00:00 GMT");

        try (FetchResult result = fetcher().fetch(conditional)) {
            assertThat(result.notModified()).isTrue();
            assertThat(result.content()).isNull();
            assertThat(result.etag()).isEqualTo("\"v1\"");
        }
        for (String path : List.of("/api/versioner/v1/a", "/api/versioner/v1/b")) {
            upstreams.wireMock().verify(getRequestedFor(urlPathEqualTo(path))
                    .withHeader("User-Agent", equalTo(FetcherFixtures.USER_AGENT))
                    .withHeader("Accept", equalTo("application/json, application/xml"))
                    .withHeader("If-None-Match", equalTo("\"v1\""))
                    .withHeader("If-Modified-Since", equalTo("Fri, 20 Nov 2026 00:00:00 GMT"))
                    .withHeader("Cookie", absent())
                    .withHeader("Authorization", absent())
                    .withHeader("Proxy-Authorization", absent()));
        }
    }

    @Test
    @Tag("SEC-16")
    @Tag("NG-01")
    @Tag("DEC-CRAWL-SCOPE")
    void SEC16_NG01_DECCRAWLSCOPE_aPageFullOfLinksIsStoredAsBytesAndCausesExactlyOneRequest() throws Exception {
        StringBuilder page = new StringBuilder("<html><body>");
        for (int i = 0; i < 50; i++) {
            page.append("<a href=\"/api/versioner/v1/x").append(i).append("?part=160\">x</a>")
                    .append("<img src=\"/api/versioner/v1/i").append(i).append("?part=160\">");
        }
        page.append("<script src=\"/api/versioner/v1/s.js?part=160\"></script></body></html>");
        xml("/api/versioner/v1/page", page.toString());

        try (FetchResult result = fetcher().fetch(request("page?part=160"));
                InputStream in = result.content().open()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(page.toString());
        }
        assertThat(upstreams.wireMock().getAllServeEvents()).hasSize(1);
        assertThat(upstreams.lookups()).hasSize(1);
    }
}
```

- [ ] **Step 7: Run to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='HostRateLimiterTest,BlockedAddressesTest,TempFileStagedContentTest,SecureFetcherPolicyTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class FetcherNetwork`.

- [ ] **Step 8: Implement the network pieces**

`FetchLimits.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Objects;

/** Hard limits on one fetch, including every retry and redirect (SEC-15, ING-10). */
@Implements({"SEC-15", "ING-10"})
public record FetchLimits(Duration connect, Duration read, Duration total, long maxCompressedBytes,
        long maxDecompressedBytes, int maxRedirects) {

    public FetchLimits {
        Objects.requireNonNull(connect, "connect");
        Objects.requireNonNull(read, "read");
        Objects.requireNonNull(total, "total");
        if (maxCompressedBytes < 1 || maxDecompressedBytes < maxCompressedBytes) {
            throw new IllegalArgumentException("byte limits must be positive and decompressed >= compressed");
        }
        if (maxRedirects < 0 || maxRedirects > 3) {
            throw new IllegalArgumentException("at most 3 redirects are allowed");
        }
    }

    public static FetchLimits production() {
        return new FetchLimits(Duration.ofSeconds(10), Duration.ofSeconds(60), Duration.ofMinutes(5),
                50L * 1024 * 1024, 200L * 1024 * 1024, 3);
    }
}
```

`Sleeper.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import java.time.Duration;

/** Waits; replaced in tests so rate-limit and retry waits take no real time. */
public interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;

    static Sleeper system() {
        return duration -> Thread.sleep(duration.toMillis());
    }
}
```

`HostRateLimiter.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A token bucket of size one per host: requests to one host are at least 60 s / maxPerMinute apart (ING-09). Every
 * attempt and every redirect hop takes a token. Returns how long the caller waited.
 */
@Implements({"ING-09"})
public final class HostRateLimiter {
    private final Clock clock;
    private final Sleeper sleeper;
    private final Map<String, Instant> nextSlot = new HashMap<>();

    public HostRateLimiter(Clock clock, Sleeper sleeper) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    public synchronized Duration acquire(String host, int maxPerMinute) throws InterruptedException {
        if (maxPerMinute < 1) {
            throw new IllegalArgumentException("maxPerMinute must be positive");
        }
        Instant now = clock.instant();
        Instant slot = nextSlot.getOrDefault(host, now);
        Duration wait = slot.isAfter(now) ? Duration.between(now, slot) : Duration.ZERO;
        if (!wait.isZero()) {
            sleeper.sleep(wait);
        }
        Instant start = slot.isAfter(now) ? slot : now;
        nextSlot.put(host, start.plus(Duration.ofMinutes(1).dividedBy(maxPerMinute)));
        return wait;
    }
}
```

`BlockedAddressException.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import java.net.UnknownHostException;

/** A DNS answer or host name the fetcher must not connect to. An UnknownHostException so OkHttp passes it through. */
public final class BlockedAddressException extends UnknownHostException {
    private static final long serialVersionUID = 1L;

    public BlockedAddressException(String message) {
        super(message);
    }
}
```

`BlockedAddresses.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Addresses and names the fetcher never connects to (SEC-13, ING-07): unspecified, loopback, private, carrier-grade
 * NAT, link-local (including the cloud metadata address), IETF protocol assignments, benchmarking, multicast and
 * reserved ranges, plus IPv4 embedded in IPv6 (mapped, compatible, NAT64, 6to4). Documentation ranges are allowed.
 */
@Implements({"SEC-13", "ING-07"})
public final class BlockedAddresses {
    private record Cidr(byte[] network, int prefix) {
        boolean contains(byte[] address) {
            if (address.length != network.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xff << (8 - rest)) & 0xff;
            return (address[full] & mask) == (network[full] & mask);
        }
    }

    private static final List<Cidr> BLOCKED = List.of(
            cidr("0.0.0.0", 8), cidr("10.0.0.0", 8), cidr("100.64.0.0", 10), cidr("127.0.0.0", 8),
            cidr("169.254.0.0", 16), cidr("172.16.0.0", 12), cidr("192.0.0.0", 24), cidr("192.168.0.0", 16),
            cidr("198.18.0.0", 15), cidr("224.0.0.0", 4), cidr("240.0.0.0", 4),
            cidr("::", 128), cidr("::1", 128), cidr("fe80::", 10), cidr("fec0::", 10), cidr("fc00::", 7),
            cidr("ff00::", 8));
    private static final Cidr V4_COMPATIBLE = cidr("::", 96);
    private static final Cidr NAT64 = cidr("64:ff9b::", 96);
    private static final Cidr SIX_TO_FOUR = cidr("2002::", 16);

    private BlockedAddresses() {
    }

    public static boolean isBlocked(InetAddress address) {
        byte[] bytes = address.getAddress();
        for (Cidr cidr : BLOCKED) {
            if (cidr.contains(bytes)) {
                return true;
            }
        }
        if (address instanceof Inet6Address) {
            if (V4_COMPATIBLE.contains(bytes) || NAT64.contains(bytes)) {
                return isBlocked(v4(Arrays.copyOfRange(bytes, 12, 16)));
            }
            if (SIX_TO_FOUR.contains(bytes)) {
                return isBlocked(v4(Arrays.copyOfRange(bytes, 2, 6)));
            }
        }
        return false;
    }

    public static boolean isBlockedName(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        return name.equals("localhost") || name.endsWith(".localhost") || name.endsWith(".internal");
    }

    private static InetAddress v4(byte[] bytes) {
        try {
            return Inet4Address.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cidr cidr(String literal, int prefix) {
        try {
            return new Cidr(InetAddress.getByName(literal).getAddress(), prefix);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
```

`metadata.google.internal` is covered by the `.internal` suffix. `InetAddress.getByName` on a literal does no DNS lookup, and Java turns `::ffff:a.b.c.d` into an `Inet4Address`, so mapped addresses hit the IPv4 rules directly.

`ValidatingDns.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import okhttp3.Dns;

/**
 * Resolves once and rejects the whole answer if any address is blocked. OkHttp connects only to the addresses this
 * returns, so there is no second resolution between the check and the connection (SEC-13, ING-07). TLS still checks
 * the certificate against the host name.
 */
@Implements({"SEC-13", "ING-07"})
public final class ValidatingDns implements Dns {
    private final Dns delegate;

    public ValidatingDns(Dns delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        if (BlockedAddresses.isBlockedName(hostname)) {
            throw new BlockedAddressException("blocked host name " + hostname);
        }
        List<InetAddress> addresses = delegate.lookup(hostname);
        if (addresses.isEmpty()) {
            throw new UnknownHostException("no addresses for " + hostname);
        }
        for (InetAddress address : addresses) {
            if (BlockedAddresses.isBlocked(address)) {
                throw new BlockedAddressException(hostname + " resolved to a blocked address");
            }
        }
        return List.copyOf(addresses);
    }
}
```

`FetcherNetwork.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import java.security.KeyStore;
import java.util.Objects;
import javax.net.SocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.Dns;

/** DNS, sockets and trust for the fetcher. Production uses the system resolver and the JDK trust store. */
public record FetcherNetwork(Dns dns, SocketFactory socketFactory, SSLSocketFactory sslSocketFactory,
        X509TrustManager trustManager) {

    public FetcherNetwork {
        Objects.requireNonNull(dns, "dns");
        Objects.requireNonNull(socketFactory, "socketFactory");
        Objects.requireNonNull(sslSocketFactory, "sslSocketFactory");
        Objects.requireNonNull(trustManager, "trustManager");
    }

    public static FetcherNetwork system() {
        try {
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init((KeyStore) null);
            X509TrustManager trust = null;
            for (TrustManager manager : factory.getTrustManagers()) {
                if (manager instanceof X509TrustManager x509) {
                    trust = x509;
                }
            }
            if (trust == null) {
                throw new IllegalStateException("no X509 trust manager");
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[] {trust}, null);
            return new FetcherNetwork(Dns.SYSTEM, SocketFactory.getDefault(), context.getSocketFactory(), trust);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("cannot initialize TLS", e);
        }
    }
}
```

`TempFileStagedContent.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.LongSupplier;

/** Streams a body to an owner-only temp file while hashing it (ING-11). Close deletes the file. */
@Implements({"ING-11"})
public final class TempFileStagedContent implements StagedContent {
    private final Path path;
    private final ContentHash sha256;
    private final long bytes;
    private final long compressedBytes;
    private final String contentType;

    private TempFileStagedContent(Path path, ContentHash sha256, long bytes, long compressedBytes,
            String contentType) {
        this.path = path;
        this.sha256 = sha256;
        this.bytes = bytes;
        this.compressedBytes = compressedBytes;
        this.contentType = contentType;
    }

    public static TempFileStagedContent stage(Path dir, InputStream body, String contentType,
            LongSupplier compressedBytes) throws IOException {
        Path file = Files.createTempFile(dir, "comply-fetch-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long written;
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(file), digest)) {
                written = body.transferTo(out);
            }
            ContentHash hash = new ContentHash("sha256:" + HexFormat.of().formatHex(digest.digest()));
            long compressed = compressedBytes == null ? written : compressedBytes.getAsLong();
            return new TempFileStagedContent(file, hash, written, compressed, contentType);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file);
            throw e;
        } catch (NoSuchAlgorithmException e) {
            Files.deleteIfExists(file);
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    Path path() {
        return path;
    }

    @Override
    public ContentHash sha256() {
        return sha256;
    }

    @Override
    public long bytes() {
        return bytes;
    }

    @Override
    public long compressedBytes() {
        return compressedBytes;
    }

    @Override
    public String contentType() {
        return contentType;
    }

    @Override
    public InputStream open() throws IOException {
        return Files.newInputStream(path);
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
```

- [ ] **Step 9: Implement `SecureFetcher` (policy version)**

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FailureClassifier;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import java.io.IOException;
import java.net.Proxy;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.ConnectionSpec;
import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * The platform's only outbound HTTP client (SEC-09). Every hop is checked against the source's allow rule before it
 * is sent; redirects are followed by hand, at most {@code maxRedirects} times (ING-06, SEC-11, SEC-12). DNS answers
 * are validated once and used as-is (SEC-13, ING-07). No proxy, cookies, credentials, cache or automatic retries;
 * the User-Agent is fixed (ING-08, SEC-14). The body is staged as bytes and never parsed or followed for links
 * (SEC-16, NG-01, DEC-CRAWL-SCOPE).
 */
@Implements({"ING-06", "ING-07", "ING-08", "SEC-09", "SEC-11", "SEC-12", "SEC-13", "SEC-14", "SEC-16", "NG-01",
        "DEC-CRAWL-SCOPE"})
public final class SecureFetcher implements SourceFetcher {
    public static final String VERSION = "secure-fetcher/1";
    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    private final OkHttpClient client;
    private final FetchLimits limits;
    private final HostRateLimiter rateLimiter;
    private final Clock clock;
    private final String userAgent;
    private final Path tempDir;

    public SecureFetcher(FetcherNetwork network, FetchLimits limits, HostRateLimiter rateLimiter, Clock clock,
            String userAgent, Path tempDir) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
        this.tempDir = Objects.requireNonNull(tempDir, "tempDir");
        this.client = new OkHttpClient.Builder()
                .dns(new ValidatingDns(network.dns()))
                .socketFactory(network.socketFactory())
                .sslSocketFactory(network.sslSocketFactory(), network.trustManager())
                .proxy(Proxy.NO_PROXY)
                .cookieJar(CookieJar.NO_COOKIES)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .cache(null)
                .connectionSpecs(List.of(ConnectionSpec.MODERN_TLS))
                .protocols(List.of(Protocol.HTTP_1_1))
                .connectTimeout(limits.connect())
                .readTimeout(limits.read())
                .writeTimeout(limits.read())
                .callTimeout(limits.total())
                .build();
    }

    /** Mutable counters for one fetch call. */
    private static final class Tally {
        int attempts;
        int retries;
        int rateLimitedWaits;
        long compressedBytes;

        FetchStats stats(Instant started, Instant now) {
            return new FetchStats(attempts, retries, rateLimitedWaits, compressedBytes, Duration.between(started, now));
        }
    }

    @Override
    public FetchResult fetch(FetchRequest request) throws FetchFailedException {
        Instant started = clock.instant();
        Instant deadline = started.plus(limits.total());
        Tally tally = new Tally();
        try {
            FetchResult result = once(request, deadline, tally);
            return new FetchResult(result.httpStatus(), result.finalUri(), result.etag(), result.lastModified(),
                    result.content(), tally.stats(started, clock.instant()));
        } catch (FetchFailedException e) {
            throw e.withStats(tally.stats(started, clock.instant()));
        }
    }

    private FetchResult once(FetchRequest request, Instant deadline, Tally tally) throws FetchFailedException {
        tally.attempts++;
        URI uri = request.uri();
        for (int hop = 0; ; hop++) {
            checkAllowed(request, uri);
            acquire(request, uri, tally);
            Duration remaining = Duration.between(clock.instant(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw failure(FailureClass.LIMIT_EXCEEDED, "total time limit reached", null, null);
            }
            Call call = client.newCall(build(request, uri));
            call.timeout().timeout(remaining.toMillis(), TimeUnit.MILLISECONDS);
            try (Response response = call.execute()) {
                int status = response.code();
                if (REDIRECTS.contains(status)) {
                    if (hop >= limits.maxRedirects()) {
                        throw failure(FailureClass.POLICY_REJECTED, "more than " + limits.maxRedirects()
                                + " redirects", status, null);
                    }
                    uri = nextHop(uri, response.header("Location"), status);
                    continue;
                }
                if (status == 304) {
                    return new FetchResult(304, uri, response.header("ETag"), response.header("Last-Modified"), null,
                            FetchStats.none());
                }
                if (status != 200) {
                    throw failure(FailureClassifier.forStatus(status), "HTTP " + status, status, null);
                }
                StagedContent content = stage(response.body(), response.header("Content-Type"), tally);
                return new FetchResult(200, uri, response.header("ETag"), response.header("Last-Modified"), content,
                        FetchStats.none());
            } catch (IOException e) {
                throw failure(classify(e), e.getClass().getSimpleName() + ": " + e.getMessage(), null, e);
            }
        }
    }

    private void checkAllowed(FetchRequest request, URI uri) throws FetchFailedException {
        String host = uri.getHost();
        if (host != null && (host.contains(":") || host.startsWith("[") || host.matches("^[0-9.]+$"))) {
            throw failure(FailureClass.POLICY_REJECTED, "IP literal hosts are not allowed", null, null);
        }
        if (!request.allow().permits(uri)) {
            throw failure(FailureClass.POLICY_REJECTED, "not permitted by the allow rule: " + uri, null, null);
        }
    }

    private void acquire(FetchRequest request, URI uri, Tally tally) throws FetchFailedException {
        try {
            if (!rateLimiter.acquire(uri.getHost(), request.maxRequestsPerMinute()).isZero()) {
                tally.rateLimitedWaits++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(FailureClass.TRANSIENT, "interrupted while rate limited", null, e);
        }
    }

    private Request build(FetchRequest request, URI uri) {
        Request.Builder builder = new Request.Builder().url(uri.toString()).get()
                .header("User-Agent", userAgent)
                .header("Accept", String.join(", ", request.mimeTypes()))
                .header("Accept-Encoding", "identity");
        if (request.etag() != null) {
            builder.header("If-None-Match", request.etag());
        }
        if (request.lastModified() != null) {
            builder.header("If-Modified-Since", request.lastModified());
        }
        return builder.build();
    }

    private URI nextHop(URI current, String location, int status) throws FetchFailedException {
        if (location == null || location.isBlank()) {
            throw failure(FailureClass.UPSTREAM_ERROR, "redirect without Location", status, null);
        }
        try {
            return current.resolve(new URI(location.trim()));
        } catch (java.net.URISyntaxException | IllegalArgumentException e) {
            throw failure(FailureClass.POLICY_REJECTED, "malformed redirect Location", status, e);
        }
    }

    private StagedContent stage(ResponseBody body, String contentType, Tally tally) throws IOException {
        TempFileStagedContent staged = TempFileStagedContent.stage(tempDir, body.byteStream(), contentType, null);
        tally.compressedBytes = staged.compressedBytes();
        return staged;
    }

    static FailureClass classify(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof BlockedAddressException || t instanceof SSLPeerUnverifiedException
                    || t instanceof SSLHandshakeException) {
                return FailureClass.POLICY_REJECTED;
            }
        }
        return FailureClass.TRANSIENT;
    }

    private static FetchFailedException failure(FailureClass failureClass, String detail, Integer status,
            Throwable cause) {
        return new FetchFailedException(failureClass, detail, status, FetchStats.none(), cause);
    }
}
```

Explicitly setting `Accept-Encoding` stops OkHttp from adding `gzip` and decompressing on its own; Task 4 takes over decompression so it can be limited.

- [ ] **Step 10: Run the fetcher tests**

Run the Step 7 command.
Expected: PASS (9 tests: HostRateLimiterTest 1, BlockedAddressesTest 2, TempFileStagedContentTest 2, SecureFetcherPolicyTest 4). If the wrong-host case fails with a class other than `POLICY_REJECTED`, print the exception chain: OkHttp may wrap the `SSLPeerUnverifiedException`; `classify` already walks causes, so add the exact wrapper type only if it is not an `IOException` subclass with that cause.

- [ ] **Step 11: Add the ArchUnit rule for OkHttp**

Add to `ArchitectureTest` (CUR-02 is already in the class `@Implements`):

```java
    @Test
    @Tag("CUR-02")
    void CUR02_onlyTheFetcherPackageUsesOkHttp() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackage(ROOT + ".adapters.fetch..")
                .should().dependOnClassesThat().resideInAPackage("okhttp3..")
                .check(classes);
        classes().that().haveFullyQualifiedName(ROOT + ".adapters.fetch.SecureFetcher")
                .should().dependOnClassesThat().resideInAPackage("okhttp3..")
                .check(classes);
    }
```

The second rule is the non-vacuity guard: if `SecureFetcher` moved, the first rule would silently cover nothing new.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 12: Commit**

```bash
git add platform/pom.xml platform/comply-adapters/pom.xml platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java
git commit -m "Add the secure fetcher with allow-rule redirects, validated DNS and test TLS upstreams"
```

---

### Task 4: Secure fetcher — size, time, encoding and MIME limits

**Files:**
- Create (adapters, `.../adapters/fetch/`): `LimitedInputStream.java`, `LimitExceededException.java`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcher.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherLimitsTest.java`

**Interfaces:**
- Consumes: everything from Task 3.
- Produces:
  - `LimitExceededException extends IOException` (`LimitExceededException(String message)`).
  - `LimitedInputStream(InputStream in, long limit, String what)`, `long count()`; reading past `limit` throws `LimitExceededException`.
  - `SecureFetcher` now sends `Accept-Encoding: gzip`, decodes `gzip`/`x-gzip` itself, enforces both byte limits while streaming, rejects a `Content-Length` over the compressed limit before reading, rejects a MIME type outside the source's list, and classifies limit and decoding failures. Constructor unchanged.

- [ ] **Step 1: Write the failing test**

`SecureFetcherLimitsTest.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.failureOf;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-10", "SEC-15"})
class SecureFetcherLimitsTest {

    static TlsUpstreams upstreams;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void start() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stop() {
        upstreams.close();
    }

    @BeforeEach
    void reset() {
        upstreams.reset();
    }

    @AfterEach
    void nothingIsLeftStaged() throws IOException {
        try (Stream<Path> left = Files.list(tempDir)) {
            assertThat(left).as("staged files after the test").isEmpty();
        }
    }

    SecureFetcher fetcher(FetchLimits limits) {
        return FetcherFixtures.fetcher(upstreams.network(), limits, tempDir);
    }

    void serve(ResponseDefinitionBuilder response) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/x")).willReturn(response));
    }

    static ResponseDefinitionBuilder xml() {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/xml");
    }

    static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(plain);
        }
        return out.toByteArray();
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_gzipIsDecodedByTheFetcherAndBothSizesAreReported() throws Exception {
        byte[] plain = "<part>164</part>".repeat(100).getBytes(StandardCharsets.UTF_8);
        byte[] packed = gzip(plain);
        serve(xml().withHeader("Content-Encoding", "gzip").withBody(packed));

        try (FetchResult result = fetcher(FetchLimits.production()).fetch(request("x?part=164"));
                InputStream in = result.content().open()) {
            assertThat(in.readAllBytes()).isEqualTo(plain);
            assertThat(result.content().bytes()).isEqualTo(plain.length);
            assertThat(result.content().compressedBytes()).isEqualTo(packed.length);
            assertThat(result.stats().compressedBytes()).isEqualTo(packed.length);
        }
        upstreams.wireMock().verify(getRequestedFor(urlPathEqualTo("/api/versioner/v1/x"))
                .withHeader("Accept-Encoding", equalTo("gzip")));
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_oversizedDeclaredStreamedAndDecompressedBodiesAreRejected() throws Exception {
        byte[] big = new byte[2000];
        Arrays.fill(big, (byte) 'x');

        serve(xml().withBody(big));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("Content-Length over the compressed limit").isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        serve(xml().withBody(big).withChunkedDribbleDelay(4, 20));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("chunked body over the compressed limit").isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        byte[] bomb = gzip(new byte[100_000]);
        assertThat(bomb.length).isLessThan(1024);
        serve(xml().withHeader("Content-Encoding", "gzip").withBody(bomb));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("decompressed size over the limit").isEqualTo(FailureClass.LIMIT_EXCEEDED);
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_unknownEncodingsBrokenGzipAndUnexpectedMimeTypesAreRejected() throws Exception {
        serve(xml().withHeader("Content-Encoding", "br").withBody("x"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .isEqualTo(FailureClass.UPSTREAM_ERROR);

        upstreams.reset();
        byte[] packed = gzip("<part>164</part>".repeat(50).getBytes(StandardCharsets.UTF_8));
        serve(xml().withHeader("Content-Encoding", "gzip").withBody(Arrays.copyOf(packed, packed.length / 2)));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .as("truncated gzip").isEqualTo(FailureClass.UPSTREAM_ERROR);

        upstreams.reset();
        serve(aResponse().withStatus(200).withHeader("Content-Type", "text/html").withBody("<html/>"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        serve(aResponse().withStatus(200).withBody("<x/>"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .as("no Content-Type").isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        serve(aResponse().withStatus(200).withHeader("Content-Type", "Application/XML; charset=utf-8")
                .withBody("<x/>"));
        try (FetchResult ok = fetcher(FetchLimits.production()).fetch(request("x?part=164"))) {
            assertThat(ok.content().contentType()).isEqualTo("application/xml");
        }
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_aStalledReadIsTransientAndTheTotalBudgetIsALimit() {
        serve(xml().withBody("<x/>").withFixedDelay(3000));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("read timeout 2 s").isEqualTo(FailureClass.TRANSIENT);

        FetchLimits shortTotal = new FetchLimits(Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(1),
                1024, 4096, 3);
        assertThat(failureOf(fetcher(shortTotal), request("x?part=164")).failureClass())
                .as("total budget 1 s").isEqualTo(FailureClass.LIMIT_EXCEEDED);
    }
}
```

`StagedContent.contentType()` holds the media type only, lower-cased and without parameters, so the manifest records one canonical value.

- [ ] **Step 2: Run to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=SecureFetcherLimitsTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. The gzip test fails on `Accept-Encoding` (`identity`), the size tests on `LIMIT_EXCEEDED` (the Task 3 fetcher has no limits) and the MIME test on `text/html` being accepted.

- [ ] **Step 3: Add the limit stream**

`LimitExceededException.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import java.io.IOException;

/** A body grew past a fetch limit. An IOException so it surfaces from the read that crossed the limit. */
public final class LimitExceededException extends IOException {
    private static final long serialVersionUID = 1L;

    public LimitExceededException(String message) {
        super(message);
    }
}
```

`LimitedInputStream.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Counts bytes read and fails the read that would pass {@code limit} (ING-10, SEC-15). */
@Implements({"ING-10", "SEC-15"})
public final class LimitedInputStream extends FilterInputStream {
    private final long limit;
    private final String what;
    private long count;

    public LimitedInputStream(InputStream in, long limit, String what) {
        super(in);
        this.limit = limit;
        this.what = what;
    }

    public long count() {
        return count;
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b >= 0) {
            add(1);
        }
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int n = super.read(buffer, offset, length);
        if (n > 0) {
            add(n);
        }
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        throw new IOException("skip is not supported");
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    private void add(long n) throws LimitExceededException {
        count += n;
        if (count > limit) {
            throw new LimitExceededException(what + " exceeds " + limit + " bytes");
        }
    }
}
```

- [ ] **Step 4: Enforce the limits in `SecureFetcher`**

Add imports:

```java
import java.io.EOFException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
```

In `build`, change the `Accept-Encoding` header to:

```java
                .header("Accept-Encoding", "gzip")
```

Setting it explicitly still stops OkHttp's transparent gzip, so the fetcher sees and counts the compressed bytes.

Replace the 200 branch of `once` (the two lines from `StagedContent content = stage(...)` to the `return`) with:

```java
                String mediaType = mediaType(response.header("Content-Type"));
                if (mediaType == null || !request.mimeTypes().contains(mediaType)) {
                    throw failure(FailureClass.LIMIT_EXCEEDED, "content type " + mediaType
                            + " is not one of " + request.mimeTypes(), status, null);
                }
                String declared = response.header("Content-Length");
                if (declared != null && declared.trim().matches("^[0-9]{1,19}$")
                        && Long.parseLong(declared.trim()) > limits.maxCompressedBytes()) {
                    throw failure(FailureClass.LIMIT_EXCEEDED, "declared length " + declared.trim()
                            + " exceeds " + limits.maxCompressedBytes(), status, null);
                }
                StagedContent content = stage(response.body(), mediaType, response.header("Content-Encoding"),
                        status, tally);
                return new FetchResult(200, uri, response.header("ETag"), response.header("Last-Modified"), content,
                        FetchStats.none());
```

Replace the `catch (IOException e)` block of `once` with:

```java
            } catch (IOException e) {
                boolean pastDeadline = !clock.instant().isBefore(deadline);
                throw failure(classify(e, pastDeadline), e.getClass().getSimpleName() + ": " + e.getMessage(), null,
                        e);
            }
```

Replace `stage` and `classify` with:

```java
    private StagedContent stage(ResponseBody body, String mediaType, String contentEncoding, int status, Tally tally)
            throws IOException, FetchFailedException {
        String encoding = contentEncoding == null ? "identity" : contentEncoding.trim().toLowerCase(Locale.ROOT);
        LimitedInputStream compressed = new LimitedInputStream(body.byteStream(), limits.maxCompressedBytes(),
                "compressed body");
        InputStream decoded;
        switch (encoding) {
            case "identity", "" -> decoded = compressed;
            case "gzip", "x-gzip" -> decoded = new GZIPInputStream(compressed);
            default -> throw failure(FailureClass.UPSTREAM_ERROR, "unsupported Content-Encoding " + encoding,
                    status, null);
        }
        LimitedInputStream limited = new LimitedInputStream(decoded, limits.maxDecompressedBytes(),
                "decompressed body");
        try {
            return TempFileStagedContent.stage(tempDir, limited, mediaType, compressed::count);
        } finally {
            tally.compressedBytes = compressed.count();
        }
    }

    static String mediaType(String contentType) {
        if (contentType == null) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        String type = (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).trim()
                .toLowerCase(Locale.ROOT);
        return type.isEmpty() ? null : type;
    }

    static FailureClass classify(Throwable error, boolean pastDeadline) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof LimitExceededException) {
                return FailureClass.LIMIT_EXCEEDED;
            }
            if (t instanceof BlockedAddressException || t instanceof SSLPeerUnverifiedException
                    || t instanceof SSLHandshakeException) {
                return FailureClass.POLICY_REJECTED;
            }
            if (t instanceof ZipException || t instanceof EOFException) {
                return FailureClass.UPSTREAM_ERROR;
            }
        }
        if (pastDeadline) {
            return FailureClass.LIMIT_EXCEEDED;
        }
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException) {
                return FailureClass.TRANSIENT;
            }
            if (t instanceof InterruptedIOException) {
                return FailureClass.LIMIT_EXCEEDED;
            }
        }
        return FailureClass.TRANSIENT;
    }
```

`GZIPInputStream`'s constructor reads the header, so a body that is not gzip at all fails there with `ZipException` and is classified `UPSTREAM_ERROR`. OkHttp's call timeout surfaces as an `InterruptedIOException` that is not a `SocketTimeoutException`; the deadline check runs first because the wall clock is past the budget when it fires.

- [ ] **Step 5: Run the fetcher tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='SecureFetcher*Test,TempFileStagedContentTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (10 tests: SecureFetcherLimitsTest 4, SecureFetcherPolicyTest 4, TempFileStagedContentTest 2). The policy tests serve `application/xml`, which the fixtures' MIME list allows.

- [ ] **Step 6: Commit**

```bash
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherLimitsTest.java
git commit -m "Enforce fetch size, time, encoding and MIME limits"
```

---

### Task 5: Secure fetcher — bounded retries with jitter and Retry-After

**Files:**
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcher.java` (constructor and `fetch`)
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/FetcherFixtures.java` (`fetcher` overloads)
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherRetryTest.java`

**Interfaces:**
- Consumes: `RetryPolicy` (Task 2), `Sleeper`, `HostRateLimiter`, `MutableClock` (Task 3).
- Produces:
  - `SecureFetcher(FetcherNetwork network, FetchLimits limits, RetryPolicy retryPolicy, HostRateLimiter rateLimiter, Sleeper sleeper, Clock clock, String userAgent, Path tempDir)`. This replaces the Task 3 constructor.
  - `FetcherFixtures.fetcher(network, limits, tempDir)` keeps its signature and now builds a single-attempt fetcher, so the Task 3 and 4 tests do not change. New overload `FetcherFixtures.fetcher(FetcherNetwork network, FetchLimits limits, RetryPolicy policy, Sleeper sleeper, Clock clock, Path tempDir)`.
  - A failure's `FetchStats` counts every attempt and retry.

- [ ] **Step 1: Write the failing test**

`SecureFetcherRetryTest.java`:

```java
package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.failureOf;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.RetryPolicy;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"REL-03", "REL-04", "REL-05"})
class SecureFetcherRetryTest {

    static TlsUpstreams upstreams;

    @TempDir
    Path tempDir;

    MutableClock clock;
    List<Duration> waits;
    SecureFetcher fetcher;

    @BeforeAll
    static void start() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stop() {
        upstreams.close();
    }

    @BeforeEach
    void setUp() {
        upstreams.reset();
        clock = new MutableClock(Instant.parse("2026-11-22T10:00:00Z"));
        waits = new ArrayList<>();
        fetcher = FetcherFixtures.fetcher(upstreams.network(), FetchLimits.production(),
                RetryPolicy.standard(new Random(3)), d -> {
                    waits.add(d);
                    clock.advance(d);
                }, clock, tempDir);
    }

    /** Responds with each response in turn, then repeats the last one. */
    void sequence(ResponseDefinitionBuilder... responses) {
        String state = STARTED;
        for (int i = 0; i < responses.length; i++) {
            String next = i + 1 < responses.length ? "step-" + (i + 1) : state;
            upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/x"))
                    .inScenario("retry").whenScenarioStateIs(state).willReturn(responses[i])
                    .willSetStateTo(next));
            state = next;
        }
    }

    static ResponseDefinitionBuilder status(int code) {
        return aResponse().withStatus(code);
    }

    static ResponseDefinitionBuilder ok() {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/xml").withBody("<ok/>");
    }

    @Test
    @Tag("REL-03")
    void REL03_transientFailuresAreRetriedUpToThreeAttemptsAndOthersAreNot() throws Exception {
        sequence(status(503), status(502), ok());
        try (FetchResult result = fetcher.fetch(request("x?part=164"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
            assertThat(result.stats().attempts()).isEqualTo(3);
            assertThat(result.stats().retries()).isEqualTo(2);
        }
        assertThat(waits).hasSize(2);

        setUp();
        sequence(status(503));
        FetchFailedException exhausted = failureOf(fetcher, request("x?part=164"));
        assertThat(exhausted.failureClass()).isEqualTo(FailureClass.TRANSIENT);
        assertThat(exhausted.httpStatus()).isEqualTo(503);
        assertThat(exhausted.stats().attempts()).isEqualTo(3);
        assertThat(upstreams.wireMock().getAllServeEvents()).hasSize(3);

        for (int code : List.of(404, 500, 403)) {
            setUp();
            sequence(status(code), ok());
            FetchFailedException once = failureOf(fetcher, request("x?part=164"));
            assertThat(once.failureClass()).as("" + code).isEqualTo(FailureClass.UPSTREAM_ERROR);
            assertThat(once.stats().attempts()).as("" + code).isEqualTo(1);
            assertThat(upstreams.wireMock().getAllServeEvents()).as("" + code).hasSize(1);
            assertThat(waits).as("" + code).isEmpty();
        }

        setUp();
        sequence(aResponse().withStatus(200).withHeader("Content-Type", "text/html").withBody("x"), ok());
        assertThat(failureOf(fetcher, request("x?part=164")).failureClass()).isEqualTo(FailureClass.LIMIT_EXCEEDED);
        assertThat(upstreams.wireMock().getAllServeEvents()).as("limits are not retried").hasSize(1);
    }

    @Test
    @Tag("REL-04")
    void REL04_waitsBetweenAttemptsStayUnderTheExponentialCeiling() throws Exception {
        sequence(status(504), status(504), ok());
        try (FetchResult result = fetcher.fetch(request("x?part=164"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
        }
        assertThat(waits).hasSize(2);
        assertThat(waits.get(0)).isLessThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(waits.get(1)).isLessThanOrEqualTo(Duration.ofSeconds(2));
    }

    @Test
    @Tag("REL-05")
    void REL05_retryAfterIsHonouredButNeverPastTheTotalBudget() throws Exception {
        sequence(status(429).withHeader("Retry-After", "7"), ok());
        try (FetchResult result = fetcher.fetch(request("x?part=164"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
        }
        assertThat(waits).hasSize(1);
        assertThat(waits.get(0)).isGreaterThanOrEqualTo(Duration.ofSeconds(7));

        setUp();
        sequence(status(503).withHeader("Retry-After", "600"), ok());
        FetchFailedException tooLong = failureOf(fetcher, request("x?part=164"));
        assertThat(tooLong.failureClass()).isEqualTo(FailureClass.TRANSIENT);
        assertThat(tooLong.stats().attempts()).isEqualTo(1);
        assertThat(waits).as("a wait past the 5-minute budget is not taken").isEmpty();
        assertThat(upstreams.wireMock().getAllServeEvents()).hasSize(1);
    }
}
```

- [ ] **Step 2: Update the fixtures and run to verify the test fails**

In `FetcherFixtures`, add imports `io.github.mjh5153.comply.ingestion.domain.RetryPolicy` and `java.util.Random`, and replace `fetcher` with:

```java
    /** One attempt, real clock and sleeps: the Task 3 and 4 tests need no retries. */
    static SecureFetcher fetcher(FetcherNetwork network, FetchLimits limits, Path tempDir) {
        return fetcher(network, limits, new RetryPolicy(1, Duration.ofSeconds(1), Duration.ofSeconds(30),
                new Random(0)), Sleeper.system(), Clock.systemUTC(), tempDir);
    }

    /** The rate limiter keeps the real clock so its short waits do not show up as retry waits. */
    static SecureFetcher fetcher(FetcherNetwork network, FetchLimits limits, RetryPolicy policy, Sleeper sleeper,
            Clock clock, Path tempDir) {
        return new SecureFetcher(network, limits, policy, new HostRateLimiter(Clock.systemUTC(), Sleeper.system()),
                sleeper, clock, USER_AGENT, tempDir);
    }
```

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=SecureFetcherRetryTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `constructor SecureFetcher in class SecureFetcher cannot be applied to given types`.

- [ ] **Step 3: Add retries to `SecureFetcher`**

Add the import `io.github.mjh5153.comply.ingestion.domain.RetryPolicy`. Add the fields:

```java
    private final RetryPolicy retryPolicy;
    private final Sleeper sleeper;
```

Replace the constructor's signature and its first assignments (keep the `OkHttpClient.Builder` chain unchanged):

```java
    public SecureFetcher(FetcherNetwork network, FetchLimits limits, RetryPolicy retryPolicy,
            HostRateLimiter rateLimiter, Sleeper sleeper, Clock clock, String userAgent, Path tempDir) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
        this.tempDir = Objects.requireNonNull(tempDir, "tempDir");
```

Add a field to `Tally`:

```java
        Duration retryAfter;
```

In `once`, set `tally.retryAfter = null;` as the first statement after `tally.attempts++;`, and replace the non-200 branch with:

```java
                if (status != 200) {
                    tally.retryAfter = RetryPolicy.parseRetryAfter(response.header("Retry-After"), clock.instant())
                            .orElse(null);
                    throw failure(FailureClassifier.forStatus(status), "HTTP " + status, status, null);
                }
```

Replace `fetch` with:

```java
    @Override
    public FetchResult fetch(FetchRequest request) throws FetchFailedException {
        Instant started = clock.instant();
        Instant deadline = started.plus(limits.total());
        Tally tally = new Tally();
        while (true) {
            try {
                FetchResult result = once(request, deadline, tally);
                return new FetchResult(result.httpStatus(), result.finalUri(), result.etag(), result.lastModified(),
                        result.content(), tally.stats(started, clock.instant()));
            } catch (FetchFailedException e) {
                if (!retryPolicy.shouldRetry(e.failureClass(), tally.attempts)) {
                    throw e.withStats(tally.stats(started, clock.instant()));
                }
                Duration wait = retryPolicy.backoff(tally.retries + 1, tally.retryAfter);
                if (!clock.instant().plus(wait).isBefore(deadline)) {
                    throw e.withStats(tally.stats(started, clock.instant()));
                }
                try {
                    sleeper.sleep(wait);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e.withStats(tally.stats(started, clock.instant()));
                }
                tally.retries++;
            }
        }
    }
```

Update the class Javadoc's last sentence and `@Implements` to include retries:

```java
 * (SEC-16, NG-01, DEC-CRAWL-SCOPE). Only TRANSIENT failures are retried, at most three attempts in all, with full
 * jitter and Retry-After as a floor, and never past the total time budget (REL-03, REL-04, REL-05).
 */
@Implements({"ING-06", "ING-07", "ING-08", "SEC-09", "SEC-11", "SEC-12", "SEC-13", "SEC-14", "SEC-16", "NG-01",
        "DEC-CRAWL-SCOPE", "REL-03", "REL-04", "REL-05"})
```

The rate limiter still runs before every attempt, so a retry also respects the source's request rate (ING-09).

- [ ] **Step 4: Run all fetcher tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='SecureFetcher*Test,HostRateLimiterTest,BlockedAddressesTest,TempFileStagedContentTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (16 tests: SecureFetcherRetryTest 3, SecureFetcherLimitsTest 4, SecureFetcherPolicyTest 4, HostRateLimiterTest 1, BlockedAddressesTest 2, TempFileStagedContentTest 2).

- [ ] **Step 5: Commit**

```bash
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcher.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/FetcherFixtures.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/SecureFetcherRetryTest.java
git commit -m "Retry transient fetch failures with full jitter inside the time budget"
```

---

### Task 6: Store contract — keys, manifest, port, in-memory store, check records

**Files:**
- Create (core, `.../comply/ingestion/domain/`): `ArtifactKey.java`, `RetrievalManifest.java`, `ArtifactStoreException.java`, `SourceCheck.java`, `CheckReport.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application/port/RawArtifactStore.java` (replace the Phase 1 methods)
- Create (adapters): `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store/ManifestJson.java`
- Create (adapters test-jar, `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/testing/`): `InMemoryRawArtifactStore.java`, `RawArtifactStoreContract.java`
- Test (core): `.../comply/ingestion/domain/ArtifactKeyTest.java`, `SourceCheckTest.java`
- Test (adapters): `.../adapters/store/ManifestJsonTest.java`, `InMemoryRawArtifactStoreTest.java`, and the shared fixture `.../adapters/store/StoreFixtures.java`

**Interfaces:**
- Consumes: `SourceId`, `ContentHash`, `RecordedInstant`, `SourcePublishedTime` (kernel); `StagedContent`, `FetchStats`, `CheckOutcome`, `FailureClass`, `StoreWrite` (Tasks 2–3); `TempFileStagedContent` (Task 3, tests only).
- Produces:
  - `ArtifactKey(String authority, SourceId sourceId, ContentHash sha256)`, `String artifactName()`, `String manifestName()`.
  - `RetrievalManifest(SourceId sourceId, String requestKey, URI requestUri, URI finalUri, int httpStatus, String etag, String lastModified, String contentType, long bytes, long compressedBytes, ContentHash sha256, RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, ContentHash registryHash, String fetcherVersion)`.
  - `ArtifactStoreException(String message, Throwable cause)` (checked).
  - Port `RawArtifactStore { StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException; StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException; Optional<byte[]> read(String objectName) throws ArtifactStoreException; }`
  - `ManifestJson.FIELDS` (`List<String>`), `ManifestJson.toJson(RetrievalManifest)` returns `byte[]`.
  - `SourceCheck(...)` (components listed in Step 3) with factories `SourceCheck.unchanged(...)`, `SourceCheck.changedStored(...)`, `SourceCheck.failed(...)`.
  - `CheckReport(SourceCheck check, FetchStats stats, boolean stale, int consecutiveFailures)`.
  - Test-jar: `InMemoryRawArtifactStore` with `failManifestWrites(boolean)`, `objectNames()`; `RawArtifactStoreContract.verify(RawArtifactStore store, Path tempDir)` (static, runs every contract check).

- [ ] **Step 1: Write the failing core tests**

`ArtifactKeyTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-15"})
class ArtifactKeyTest {

    @Test
    @Tag("ING-15")
    void ING15_theKeyIsAuthoritySourceAndContentHashAndNeverTheRetrievalTime() {
        ContentHash hash = ContentHash.of("<part>164</part>".getBytes(StandardCharsets.UTF_8));
        String hex = hash.value().substring("sha256:".length());
        ArtifactKey key = new ArtifactKey("ecfr", SourceId.of("ecfr-title45-hipaa"), hash);

        assertThat(key.artifactName()).isEqualTo("ecfr/ecfr-title45-hipaa/" + hex + "/artifact");
        assertThat(key.manifestName()).isEqualTo("ecfr/ecfr-title45-hipaa/" + hex + "/manifest.json");
        assertThat(new ArtifactKey("ecfr", SourceId.of("ecfr-title45-hipaa"), hash)).isEqualTo(key);
        ArtifactKey other = new ArtifactKey("ecfr", SourceId.of("ecfr-title45-hipaa"),
                ContentHash.of("<part>160</part>".getBytes(StandardCharsets.UTF_8)));
        assertThat(other.artifactName()).isNotEqualTo(key.artifactName());

        for (String bad : new String[] {"", "ECFR", "ec/fr", "..", "ecfr "}) {
            assertThatThrownBy(() -> new ArtifactKey(bad, SourceId.of("ecfr-title45-hipaa"), hash)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
```

`SourceCheckTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-TIME"})
class SourceCheckTest {

    static final SourceId SOURCE = SourceId.of("ecfr-title45-hipaa");
    static final URI URI_164 = URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164");
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));
    static final ContentHash BODY = ContentHash.of("body".getBytes(StandardCharsets.UTF_8));
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-22T08:00:05Z"));

    @Test
    @Tag("DEC-TIME")
    void DECTIME_sourceStatedTimeAndRetrievalTimeAreDifferentTypesInEveryRecord() {
        for (Class<?> type : new Class<?>[] {SourceCheck.class, RetrievalManifest.class}) {
            Map<String, Class<?>> components = Arrays.stream(type.getRecordComponents())
                    .collect(Collectors.toMap(RecordComponent::getName, RecordComponent::getType));
            assertThat(components.get("sourceStatedAt")).as(type.getSimpleName()).isEqualTo(SourcePublishedTime.class);
            assertThat(components.get("retrievedAt")).as(type.getSimpleName()).isEqualTo(RecordedInstant.class);
        }
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_anUnstatedSourceTimeStaysUnknownAndIsNeverFilledFromRetrieval() {
        SourceCheck stored = SourceCheck.changedStored(SOURCE, "catalog", DAY, URI_164, BODY, 120L, 200, "\"v1\"",
                null, 1, REGISTRY, AT, SourcePublishedTime.unknown("source states no date"), AT, AT);
        assertThat(stored.sourceStatedAt().value()).isInstanceOf(KnownOrUnknown.Unknown.class);

        SourceCheck failed = SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.UPSTREAM_ERROR,
                "HTTP 404", 404, 1, REGISTRY, AT, AT, AT);
        assertThat(failed.sourceStatedAt().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(failed.sha256()).isNull();

        Instant amended = Instant.parse("2026-10-01T00:00:00Z");
        SourceCheck unchanged = SourceCheck.unchanged(SOURCE, "part-164", DAY, URI_164, BODY, 304, "\"v1\"", null, 1,
                REGISTRY, AT, SourcePublishedTime.known(amended), AT, AT);
        assertThat(unchanged.sourceStatedAt()).isEqualTo(SourcePublishedTime.known(amended));
        assertThat(unchanged.retrievedAt()).isEqualTo(AT);
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_outcomesCarryTheFieldsTheyNeedAndDetailIsBounded() {
        assertThatThrownBy(() -> SourceCheck.changedStored(SOURCE, "catalog", DAY, URI_164, null, 120L, 200, null,
                null, 1, REGISTRY, AT, SourcePublishedTime.unknown("none"), AT, AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceCheck(SOURCE, "catalog", DAY, URI_164, CheckOutcome.UNCHANGED,
                FailureClass.TRANSIENT, "x", BODY, null, 304, null, null, 1, REGISTRY, AT,
                SourcePublishedTime.unknown("none"), AT, AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.TRANSIENT, "x",
                null, 0, REGISTRY, AT, AT, AT)).as("at least one attempt").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.TRANSIENT, "x",
                null, 1, REGISTRY, AT, AT, new RecordedInstant(Instant.parse("2026-11-22T07:00:00Z"))))
                .as("finished before started").isInstanceOf(IllegalArgumentException.class);

        SourceCheck longDetail = SourceCheck.failed(SOURCE, "catalog", DAY, URI_164, FailureClass.UPSTREAM_ERROR,
                "line one\nline two " + "x".repeat(1000), 500, 1, REGISTRY, AT, AT, AT);
        assertThat(longDetail.failureDetail()).hasSize(500).doesNotContain("\n");
    }
}
```

- [ ] **Step 2: Run to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='ArtifactKeyTest,SourceCheckTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class ArtifactKey`.

- [ ] **Step 3: Implement the core types and the new port**

`ArtifactKey.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.util.Objects;

/** Object names for one stored artifact. The content hash is the identity; no time is part of the key (ING-15). */
@Implements({"ING-15"})
public record ArtifactKey(String authority, SourceId sourceId, ContentHash sha256) {

    public ArtifactKey {
        if (authority == null || !authority.matches("^[a-z0-9][a-z0-9-]{0,31}$")) {
            throw new IllegalArgumentException("authority must be a lower-case token");
        }
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(sha256, "sha256");
    }

    public String artifactName() {
        return prefix() + "artifact";
    }

    public String manifestName() {
        return prefix() + "manifest.json";
    }

    private String prefix() {
        return authority + "/" + sourceId.value() + "/" + sha256.value().substring("sha256:".length()) + "/";
    }
}
```

`RetrievalManifest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.net.URI;
import java.util.Objects;

/**
 * What was retrieved and how (DATA-07). It holds no body bytes, request headers, cookies or credentials. The
 * source-stated time and the retrieval time are different types, so one is never filled from the other (DEC-TIME).
 */
@Implements({"DATA-07", "DEC-TIME"})
public record RetrievalManifest(SourceId sourceId, String requestKey, URI requestUri, URI finalUri, int httpStatus,
        String etag, String lastModified, String contentType, long bytes, long compressedBytes, ContentHash sha256,
        RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, ContentHash registryHash,
        String fetcherVersion) {

    public RetrievalManifest {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestUri, "requestUri");
        Objects.requireNonNull(finalUri, "finalUri");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(retrievedAt, "retrievedAt");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
        Objects.requireNonNull(registryHash, "registryHash");
        Objects.requireNonNull(fetcherVersion, "fetcherVersion");
        if (httpStatus != 200) {
            throw new IllegalArgumentException("only a 200 response is stored");
        }
        if (bytes < 0 || compressedBytes < 0) {
            throw new IllegalArgumentException("byte counts must not be negative");
        }
    }

    public static RetrievalManifest of(SourceId sourceId, String requestKey, URI requestUri, FetchResult result,
            RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, ContentHash registryHash,
            String fetcherVersion) {
        StagedContent content = result.content();
        return new RetrievalManifest(sourceId, requestKey, requestUri, result.finalUri(), result.httpStatus(),
                result.etag(), result.lastModified(), content.contentType(), content.bytes(),
                content.compressedBytes(), content.sha256(), retrievedAt, sourceStatedAt, registryHash,
                fetcherVersion);
    }
}
```

`ArtifactStoreException.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

/** A store failure other than "the object already exists" (STORAGE_ERROR). */
public final class ArtifactStoreException extends Exception {
    private static final long serialVersionUID = 1L;

    public ArtifactStoreException(String message, Throwable cause) {
        super(FetchFailedException.bounded(message), cause);
    }
}
```

`SourceCheck.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;

/**
 * One finished check of one request on one scheduled date: a {@code source_check} row. The source-stated time comes
 * only from the source and is unknown when the source states none; it is never derived from the retrieval time
 * (DEC-TIME).
 */
@Implements({"DEC-TIME", "ING-04"})
public record SourceCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate, URI requestUri,
        CheckOutcome outcome, FailureClass failureClass, String failureDetail, ContentHash sha256, Long bytes,
        Integer httpStatus, String etag, String lastModified, int attempts, ContentHash registryHash,
        RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, RecordedInstant startedAt,
        RecordedInstant finishedAt) {

    public SourceCheck {
        Objects.requireNonNull(sourceId, "sourceId");
        if (requestKey == null || !requestKey.matches("^[a-z0-9][a-z0-9-]{0,62}$")) {
            throw new IllegalArgumentException("requestKey must be a lower-case token");
        }
        Objects.requireNonNull(scheduledDate, "scheduledDate");
        Objects.requireNonNull(requestUri, "requestUri");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(registryHash, "registryHash");
        Objects.requireNonNull(retrievedAt, "retrievedAt");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(finishedAt, "finishedAt");
        if ((outcome == CheckOutcome.FAILED) != (failureClass != null)) {
            throw new IllegalArgumentException("a failure class is required for FAILED and only for FAILED");
        }
        if (outcome != CheckOutcome.FAILED && failureDetail != null) {
            throw new IllegalArgumentException("only FAILED has a failure detail");
        }
        if (outcome == CheckOutcome.CHANGED_STORED && (sha256 == null || bytes == null)) {
            throw new IllegalArgumentException("CHANGED_STORED needs sha256 and bytes");
        }
        if (attempts < 0 || (outcome != CheckOutcome.UNCHANGED && attempts < 1)) {
            throw new IllegalArgumentException("a fetched or failed check has at least one attempt");
        }
        if (finishedAt.value().isBefore(startedAt.value())) {
            throw new IllegalArgumentException("finishedAt is before startedAt");
        }
        failureDetail = failureDetail == null ? null : FetchFailedException.bounded(failureDetail);
    }

    public static SourceCheck unchanged(SourceId sourceId, String requestKey, LocalDate scheduledDate, URI requestUri,
            ContentHash lastSha256, Integer httpStatus, String etag, String lastModified, int attempts,
            ContentHash registryHash, RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt,
            RecordedInstant startedAt, RecordedInstant finishedAt) {
        return new SourceCheck(sourceId, requestKey, scheduledDate, requestUri, CheckOutcome.UNCHANGED, null, null,
                lastSha256, null, httpStatus, etag, lastModified, attempts, registryHash, retrievedAt, sourceStatedAt,
                startedAt, finishedAt);
    }

    public static SourceCheck changedStored(SourceId sourceId, String requestKey, LocalDate scheduledDate,
            URI requestUri, ContentHash sha256, Long bytes, int httpStatus, String etag, String lastModified,
            int attempts, ContentHash registryHash, RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt,
            RecordedInstant startedAt, RecordedInstant finishedAt) {
        return new SourceCheck(sourceId, requestKey, scheduledDate, requestUri, CheckOutcome.CHANGED_STORED, null,
                null, sha256, bytes, httpStatus, etag, lastModified, attempts, registryHash, retrievedAt,
                sourceStatedAt, startedAt, finishedAt);
    }

    public static SourceCheck failed(SourceId sourceId, String requestKey, LocalDate scheduledDate, URI requestUri,
            FailureClass failureClass, String failureDetail, Integer httpStatus, int attempts,
            ContentHash registryHash, RecordedInstant retrievedAt, RecordedInstant startedAt,
            RecordedInstant finishedAt) {
        return new SourceCheck(sourceId, requestKey, scheduledDate, requestUri, CheckOutcome.FAILED,
                Objects.requireNonNull(failureClass, "failureClass"), failureDetail, null, null, httpStatus, null,
                null, attempts, registryHash, retrievedAt, SourcePublishedTime.unknown("check failed"), startedAt,
                finishedAt);
    }
}
```

An `UNCHANGED` row from the eCFR versions check made no content request, so it may have zero content attempts; the fetch of the versions endpoint is counted on the `CheckReport` stats instead.

`CheckReport.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A recorded check plus what monitoring needs: fetch counters, staleness and the failure streak (OBS-17, OBS-18). */
@Implements({"OBS-17", "OBS-18"})
public record CheckReport(SourceCheck check, FetchStats stats, boolean stale, int consecutiveFailures) {

    public CheckReport {
        Objects.requireNonNull(check, "check");
        Objects.requireNonNull(stats, "stats");
        if (consecutiveFailures < 0) {
            throw new IllegalArgumentException("consecutiveFailures must not be negative");
        }
    }
}
```

Replace `RawArtifactStore.java` with:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.util.Optional;

/**
 * Content-addressed, create-only raw store. Every write is "create if absent": an existing object under the same key
 * is never replaced and is reported as ALREADY_PRESENT, which is a success because the key is the content hash
 * (ING-13, ING-17, DATA-09, AC-02). The manifest is written after the artifact.
 */
@Implements({"TF-04", "DATA-36", "ING-13", "ING-17", "DATA-09", "AC-02"})
public interface RawArtifactStore {
    StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException;

    StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException;

    Optional<byte[]> read(String objectName) throws ArtifactStoreException;
}
```

`read` loads the whole object; it is used by tests now and by the P2b normalizer, which reads artifacts within the fetch size limits.

- [ ] **Step 4: Run the core tests**

Run the Step 2 command.
Expected: PASS (4 tests: ArtifactKeyTest 1, SourceCheckTest 3).

- [ ] **Step 5: Write the failing adapter tests and the shared contract**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/StoreFixtures.java`:

```java
package io.github.mjh5153.comply.adapters.store;

import io.github.mjh5153.comply.adapters.fetch.TempFileStagedContent;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;

/** Builders shared by the store tests and the store contract. */
public final class StoreFixtures {
    public static final SourceId SOURCE = SourceId.of("ecfr-title45-hipaa");
    public static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));

    private StoreFixtures() {
    }

    public static StagedContent staged(Path dir, String body) throws IOException {
        return TempFileStagedContent.stage(dir, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
                "application/xml", null);
    }

    public static ArtifactKey keyFor(StagedContent content) {
        return new ArtifactKey("ecfr", SOURCE, content.sha256());
    }

    public static RetrievalManifest manifestFor(StagedContent content, String etag) {
        URI uri = URI.create("https://www.ecfr.gov/api/versioner/v1/full/2026-10-01/title-45.xml?part=164");
        return new RetrievalManifest(SOURCE, "part-164", uri, uri, 200, etag, "Thu, 01 Oct 2026 00:00:00 GMT",
                content.contentType(), content.bytes(), content.compressedBytes(), content.sha256(),
                new RecordedInstant(Instant.parse("2026-11-22T08:00:05Z")),
                SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z")), REGISTRY, "secure-fetcher/1");
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/testing/RawArtifactStoreContract.java`:

```java
package io.github.mjh5153.comply.adapters.store.testing;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.store.ManifestJson;
import io.github.mjh5153.comply.adapters.store.StoreFixtures;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Checks every store adapter must pass (umbrella §15.2). Static assertions, not an abstract test class, so each
 * adapter test chooses its own lifecycle. Bodies are unique per call so the checks also run against a shared bucket.
 */
@Implements({"ING-13", "ING-17", "DATA-09", "AC-02", "DATA-07"})
public final class RawArtifactStoreContract {

    private RawArtifactStoreContract() {
    }

    public static void verify(RawArtifactStore store, Path tempDir) throws Exception {
        createOnlyAndTheSameHashTwiceGivesOneObject(store, tempDir);
        aNewHashGetsANewKey(store, tempDir);
        manifestIsCreateOnlyAndHoldsNoBodyOrSecretHeaders(store, tempDir);
    }

    static void createOnlyAndTheSameHashTwiceGivesOneObject(RawArtifactStore store, Path tempDir) throws Exception {
        String body = "<part n=\"164\">" + UUID.randomUUID() + "</part>";
        try (StagedContent first = StoreFixtures.staged(tempDir, body);
                StagedContent second = StoreFixtures.staged(tempDir, body)) {
            ArtifactKey key = StoreFixtures.keyFor(first);
            assertThat(StoreFixtures.keyFor(second)).isEqualTo(key);
            assertThat(store.putArtifact(key, first)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.putArtifact(key, second)).isEqualTo(StoreWrite.ALREADY_PRESENT);
            assertThat(store.read(key.artifactName())).hasValueSatisfying(
                    bytes -> assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(body));
            try (InputStream in = first.open()) {
                assertThat(store.read(key.artifactName()).orElseThrow()).isEqualTo(in.readAllBytes());
            }
        }
        assertThat(store.read("ecfr/ecfr-title45-hipaa/" + "0".repeat(64) + "/artifact")).isEmpty();
    }

    static void aNewHashGetsANewKey(RawArtifactStore store, Path tempDir) throws Exception {
        String unique = UUID.randomUUID().toString();
        try (StagedContent a = StoreFixtures.staged(tempDir, "<a>" + unique + "</a>");
                StagedContent b = StoreFixtures.staged(tempDir, "<b>" + unique + "</b>")) {
            ArtifactKey keyA = StoreFixtures.keyFor(a);
            ArtifactKey keyB = StoreFixtures.keyFor(b);
            assertThat(keyB.artifactName()).isNotEqualTo(keyA.artifactName());
            assertThat(store.putArtifact(keyA, a)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.putArtifact(keyB, b)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.read(keyA.artifactName())).isPresent();
            assertThat(store.read(keyB.artifactName())).isPresent();
        }
    }

    static void manifestIsCreateOnlyAndHoldsNoBodyOrSecretHeaders(RawArtifactStore store, Path tempDir)
            throws Exception {
        String marker = "BODY-" + UUID.randomUUID();
        try (StagedContent content = StoreFixtures.staged(tempDir, "<x>" + marker + "</x>")) {
            ArtifactKey key = StoreFixtures.keyFor(content);
            assertThat(store.putArtifact(key, content)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.putManifest(key, StoreFixtures.manifestFor(content, "\"v1\"")))
                    .isEqualTo(StoreWrite.CREATED);
            assertThat(store.putManifest(key, StoreFixtures.manifestFor(content, "\"v2\"")))
                    .as("a second manifest never replaces the first").isEqualTo(StoreWrite.ALREADY_PRESENT);

            String json = new String(store.read(key.manifestName()).orElseThrow(), StandardCharsets.UTF_8);
            assertThat(json).isEqualTo(new String(ManifestJson.toJson(StoreFixtures.manifestFor(content, "\"v1\"")),
                    StandardCharsets.UTF_8));
            assertThat(json).doesNotContain(marker);
            for (String forbidden : new String[] {"Set-Cookie", "Cookie", "Authorization", "User-Agent", "body"}) {
                assertThat(json).as(forbidden).doesNotContainIgnoringCase("\"" + forbidden + "\"");
            }
        }
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/ManifestJsonTest.java`:

```java
package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"DATA-07", "DEC-TIME"})
class ManifestJsonTest {

    @TempDir
    Path dir;

    @Test
    @Tag("DATA-07")
    @Tag("DEC-TIME")
    void DATA07_DECTIME_theManifestHasExactlyTheListedFieldsAndAnUnknownSourceTimeIsNull() throws Exception {
        try (StagedContent content = StoreFixtures.staged(dir, "<x/>")) {
            RetrievalManifest known = StoreFixtures.manifestFor(content, "\"v1\"");
            JsonNode json = new ObjectMapper().readTree(ManifestJson.toJson(known));
            List<String> names = new ArrayList<>();
            json.fieldNames().forEachRemaining(names::add);
            assertThat(names).containsExactlyElementsOf(ManifestJson.FIELDS);
            assertThat(ManifestJson.FIELDS).containsExactly("sourceId", "requestKey", "requestUri", "finalUri",
                    "httpStatus", "etag", "lastModified", "contentType", "bytes", "compressedBytes", "sha256",
                    "retrievedAt", "sourceStatedAt", "sourceStatedAtUnknownReason", "registryHash", "fetcherVersion");
            assertThat(json.get("sha256").asText()).isEqualTo(content.sha256().value());
            assertThat(json.get("retrievedAt").asText()).isEqualTo("2026-11-22T08:00:05Z");
            assertThat(json.get("sourceStatedAt").asText()).isEqualTo("2026-10-01T00:00:00Z");
            assertThat(json.get("sourceStatedAtUnknownReason").isNull()).isTrue();

            RetrievalManifest unknown = new RetrievalManifest(known.sourceId(), known.requestKey(),
                    known.requestUri(), known.finalUri(), 200, null, null, known.contentType(), known.bytes(),
                    known.compressedBytes(), known.sha256(), known.retrievedAt(),
                    SourcePublishedTime.unknown("source states no date"), known.registryHash(),
                    known.fetcherVersion());
            JsonNode unknownJson = new ObjectMapper().readTree(ManifestJson.toJson(unknown));
            assertThat(unknownJson.get("sourceStatedAt").isNull()).isTrue();
            assertThat(unknownJson.get("sourceStatedAtUnknownReason").asText()).isEqualTo("source states no date");
            assertThat(unknownJson.get("etag").isNull()).isTrue();
        }
    }
}
```

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/InMemoryRawArtifactStoreTest.java`:

```java
package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.store.testing.InMemoryRawArtifactStore;
import io.github.mjh5153.comply.adapters.store.testing.RawArtifactStoreContract;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-13", "ING-17", "DATA-09", "AC-02"})
class InMemoryRawArtifactStoreTest {

    @TempDir
    Path dir;

    @Test
    @Tag("ING-13")
    @Tag("ING-17")
    @Tag("DATA-09")
    @Tag("AC-02")
    void ING13_ING17_DATA09_AC02_theInMemoryStorePassesTheStoreContract() throws Exception {
        RawArtifactStoreContract.verify(new InMemoryRawArtifactStore(), dir);
    }

    @Test
    @Tag("ING-17")
    void ING17_anInjectedManifestFailureIsAStoreError() throws Exception {
        InMemoryRawArtifactStore store = new InMemoryRawArtifactStore();
        store.failManifestWrites(true);
        try (StagedContent content = StoreFixtures.staged(dir, "<x/>")) {
            store.putArtifact(StoreFixtures.keyFor(content), content);
            assertThatThrownBy(() -> store.putManifest(StoreFixtures.keyFor(content),
                    StoreFixtures.manifestFor(content, null))).isInstanceOf(ArtifactStoreException.class);
        }
    }
}
```

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='ManifestJsonTest,InMemoryRawArtifactStoreTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class ManifestJson`.

- [ ] **Step 6: Implement `ManifestJson` and the in-memory store**

`platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store/ManifestJson.java`:

```java
package io.github.mjh5153.comply.adapters.store;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The manifest's JSON form, built from an explicit field list so nothing is added by reflection: no body bytes, no
 * request headers, no cookies, no credentials (DATA-07). Times are ISO-8601 UTC.
 */
@Implements({"DATA-07", "DEC-TIME"})
public final class ManifestJson {
    public static final List<String> FIELDS = List.of("sourceId", "requestKey", "requestUri", "finalUri",
            "httpStatus", "etag", "lastModified", "contentType", "bytes", "compressedBytes", "sha256", "retrievedAt",
            "sourceStatedAt", "sourceStatedAtUnknownReason", "registryHash", "fetcherVersion");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ManifestJson() {
    }

    public static byte[] toJson(RetrievalManifest m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceId", m.sourceId().value());
        out.put("requestKey", m.requestKey());
        out.put("requestUri", m.requestUri().toString());
        out.put("finalUri", m.finalUri().toString());
        out.put("httpStatus", m.httpStatus());
        out.put("etag", m.etag());
        out.put("lastModified", m.lastModified());
        out.put("contentType", m.contentType());
        out.put("bytes", m.bytes());
        out.put("compressedBytes", m.compressedBytes());
        out.put("sha256", m.sha256().value());
        out.put("retrievedAt", m.retrievedAt().value().toString());
        if (m.sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> known) {
            out.put("sourceStatedAt", known.value().toString());
            out.put("sourceStatedAtUnknownReason", null);
        } else if (m.sourceStatedAt().value() instanceof KnownOrUnknown.Unknown<Instant> unknown) {
            out.put("sourceStatedAt", null);
            out.put("sourceStatedAtUnknownReason", unknown.reason());
        }
        out.put("registryHash", m.registryHash().value());
        out.put("fetcherVersion", m.fetcherVersion());
        if (!List.copyOf(out.keySet()).equals(FIELDS)) {
            throw new IllegalStateException("manifest fields drifted from FIELDS");
        }
        try {
            return MAPPER.writeValueAsBytes(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialize manifest", e);
        }
    }
}
```

The type patterns are safe narrowings of `KnownOrUnknown<Instant>`, so Java 17 accepts them without an unchecked warning.

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/testing/InMemoryRawArtifactStore.java`:

```java
package io.github.mjh5153.comply.adapters.store.testing;

import io.github.mjh5153.comply.adapters.store.ManifestJson;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** A create-only store in memory, for core and job tests. Manifest writes can be made to fail (REL-08 tests). */
public final class InMemoryRawArtifactStore implements RawArtifactStore {
    private final ConcurrentMap<String, byte[]> objects = new ConcurrentHashMap<>();
    private volatile boolean failManifestWrites;

    public void failManifestWrites(boolean fail) {
        this.failManifestWrites = fail;
    }

    public Set<String> objectNames() {
        return new TreeSet<>(objects.keySet());
    }

    @Override
    public StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException {
        try (InputStream in = content.open()) {
            return put(key.artifactName(), in.readAllBytes());
        } catch (IOException e) {
            throw new ArtifactStoreException("cannot read staged content", e);
        }
    }

    @Override
    public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException {
        if (failManifestWrites) {
            throw new ArtifactStoreException("injected manifest write failure", null);
        }
        return put(key.manifestName(), ManifestJson.toJson(manifest));
    }

    @Override
    public Optional<byte[]> read(String objectName) {
        return Optional.ofNullable(objects.get(objectName)).map(byte[]::clone);
    }

    private StoreWrite put(String name, byte[] bytes) {
        return objects.putIfAbsent(name, bytes) == null ? StoreWrite.CREATED : StoreWrite.ALREADY_PRESENT;
    }
}
```

- [ ] **Step 7: Run the store tests and the core-records check**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters,comply-traceability-check -am test -Dtest='ManifestJsonTest,InMemoryRawArtifactStoreTest,CoreRecordsPresenceTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (ManifestJsonTest 1, InMemoryRawArtifactStoreTest 2, and every `CoreRecordsPresenceTest` test; `TF04_` still finds `RawArtifactStore` as an interface).

- [ ] **Step 8: Commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store
git commit -m "Replace the raw store port with create-only artifact and manifest writes"
```

---

### Task 7: GCS raw artifact store

**Files:**
- Modify: `platform/comply-adapters/pom.xml` (`google-cloud-storage`)
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStore.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStoreIT.java`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java` (new rule)

**Interfaces:**
- Consumes: `RawArtifactStore`, `ArtifactKey`, `RetrievalManifest`, `ManifestJson`, `RawArtifactStoreContract`, `StoreFixtures` (Task 6).
- Produces: `GcsRawArtifactStore(Storage storage, String bucket)` implementing `RawArtifactStore`.

- [ ] **Step 1: Add the dependency**

In `platform/comply-adapters/pom.xml` (the version comes from `libraries-bom`, imported in Task 1):

```xml
        <dependency>
            <groupId>com.google.cloud</groupId>
            <artifactId>google-cloud-storage</artifactId>
        </dependency>
```

- [ ] **Step 2: Write the failing integration test**

`GcsRawArtifactStoreIT.java`:

```java
package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.store.testing.RawArtifactStoreContract;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** The GCS adapter against fake-gcs-server. No cloud project, credentials or network beyond the container. */
@Implements({"ING-13", "ING-17", "DATA-08", "DATA-09", "AC-02"})
class GcsRawArtifactStoreIT {
    static final String BUCKET = "comply-raw-test";
    static GenericContainer<?> fakeGcs;
    static Storage storage;

    @TempDir
    Path dir;

    @BeforeAll
    static void start() {
        fakeGcs = new GenericContainer<>(DockerImageName.parse("fsouza/fake-gcs-server:1.56.1"))
                .withExposedPorts(4443)
                .withCommand("-scheme", "http", "-port", "4443");
        fakeGcs.start();
        String endpoint = "http://" + fakeGcs.getHost() + ":" + fakeGcs.getMappedPort(4443);
        storage = StorageOptions.newBuilder()
                .setHost(endpoint)
                .setProjectId("comply-test")
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
        storage.create(BucketInfo.of(BUCKET));
    }

    @AfterAll
    static void stop() throws Exception {
        storage.close();
        fakeGcs.stop();
    }

    @Test
    @Tag("ING-13")
    void ING13_theEmulatorEnforcesCreateOnlyPreconditions() {
        BlobInfo probe = BlobInfo.newBuilder(BlobId.of(BUCKET, "probe/precondition")).build();
        storage.create(probe, "first".getBytes(StandardCharsets.UTF_8), Storage.BlobTargetOption.doesNotExist());
        StorageException second = null;
        try {
            storage.create(probe, "second".getBytes(StandardCharsets.UTF_8), Storage.BlobTargetOption.doesNotExist());
        } catch (StorageException e) {
            second = e;
        }
        assertThat(second).as("fake-gcs-server must reject an ifGenerationMatch=0 write to an existing object")
                .isNotNull();
        assertThat(second.getCode()).isEqualTo(412);
        assertThat(new String(storage.readAllBytes(probe.getBlobId()), StandardCharsets.UTF_8)).isEqualTo("first");
    }

    @Test
    @Tag("ING-13")
    @Tag("ING-17")
    @Tag("DATA-08")
    @Tag("DATA-09")
    @Tag("AC-02")
    void ING13_ING17_DATA08_DATA09_AC02_theGcsStorePassesTheStoreContract() throws Exception {
        RawArtifactStoreContract.verify(new GcsRawArtifactStore(storage, BUCKET), dir);
    }
}
```

DATA-08 is verified here because the GCS store writes no object metadata beyond the content type: the run record is the database row, and the manifest is the object.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=GcsRawArtifactStoreIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class GcsRawArtifactStore`.

- [ ] **Step 3: Implement the store**

`GcsRawArtifactStore.java`:

```java
package io.github.mjh5153.comply.adapters.store;

import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.Optional;

/**
 * Create-only writes to the raw bucket. Every write carries {@code ifGenerationMatch=0}; a 412 means the object
 * already exists under this content-hash key and counts as success (ING-13, ING-17, DATA-09, AC-02). Only the content
 * type is set as object metadata; the database row is the run record (DATA-08).
 */
@Implements({"ING-13", "ING-17", "DATA-08", "DATA-09", "AC-02"})
public final class GcsRawArtifactStore implements RawArtifactStore {
    private static final int PRECONDITION_FAILED = 412;
    private static final int NOT_FOUND = 404;

    private final Storage storage;
    private final String bucket;

    public GcsRawArtifactStore(Storage storage, String bucket) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.bucket = Objects.requireNonNull(bucket, "bucket");
    }

    @Override
    public StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException {
        BlobInfo info = BlobInfo.newBuilder(BlobId.of(bucket, key.artifactName()))
                .setContentType(content.contentType()).build();
        try (InputStream in = content.open()) {
            storage.createFrom(info, in, Storage.BlobWriteOption.doesNotExist());
            return StoreWrite.CREATED;
        } catch (StorageException e) {
            return alreadyPresentOrThrow(e, key.artifactName());
        } catch (IOException e) {
            throw new ArtifactStoreException("cannot write " + key.artifactName(), e);
        }
    }

    @Override
    public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException {
        BlobInfo info = BlobInfo.newBuilder(BlobId.of(bucket, key.manifestName()))
                .setContentType("application/json").build();
        try {
            storage.create(info, ManifestJson.toJson(manifest), Storage.BlobTargetOption.doesNotExist());
            return StoreWrite.CREATED;
        } catch (StorageException e) {
            return alreadyPresentOrThrow(e, key.manifestName());
        }
    }

    @Override
    public Optional<byte[]> read(String objectName) throws ArtifactStoreException {
        try {
            return Optional.of(storage.readAllBytes(BlobId.of(bucket, objectName)));
        } catch (StorageException e) {
            if (e.getCode() == NOT_FOUND) {
                return Optional.empty();
            }
            throw new ArtifactStoreException("cannot read " + objectName + ": HTTP " + e.getCode(), e);
        }
    }

    private static StoreWrite alreadyPresentOrThrow(StorageException e, String name) throws ArtifactStoreException {
        if (e.getCode() == PRECONDITION_FAILED) {
            return StoreWrite.ALREADY_PRESENT;
        }
        throw new ArtifactStoreException("cannot write " + name + ": HTTP " + e.getCode(), e);
    }
}
```

`createFrom` streams the staged file with a resumable upload, so a 200 MiB artifact never sits in memory.

- [ ] **Step 4: Run the integration test**

Run the Step 2 command.
Expected: PASS (2 tests).

If `ING13_theEmulatorEnforcesCreateOnlyPreconditions` fails because the emulator accepted the second write (no exception), STOP. Do not weaken the assertion or mark it skipped. Report to the human: the emulator does not enforce `ifGenerationMatch=0`, so per the P2a spec §7 the in-memory contract run stays the gate and the gap must be recorded in `P2a-gate.md`. Wait for the human's decision before continuing.

If the contract test fails only on `createFrom` (a resumable-upload difference in the emulator) while the probe passes, also STOP and report the exact exception; do not switch to an in-memory upload without a human decision.

- [ ] **Step 5: Add the ArchUnit rule for the GCS client**

Add to `ArchitectureTest`:

```java
    @Test
    @Tag("CUR-02")
    void CUR02_onlyTheStorePackageUsesTheGcsClient() {
        noClasses().that().resideInAPackage(ROOT + "..")
                .and().resideOutsideOfPackage(ROOT + ".adapters.store..")
                .and().resideOutsideOfPackage(ROOT + ".runtime..")
                .should().dependOnClassesThat().resideInAPackage("com.google.cloud.storage..")
                .check(classes);
        classes().that().haveFullyQualifiedName(ROOT + ".adapters.store.GcsRawArtifactStore")
                .should().dependOnClassesThat().resideInAPackage("com.google.cloud.storage..")
                .check(classes);
    }
```

Runtimes are allowed because `IngestionConfiguration` (Task 10) builds the `Storage` client; no other package may touch it.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=ArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add platform/comply-adapters/pom.xml platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStore.java platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/store/GcsRawArtifactStoreIT.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java
git commit -m "Add the create-only GCS raw artifact store"
```

---

### Task 8: Check records and the per-source advisory lock

**Files:**
- Create (core, `.../comply/ingestion/domain/`): `LockKey.java`, `StoredCheck.java`, `CheckHistory.java`
- Create (core, `.../comply/ingestion/application/port/`): `SourceCheckRepository.java`, `SourceLock.java`
- Create: `platform/comply-adapters/src/main/resources/db/migration/V5__source_check.sql`
- Create (adapters, `.../adapters/jdbc/`): `JdbcSourceCheckRepository.java`, `JdbcSourceLock.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java`
- Test (core): `.../comply/ingestion/domain/LockKeyTest.java`, `CheckHistoryTest.java`
- Test (adapters, `.../adapters/jdbc/`): `JdbcSourceCheckRepositoryIT.java`, `JdbcSourceLockIT.java`, and the fixture `SourceChecks.java`

**Interfaces:**
- Consumes: `SourceCheck`, `CheckOutcome`, `FailureClass` (Tasks 2, 6); `SourceId`, `ContentHash`, `RecordedInstant`, `SourcePublishedTime` (kernel); `PostgresTestDatabase` (adapters test-jar).
- Produces:
  - `LockKey(long value)`, `static LockKey of(SourceId sourceId, LocalDate scheduledDate)`.
  - `StoredCheck(ContentHash sha256, String etag, String lastModified, SourcePublishedTime sourceStatedAt)`: the last `CHANGED_STORED` check of a request.
  - `CheckHistory(Instant lastNonFailedAt, int consecutiveFailures)` (`lastNonFailedAt` nullable), `boolean staleAt(Instant now, Duration freshnessPolicy)`.
  - Port `SourceCheckRepository { boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate); Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey); boolean record(SourceCheck check); CheckHistory history(SourceId sourceId, String requestKey); }`. `record` returns false when a row for the same `(source_id, request_key, scheduled_date)` already exists.
  - Port `SourceLock { Optional<Held> tryLock(LockKey key); interface Held extends AutoCloseable { @Override void close(); } }`.
  - `JdbcSourceCheckRepository(DataSource dataSource)`, `JdbcSourceLock(DataSource dataSource)`.

- [ ] **Step 1: Write the failing core tests**

`LockKeyTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-05"})
class LockKeyTest {

    @Test
    @Tag("ING-05")
    void ING05_theLockKeyIsStablePerSourceAndDayAndDiffersAcrossEither() {
        SourceId ecfr = SourceId.of("ecfr-title45-hipaa");
        SourceId nist = SourceId.of("nist-sp-800-53-r5-oscal");
        LocalDate day = LocalDate.of(2026, 11, 22);

        assertThat(LockKey.of(ecfr, day)).isEqualTo(LockKey.of(ecfr, day));
        assertThat(LockKey.of(ecfr, day).value()).isEqualTo(LockKey.of(ecfr, LocalDate.parse("2026-11-22")).value());
        assertThat(LockKey.of(ecfr, day)).isNotEqualTo(LockKey.of(nist, day));
        assertThat(LockKey.of(ecfr, day)).isNotEqualTo(LockKey.of(ecfr, day.plusDays(1)));
    }
}
```

`CheckHistoryTest.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"OBS-17", "OBS-18"})
class CheckHistoryTest {

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_staleMeansNoNonFailedCheckWithinTheFreshnessPolicy() {
        Instant now = Instant.parse("2026-11-22T08:00:00Z");
        Duration freshness = Duration.ofDays(2);

        assertThat(new CheckHistory(null, 0).staleAt(now, freshness)).as("never checked successfully").isTrue();
        assertThat(new CheckHistory(now.minus(Duration.ofDays(1)), 1).staleAt(now, freshness)).isFalse();
        assertThat(new CheckHistory(now.minus(freshness), 2).staleAt(now, freshness)).as("exactly at the limit")
                .isFalse();
        assertThat(new CheckHistory(now.minus(freshness).minusSeconds(1), 2).staleAt(now, freshness)).isTrue();
        assertThatThrownBy(() -> new CheckHistory(null, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
```

- [ ] **Step 2: Run to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='LockKeyTest,CheckHistoryTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class LockKey`.

- [ ] **Step 3: Implement the core types and ports**

`LockKey.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;

/** The advisory lock key for one source on one scheduled date: the first 8 bytes of a SHA-256 (ING-05). */
@Implements({"ING-05"})
public record LockKey(long value) {

    public static LockKey of(SourceId sourceId, LocalDate scheduledDate) {
        String material = "comply-ingestion|" + sourceId.value() + "|" + scheduledDate;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            return new LockKey(ByteBuffer.wrap(digest, 0, Long.BYTES).getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
```

`StoredCheck.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Objects;

/**
 * The last CHANGED_STORED check of one request: the hash for the same-content test (ING-12), the validators for the
 * conditional request (ING-08, ING-16) and the source-stated time for the eCFR versions check (FR-02).
 */
@Implements({"ING-16"})
public record StoredCheck(ContentHash sha256, String etag, String lastModified, SourcePublishedTime sourceStatedAt) {

    public StoredCheck {
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
    }
}
```

`CheckHistory.java`:

```java
package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;

/**
 * What monitoring needs about one request, computed from source_check rows: when the last non-failed check finished
 * (null if never) and how many FAILED checks followed it (OBS-17, OBS-18).
 */
@Implements({"OBS-17", "OBS-18"})
public record CheckHistory(Instant lastNonFailedAt, int consecutiveFailures) {

    public CheckHistory {
        if (consecutiveFailures < 0) {
            throw new IllegalArgumentException("consecutiveFailures must not be negative");
        }
    }

    public boolean staleAt(Instant now, Duration freshnessPolicy) {
        return lastNonFailedAt == null || lastNonFailedAt.plus(freshnessPolicy).isBefore(now);
    }
}
```

`application/port/SourceCheckRepository.java`:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import java.util.Optional;

/** Insert-only run state. One finished outcome per source, request and scheduled date (ING-04, REL-01). */
@Implements({"ING-04", "ING-16", "REL-01"})
public interface SourceCheckRepository {
    boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate);

    Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey);

    /** Returns false, and changes nothing, when the request already has an outcome for that date. */
    boolean record(SourceCheck check);

    CheckHistory history(SourceId sourceId, String requestKey);
}
```

`application/port/SourceLock.java`:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.util.Optional;

/** A non-blocking, process-crash-safe lock held for one source's work (ING-05, ARCH-12). */
@Implements({"ING-05", "ARCH-12"})
public interface SourceLock {
    /** Empty when another run holds the key. */
    Optional<Held> tryLock(LockKey key);

    interface Held extends AutoCloseable {
        @Override
        void close();
    }
}
```

- [ ] **Step 4: Run the core tests**

Run the Step 2 command.
Expected: PASS (2 tests).

- [ ] **Step 5: Write the failing database tests**

`platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SourceChecks.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/** Builders for source_check rows. Each test uses a fresh source id, so tests share the container safely. */
final class SourceChecks {
    static final URI URI_164 = URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164");
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));

    private SourceChecks() {
    }

    static SourceId freshSource() {
        return SourceId.of("it-" + UUID.randomUUID().toString().substring(0, 8));
    }

    static RecordedInstant at(LocalDate day) {
        return new RecordedInstant(day.atTime(8, 0).toInstant(ZoneOffset.UTC));
    }

    static SourceCheck stored(SourceId source, LocalDate day, String body, String etag, SourcePublishedTime stated) {
        return SourceCheck.changedStored(source, "part-164", day, URI_164,
                ContentHash.of(body.getBytes(StandardCharsets.UTF_8)), (long) body.length(), 200, etag,
                "Thu, 01 Oct 2026 00:00:00 GMT", 1, REGISTRY, at(day), stated, at(day), at(day));
    }

    static SourceCheck unchanged(SourceId source, LocalDate day) {
        return SourceCheck.unchanged(source, "part-164", day, URI_164, null, 304, null, null, 1, REGISTRY, at(day),
                SourcePublishedTime.unknown("not modified"), at(day), at(day));
    }

    static SourceCheck failed(SourceId source, LocalDate day) {
        return SourceCheck.failed(source, "part-164", day, URI_164, FailureClass.TRANSIENT, "HTTP 503", 503, 3,
                REGISTRY, at(day), at(day), at(day));
    }

    static SourcePublishedTime stated(String instant) {
        return SourcePublishedTime.known(Instant.parse(instant));
    }
}
```

`JdbcSourceCheckRepositoryIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"ING-04", "ING-16", "REL-01", "DEC-TIME", "OBS-17", "OBS-18"})
class JdbcSourceCheckRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);

    DataSource ingestion;
    JdbcSourceCheckRepository repository;
    SourceId source;

    @BeforeEach
    void setUp() {
        ingestion = DB.loginAs("ingestion_rw").dataSource();
        repository = new JdbcSourceCheckRepository(ingestion);
        source = SourceChecks.freshSource();
    }

    @Test
    @Tag("ING-04")
    @Tag("REL-01")
    void ING04_REL01_oneOutcomePerRequestAndDayAndASecondRecordChangesNothing() {
        assertThat(repository.hasCheck(source, "part-164", DAY)).isFalse();
        assertThat(repository.record(SourceChecks.failed(source, DAY))).isTrue();
        assertThat(repository.hasCheck(source, "part-164", DAY)).isTrue();
        assertThat(repository.hasCheck(source, "part-160", DAY)).isFalse();
        assertThat(repository.hasCheck(source, "part-164", DAY.plusDays(1))).isFalse();

        assertThat(repository.record(SourceChecks.stored(source, DAY, "<x/>", "\"v1\"", SourceChecks.stated(
                "2026-10-01T00:00:00Z")))).as("same request and day").isFalse();
        assertThat(JdbcClient.create(ingestion).sql("select outcome from comply.source_check where source_id = :s")
                .param("s", source.value()).query(String.class).list()).containsExactly("FAILED");
    }

    @Test
    @Tag("ING-16")
    void ING16_lastStoredIsTheLatestChangedStoredCheckAndIgnoresLaterUnchangedOrFailedChecks() {
        assertThat(repository.lastStored(source, "part-164")).isEmpty();
        repository.record(SourceChecks.stored(source, DAY.minusDays(3), "<old/>", "\"v1\"",
                SourceChecks.stated("2026-09-01T00:00:00Z")));
        repository.record(SourceChecks.stored(source, DAY.minusDays(2), "<new/>", "\"v2\"",
                SourceChecks.stated("2026-10-01T00:00:00Z")));
        repository.record(SourceChecks.unchanged(source, DAY.minusDays(1)));
        repository.record(SourceChecks.failed(source, DAY));

        StoredCheck last = repository.lastStored(source, "part-164").orElseThrow();
        assertThat(last.sha256()).isEqualTo(ContentHash.of("<new/>".getBytes(StandardCharsets.UTF_8)));
        assertThat(last.etag()).isEqualTo("\"v2\"");
        assertThat(last.lastModified()).isEqualTo("Thu, 01 Oct 2026 00:00:00 GMT");
        assertThat(last.sourceStatedAt()).isEqualTo(SourceChecks.stated("2026-10-01T00:00:00Z"));
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_anUnstatedSourceTimeIsStoredAsNullAndNeverCopiedFromRetrievedAt() {
        repository.record(SourceChecks.stored(source, DAY, "<x/>", null,
                SourcePublishedTime.unknown("source states no date")));

        var row = JdbcClient.create(ingestion).sql(
                "select source_stated_at, retrieved_at from comply.source_check where source_id = :s")
                .param("s", source.value()).query().singleRow();
        assertThat(row.get("source_stated_at")).isNull();
        assertThat(row.get("retrieved_at")).isNotNull();
        assertThat(repository.lastStored(source, "part-164").orElseThrow().sourceStatedAt().value())
                .isInstanceOf(KnownOrUnknown.Unknown.class);
    }

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_historyCountsFailuresSinceTheLastNonFailedCheck() {
        assertThat(repository.history(source, "part-164")).isEqualTo(new CheckHistory(null, 0));
        repository.record(SourceChecks.failed(source, DAY.minusDays(4)));
        repository.record(SourceChecks.unchanged(source, DAY.minusDays(3)));
        repository.record(SourceChecks.failed(source, DAY.minusDays(2)));
        repository.record(SourceChecks.failed(source, DAY.minusDays(1)));

        CheckHistory history = repository.history(source, "part-164");
        assertThat(history.consecutiveFailures()).isEqualTo(2);
        assertThat(history.lastNonFailedAt()).isEqualTo(DAY.minusDays(3).atTime(8, 0).toInstant(ZoneOffset.UTC));
    }

    @Test
    @Tag("REL-01")
    void REL01_rowsAreInsertOnlyForTheIngestionRoleAndInvisibleToTenantRoles() {
        repository.record(SourceChecks.failed(source, DAY));
        JdbcClient asIngestion = JdbcClient.create(ingestion);

        assertThatThrownBy(() -> asIngestion.sql("update comply.source_check set attempts = 9 where source_id = :s")
                .param("s", source.value()).update()).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> asIngestion.sql("delete from comply.source_check where source_id = :s")
                .param("s", source.value()).update()).isInstanceOf(DataAccessException.class);
        for (String role : new String[] {"api_rw", "worker_rw", "publisher"}) {
            JdbcClient other = JdbcClient.create(DB.loginAs(role).dataSource());
            assertThatThrownBy(() -> other.sql("select count(*) from comply.source_check").query(Long.class).single())
                    .as(role).isInstanceOf(DataAccessException.class).rootCause()
                    .hasMessageContaining("permission denied for table source_check");
        }
    }
}
```

`JdbcSourceLockIT.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-05", "ARCH-12"})
class JdbcSourceLockIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("ING-05")
    @Tag("ARCH-12")
    void ING05_ARCH12_aHeldKeyIsRefusedToAnotherSessionUntilReleased() {
        JdbcSourceLock first = new JdbcSourceLock(DB.loginAs("ingestion_rw").dataSource());
        JdbcSourceLock second = new JdbcSourceLock(DB.loginAs("ingestion_rw").dataSource());
        LockKey key = LockKey.of(SourceChecks.freshSource(), LocalDate.of(2026, 11, 22));
        LockKey other = LockKey.of(SourceChecks.freshSource(), LocalDate.of(2026, 11, 22));

        Optional<SourceLock.Held> held = first.tryLock(key);
        assertThat(held).isPresent();
        assertThat(second.tryLock(key)).as("held by the first session").isEmpty();
        try (SourceLock.Held unrelated = second.tryLock(other).orElseThrow()) {
            assertThat(unrelated).isNotNull();
        }

        held.get().close();
        try (SourceLock.Held now = second.tryLock(key).orElseThrow()) {
            assertThat(first.tryLock(key)).as("now held by the second session").isEmpty();
        }
    }
}
```

In `SchemaIT`:
- Change `SHARED_TABLES` to `Set.of("catalog_audit_event", "flyway_schema_history", "source_check")`.
- Change the expected Flyway versions to `containsExactly("1", "2", "3", "4", "5")`.
- Add:

```java
    @Test
    @Tag("DATA-06")
    @Tag("DEC-REGISTRY")
    void DATA06_DECREGISTRY_theDatabaseHoldsRunStateOnlyAndNoCopyOfTheSourceRegistry() {
        assertThat(tables()).filteredOn(name -> name.contains("source") || name.contains("registry"))
                .containsExactly("source_check");
        List<String> columns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'source_check'""").query(String.class).list();
        assertThat(columns).doesNotContain("host", "path_prefix", "allow", "enabled", "license", "owner",
                "max_requests_per_minute", "mime_types").doesNotContain("tenant_id");
    }
```

Also add `@Implements({"DATA-06", "DEC-REGISTRY"})` above `class SchemaIT` if the class has no annotation, or merge both IDs into it if it already has one. Import `io.github.mjh5153.comply.Implements`.

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='JdbcSourceCheckRepositoryIT,JdbcSourceLockIT,SchemaIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class JdbcSourceCheckRepository`.

- [ ] **Step 6: Write the migration**

`V5__source_check.sql`:

```sql
-- implements: ING-04, ING-05, ING-16, REL-01, DATA-06, DEC-REGISTRY, DEC-TIME
-- Global platform run state for ingestion: no tenant column, no RLS. The registry itself is code (DEC-REGISTRY);
-- only the outcome of each check is stored here. One finished outcome per source, request and scheduled date.
CREATE TABLE comply.source_check (
    id               uuid                PRIMARY KEY,
    source_id        text                NOT NULL CHECK (source_id ~ '^[a-z0-9][a-z0-9-]{1,62}$'),
    request_key      text                NOT NULL CHECK (request_key ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    scheduled_date   date                NOT NULL,
    request_uri      text                NOT NULL CHECK (length(request_uri) BETWEEN 1 AND 2048),
    outcome          text                NOT NULL CHECK (outcome IN ('UNCHANGED', 'CHANGED_STORED', 'FAILED')),
    failure_class    text                CHECK (failure_class IN
                         ('TRANSIENT', 'POLICY_REJECTED', 'LIMIT_EXCEEDED', 'UPSTREAM_ERROR', 'STORAGE_ERROR')),
    failure_detail   text                CHECK (length(failure_detail) BETWEEN 1 AND 500
                                                AND failure_detail !~ '[\r\n]'),
    sha256           comply.content_hash,
    bytes            bigint              CHECK (bytes >= 0),
    http_status      integer             CHECK (http_status BETWEEN 100 AND 599),
    etag             text                CHECK (length(etag) <= 512),
    last_modified    text                CHECK (length(last_modified) <= 512),
    attempts         integer             NOT NULL CHECK (attempts BETWEEN 0 AND 10),
    registry_hash    comply.content_hash NOT NULL,
    retrieved_at     timestamptz         NOT NULL,
    -- From the source only (eCFR amendment date, OSCAL last-modified); NULL when the source states none.
    source_stated_at timestamptz,
    started_at       timestamptz         NOT NULL,
    finished_at      timestamptz         NOT NULL,
    CONSTRAINT source_check_one_outcome_per_day UNIQUE (source_id, request_key, scheduled_date),
    CONSTRAINT source_check_failure_iff_failed CHECK ((outcome = 'FAILED') = (failure_class IS NOT NULL)),
    CONSTRAINT source_check_detail_only_when_failed CHECK (outcome = 'FAILED' OR failure_detail IS NULL),
    CONSTRAINT source_check_stored_has_content CHECK (
        outcome <> 'CHANGED_STORED' OR (sha256 IS NOT NULL AND bytes IS NOT NULL)),
    CONSTRAINT source_check_finished_after_started CHECK (finished_at >= started_at)
);

CREATE INDEX source_check_by_request ON comply.source_check (source_id, request_key, scheduled_date DESC);

-- Insert-only, as for the audit tables: plain UPDATE, DELETE and TRUNCATE are rejected even for the owner.
CREATE TRIGGER source_check_append_only
    BEFORE UPDATE OR DELETE ON comply.source_check
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER source_check_no_truncate
    BEFORE TRUNCATE ON comply.source_check
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

GRANT SELECT, INSERT ON comply.source_check TO ingestion_rw;
```

`comply.reject_mutation()` says "audit tables are append-only" in its message. The error is still accurate in substance; the function is not changed, because V1 is already applied.

- [ ] **Step 7: Implement the JDBC adapters**

`JdbcSourceCheckRepository.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * source_check rows. Inserts use ON CONFLICT DO NOTHING on the one-outcome-per-day key, so a second run that slipped
 * past the lock changes nothing (REL-01). A NULL source_stated_at is read back as unknown; it is never filled from
 * retrieved_at (DEC-TIME).
 */
@Implements({"ING-04", "ING-16", "REL-01", "DEC-TIME", "OBS-17", "OBS-18"})
public final class JdbcSourceCheckRepository implements SourceCheckRepository {
    private final JdbcClient jdbc;

    public JdbcSourceCheckRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
        return jdbc.sql("""
                select exists (select 1 from comply.source_check
                where source_id = :s and request_key = :k and scheduled_date = :d)""")
                .param("s", sourceId.value()).param("k", requestKey).param("d", scheduledDate)
                .query(Boolean.class).single();
    }

    @Override
    public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
        return jdbc.sql("""
                select sha256, etag, last_modified, source_stated_at from comply.source_check
                where source_id = :s and request_key = :k and outcome = 'CHANGED_STORED'
                order by scheduled_date desc, finished_at desc limit 1""")
                .param("s", sourceId.value()).param("k", requestKey)
                .query((rs, n) -> {
                    OffsetDateTime stated = rs.getObject("source_stated_at", OffsetDateTime.class);
                    return new StoredCheck(ContentHash.parse(rs.getString("sha256")), rs.getString("etag"),
                            rs.getString("last_modified"), stated == null
                                    ? SourcePublishedTime.unknown("not stated by the source")
                                    : SourcePublishedTime.known(stated.toInstant()));
                })
                .optional();
    }

    @Override
    public boolean record(SourceCheck c) {
        return jdbc.sql("""
                insert into comply.source_check (id, source_id, request_key, scheduled_date, request_uri, outcome,
                  failure_class, failure_detail, sha256, bytes, http_status, etag, last_modified, attempts,
                  registry_hash, retrieved_at, source_stated_at, started_at, finished_at)
                values (:id, :s, :k, :d, :uri, :outcome, :failureClass, :detail, cast(:sha as comply.content_hash),
                  :bytes, :status, :etag, :lastModified, :attempts, cast(:registry as comply.content_hash),
                  :retrieved, :stated, :started, :finished)
                on conflict (source_id, request_key, scheduled_date) do nothing""")
                .param("id", UUID.randomUUID())
                .param("s", c.sourceId().value())
                .param("k", c.requestKey())
                .param("d", c.scheduledDate())
                .param("uri", c.requestUri().toString())
                .param("outcome", c.outcome().name())
                .param("failureClass", c.failureClass() == null ? null : c.failureClass().name())
                .param("detail", c.failureDetail())
                .param("sha", c.sha256() == null ? null : c.sha256().value())
                .param("bytes", c.bytes())
                .param("status", c.httpStatus())
                .param("etag", c.etag())
                .param("lastModified", c.lastModified())
                .param("attempts", c.attempts())
                .param("registry", c.registryHash().value())
                .param("retrieved", utc(c.retrievedAt()))
                .param("stated", c.sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> known
                        ? known.value().atOffset(ZoneOffset.UTC) : null)
                .param("started", utc(c.startedAt()))
                .param("finished", utc(c.finishedAt()))
                .update() == 1;
    }

    @Override
    public CheckHistory history(SourceId sourceId, String requestKey) {
        return jdbc.sql("""
                with last_ok as (
                  select max(scheduled_date) as day, max(finished_at) as at from comply.source_check
                  where source_id = :s and request_key = :k and outcome <> :failed)
                select (select at from last_ok) as last_ok_at,
                  (select count(*) from comply.source_check
                   where source_id = :s and request_key = :k and outcome = :failed
                     and scheduled_date > coalesce((select day from last_ok), date '0001-01-01')) as failures""")
                .param("s", sourceId.value()).param("k", requestKey).param("failed", CheckOutcome.FAILED.name())
                .query((rs, n) -> {
                    OffsetDateTime lastOk = rs.getObject("last_ok_at", OffsetDateTime.class);
                    return new CheckHistory(lastOk == null ? null : lastOk.toInstant(), rs.getInt("failures"));
                })
                .single();
    }

    private static OffsetDateTime utc(RecordedInstant instant) {
        return instant.value().atOffset(ZoneOffset.UTC);
    }
}
```

`JdbcSourceLock.java`:

```java
package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Session-level {@code pg_try_advisory_lock} on a connection dedicated to the source's work. If the process dies, the
 * connection closes and PostgreSQL releases the lock, so a crashed run never blocks the next one (ING-05, ARCH-12).
 */
@Implements({"ING-05", "ARCH-12"})
public final class JdbcSourceLock implements SourceLock {
    private final DataSource dataSource;

    public JdbcSourceLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Optional<Held> tryLock(LockKey key) {
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            connection.setAutoCommit(true);
            if (!call(connection, "select pg_try_advisory_lock(?)", key)) {
                connection.close();
                return Optional.empty();
            }
            Connection held = connection;
            return Optional.of(() -> release(held, key));
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new DataAccessResourceFailureException("cannot take the source lock", e);
        }
    }

    private static void release(Connection connection, LockKey key) {
        try {
            call(connection, "select pg_advisory_unlock(?)", key);
        } catch (SQLException e) {
            throw new DataAccessResourceFailureException("cannot release the source lock", e);
        } finally {
            closeQuietly(connection);
        }
    }

    private static boolean call(Connection connection, String sql, LockKey key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, key.value());
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // the lock dies with the session; nothing else to do
        }
    }
}
```

The lock uses one of the job's two pooled connections (TF-08) for the duration of a source, and the repository uses the other. Sources are processed one at a time, so two connections are enough.

- [ ] **Step 8: Run the database tests**

Run the Step 5 command.
Expected: PASS (JdbcSourceCheckRepositoryIT 5, JdbcSourceLockIT 1, and every `SchemaIT` test, including `SEC02_INV05_...`, which now sees `source_check` as a declared shared table).

- [ ] **Step 9: Commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion platform/comply-adapters/src/main/resources/db/migration/V5__source_check.sql platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc
git commit -m "Add insert-only source_check records and the per-source advisory lock"
```

---

### Task 9: The check flow, the run loop and the source metadata reader

**Files:**
- Create (core, `.../comply/ingestion/application/port/`): `SourceMetadataReader.java`, `IngestionTelemetry.java`
- Create (core, `.../comply/ingestion/application/`): `CheckSource.java`, `IngestionRun.java`
- Create (adapters): `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/metadata/JacksonSourceMetadataReader.java`
- Test (core, `platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/application/`): `CheckSourceTest.java`, `IngestionRunTest.java`, and the fakes `BytesStagedContent.java`, `FakeFetcher.java`, `FakeStore.java`, `FakeMetadata.java`, `InMemorySourceChecks.java`, `FakeLock.java`, `Sources.java`
- Test (adapters): `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/metadata/JacksonSourceMetadataReaderTest.java`
- Create (adapters test resources, `platform/comply-adapters/src/test/resources/fixtures/`): `README.md`, `ecfr/versions-title-45-part-164.json`, `ecfr/full-title-45-part-164.xml`, `oscal/nist-sp-800-53-r5-catalog-excerpt.json`

**Interfaces:**
- Consumes: `SourceDefinition`, `SourceRequest`, `RequestKind`, `SourceRegistry` (Task 1); `FailureClass`, `CheckOutcome`, `StoreWrite` (Task 2); `StagedContent`, `FetchRequest`, `FetchResult`, `FetchStats`, `FetchFailedException`, `SourceFetcher` (Task 3); `ArtifactKey`, `RetrievalManifest`, `ArtifactStoreException`, `SourceCheck`, `CheckReport`, `RawArtifactStore` (Task 6); `LockKey`, `StoredCheck`, `CheckHistory`, `SourceCheckRepository`, `SourceLock` (Task 8); `TempFileStagedContent.stage` (Task 3, adapters tests).
- Produces:
  - Port `SourceMetadataReader { SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException; SourcePublishedTime documentLastModified(StagedContent document) throws IOException; }`. Each returns unknown when the source states no usable date and throws only when the content cannot be read.
  - Port `IngestionTelemetry { void recorded(SourceDefinition source, CheckReport report); }`.
  - `CheckSource(SourceFetcher fetcher, RawArtifactStore store, SourceCheckRepository checks, SourceMetadataReader metadata, Clock clock, ContentHash registryHash)`, `Optional<CheckReport> check(SourceDefinition source, SourceRequest request, LocalDate scheduledDate)`, constant `CheckSource.FETCHER_VERSION = "secure-fetcher/1"`. Returns empty when another run already recorded that request for that date.
  - `IngestionRun(SourceRegistry registry, CheckSource checkSource, SourceCheckRepository checks, SourceLock lock, IngestionTelemetry telemetry)`, `IngestionRun.Result run(LocalDate scheduledDate)`.
  - `IngestionRun.Result(List<CheckReport> reports, List<String> unrecorded, List<SourceId> lockedElsewhere)`, `boolean allRecorded()`. Each `unrecorded` entry is `sourceId/requestKey`, or `sourceId/*` when the whole source failed before its requests ran.
  - `JacksonSourceMetadataReader()`.

- [ ] **Step 1: Write the core test fakes**

All the fakes live in the test package `io.github.mjh5153.comply.ingestion.application`. Core has no test-jar, so they are local to these tests.

`BytesStagedContent.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** In-memory staged content. {@code closed} lets tests check that CheckSource always releases the temp file. */
final class BytesStagedContent implements StagedContent {
    private final byte[] bytes;
    private final String contentType;
    boolean closed;

    BytesStagedContent(String body, String contentType) {
        this.bytes = body.getBytes(StandardCharsets.UTF_8);
        this.contentType = contentType;
    }

    @Override
    public ContentHash sha256() {
        return ContentHash.of(bytes);
    }

    @Override
    public long bytes() {
        return bytes.length;
    }

    @Override
    public long compressedBytes() {
        return bytes.length;
    }

    @Override
    public String contentType() {
        return contentType;
    }

    @Override
    public InputStream open() {
        return new ByteArrayInputStream(bytes);
    }

    @Override
    public void close() {
        closed = true;
    }
}
```

`FakeFetcher.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Answers by exact URI. Unknown URIs fail the test loudly, so no test can depend on an unplanned request. */
final class FakeFetcher implements SourceFetcher {
    static final FetchStats ONE_ATTEMPT = new FetchStats(1, 0, 0, 10, Duration.ofMillis(5));

    private final Map<URI, Object> answers = new HashMap<>();
    final List<FetchRequest> requests = new ArrayList<>();
    final List<BytesStagedContent> served = new ArrayList<>();

    FakeFetcher ok(URI uri, String body, String contentType, String etag) {
        answers.put(uri, new Ok(body, contentType, etag));
        return this;
    }

    FakeFetcher notModified(URI uri) {
        answers.put(uri, Boolean.TRUE);
        return this;
    }

    FakeFetcher fails(URI uri, FailureClass failureClass, Integer status) {
        answers.put(uri, new FetchFailedException(failureClass, "HTTP " + status, status,
                new FetchStats(3, 2, 0, 0, Duration.ofSeconds(1)), null));
        return this;
    }

    @Override
    public FetchResult fetch(FetchRequest request) throws FetchFailedException {
        requests.add(request);
        Object answer = answers.get(request.uri());
        if (answer == null) {
            throw new AssertionError("unplanned request " + request.uri());
        }
        if (answer instanceof FetchFailedException failure) {
            throw failure;
        }
        if (answer instanceof Ok ok) {
            BytesStagedContent content = new BytesStagedContent(ok.body(), ok.contentType());
            served.add(content);
            return new FetchResult(200, request.uri(), ok.etag(), null, content, ONE_ATTEMPT);
        }
        return new FetchResult(304, request.uri(), request.etag(), request.lastModified(), null, ONE_ATTEMPT);
    }

    private record Ok(String body, String contentType, String etag) {
    }
}
```

`FakeStore.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Create-only names, like the real stores. Records manifests as objects so tests can inspect them. */
final class FakeStore implements RawArtifactStore {
    final Map<String, Object> objects = new LinkedHashMap<>();
    boolean failManifestWrites;

    @Override
    public StoreWrite putArtifact(ArtifactKey key, StagedContent content) {
        return objects.putIfAbsent(key.artifactName(), content.sha256()) == null
                ? StoreWrite.CREATED : StoreWrite.ALREADY_PRESENT;
    }

    @Override
    public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException {
        if (failManifestWrites) {
            throw new ArtifactStoreException("injected manifest write failure", null);
        }
        return objects.putIfAbsent(key.manifestName(), manifest) == null
                ? StoreWrite.CREATED : StoreWrite.ALREADY_PRESENT;
    }

    @Override
    public Optional<byte[]> read(String objectName) {
        return Optional.empty();
    }
}
```

`FakeMetadata.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * The versions "JSON" in these tests is just an ISO date, or "none". The document stated time is set by the test.
 * The real parsing is tested in JacksonSourceMetadataReaderTest.
 */
final class FakeMetadata implements SourceMetadataReader {
    SourcePublishedTime documentStatedAt = SourcePublishedTime.unknown("not stated");

    @Override
    public SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException {
        try (InputStream in = versionsJson.open()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
            return text.equals("none") ? SourcePublishedTime.unknown("no amendment date")
                    : SourcePublishedTime.known(LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
    }

    @Override
    public SourcePublishedTime documentLastModified(StagedContent document) {
        return documentStatedAt;
    }
}
```

`InMemorySourceChecks.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Same semantics as JdbcSourceCheckRepository (verified there against PostgreSQL). Can be made to fail. */
final class InMemorySourceChecks implements SourceCheckRepository {
    final List<SourceCheck> rows = new ArrayList<>();
    SourceId failRecordsFor;

    @Override
    public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
        return rows.stream().anyMatch(r -> r.sourceId().equals(sourceId) && r.requestKey().equals(requestKey)
                && r.scheduledDate().equals(scheduledDate));
    }

    @Override
    public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
        return of(sourceId, requestKey).stream().filter(r -> r.outcome() == CheckOutcome.CHANGED_STORED)
                .max(Comparator.comparing(SourceCheck::scheduledDate))
                .map(r -> new StoredCheck(r.sha256(), r.etag(), r.lastModified(), r.sourceStatedAt()));
    }

    @Override
    public boolean record(SourceCheck check) {
        if (check.sourceId().equals(failRecordsFor)) {
            throw new IllegalStateException("database unavailable");
        }
        if (hasCheck(check.sourceId(), check.requestKey(), check.scheduledDate())) {
            return false;
        }
        return rows.add(check);
    }

    @Override
    public CheckHistory history(SourceId sourceId, String requestKey) {
        List<SourceCheck> ok = of(sourceId, requestKey).stream().filter(r -> r.outcome() != CheckOutcome.FAILED)
                .toList();
        LocalDate lastOkDay = ok.stream().map(SourceCheck::scheduledDate).max(Comparator.naturalOrder())
                .orElse(LocalDate.MIN);
        Instant lastOkAt = ok.stream().map(r -> r.finishedAt().value()).max(Comparator.naturalOrder()).orElse(null);
        int failures = (int) of(sourceId, requestKey).stream()
                .filter(r -> r.outcome() == CheckOutcome.FAILED && r.scheduledDate().isAfter(lastOkDay)).count();
        return new CheckHistory(lastOkAt, failures);
    }

    private List<SourceCheck> of(SourceId sourceId, String requestKey) {
        return rows.stream().filter(r -> r.sourceId().equals(sourceId) && r.requestKey().equals(requestKey)).toList();
    }
}
```

`FakeLock.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

final class FakeLock implements SourceLock {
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
```

`Sources.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.License;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/** Shapes of the two production sources, with one eCFR part, for the core tests. */
final class Sources {
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));
    static final URI NIST_URI = URI.create("https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/"
            + "SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json");
    static final URI VERSIONS_164 =
            URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164");

    private Sources() {
    }

    static URI full164(String date) {
        return URI.create("https://www.ecfr.gov/api/versioner/v1/full/" + date + "/title-45.xml?part=164");
    }

    static SourceDefinition nist() {
        return new SourceDefinition(SourceId.of("nist-sp-800-53-r5-oscal"), "nist", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "oscal-catalog-json", 6,
                List.of("application/json", "text/plain"),
                new AllowRule("raw.githubusercontent.com", 443, "/usnistgov/oscal-content/v1.6.0/", List.of()),
                List.of(new SourceRequest("catalog", RequestKind.DIRECT, NIST_URI, null)));
    }

    static SourceDefinition ecfr() {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"),
                new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=164")),
                List.of(new SourceRequest("part-164", RequestKind.ECFR_VERSIONED, VERSIONS_164,
                        "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=164")));
    }
}
```

These match the Task 1 YAML files (`authority: nist` and `authority: ecfr`, `owner: platform-team`, NIST mime types `[application/json, text/plain]`), narrowed to part 164 for eCFR.

- [ ] **Step 2: Write the failing `CheckSourceTest`**

```java
package io.github.mjh5153.comply.ingestion.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-02", "FR-03", "ING-04", "ING-12", "ING-16", "REL-08", "OBS-17", "OBS-18"})
class CheckSourceTest {
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-22T08:00:00Z"), ZoneOffset.UTC);

    final FakeFetcher fetcher = new FakeFetcher();
    final FakeStore store = new FakeStore();
    final InMemorySourceChecks checks = new InMemorySourceChecks();
    final FakeMetadata metadata = new FakeMetadata();
    final CheckSource checkSource = new CheckSource(fetcher, store, checks, metadata, CLOCK, Sources.REGISTRY);

    CheckReport check(SourceDefinition source, LocalDate day) {
        return checkSource.check(source, source.requests().get(0), day).orElseThrow();
    }

    static ContentHash sha(String body) {
        return ContentHash.of(body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @Tag("FR-03")
    void FR03_newContentIsStoredAsArtifactThenManifestAndRecordedAsChangedStored() {
        metadata.documentStatedAt = SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z"));
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");

        CheckReport report = check(Sources.nist(), DAY);

        SourceCheck row = report.check();
        assertThat(row.outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(row.sha256()).isEqualTo(sha("{\"catalog\":{}}"));
        assertThat(row.httpStatus()).isEqualTo(200);
        assertThat(row.etag()).isEqualTo("\"n1\"");
        assertThat(row.requestUri()).isEqualTo(Sources.NIST_URI);
        assertThat(row.registryHash()).isEqualTo(Sources.REGISTRY);
        assertThat(row.sourceStatedAt()).isEqualTo(metadata.documentStatedAt);
        ArtifactKey key = new ArtifactKey("nist", Sources.nist().sourceId(), row.sha256());
        assertThat(store.objects.keySet()).containsExactly(key.artifactName(), key.manifestName());
        RetrievalManifest manifest = (RetrievalManifest) store.objects.get(key.manifestName());
        assertThat(manifest.fetcherVersion()).isEqualTo(CheckSource.FETCHER_VERSION);
        assertThat(manifest.requestKey()).isEqualTo("catalog");
        assertThat(fetcher.served).allSatisfy(content -> assertThat(content.closed).isTrue());
        assertThat(checks.rows).containsExactly(row);
    }

    @Test
    @Tag("ING-16")
    void ING16_theNextRequestCarriesTheStoredValidatorsAndA304IsUnchangedWithoutAStoreWrite() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        check(Sources.nist(), DAY.minusDays(1));
        store.objects.clear();
        fetcher.notModified(Sources.NIST_URI);

        CheckReport report = check(Sources.nist(), DAY);

        assertThat(fetcher.requests.get(1).etag()).isEqualTo("\"n1\"");
        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(report.check().httpStatus()).isEqualTo(304);
        assertThat(report.check().sha256()).isEqualTo(sha("{\"catalog\":{}}"));
        assertThat(store.objects).isEmpty();
    }

    @Test
    @Tag("ING-12")
    void ING12_aFullResponseWithTheLastStoredHashIsUnchangedAndWritesNothing() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        check(Sources.nist(), DAY.minusDays(1));
        store.objects.clear();
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n2\"");

        CheckReport report = check(Sources.nist(), DAY);

        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(report.check().httpStatus()).isEqualTo(200);
        assertThat(store.objects).isEmpty();
        assertThat(fetcher.served).allSatisfy(content -> assertThat(content.closed).isTrue());
    }

    @Test
    @Tag("FR-02")
    void FR02_anEcfrPartWhoseAmendmentDateIsNotNewerIsUnchangedWithoutDownloadingTheXml() {
        fetcher.ok(Sources.VERSIONS_164, "2026-10-01", "application/json", null)
                .ok(Sources.full164("2026-10-01"), "<part n=\"164\"/>", "application/xml", "\"e1\"");
        CheckReport first = check(Sources.ecfr(), DAY.minusDays(1));
        assertThat(first.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(first.check().requestUri()).isEqualTo(Sources.full164("2026-10-01"));
        assertThat(first.check().sourceStatedAt())
                .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z")));
        int requestsBefore = fetcher.requests.size();

        CheckReport second = check(Sources.ecfr(), DAY);

        assertThat(second.check().outcome()).isEqualTo(CheckOutcome.UNCHANGED);
        assertThat(second.check().attempts()).as("no content request").isZero();
        assertThat(fetcher.requests.subList(requestsBefore, fetcher.requests.size()))
                .extracting(r -> r.uri()).containsExactly(Sources.VERSIONS_164);
        assertThat(second.stats().attempts()).as("the versions request is still counted").isEqualTo(1);

        fetcher.ok(Sources.VERSIONS_164, "2026-11-20", "application/json", null)
                .ok(Sources.full164("2026-11-20"), "<part n=\"164\" v=\"2\"/>", "application/xml", "\"e2\"");
        CheckReport third = check(Sources.ecfr(), DAY.plusDays(1));
        assertThat(third.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(third.check().requestUri()).isEqualTo(Sources.full164("2026-11-20"));
    }

    @Test
    @Tag("FR-02")
    void FR02_aVersionsResponseWithoutAnAmendmentDateFailsAsAnUpstreamError() {
        fetcher.ok(Sources.VERSIONS_164, "none", "application/json", null);

        CheckReport report = check(Sources.ecfr(), DAY);

        assertThat(report.check().outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(report.check().failureClass()).isEqualTo(FailureClass.UPSTREAM_ERROR);
        assertThat(report.check().requestUri()).isEqualTo(Sources.VERSIONS_164);
    }

    @Test
    @Tag("REL-08")
    void REL08_aFailedManifestWriteIsAStorageErrorAndTheNextRunCompletesThePair() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        store.failManifestWrites = true;

        CheckReport failed = check(Sources.nist(), DAY.minusDays(1));

        assertThat(failed.check().outcome()).isEqualTo(CheckOutcome.FAILED);
        assertThat(failed.check().failureClass()).isEqualTo(FailureClass.STORAGE_ERROR);
        assertThat(store.objects.keySet()).singleElement().asString().endsWith("/artifact");

        store.failManifestWrites = false;
        CheckReport next = check(Sources.nist(), DAY);

        assertThat(next.check().outcome()).isEqualTo(CheckOutcome.CHANGED_STORED);
        assertThat(store.objects.keySet()).hasSize(2).anySatisfy(name -> assertThat(name).endsWith("/manifest.json"));
    }

    @Test
    @Tag("ING-04")
    void ING04_aSecondCheckOfTheSameRequestAndDayRecordsNothingAndReportsNothing() {
        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"");
        check(Sources.nist(), DAY);

        assertThat(checkSource.check(Sources.nist(), Sources.nist().requests().get(0), DAY)).isEmpty();
        assertThat(checks.rows).hasSize(1);
    }

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_fetchFailuresAreRecordedWithTheirClassAndRaiseTheStreakAndStaleness() {
        fetcher.fails(Sources.NIST_URI, FailureClass.TRANSIENT, 503);

        CheckReport first = check(Sources.nist(), DAY.minusDays(2));
        CheckReport second = check(Sources.nist(), DAY.minusDays(1));

        assertThat(first.check().failureClass()).isEqualTo(FailureClass.TRANSIENT);
        assertThat(first.check().httpStatus()).isEqualTo(503);
        assertThat(first.check().attempts()).isEqualTo(3);
        assertThat(first.stats().retries()).isEqualTo(2);
        assertThat(first.consecutiveFailures()).isEqualTo(1);
        assertThat(second.consecutiveFailures()).isEqualTo(2);
        assertThat(second.stale()).as("never succeeded").isTrue();

        fetcher.ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", null);
        CheckReport recovered = check(Sources.nist(), DAY);
        assertThat(recovered.consecutiveFailures()).isZero();
        assertThat(recovered.stale()).isFalse();
    }
}
```

- [ ] **Step 3: Write the failing `IngestionRunTest`**

```java
package io.github.mjh5153.comply.ingestion.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-04", "ING-05", "DEC-ACK"})
class IngestionRunTest {
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-22T08:00:00Z"), ZoneOffset.UTC);

    final FakeFetcher fetcher = new FakeFetcher()
            .ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"")
            .ok(Sources.VERSIONS_164, "2026-10-01", "application/json", null)
            .ok(Sources.full164("2026-10-01"), "<part/>", "application/xml", null);
    final InMemorySourceChecks checks = new InMemorySourceChecks();
    final FakeLock lock = new FakeLock();
    final List<CheckReport> telemetry = new ArrayList<>();
    final IngestionRun run = new IngestionRun(SourceRegistry.of(List.of(Sources.nist(), Sources.ecfr())),
            new CheckSource(fetcher, new FakeStore(), checks, new FakeMetadata(), CLOCK, Sources.REGISTRY), checks,
            lock, (source, report) -> telemetry.add(report));

    @Test
    @Tag("ING-04")
    void ING04_onlyDueRequestsAreCheckedAndASecondRunTheSameDayDoesNothing() {
        IngestionRun.Result first = run.run(DAY);
        assertThat(first.reports()).hasSize(2);
        assertThat(first.allRecorded()).isTrue();
        assertThat(telemetry).hasSize(2);
        int requests = fetcher.requests.size();

        IngestionRun.Result second = run.run(DAY);

        assertThat(second.reports()).isEmpty();
        assertThat(second.allRecorded()).isTrue();
        assertThat(fetcher.requests).hasSize(requests);
        assertThat(lock.held).as("every lock released").isEmpty();
    }

    @Test
    @Tag("ING-05")
    void ING05_aSourceLockedByAnotherRunIsSkippedAndNothingIsRecordedForIt() {
        lock.heldElsewhere.add(LockKey.of(Sources.ecfr().sourceId(), DAY));

        IngestionRun.Result result = run.run(DAY);

        assertThat(result.lockedElsewhere()).containsExactly(Sources.ecfr().sourceId());
        assertThat(result.reports()).extracting(r -> r.check().sourceId()).containsExactly(Sources.nist().sourceId());
        assertThat(result.allRecorded()).as("the other run owns that source").isTrue();
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_aSourceWhoseOutcomeCannotBeRecordedFailsTheRunButOtherSourcesStillRun() {
        checks.failRecordsFor = Sources.ecfr().sourceId();

        IngestionRun.Result result = run.run(DAY);

        assertThat(result.allRecorded()).isFalse();
        assertThat(result.unrecorded()).containsExactly("ecfr-title45-hipaa/part-164");
        assertThat(result.reports()).extracting(r -> r.check().sourceId()).containsExactly(Sources.nist().sourceId());
        assertThat(lock.held).isEmpty();
    }
}
```

`SourceRegistry.of` sorts by source id, so eCFR runs before NIST. The assertions above do not depend on that order.

- [ ] **Step 4: Run them to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest='CheckSourceTest,IngestionRunTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class CheckSource`.

- [ ] **Step 5: Implement the ports, `CheckSource` and `IngestionRun`**

`application/port/SourceMetadataReader.java`:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;

/**
 * Reads the time a source states for itself. Unknown when the source states none; never derived from the retrieval
 * time (DEC-TIME). Throws only when the content cannot be read at all.
 */
@Implements({"DEC-TIME", "FR-02"})
public interface SourceMetadataReader {
    /** eCFR versions JSON: {@code meta.latest_amendment_date}. */
    SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException;

    /** An OSCAL document: {@code <model>.metadata.last-modified}. */
    SourcePublishedTime documentLastModified(StagedContent document) throws IOException;
}
```

`application/port/IngestionTelemetry.java`:

```java
package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;

/** Metrics for each recorded check (OBS-04, OBS-05, OBS-06). Must not throw. */
@Implements({"OBS-04", "OBS-05", "OBS-06"})
public interface IngestionTelemetry {
    void recorded(SourceDefinition source, CheckReport report);
}
```

`application/CheckSource.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

/**
 * One request of one source on one scheduled date (P2a spec §4, steps 3 to 6). Every path ends in exactly one
 * recorded outcome; fetch and store failures become FAILED rows with their class, and only a failure to record
 * escapes as an exception (DEC-ACK).
 */
@Implements({"FR-02", "FR-03", "ING-04", "ING-12", "ING-16", "REL-08", "OBS-17", "OBS-18"})
public final class CheckSource {
    public static final String FETCHER_VERSION = "secure-fetcher/1";

    private final SourceFetcher fetcher;
    private final RawArtifactStore store;
    private final SourceCheckRepository checks;
    private final SourceMetadataReader metadata;
    private final Clock clock;
    private final ContentHash registryHash;

    public CheckSource(SourceFetcher fetcher, RawArtifactStore store, SourceCheckRepository checks,
            SourceMetadataReader metadata, Clock clock, ContentHash registryHash) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
        this.store = Objects.requireNonNull(store, "store");
        this.checks = Objects.requireNonNull(checks, "checks");
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.registryHash = Objects.requireNonNull(registryHash, "registryHash");
    }

    /** Empty when another run already recorded this request for this date (REL-01). */
    public Optional<CheckReport> check(SourceDefinition source, SourceRequest request, LocalDate scheduledDate) {
        Attempt attempt = new Attempt(source, request, scheduledDate, RecordedInstant.now(clock),
                checks.lastStored(source.sourceId(), request.key()));
        SourceCheck outcome = attempt.run();
        if (!checks.record(outcome)) {
            return Optional.empty();
        }
        CheckHistory history = checks.history(source.sourceId(), request.key());
        return Optional.of(new CheckReport(outcome, attempt.stats,
                history.staleAt(clock.instant(), source.freshnessPolicy()), history.consecutiveFailures()));
    }

    /** The mutable state of one check: the URI in flight and the fetch counters so far. */
    private final class Attempt {
        private final SourceDefinition source;
        private final SourceRequest request;
        private final LocalDate day;
        private final RecordedInstant startedAt;
        private final Optional<StoredCheck> last;
        private URI uri;
        private FetchStats stats = FetchStats.none();
        private int contentAttempts;

        Attempt(SourceDefinition source, SourceRequest request, LocalDate day, RecordedInstant startedAt,
                Optional<StoredCheck> last) {
            this.source = source;
            this.request = request;
            this.day = day;
            this.startedAt = startedAt;
            this.last = last;
            this.uri = request.uri();
        }

        SourceCheck run() {
            try {
                if (request.kind() == RequestKind.ECFR_VERSIONED) {
                    return ecfr();
                }
                return fetchContent(null);
            } catch (FetchFailedException e) {
                stats = plus(stats, e.stats());
                return failed(e.failureClass(), e.getMessage(), e.httpStatus(), Math.max(1, e.stats().attempts()));
            } catch (ArtifactStoreException e) {
                return failed(FailureClass.STORAGE_ERROR, e.getMessage(), null, Math.max(1, contentAttempts));
            } catch (IOException e) {
                return failed(FailureClass.UPSTREAM_ERROR, "unreadable response: " + e.getClass().getSimpleName(),
                        null, Math.max(1, contentAttempts));
            }
        }

        /** FR-02: read the versions endpoint first; download the XML only for a newer amendment date. */
        private SourceCheck ecfr() throws FetchFailedException, ArtifactStoreException, IOException {
            SourcePublishedTime amendment;
            try (FetchResult versions = fetcher.fetch(FetchRequest.of(source, request.uri(), null, null))) {
                stats = plus(stats, versions.stats());
                if (versions.notModified()) {
                    return failed(FailureClass.UPSTREAM_ERROR, "versions endpoint answered 304 unasked", 304, 1);
                }
                amendment = metadata.ecfrLatestAmendment(versions.content());
            }
            if (!(amendment.value() instanceof KnownOrUnknown.Known<Instant> known)) {
                return failed(FailureClass.UPSTREAM_ERROR, "versions response states no amendment date", 200, 1);
            }
            if (last.isPresent() && last.get().sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> was
                    && !known.value().isAfter(was.value())) {
                StoredCheck stored = last.get();
                return SourceCheck.unchanged(source.sourceId(), request.key(), day, uri, stored.sha256(), null,
                        stored.etag(), stored.lastModified(), 0, registryHash, now(), amendment, startedAt, now());
            }
            uri = request.contentUri(LocalDate.ofInstant(known.value(), ZoneOffset.UTC));
            return fetchContent(amendment);
        }

        /** A conditional request (ING-16), then the hash decision (ING-12) and the two create-only writes (FR-03). */
        private SourceCheck fetchContent(SourcePublishedTime statedByVersions)
                throws FetchFailedException, ArtifactStoreException, IOException {
            String etag = last.map(StoredCheck::etag).orElse(null);
            String lastModified = last.map(StoredCheck::lastModified).orElse(null);
            try (FetchResult result = fetcher.fetch(FetchRequest.of(source, uri, etag, lastModified))) {
                stats = plus(stats, result.stats());
                contentAttempts = result.stats().attempts();
                RecordedInstant retrievedAt = now();
                if (result.notModified()) {
                    StoredCheck stored = last.orElse(null);
                    return SourceCheck.unchanged(source.sourceId(), request.key(), day, uri,
                            stored == null ? null : stored.sha256(), 304, result.etag(), result.lastModified(),
                            contentAttempts, registryHash, retrievedAt,
                            statedByVersions != null ? statedByVersions
                                    : stored == null ? SourcePublishedTime.unknown("not modified")
                                            : stored.sourceStatedAt(),
                            startedAt, now());
                }
                ContentHash sha256 = result.content().sha256();
                SourcePublishedTime stated = statedByVersions != null ? statedByVersions
                        : metadata.documentLastModified(result.content());
                if (last.isPresent() && last.get().sha256().equals(sha256)) {
                    return SourceCheck.unchanged(source.sourceId(), request.key(), day, uri, sha256, 200,
                            result.etag(), result.lastModified(), contentAttempts, registryHash, retrievedAt, stated,
                            startedAt, now());
                }
                ArtifactKey key = new ArtifactKey(source.authority(), source.sourceId(), sha256);
                store.putArtifact(key, result.content());
                store.putManifest(key, RetrievalManifest.of(source.sourceId(), request.key(), uri, result,
                        retrievedAt, stated, registryHash, FETCHER_VERSION));
                return SourceCheck.changedStored(source.sourceId(), request.key(), day, uri, sha256,
                        result.content().bytes(), 200, result.etag(), result.lastModified(), contentAttempts,
                        registryHash, retrievedAt, stated, startedAt, now());
            }
        }

        private SourceCheck failed(FailureClass failureClass, String detail, Integer httpStatus, int attempts) {
            SourceId id = source.sourceId();
            RecordedInstant at = now();
            return SourceCheck.failed(id, request.key(), day, uri, failureClass, detail, httpStatus, attempts,
                    registryHash, at, startedAt, at);
        }
    }

    private RecordedInstant now() {
        return RecordedInstant.now(clock);
    }

    private static FetchStats plus(FetchStats a, FetchStats b) {
        return new FetchStats(a.attempts() + b.attempts(), a.retries() + b.retries(),
                a.rateLimitedWaits() + b.rateLimitedWaits(), a.compressedBytes() + b.compressedBytes(),
                a.duration().plus(b.duration()));
    }
}
```

Notes for the implementer:
- `FetchFailedException.getMessage()` is already bounded to 500 characters and has no line breaks (Task 3), so it satisfies the `failure_detail` column check.
- `SourceCheck` requires `finishedAt >= startedAt`; every `now()` call reads the same clock after `startedAt`, so this holds.
- A failed versions request records the versions URI as `request_uri`; a failed content request records the dated content URI. The run log and the runbook rely on this.

`application/IngestionRun.java`:

```java
package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.IngestionTelemetry;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One run for one scheduled date: every enabled source with a due request, one source at a time, each under its
 * advisory lock (ING-04, ING-05). A source locked by another run is skipped and left to that run. A source whose
 * outcome could not be recorded marks the run as failed, and the remaining sources still run (DEC-ACK).
 */
@Implements({"ING-04", "ING-05", "REL-01", "ARCH-12", "DEC-ACK", "AC-01"})
public final class IngestionRun {
    private final SourceRegistry registry;
    private final CheckSource checkSource;
    private final SourceCheckRepository checks;
    private final SourceLock lock;
    private final IngestionTelemetry telemetry;

    public IngestionRun(SourceRegistry registry, CheckSource checkSource, SourceCheckRepository checks,
            SourceLock lock, IngestionTelemetry telemetry) {
        this.registry = registry;
        this.checkSource = checkSource;
        this.checks = checks;
        this.lock = lock;
        this.telemetry = telemetry;
    }

    public record Result(List<CheckReport> reports, List<String> unrecorded, List<SourceId> lockedElsewhere) {
        public Result {
            reports = List.copyOf(reports);
            unrecorded = List.copyOf(unrecorded);
            lockedElsewhere = List.copyOf(lockedElsewhere);
        }

        public boolean allRecorded() {
            return unrecorded.isEmpty();
        }
    }

    public Result run(LocalDate scheduledDate) {
        List<CheckReport> reports = new ArrayList<>();
        List<String> unrecorded = new ArrayList<>();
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
                        checkSource.check(source, request, scheduledDate).ifPresent(report -> {
                            reports.add(report);
                            telemetry.recorded(source, report);
                        });
                    }
                }
            } catch (RuntimeException e) {
                unrecorded.add(current);
            }
        }
        return new Result(reports, unrecorded, lockedElsewhere);
    }

    private List<SourceRequest> due(SourceDefinition source, LocalDate scheduledDate) {
        return source.requests().stream()
                .filter(request -> !checks.hasCheck(source.sourceId(), request.key(), scheduledDate)).toList();
    }
}
```

The run does not log; `IngestionRunner` (Task 10) logs each report and each `unrecorded` entry, because only the runtime module has the logging setup. When a request of a source cannot be recorded, the remaining requests of that source are not attempted in this run. The next Cloud Run retry picks them up, because they are still due.

- [ ] **Step 6: Run the core tests**

Run the Step 4 command.
Expected: PASS (CheckSourceTest 8, IngestionRunTest 3).

- [ ] **Step 7: Add the fixtures**

`platform/comply-adapters/src/test/resources/fixtures/README.md`:

```markdown
# Ingestion test fixtures

These are small synthetic documents shaped like the upstream responses: the eCFR versioner
`versions` JSON and `full` XML for 45 CFR part 164, and an OSCAL catalog. They are not excerpts:
no live authority was contacted to build them, and no test contacts one (TEST-16, PRE-06).
Only the fields the code reads are realistic: `meta.latest_amendment_date` in the versions
JSON, and `catalog.metadata.last-modified` in the OSCAL catalog. Everything else is filler.
```

`fixtures/ecfr/versions-title-45-part-164.json`:

```json
{
  "content_versions": [
    {"date": "2026-10-01", "amendment_date": "2026-10-01", "issue_date": "2026-10-01",
     "identifier": "164.312", "name": "§ 164.312 Technical safeguards.", "part": "164",
     "substantive": true, "removed": false, "subpart": "C", "title": "45", "type": "section"}
  ],
  "meta": {"title": "45", "result_count": 1, "issue_date": {"lte": "2026-11-20"},
           "latest_amendment_date": "2026-10-01", "latest_issue_date": "2026-10-01"}
}
```

`fixtures/ecfr/full-title-45-part-164.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<DIV5 N="164" TYPE="PART">
  <HEAD>PART 164—SECURITY AND PRIVACY</HEAD>
  <DIV8 N="§ 164.312" TYPE="SECTION">
    <HEAD>§ 164.312 Technical safeguards.</HEAD>
    <P>(a)(1) Standard: Access control. Synthetic fixture text.</P>
  </DIV8>
</DIV5>
```

`fixtures/oscal/nist-sp-800-53-r5-catalog-excerpt.json`:

```json
{
  "catalog": {
    "uuid": "00000000-0000-4000-8000-000000000000",
    "metadata": {
      "title": "Synthetic NIST SP 800-53 Rev 5 catalog fixture",
      "last-modified": "2026-08-15T00:00:00.000000-04:00",
      "version": "5.2.0",
      "oscal-version": "1.1.3"
    },
    "groups": [
      {"id": "ac", "class": "family", "title": "Access Control",
       "controls": [{"id": "ac-1", "class": "SP800-53", "title": "Policy and Procedures"}]}
    ]
  }
}
```

- [ ] **Step 8: Write the failing `JacksonSourceMetadataReaderTest`**

```java
package io.github.mjh5153.comply.adapters.metadata;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.TempFileStagedContent;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"FR-02", "DEC-TIME"})
class JacksonSourceMetadataReaderTest {
    final JacksonSourceMetadataReader reader = new JacksonSourceMetadataReader();

    @TempDir
    Path dir;

    StagedContent fixture(String path, String contentType) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/" + path)) {
            return TempFileStagedContent.stage(dir, in, contentType, null);
        }
    }

    StagedContent text(String body) throws IOException {
        return TempFileStagedContent.stage(dir, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
                "text/plain", null);
    }

    @Test
    @Tag("FR-02")
    void FR02_theEcfrVersionsResponseGivesTheLatestAmendmentDateAsUtcMidnight() throws IOException {
        try (StagedContent versions = fixture("ecfr/versions-title-45-part-164.json", "application/json")) {
            assertThat(reader.ecfrLatestAmendment(versions))
                    .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z")));
        }
        try (StagedContent noMeta = text("{\"content_versions\":[]}")) {
            assertThat(reader.ecfrLatestAmendment(noMeta).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
        try (StagedContent badDate = text("{\"meta\":{\"latest_amendment_date\":\"yesterday\"}}")) {
            assertThat(reader.ecfrLatestAmendment(badDate).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_theOscalLastModifiedIsTheStatedTimeAndAnythingElseIsUnknownNotNow() throws IOException {
        try (StagedContent catalog = fixture("oscal/nist-sp-800-53-r5-catalog-excerpt.json", "text/plain")) {
            assertThat(reader.documentLastModified(catalog))
                    .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-08-15T04:00:00Z")));
        }
        try (StagedContent xml = fixture("ecfr/full-title-45-part-164.xml", "application/xml")) {
            assertThat(reader.documentLastModified(xml).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
        try (StagedContent noField = text("{\"catalog\":{\"metadata\":{\"title\":\"x\"},\"groups\":[]}}")) {
            assertThat(reader.documentLastModified(noField).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
        try (StagedContent late = text("{\"catalog\":{\"groups\":[{\"metadata\":{\"last-modified\":"
                + "\"2020-01-01T00:00:00Z\"}}],\"metadata\":{\"last-modified\":\"2026-01-01T00:00:00Z\"}}}")) {
            assertThat(reader.documentLastModified(late)).as("only the model's own metadata counts")
                    .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-01-01T00:00:00Z")));
        }
    }
}
```

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest='JacksonSourceMetadataReaderTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class JacksonSourceMetadataReader`.

- [ ] **Step 9: Implement `JacksonSourceMetadataReader`**

```java
package io.github.mjh5153.comply.adapters.metadata;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/**
 * Stated times from the documents themselves (DEC-TIME). The eCFR versions response is small and read as a tree.
 * An OSCAL catalog is large, so it is streamed and reading stops at the model's top-level metadata, which OSCAL places
 * first. Content that is not JSON, or has no usable date, gives unknown.
 */
@Implements({"DEC-TIME", "FR-02"})
public final class JacksonSourceMetadataReader implements SourceMetadataReader {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonFactory factory = mapper.getFactory();

    @Override
    public SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException {
        JsonNode root;
        try (InputStream in = versionsJson.open()) {
            root = mapper.readTree(in);
        } catch (JsonProcessingException e) {
            return SourcePublishedTime.unknown("versions response is not JSON");
        }
        JsonNode date = root == null ? null : root.path("meta").path("latest_amendment_date");
        if (date == null || !date.isTextual()) {
            return SourcePublishedTime.unknown("versions response states no latest_amendment_date");
        }
        try {
            return SourcePublishedTime.known(LocalDate.parse(date.asText()).atStartOfDay().toInstant(ZoneOffset.UTC));
        } catch (DateTimeParseException e) {
            return SourcePublishedTime.unknown("latest_amendment_date is not an ISO date");
        }
    }

    @Override
    public SourcePublishedTime documentLastModified(StagedContent document) throws IOException {
        try (InputStream in = document.open(); JsonParser parser = factory.createParser(in)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return SourcePublishedTime.unknown("document is not a JSON object");
            }
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                if (parser.nextToken() != JsonToken.START_OBJECT) {
                    parser.skipChildren();
                    continue;
                }
                return modelLastModified(parser);
            }
            return SourcePublishedTime.unknown("document has no model object");
        } catch (JsonProcessingException e) {
            return SourcePublishedTime.unknown("document is not JSON");
        }
    }

    /** Positioned on the model's START_OBJECT; looks only at its direct {@code metadata} member. */
    private static SourcePublishedTime modelLastModified(JsonParser parser) throws IOException {
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            String name = parser.currentName();
            JsonToken value = parser.nextToken();
            if ("metadata".equals(name) && value == JsonToken.START_OBJECT) {
                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                    String field = parser.currentName();
                    JsonToken fieldValue = parser.nextToken();
                    if ("last-modified".equals(field) && fieldValue == JsonToken.VALUE_STRING) {
                        try {
                            return SourcePublishedTime.known(OffsetDateTime.parse(parser.getText()).toInstant());
                        } catch (DateTimeParseException e) {
                            return SourcePublishedTime.unknown("last-modified is not an RFC 3339 date-time");
                        }
                    }
                    parser.skipChildren();
                }
                return SourcePublishedTime.unknown("metadata has no last-modified");
            }
            parser.skipChildren();
        }
        return SourcePublishedTime.unknown("document has no metadata");
    }
}
```

`jackson-databind` comes with `jackson-dataformat-yaml` (Task 1). If `mvn dependency:analyze` flags it as used but undeclared, declare `com.fasterxml.jackson.core:jackson-databind` in `platform/comply-adapters/pom.xml` without a version (Boot manages it).

- [ ] **Step 10: Run the adapters test**

Run the Step 8 command.
Expected: PASS (2 tests).

- [ ] **Step 11: Commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/ingestion/application platform/comply-core/src/test/java/io/github/mjh5153/comply/ingestion/application platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/metadata platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/metadata platform/comply-adapters/src/test/resources/fixtures
git commit -m "Add the per-request check flow, the run loop and the source metadata reader"
```

---

---

### Task 10: Wire the ingestion job, its metrics and the job-level checks

**Files:**
- Modify: `platform/comply-ingestion/pom.xml` (add `micrometer-core`; test scope `wiremock-standalone` and `okhttp-tls`, because the adapters test-jar does not bring its dependencies along)
- Modify: `platform/comply-ingestion/src/main/resources/application.yaml` (bucket property)
- Create (`platform/comply-ingestion/src/main/java/io/github/mjh5153/comply/runtime/ingestion/`): `IngestionConfiguration.java`, `MicrometerIngestionTelemetry.java`
- Modify (same package): `IngestionRunner.java` (rewritten), `ComplyIngestionApplication.java` (an `execute` overload that takes extra configuration sources)
- Create (`platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/`): `IngestionFixture.java`, `IngestionTestBeans.java`, `FailingSourceChecks.java`, `UpstreamStubs.java`
- Modify: `platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/IngestionJobIT.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/testing/TlsUpstreams.java` (explicit SLF4J notifier)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java` (SEC-09, NG-02 rule)
- Create: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/LiveHostIsolationTest.java`

**Interfaces:**
- Consumes: `SourceRegistryLoader.fromClasspath()`, `SourceRegistryLoader.fromYaml(Map<String, String>)`, `SourceRegistry.hash()` (Task 1); `RetryPolicy.standard(Random)` (Task 2); `FetcherNetwork.system()`, `FetcherNetwork`, `Sleeper`, `HostRateLimiter(Clock, Sleeper)`, `FetchLimits.production()`, `FetchStats`, `TlsUpstreams` (`start()`, `wireMock()`, `network()`, `lookups()`, `connections()`, `reset()`, `close()`, `TEST_ADDRESS`), `MutableClock` (Tasks 3 to 5); `SecureFetcher(FetcherNetwork, FetchLimits, RetryPolicy, HostRateLimiter, Sleeper, Clock, String userAgent, Path tempDir)` (Task 5); `CheckOutcome` (Task 2); `SourceCheck`, `CheckReport`, `RawArtifactStore`, `InMemoryRawArtifactStore` (`failManifestWrites(boolean)`, `objectNames()`) (Task 6); `GcsRawArtifactStore(Storage, String bucket)` (Task 7); `SourceCheckRepository`, `SourceLock`, `JdbcSourceCheckRepository(DataSource)`, `JdbcSourceLock(DataSource)` (Task 8); `CheckSource`, `IngestionRun`, `IngestionRun.Result`, `IngestionTelemetry`, `SourceMetadataReader`, `JacksonSourceMetadataReader()` (Task 9).
- Produces:
  - `ComplyIngestionApplication.execute(List<Class<?>> extraSources, String... args)` (package-private), next to the existing `execute(String... args)`.
  - `IngestionConfiguration`: the beans `Clock`, `Sleeper`, `FetcherNetwork`, `SourceRegistry`, `SourceFetcher`, `Storage` (lazy), `RawArtifactStore` (lazy), `SourceCheckRepository`, `SourceLock`, `SourceMetadataReader`, `MeterRegistry`, `IngestionTelemetry`, `CheckSource`, `IngestionRun`; `static String userAgent(String version)`.
  - Property `comply.ingestion.raw-bucket`, from the environment variable `COMPLY_RAW_BUCKET` (Task 11 sets it on the Cloud Run job).
  - Log events (JSON, one line each): `source_check_recorded` (INFO, or WARN when FAILED), `source_check_unrecorded` (ERROR), `source_locked_elsewhere` (INFO), `ingestion_run_completed` (INFO, exit 0), `ingestion_run_incomplete` (ERROR, exit 1). Task 11's log-based alerts match on these names.
  - Meters: `comply.source.checks`, `comply.source.last.success.timestamp`, `comply.fetch.bytes`, `comply.fetch.duration`, `comply.fetch.retries`, `comply.fetch.rate.limited`, each tagged `source_id`.

Why the job test needs no live host and no Google credentials: the test passes `IngestionTestBeans` as an extra configuration source. Its `@Primary` beans replace the network (TlsUpstreams: every registry host resolves to the documentation address `203.0.113.10` and every connection is routed to a local WireMock with a test CA), the clock, the sleeper, the registry and the raw store. The production `Storage` and `RawArtifactStore` beans are `@Lazy`, so with a primary store present they are never created, and no Google client or Application Default Credentials lookup happens. `IngestionTestBeans` is a plain class, not `@Configuration`, so the application's component scan (which covers the test package too) never picks it up on its own.

Why every test gets its own source ids: all tests share one Postgres container, and `comply.source_check` is append-only. `IngestionFixture` loads the two production YAML files and renames `sourceId: X` to `X-<8 hex>`, so each test sees an empty history and its own advisory locks.

- [ ] **Step 1: Add the dependencies, the bucket property and the explicit WireMock notifier**

In `platform/comply-ingestion/pom.xml`, add after the `comply-adapters` dependency:

```xml
        <dependency>
            <!-- OBS-04..06: in-process meters; the version comes from the Spring Boot BOM. -->
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-core</artifactId>
        </dependency>
```

and after the `comply-adapters` test-jar dependency:

```xml
        <dependency>
            <!-- The adapters test-jar (TlsUpstreams) needs these at test time; test-jar dependencies are not transitive. -->
            <groupId>org.wiremock</groupId>
            <artifactId>wiremock-standalone</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>com.squareup.okhttp3</groupId>
            <artifactId>okhttp-tls</artifactId>
            <scope>test</scope>
        </dependency>
```

Both versions are managed in `platform/pom.xml` since Task 1.

In `platform/comply-ingestion/src/main/resources/application.yaml`, change the first line to `# implements: TF-06, TF-08, FR-03` and append:

```yaml
comply:
  ingestion:
    # FR-03: the raw artifact bucket (Task 11 module gcs-raw). Required in production; tests replace the store bean.
    raw-bucket: ${COMPLY_RAW_BUCKET}
```

In `TlsUpstreams.start()`, add `.notifier(new Slf4jNotifier(false))` after `.gzipDisabled(true)` and import `com.github.tomakehurst.wiremock.common.Slf4jNotifier`. WireMock then logs only through SLF4J, so in the job test its lines go through the JSON appender and the TF-11 check (every stdout line is JSON) still holds.

- [ ] **Step 2: Write the test support classes**

`IngestionFixture.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.adapters.fetch.MutableClock;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.adapters.store.testing.InMemoryRawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;

/**
 * Everything one job test controls: a hand-moved clock, a sleeper that moves it instead of sleeping, an in-memory
 * raw store, record failures to inject, and the production registry under ids unique to this test.
 */
final class IngestionFixture {
    static final String NIST = "nist-sp-800-53-r5-oscal";
    static final String ECFR = "ecfr-title45-hipaa";
    static final Instant START = Instant.parse("2026-11-20T06:00:00Z");

    final TlsUpstreams upstreams;
    final MutableClock clock = new MutableClock(START);
    final List<Duration> sleeps = Collections.synchronizedList(new ArrayList<>());
    final InMemoryRawArtifactStore store = new InMemoryRawArtifactStore();
    final Set<SourceId> failRecordsFor = ConcurrentHashMap.newKeySet();
    final SourceRegistry registry;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    IngestionFixture(TlsUpstreams upstreams) {
        this.upstreams = upstreams;
        Map<String, String> files = new LinkedHashMap<>();
        for (String id : List.of(NIST, ECFR)) {
            String yaml = classpath("sources/" + id + ".yaml");
            String renamed = yaml.replace("\nsourceId: " + id + "\n", "\nsourceId: " + id + "-" + suffix + "\n");
            if (renamed.equals(yaml)) {
                throw new IllegalStateException("sources/" + id + ".yaml has no 'sourceId: " + id + "' line");
            }
            files.put(id + "-" + suffix + ".yaml", renamed);
        }
        this.registry = SourceRegistryLoader.fromYaml(files);
    }

    Sleeper sleeper() {
        return duration -> {
            sleeps.add(duration);
            clock.advance(duration);
        };
    }

    SourceId nist() {
        return new SourceId(NIST + "-" + suffix);
    }

    SourceId ecfr() {
        return new SourceId(ECFR + "-" + suffix);
    }

    LocalDate day() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    void nextDay() {
        clock.advance(Duration.ofDays(1));
    }

    private static String classpath(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
```

`FailingSourceChecks.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;

/** The real repository, except that recording fails for the listed sources, as a lost database connection would. */
final class FailingSourceChecks implements SourceCheckRepository {
    private final SourceCheckRepository delegate;
    private final Set<SourceId> failRecordsFor;

    FailingSourceChecks(SourceCheckRepository delegate, Set<SourceId> failRecordsFor) {
        this.delegate = delegate;
        this.failRecordsFor = failRecordsFor;
    }

    @Override
    public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
        return delegate.hasCheck(sourceId, requestKey, scheduledDate);
    }

    @Override
    public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
        return delegate.lastStored(sourceId, requestKey);
    }

    @Override
    public boolean record(SourceCheck check) {
        if (failRecordsFor.contains(check.sourceId())) {
            throw new DataAccessResourceFailureException("injected record failure for " + check.sourceId().value());
        }
        return delegate.record(check);
    }

    @Override
    public CheckHistory history(SourceId sourceId, String requestKey) {
        return delegate.history(sourceId, requestKey);
    }
}
```

`IngestionTestBeans.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.time.Clock;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Extra configuration source for job tests (TEST-16, PRE-06): no live host, no Google client, no real sleeping.
 * Deliberately not {@code @Configuration}: the application's component scan covers this package, and only tests
 * that pass this class explicitly may get these beans. LiveHostIsolationTest enforces that every job test does.
 */
@Implements({"TEST-16", "PRE-06"})
final class IngestionTestBeans {
    private static volatile IngestionFixture fixture;

    static void use(IngestionFixture current) {
        fixture = current;
    }

    private static IngestionFixture fixture() {
        return Objects.requireNonNull(fixture, "call IngestionTestBeans.use(fixture) before starting the job");
    }

    @Bean
    @Primary
    FetcherNetwork testFetcherNetwork() {
        return fixture().upstreams.network();
    }

    @Bean
    @Primary
    Clock testClock() {
        return fixture().clock;
    }

    @Bean
    @Primary
    Sleeper testSleeper() {
        return fixture().sleeper();
    }

    @Bean
    @Primary
    SourceRegistry testSourceRegistry() {
        return fixture().registry;
    }

    @Bean
    @Primary
    RawArtifactStore testRawArtifactStore() {
        return fixture().store;
    }

    @Bean
    @Primary
    SourceCheckRepository testSourceChecks(DataSource dataSource) {
        return new FailingSourceChecks(new JdbcSourceCheckRepository(dataSource), fixture().failRecordsFor);
    }
}
```

`UpstreamStubs.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;

/**
 * Synthetic upstream answers at the registry's real paths (the hosts are routed to WireMock by TlsUpstreams). The
 * three eCFR parts get different XML bodies: identical bytes would share one artifact key, which is correct
 * behavior but would hide a per-part bug in these tests.
 */
final class UpstreamStubs {
    static final String NIST_PATH =
            "/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json";
    static final String VERSIONS_PATH = "/api/versioner/v1/versions/title-45.json";
    static final String CONTENT_PATH = "/api/versioner/v1/full/2026-10-01/title-45.xml";
    static final List<String> PARTS = List.of("160", "162", "164");
    static final String NIST_ETAG = "\"n1\"";

    private static final String OSCAL = """
            {"catalog": {"uuid": "00000000-0000-4000-8000-000000000000",
              "metadata": {"title": "Synthetic catalog", "last-modified": "2026-08-15T00:00:00.000000-04:00",
                           "version": "5.2.0", "oscal-version": "1.1.3"},
              "groups": []}}
            """;

    private UpstreamStubs() {
    }

    static void stubAll(WireMockServer wireMock) {
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(5)
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withHeader("ETag", NIST_ETAG).withBody(OSCAL)));
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(2).withHeader("If-None-Match", equalTo(NIST_ETAG))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", NIST_ETAG)));
        for (String part : PARTS) {
            wireMock.stubFor(get(urlPathEqualTo(VERSIONS_PATH)).withQueryParam("part", equalTo(part))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                            .withBody("{\"content_versions\": [], \"meta\": {\"title\": \"45\","
                                    + " \"latest_amendment_date\": \"2026-10-01\"}}")));
            wireMock.stubFor(get(urlPathEqualTo(CONTENT_PATH)).withQueryParam("part", equalTo(part))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/xml")
                            .withBody("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<DIV5 N=\"" + part
                                    + "\" TYPE=\"PART\"><HEAD>PART " + part + " synthetic fixture</HEAD></DIV5>\n")));
        }
    }

    /** NIST answers 503 to everything, ahead of the normal stubs. */
    static void nistUnavailable(WireMockServer wireMock) {
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(1).willReturn(aResponse().withStatus(503)));
    }

    static int contentRequests(WireMockServer wireMock) {
        return wireMock.countRequestsMatching(
                getRequestedFor(urlPathMatching("/api/versioner/v1/full/.*")).build()).getCount();
    }
}
```

- [ ] **Step 3: Rewrite `IngestionJobIT` with the job-level tests**

Replace the whole file:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(OutputCaptureExtension.class)
class IngestionJobIT {

    static final ObjectMapper JSON = new ObjectMapper();
    static TlsUpstreams upstreams;
    IngestionFixture fixture;
    Login ingestion;

    @BeforeAll
    static void startUpstreams() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stopUpstreams() {
        upstreams.close();
    }

    @BeforeEach
    void freshFixture() {
        upstreams.reset();
        UpstreamStubs.stubAll(upstreams.wireMock());
        fixture = new IngestionFixture(upstreams);
        IngestionTestBeans.use(fixture);
        ingestion = PostgresTestDatabase.get().loginAs("ingestion_rw");
    }

    /** Every path under the module directory (recursively), except build output under target/. */
    static List<Path> workingDirectory() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path target = root.resolve("target");
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(path -> !path.startsWith(target)).sorted().toList();
        }
    }

    /**
     * The job as Cloud Run starts it: connection settings arrive as configuration, here as the ingestion_rw login.
     * IngestionTestBeans keeps it off live hosts and off Google Cloud (TEST-16, PRE-06).
     */
    static SpringApplicationBuilder job(Login login) {
        return new SpringApplicationBuilder(ComplyIngestionApplication.class, IngestionTestBeans.class)
                .properties("COMPLY_DB_URL=" + login.url(), "COMPLY_DB_USER=" + login.username(),
                        "COMPLY_DB_PASSWORD=" + login.password());
    }

    /** Runs the job to the end and returns its exit status. */
    int runJob(String... args) {
        return SpringApplication.exit(job(ingestion).run(args));
    }

    List<Map<String, Object>> rows(SourceId source) {
        return JdbcClient.create(ingestion.dataSource())
                .sql("select request_key, scheduled_date, outcome, failure_class, attempts, http_status"
                        + " from comply.source_check where source_id = ? order by scheduled_date, request_key")
                .param(source.value()).query().listOfRows();
    }

    static List<JsonNode> events(CapturedOutput output, int from, String event) throws Exception {
        List<JsonNode> found = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                JsonNode json = JSON.readTree(line);
                if (event.equals(json.path("event").asText())) {
                    found.add(json);
                }
            }
        }
        return found;
    }

    @Test
    @Tag("TF-06")
    @Tag("TF-11")
    @Tag("OBS-01")
    void TF06_TF11_OBS01_ingestionJobRunsToCompletionWithJsonStdoutLogsAndNoLocalState(CapturedOutput output)
            throws Exception {
        List<Path> before = workingDirectory();
        int from = output.getOut().length();
        int errFrom = output.getErr().length();

        ConfigurableApplicationContext context = job(ingestion).run();
        int exitCode = SpringApplication.exit(context);

        assertThat(exitCode).isZero();
        assertThat(context).isNotInstanceOf(WebServerApplicationContext.class);
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        assertThat(lines).isNotEmpty()
                .allSatisfy(line -> assertThat(line.has("@timestamp") && line.has("level")).isTrue())
                .anySatisfy(line -> assertThat(line.path("event").asText()).isEqualTo("ingestion_run_completed"));
        assertThat(output.getErr().substring(errFrom)).isBlank();
        assertThat(workingDirectory()).as("job must not write local files").isEqualTo(before);
    }

    /**
     * A job whose backing service is unreachable or rejects its credentials must fail, never exit 0 or fall back to
     * local state: the only durable state is the database (TF-06). execute(...) is the body of main(...) minus
     * System.exit, so the exit status Cloud Run would see is asserted without terminating the test JVM.
     */
    @Test
    @Tag("TF-06")
    void TF06_aJobThatCannotReachItsDatabaseExitsNonZeroInsteadOfCompleting(CapturedOutput output) throws Exception {
        Login good = ingestion;
        List<Path> before = workingDirectory();
        int success = ComplyIngestionApplication.execute(List.of(IngestionTestBeans.class),
                "--COMPLY_DB_URL=" + good.url(), "--COMPLY_DB_USER=" + good.username(),
                "--COMPLY_DB_PASSWORD=" + good.password());
        int badCredentials = ComplyIngestionApplication.execute(List.of(IngestionTestBeans.class),
                "--COMPLY_DB_URL=" + good.url(), "--COMPLY_DB_USER=" + good.username(),
                "--COMPLY_DB_PASSWORD=wrong-" + good.password());
        int unreachable = ComplyIngestionApplication.execute(List.of(IngestionTestBeans.class),
                "--COMPLY_DB_URL=jdbc:postgresql://127.0.0.1:1/none", "--COMPLY_DB_USER=" + good.username(),
                "--COMPLY_DB_PASSWORD=" + good.password());

        assertThat(success).as("control: the same entry point succeeds with valid credentials").isZero();
        assertThat(badCredentials).isNotZero();
        assertThat(unreachable).isNotZero();
        // Exactly one completion event: the two failed runs never reported completion.
        assertThat(output.getOut().split("ingestion_run_completed", -1).length - 1).isEqualTo(1);
        assertThat(workingDirectory()).isEqualTo(before);
    }

    @Test
    @Tag("SEC-03")
    void SEC03_theIngestionSessionIsNeitherSuperuserNorBypassRlsAndIsAnIngestionRwMember() {
        try (ConfigurableApplicationContext context = job(ingestion).run()) {
            JdbcClient jdbc = JdbcClient.create(context.getBean(DataSource.class));

            Map<String, Object> role = jdbc.sql("select rolsuper, rolbypassrls,"
                    + " pg_has_role(current_user, 'ingestion_rw', 'member') as ingestion_rw"
                    + " from pg_roles where rolname = current_user").query().singleRow();

            assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false)
                    .containsEntry("ingestion_rw", true);
        }
    }

    @Test
    @Tag("TF-08")
    void TF08_theIngestionConnectionPoolIsBoundedAtTwoOnTheLiveDataSource() throws Exception {
        try (ConfigurableApplicationContext context = job(ingestion).run()) {
            HikariDataSource hikari = context.getBean(DataSource.class).unwrap(HikariDataSource.class);

            assertThat(context.getEnvironment().getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class))
                    .isEqualTo(2);
            assertThat(hikari.getMaximumPoolSize()).isEqualTo(2);
            assertThat(hikari.getConnectionTimeout()).isEqualTo(3000);
        }
    }

    /** REL-08: a manifest that could not be written leaves a FAILED row, and the next run completes the pair. */
    @Test
    @Tag("REL-08")
    void REL08_aFailedManifestWriteIsRecordedAsFailedAndTheNextRunStoresTheManifest() {
        fixture.store.failManifestWrites(true);
        assertThat(runJob()).as("FAILED rows are recorded outcomes, so the run itself succeeds (DEC-ACK)").isZero();
        assertThat(rows(fixture.ecfr())).hasSize(3).allSatisfy(row -> assertThat(row)
                .containsEntry("outcome", "FAILED").containsEntry("failure_class", "STORAGE_ERROR"));
        assertThat(rows(fixture.nist())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "FAILED").containsEntry("failure_class", "STORAGE_ERROR"));
        assertThat(fixture.store.objectNames()).noneMatch(name -> name.endsWith("manifest.json"));

        fixture.store.failManifestWrites(false);
        fixture.nextDay();
        assertThat(runJob()).isZero();

        assertThat(rows(fixture.ecfr()).subList(3, 6))
                .allSatisfy(row -> assertThat(row).containsEntry("outcome", "CHANGED_STORED"));
        assertThat(rows(fixture.nist()).get(1)).containsEntry("outcome", "CHANGED_STORED");
        assertThat(fixture.store.objectNames().stream().filter(name -> name.endsWith("manifest.json"))).hasSize(4);
        assertThat(fixture.store.objectNames().stream().filter(name -> name.endsWith("/artifact"))).hasSize(4);
    }

    /** FR-02: an unchanged eCFR amendment date means the full XML is not downloaded again. */
    @Test
    @Tag("FR-02")
    void FR02_anUnchangedAmendmentDateSkipsTheEcfrContentDownload() {
        assertThat(runJob()).isZero();
        assertThat(UpstreamStubs.contentRequests(upstreams.wireMock())).isEqualTo(3);

        fixture.nextDay();
        assertThat(runJob()).isZero();

        assertThat(UpstreamStubs.contentRequests(upstreams.wireMock())).as("no second download").isEqualTo(3);
        assertThat(rows(fixture.ecfr()).subList(3, 6)).allSatisfy(row -> assertThat(row)
                .containsEntry("outcome", "UNCHANGED").containsEntry("attempts", 0));
    }

    /** ING-04: one row per request per scheduled date; a same-day rerun asks nothing; the next date checks again. */
    @Test
    @Tag("ING-04")
    void ING04_eachRequestIsCheckedOncePerScheduledDate() {
        assertThat(runJob()).isZero();
        int requestsAfterFirstRun = upstreams.wireMock().getAllServeEvents().size();
        assertThat(rows(fixture.ecfr())).hasSize(3);
        assertThat(rows(fixture.nist())).hasSize(1);

        assertThat(runJob()).isZero();
        assertThat(upstreams.wireMock().getAllServeEvents()).as("same-day rerun").hasSize(requestsAfterFirstRun);
        assertThat(rows(fixture.ecfr()).size() + rows(fixture.nist()).size()).isEqualTo(4);

        fixture.nextDay();
        assertThat(runJob()).isZero();
        assertThat(rows(fixture.ecfr()).size() + rows(fixture.nist()).size()).isEqualTo(8);
        assertThat(rows(fixture.nist()).get(1).get("scheduled_date").toString())
                .isEqualTo(fixture.day().toString());
    }

    /**
     * REL-01, ARCH-12: retries and overlapping executions converge on one row per request. Two jobs started together
     * share the database; the advisory lock and the unique key leave exactly one recorded outcome per request, and
     * neither job reports a failure for what the other one did.
     */
    @Test
    @Tag("REL-01")
    @Tag("ARCH-12")
    void REL01_ARCH12_retriedAndOverlappingRunsConvergeOnOneRowPerRequest() throws Exception {
        fixture.failRecordsFor.add(fixture.nist());
        assertThat(runJob()).as("an unrecorded outcome fails the run, so Cloud Run retries it").isEqualTo(1);
        fixture.failRecordsFor.clear();
        assertThat(runJob()).as("the retry").isZero();
        assertThat(rows(fixture.nist())).hasSize(1);
        assertThat(rows(fixture.ecfr())).hasSize(3);

        fixture.nextDay();
        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(this::runJob);
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(this::runJob);

        assertThat(first.get()).isZero();
        assertThat(second.get()).isZero();
        assertThat(rows(fixture.nist())).hasSize(2);
        assertThat(rows(fixture.ecfr())).hasSize(6);
    }

    /**
     * DEC-ACK: FAILED is a recorded outcome, but an outcome that could not be recorded at all fails the run (exit 1),
     * names the check, and leaves the other sources recorded. The rerun completes.
     */
    @Test
    @Tag("DEC-ACK")
    void DECACK_anUnrecordedOutcomeFailsTheRunAndTheRerunCompletesIt(CapturedOutput output) throws Exception {
        fixture.failRecordsFor.add(fixture.ecfr());
        int from = output.getOut().length();

        assertThat(runJob()).isEqualTo(1);

        assertThat(events(output, from, "ingestion_run_incomplete")).hasSize(1);
        assertThat(events(output, from, "ingestion_run_completed")).isEmpty();
        assertThat(events(output, from, "source_check_unrecorded")).singleElement().satisfies(event -> assertThat(
                event.path("check").asText()).isEqualTo(fixture.ecfr().value() + "/part-160"));
        assertThat(rows(fixture.nist())).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("outcome", "CHANGED_STORED"));
        assertThat(rows(fixture.ecfr())).isEmpty();

        fixture.failRecordsFor.clear();
        int rerun = output.getOut().length();
        assertThat(runJob()).isZero();
        assertThat(events(output, rerun, "ingestion_run_completed")).hasSize(1);
        assertThat(rows(fixture.ecfr())).hasSize(3);
        assertThat(rows(fixture.nist())).hasSize(1);
    }

    /**
     * AC-01: a run fetches only what the registry names, from the registry hosts, at the registry rate, with the
     * project User-Agent and conditional requests, and is idempotent for its date. Arguments cannot add a URL.
     */
    @Test
    @Tag("AC-01")
    void AC01_aRunFetchesOnlyRegistryRequestsPolitelyAndIdempotently() {
        assertThat(runJob("--url=https://example.org/")).isZero();

        assertThat(upstreams.lookups()).isNotEmpty().allSatisfy(host -> assertThat(host)
                .isIn("raw.githubusercontent.com", "www.ecfr.gov"));
        assertThat(upstreams.connections()).isNotEmpty().allSatisfy((InetSocketAddress address) -> {
            assertThat(address.getAddress().getHostAddress()).isEqualTo(TlsUpstreams.TEST_ADDRESS);
            assertThat(address.getPort()).isEqualTo(443);
        });
        List<LoggedRequest> requests = upstreams.wireMock().getAllServeEvents().stream()
                .map(event -> event.getRequest()).toList();
        assertThat(requests).hasSize(7).allSatisfy(request -> {
            assertThat(request.getUrl()).matches(url -> url.startsWith("/usnistgov/oscal-content/v1.6.0/")
                    || url.startsWith("/api/versioner/v1/"), "on the registry allow list");
            assertThat(request.getHeader("User-Agent")).startsWith("ComplyIngestion/")
                    .endsWith("(+https://github.com/mjh5153/comply-api-blueprint)");
        });
        assertThat(fixture.sleeps).as("six eCFR requests at 6 per minute: five waits of 10 s")
                .containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(10),
                        Duration.ofSeconds(10), Duration.ofSeconds(10));

        assertThat(runJob()).isZero();
        assertThat(upstreams.wireMock().getAllServeEvents()).as("same-day rerun is a no-op").hasSize(7);

        fixture.nextDay();
        assertThat(runJob()).isZero();
        assertThat(upstreams.wireMock().getAllServeEvents().stream().map(event -> event.getRequest())
                .filter(request -> request.getUrl().startsWith(UpstreamStubs.NIST_PATH))
                .map(request -> request.getHeader("If-None-Match")))
                .as("day 1 unconditional, day 2 conditional").containsExactlyInAnyOrder(null, UpstreamStubs.NIST_ETAG);
        assertThat(rows(fixture.nist()).get(1)).containsEntry("outcome", "UNCHANGED").containsEntry("http_status", 304);
    }

    /**
     * OBS-04, OBS-05, OBS-06: per-source check counts by outcome, a last-success gauge only for sources that
     * succeeded, fetch bytes, duration, retries and rate-limited waits; the log carries failures and staleness.
     */
    @Test
    @Tag("OBS-04")
    @Tag("OBS-05")
    @Tag("OBS-06")
    void OBS04_OBS05_OBS06_checksAndFetchesAreMeasuredPerSource(CapturedOutput output) throws Exception {
        UpstreamStubs.nistUnavailable(upstreams.wireMock());
        int from = output.getOut().length();

        ConfigurableApplicationContext context = job(ingestion).run();
        MeterRegistry meters = context.getBean(MeterRegistry.class);
        String nist = fixture.nist().value();
        String ecfr = fixture.ecfr().value();

        assertThat(meters.get("comply.source.checks").tags("source_id", nist, "outcome", "failed").counter().count())
                .isEqualTo(1.0);
        assertThat(meters.get("comply.fetch.retries").tag("source_id", nist).counter().count()).isEqualTo(2.0);
        assertThat(meters.find("comply.source.last.success.timestamp").tag("source_id", nist).gauge()).isNull();
        assertThat(meters.get("comply.source.checks").tags("source_id", ecfr, "outcome", "changed_stored")
                .counter().count()).isEqualTo(3.0);
        assertThat(meters.get("comply.source.last.success.timestamp").tag("source_id", ecfr).gauge().value())
                .isGreaterThanOrEqualTo(IngestionFixture.START.getEpochSecond());
        assertThat(meters.get("comply.fetch.bytes").tag("source_id", ecfr).counter().count()).isPositive();
        assertThat(meters.get("comply.fetch.duration").tag("source_id", ecfr).timer().count()).isEqualTo(3);
        assertThat(meters.get("comply.fetch.rate.limited").tag("source_id", ecfr).counter().count()).isEqualTo(5.0);
        assertThat(SpringApplication.exit(context)).as("FAILED is a recorded outcome").isZero();

        assertThat(events(output, from, "source_check_recorded"))
                .filteredOn(event -> event.path("source_id").asText().equals(nist)).singleElement()
                .satisfies(event -> {
                    assertThat(event.path("level").asText()).isEqualTo("WARN");
                    assertThat(event.path("outcome").asText()).isEqualTo("FAILED");
                    assertThat(event.path("failure_class").asText()).isEqualTo("TRANSIENT");
                    assertThat(event.path("http_status").asInt()).isEqualTo(503);
                    assertThat(event.path("consecutive_failures").asInt()).isEqualTo(1);
                    assertThat(event.path("stale").asBoolean()).isTrue();
                });
    }
}
```

The test count goes from 4 to 11. `runJob(args)` passes its arguments to `SpringApplication.run`, the way Cloud Run would pass container arguments.

- [ ] **Step 4: Run the job test to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -am verify -Dit.test=IngestionJobIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL at compile time: `ComplyIngestionApplication.execute(List, String...)` does not exist. If you stub that overload first, the new tests fail on the missing beans (`MeterRegistry`) and on the Phase 1 runner, which records no rows.

- [ ] **Step 5: Write the runtime classes**

`MicrometerIngestionTelemetry.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.IngestionTelemetry;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-source meters for each recorded check (OBS-04, OBS-05, OBS-06). Every meter carries {@code source_id}.
 * In Prometheus naming they are:
 * <ul>
 * <li>{@code comply_source_checks_total{outcome}}: one per recorded check, outcome in lower case;</li>
 * <li>{@code comply_source_last_success_timestamp_seconds}: when the last non-FAILED check finished; absent for a
 * source that has not succeeded in this process;</li>
 * <li>{@code comply_fetch_bytes_total}, {@code comply_fetch_duration_seconds}, {@code comply_fetch_retries_total},
 * {@code comply_fetch_rate_limited_total}: what the fetcher reported for the check.</li>
 * </ul>
 * The job exits after one run, so these live in process only; alerting reads the run log (Task 11).
 */
@Implements({"OBS-04", "OBS-05", "OBS-06"})
public final class MicrometerIngestionTelemetry implements IngestionTelemetry {
    private final MeterRegistry registry;
    private final ConcurrentMap<SourceId, AtomicLong> lastSuccess = new ConcurrentHashMap<>();

    public MicrometerIngestionTelemetry(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void recorded(SourceDefinition source, CheckReport report) {
        String id = source.sourceId().value();
        SourceCheck check = report.check();
        FetchStats stats = report.stats();
        Counter.builder("comply.source.checks").tag("source_id", id)
                .tag("outcome", check.outcome().name().toLowerCase(Locale.ROOT)).register(registry).increment();
        if (check.outcome() != CheckOutcome.FAILED) {
            lastSuccess.computeIfAbsent(source.sourceId(), key -> {
                AtomicLong seconds = new AtomicLong();
                Gauge.builder("comply.source.last.success.timestamp", seconds, AtomicLong::get).baseUnit("seconds")
                        .tag("source_id", id).register(registry);
                return seconds;
            }).set(check.finishedAt().value().getEpochSecond());
        }
        Counter.builder("comply.fetch.bytes").baseUnit("bytes").tag("source_id", id).register(registry)
                .increment(stats.compressedBytes());
        Timer.builder("comply.fetch.duration").tag("source_id", id).register(registry).record(stats.duration());
        Counter.builder("comply.fetch.retries").tag("source_id", id).register(registry).increment(stats.retries());
        Counter.builder("comply.fetch.rate.limited").tag("source_id", id).register(registry)
                .increment(stats.rateLimitedWaits());
    }
}
```

`IngestionConfiguration.java`:

```java
package io.github.mjh5153.comply.runtime.ingestion;

import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetchLimits;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.HostRateLimiter;
import io.github.mjh5153.comply.adapters.fetch.SecureFetcher;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceCheckRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceLock;
import io.github.mjh5153.comply.adapters.metadata.JacksonSourceMetadataReader;
import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.adapters.store.GcsRawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.CheckSource;
import io.github.mjh5153.comply.ingestion.application.IngestionRun;
import io.github.mjh5153.comply.ingestion.application.port.IngestionTelemetry;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.RetryPolicy;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * The ingestion job's object graph. The only place in main code that reaches the real network
 * ({@link FetcherNetwork#system()}) and Google Cloud Storage; the GCS beans are lazy, so a context that supplies its
 * own store never creates a Google client.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-03"})
public class IngestionConfiguration {
    static final String PROJECT_URL = "https://github.com/mjh5153/comply-api-blueprint";

    static String userAgent(String version) {
        return "ComplyIngestion/" + version + " (+" + PROJECT_URL + ")";
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    Sleeper sleeper() {
        return Sleeper.system();
    }

    @Bean
    FetcherNetwork fetcherNetwork() {
        return FetcherNetwork.system();
    }

    @Bean
    SourceRegistry sourceRegistry() {
        return SourceRegistryLoader.fromClasspath();
    }

    @Bean
    SourceFetcher sourceFetcher(FetcherNetwork network, Clock clock, Sleeper sleeper,
            ObjectProvider<BuildProperties> build) {
        String version = Optional.ofNullable(build.getIfAvailable()).map(BuildProperties::getVersion).orElse("dev");
        return new SecureFetcher(network, FetchLimits.production(), RetryPolicy.standard(new SecureRandom()),
                new HostRateLimiter(clock, sleeper), sleeper, clock, userAgent(version),
                Path.of(System.getProperty("java.io.tmpdir")));
    }

    @Bean
    @Lazy
    Storage storage() {
        return StorageOptions.getDefaultInstance().getService();
    }

    @Bean
    @Lazy
    RawArtifactStore rawArtifactStore(Storage storage, @Value("${comply.ingestion.raw-bucket}") String bucket) {
        return new GcsRawArtifactStore(storage, bucket);
    }

    @Bean
    SourceCheckRepository sourceChecks(DataSource dataSource) {
        return new JdbcSourceCheckRepository(dataSource);
    }

    @Bean
    SourceLock sourceLock(DataSource dataSource) {
        return new JdbcSourceLock(dataSource);
    }

    @Bean
    SourceMetadataReader sourceMetadataReader() {
        return new JacksonSourceMetadataReader();
    }

    @Bean
    MeterRegistry meterRegistry() {
        return new SimpleMeterRegistry();
    }

    @Bean
    IngestionTelemetry ingestionTelemetry(MeterRegistry meterRegistry) {
        return new MicrometerIngestionTelemetry(meterRegistry);
    }

    @Bean
    CheckSource checkSource(SourceFetcher fetcher, RawArtifactStore store, SourceCheckRepository checks,
            SourceMetadataReader metadata, Clock clock, SourceRegistry registry) {
        return new CheckSource(fetcher, store, checks, metadata, clock, registry.hash());
    }

    @Bean
    IngestionRun ingestionRun(SourceRegistry registry, CheckSource checkSource, SourceCheckRepository checks,
            SourceLock lock, IngestionTelemetry telemetry) {
        return new IngestionRun(registry, checkSource, checks, lock, telemetry);
    }
}
```

`IngestionRunner.java` (replace the file):

```java
package io.github.mjh5153.comply.runtime.ingestion;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.IngestionRun;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Clock;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;

/**
 * One ingestion run for today's UTC date. Exit 0 when every due check has a recorded outcome, FAILED included;
 * exit 1 when any outcome could not be recorded, so Cloud Run retries the task (DEC-ACK). Command-line arguments
 * are ignored: what to fetch comes only from the registry (SEC-09, NG-02). The log carries no failure detail,
 * response body or header; those stay in the database row.
 */
@Component
@Implements({"TF-06", "DEC-ACK"})
public class IngestionRunner implements CommandLineRunner, ExitCodeGenerator {
    private static final Logger LOG = LoggerFactory.getLogger(IngestionRunner.class);
    private final IngestionRun run;
    private final Clock clock;
    private volatile int exitCode = 1;

    public IngestionRunner(IngestionRun run, Clock clock) {
        this.run = run;
        this.clock = clock;
    }

    @Override
    public void run(String... args) {
        LocalDate scheduledDate = LocalDate.now(clock);
        IngestionRun.Result result = run.run(scheduledDate);
        for (CheckReport report : result.reports()) {
            log(report);
        }
        for (String check : result.unrecorded()) {
            LOG.error("source check unrecorded", kv("event", "source_check_unrecorded"),
                    kv("scheduled_date", scheduledDate.toString()), kv("check", check));
        }
        for (SourceId source : result.lockedElsewhere()) {
            LOG.info("source locked by another run", kv("event", "source_locked_elsewhere"),
                    kv("source_id", source.value()), kv("scheduled_date", scheduledDate.toString()));
        }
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

    private static void log(CheckReport report) {
        SourceCheck check = report.check();
        Object[] fields = {kv("event", "source_check_recorded"), kv("source_id", check.sourceId().value()),
                kv("request_key", check.requestKey()), kv("scheduled_date", check.scheduledDate().toString()),
                kv("outcome", check.outcome().name()),
                kv("failure_class", check.failureClass() == null ? null : check.failureClass().name()),
                kv("http_status", check.httpStatus()), kv("attempts", check.attempts()),
                kv("retries", report.stats().retries()), kv("bytes", check.bytes()),
                kv("consecutive_failures", report.consecutiveFailures()), kv("stale", report.stale())};
        if (check.outcome() == CheckOutcome.FAILED) {
            LOG.warn("source check recorded", fields);
        } else {
            LOG.info("source check recorded", fields);
        }
    }
}
```

In `ComplyIngestionApplication.java`, replace `execute(String... args)` and its Javadoc with:

```java
    /**
     * Runs the job and returns the process exit status: 0 when every due check has a recorded outcome, 1 when an
     * outcome could not be recorded or startup fails. Spring has already logged a startup failure by the time it is
     * rethrown here.
     */
    static int execute(String... args) {
        return execute(List.of(), args);
    }

    /** As {@link #execute(String...)}, with extra configuration sources; job tests pass IngestionTestBeans. */
    static int execute(List<Class<?>> extraSources, String... args) {
        List<Class<?>> sources = new ArrayList<>();
        sources.add(ComplyIngestionApplication.class);
        sources.addAll(extraSources);
        try {
            return SpringApplication.exit(SpringApplication.run(sources.toArray(new Class<?>[0]), args));
        } catch (RuntimeException failure) {
            return 1;
        }
    }
```

and add the imports `java.util.ArrayList` and `java.util.List`.

- [ ] **Step 6: Run the job test to verify it passes**

Run the Step 4 command.
Expected: PASS (IngestionJobIT 11). The two `TF06_` tests still pass: with bad credentials or an unreachable database the run's first query fails inside `IngestionRun`, the source is reported unrecorded and the exit status is 1 with no completion event.

- [ ] **Step 7: Add the SEC-09, NG-02 architecture rule**

In `ArchitectureTest`, add `"SEC-09"` and `"NG-02"` to the class `@Implements`, and add:

```java
    /**
     * SEC-09, NG-02: no URL reaches the fetcher except through a registry definition. Only the check flow builds
     * fetch requests (from a SourceDefinition) and only it calls the fetcher; the runtimes never touch requests.
     */
    @Test
    @Tag("SEC-09")
    @Tag("NG-02")
    void SEC09_NG02_fetchesAreBuiltOnlyFromRegistryDefinitionsByTheCheckFlow() {
        String application = ROOT + ".ingestion.application";
        String fetchRequest = ROOT + ".ingestion.domain.FetchRequest";
        noClasses().that().resideOutsideOfPackage(application + "..")
                .should().callMethod(application + ".port.SourceFetcher", "fetch", fetchRequest)
                .orShould().callMethod(ROOT + ".adapters.fetch.SecureFetcher", "fetch", fetchRequest)
                .orShould().callMethod(fetchRequest, "of", ROOT + ".ingestion.domain.SourceDefinition",
                        "java.net.URI", "java.lang.String", "java.lang.String")
                .check(classes);
        noClasses().that().doNotHaveFullyQualifiedName(fetchRequest)
                .should().callConstructor(fetchRequest, "java.net.URI", ROOT + ".ingestion.domain.AllowRule",
                        "java.util.List", "int", "java.lang.String", "java.lang.String")
                .check(classes);
        noClasses().that().resideInAPackage(RUNTIMES)
                .should().dependOnClassesThat().haveFullyQualifiedName(fetchRequest)
                .check(classes);
        // Non-vacuity: the flow these rules protect exists and does call the fetcher port.
        classes().that().haveFullyQualifiedName(application + ".CheckSource")
                .should().dependOnClassesThat().haveFullyQualifiedName(application + ".port.SourceFetcher")
                .check(classes);
    }
```

The imported classes exclude tests, so `FetcherFixtures` (which builds requests by hand for the fetcher tests) is out of scope. `SecureFetcher` itself never builds a `FetchRequest`: redirects are checked against the original request's allow rule.

- [ ] **Step 8: Write `LiveHostIsolationTest`**

`platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/LiveHostIsolationTest.java`:

```java
package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * TEST-16, PRE-06: no test can reach a live authority. Tests never use the real network, every fetcher a test builds
 * comes with the TLS upstream stub, and every job test passes IngestionTestBeans. Main code reaches the real
 * network in one place only.
 */
@Implements({"TEST-16", "PRE-06"})
class LiveHostIsolationTest {
    private static final Pattern BUILDER = Pattern.compile("SpringApplicationBuilder\\(ComplyIngestionApplication\\.class[^)]*\\)");
    private static final Pattern EXECUTE = Pattern.compile("ComplyIngestionApplication\\.execute\\(([^,]*)");

    @Test
    @Tag("TEST-16")
    @Tag("PRE-06")
    void TEST16_PRE06_noTestCanReachALiveAuthority() throws IOException {
        Path platform = RepoPaths.repoRoot().resolve("platform");
        List<Path> tests = javaFiles(platform, "src/test/java");
        List<Path> main = javaFiles(platform, "src/main/java");
        int fetchers = 0;
        int jobStarts = 0;

        for (Path file : tests) {
            if (file.getFileName().toString().equals("LiveHostIsolationTest.java")) {
                continue; // this file spells out the patterns it looks for
            }
            String source = Files.readString(file, StandardCharsets.UTF_8);
            String name = platform.relativize(file).toString();
            assertThat(source).as("%s uses the real network", name).doesNotContain("FetcherNetwork.system()");
            if (source.contains("new SecureFetcher(")) {
                fetchers++;
                assertThat(source).as("%s builds a fetcher without the upstream stub", name)
                        .containsAnyOf("TlsUpstreams", "FetcherFixtures");
            }
            Matcher builder = BUILDER.matcher(source);
            while (builder.find()) {
                jobStarts++;
                assertThat(builder.group()).as("%s starts the job without IngestionTestBeans", name)
                        .contains("IngestionTestBeans.class");
            }
            Matcher execute = EXECUTE.matcher(source);
            while (execute.find()) {
                jobStarts++;
                assertThat(execute.group(1)).as("%s runs the job without IngestionTestBeans", name)
                        .isEqualTo("List.of(IngestionTestBeans.class)");
            }
        }
        List<String> realNetwork = new ArrayList<>();
        for (Path file : main) {
            if (Files.readString(file, StandardCharsets.UTF_8).contains("FetcherNetwork.system()")) {
                realNetwork.add(file.getFileName().toString());
            }
        }

        // Non-vacuity: the scan saw the fetcher tests, the job tests and the production wiring.
        assertThat(fetchers).isPositive();
        assertThat(jobStarts).isPositive();
        assertThat(realNetwork).containsExactly("IngestionConfiguration.java");
    }

    private static List<Path> javaFiles(Path platform, String root) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> modules = Files.list(platform)) {
            for (Path module : modules.filter(Files::isDirectory).toList()) {
                Path sources = module.resolve(root);
                if (Files.isDirectory(sources)) {
                    try (Stream<Path> walk = Files.walk(sources)) {
                        walk.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
                    }
                }
            }
        }
        return files.stream().sorted().toList();
    }
}
```

`FetcherNetwork.java` defines `system()` but never calls it as `FetcherNetwork.system()`, so the main-code list is exactly the configuration class. The test skips its own file, which spells out the patterns it looks for.

- [ ] **Step 9: Run the architecture and isolation checks, then the whole build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='ArchitectureTest,LiveHostIsolationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (every ArchitectureTest test including `SEC09_NG02_`; LiveHostIsolationTest 1).

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml verify -DskipTests=false`
Expected: BUILD SUCCESS. `TraceabilityIT` now finds tests for FR-02, ING-04, REL-01, ARCH-12, REL-08, DEC-ACK, AC-01, OBS-04, OBS-05, OBS-06, SEC-09, NG-02, TEST-16 and PRE-06.

- [ ] **Step 10: Commit**

```bash
git add platform/comply-ingestion platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/fetch/testing/TlsUpstreams.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/ArchitectureTest.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/LiveHostIsolationTest.java
git commit -m "Wire the ingestion job, its metrics and the job-level checks"
```

---

### Task 11: Terraform for the bucket, the job, its schedule and the run-log alerts

**Files:**
- Create: `infra/terraform/modules/gcs-raw/main.tf`, `infra/terraform/modules/cloudrun-job/main.tf`, `infra/terraform/modules/scheduler/main.tf`
- Modify: `infra/terraform/modules/comply-stack/main.tf` (variable `ingestion_image`; modules `raw_bucket`, `ingestion_job`, `ingestion_schedule`)
- Modify: `infra/terraform/modules/iam/main.tf` (service account `scheduler` with no project roles)
- Modify: `infra/terraform/modules/project-services/main.tf` (`cloudscheduler.googleapis.com`, `storage.googleapis.com`)
- Modify: `infra/terraform/modules/monitoring/main.tf` (OBS-17, OBS-18 and the missing-run alert)
- Modify: `infra/terraform/env/dev/main.tf`, `infra/terraform/env/prod/main.tf` (variable `ingestion_image`, passed to the stack)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java`

**Interfaces:**
- Consumes: the env var names `COMPLY_DB_URL`, `COMPLY_DB_USER`, `COMPLY_DB_PASSWORD` (Phase 1) and `COMPLY_RAW_BUCKET` (Task 10); the log event names `source_check_recorded`, `ingestion_run_completed` and the fields `source_id`, `consecutive_failures`, `stale` written by `IngestionRunner` (Task 10); the existing secret `comply-db-ingestion-credential` and the `ingestion` service account (Phase 1).
- Produces: module outputs `gcs-raw.name`, `cloudrun-job.name`; the `scheduler` service account in `module.iam.emails`; the root variable `ingestion_image` in both envs (an image pinned by digest, like `api_image`).

No `terraform plan` or `apply` (PRE-05): this task only runs `fmt`, `init -backend=false` and `validate`. Nothing is created in any Google Cloud project.

Design notes the implementer needs:
- **The job reaches two kinds of host.** Cloud SQL over the VPC (private IP) and the registry hosts over the public internet. `egress = "PRIVATE_RANGES_ONLY"` sends only private ranges through the VPC, so public traffic leaves directly; the host allow-list is enforced in the application (spec §8), and Terraform adds no broader egress.
- **Retries.** `max_retries = 3` reruns the whole task when it exits non-zero (an unrecorded outcome, DEC-ACK). A rerun on the same date is idempotent (ING-04), and a run started by an overlapping scheduler trigger converges on the same rows (REL-01, ARCH-12).
- **Bucket permissions.** The ingestion account gets `roles/storage.objectCreator` on this bucket only. That role creates objects and cannot overwrite or delete them; the store's create-only writes (`ifGenerationMatch=0`) never need more. `RawArtifactStore.read` is used only by tests, so no read role is granted. Nobody is granted delete.
- **Alerts read the run log.** The job exits after each run, so nothing scrapes its meters. Cloud Run parses each JSON stdout line into `jsonPayload`, and the alerts match on the fields Task 10 writes. Cloud Monitoring caps an absence condition at 23.5 hours (`84600s`); with a run every 8 hours that alert fires after two missed runs in a row plus most of a third.

- [ ] **Step 1: Write the failing infra policy tests**

In `InfraPolicyTest`, add the helper below `assertWired`:

```java
    /** {@code key = value} on a line of its own, whatever alignment terraform fmt chose. */
    static void assertSetting(String text, String key, String value) {
        assertThat(text).containsPattern(
                "(?m)^\\s*" + Pattern.quote(key) + "\\s*=\\s*" + Pattern.quote(value) + "\\s*$");
    }
```

Add `"scheduler"` to the account list in `GCP10_GCP11_SEC21_eachWorkloadHasItsOwnKeylessLeastPrivilegeServiceAccount`:

```java
        for (String account : List.of("api", "ingestion", "scan", "deploy", "publisher", "scheduler")) {
```

In `OBS15_alertPoliciesCoverPoolSaturationCpuMemoryAndRestarts`, change the policy count to the four existing policies plus Task 11's three:

```java
        assertThat(monitoring.split("resource \"google_monitoring_alert_policy\"", -1)).hasSize(8);
```

Add the three new tests:

```java
    @Test
    @Tag("GCP-06")
    void GCP06_theRawBucketIsPrivateCreateOnlyAndNeverDeletesEvidence() throws IOException {
        String bucket = module("gcs-raw");
        String all = allTerraform();
        String rule = block(bucket, "lifecycle_rule {");

        assertSetting(bucket, "uniform_bucket_level_access", "true");
        assertSetting(bucket, "public_access_prevention", "\"enforced\"");
        assertSetting(bucket, "force_destroy", "false");
        assertSetting(block(bucket, "versioning {"), "enabled", "false");
        assertSetting(rule, "age", "365");
        assertSetting(rule, "type", "\"SetStorageClass\"");
        assertSetting(rule, "storage_class", "\"NEARLINE\"");
        assertSetting(bucket, "role", "\"roles/storage.objectCreator\"");
        assertThat(all.split("resource \"google_storage_bucket_iam", -1)).as("one bucket grant").hasSize(2);
        assertThat(all).doesNotContain("\"Delete\"", "roles/storage.admin", "roles/storage.objectAdmin",
                "roles/storage.objectUser", "\"allUsers\"", "\"allAuthenticatedUsers\"");
        assertSetting(block(module("comply-stack"), "module \"raw_bucket\""), "writer_email",
                "module.iam.emails[\"ingestion\"]");
        assertThat(module("project-services")).contains("\"storage.googleapis.com\"");
    }

    @Test
    @Tag("GCP-02")
    void GCP02_aSchedulerStartsTheSingleTaskIngestionJobEveryEightHours() throws IOException {
        String job = module("cloudrun-job");
        String schedule = module("scheduler");
        String stack = module("comply-stack");
        String ingestion = block(stack, "module \"ingestion_job\"");
        String trigger = block(stack, "module \"ingestion_schedule\"");

        assertSetting(job, "task_count", "1");
        assertSetting(job, "parallelism", String.valueOf(INGESTION_PARALLELISM));
        assertSetting(job, "max_retries", "3");
        assertSetting(job, "timeout", "\"1800s\"");
        assertThat(job).contains("@sha256:[0-9a-f]{64}$");
        assertSetting(schedule, "schedule", "\"0 */8 * * *\"");
        assertSetting(schedule, "time_zone", "\"Etc/UTC\"");
        assertSetting(schedule, "role", "\"roles/run.invoker\"");
        assertThat(schedule).contains("oauth_token", "/jobs/${var.job_name}:run");
        assertSetting(ingestion, "service_account_email", "module.iam.emails[\"ingestion\"]");
        assertSetting(ingestion, "COMPLY_DB_USER", "\"comply_ingestion\"");
        assertSetting(ingestion, "COMPLY_RAW_BUCKET", "module.raw_bucket.name");
        assertSetting(ingestion, "COMPLY_DB_PASSWORD", "module.secrets.ids[\"comply-db-ingestion-credential\"]");
        assertSetting(trigger, "job_name", "module.ingestion_job.name");
        assertSetting(trigger, "service_account_email", "module.iam.emails[\"scheduler\"]");
        assertSetting(module("iam"), "scheduler", "[]");
        assertThat(module("project-services")).contains("\"cloudscheduler.googleapis.com\"");
        for (String name : List.of("dev", "prod")) {
            assertSetting(block(env(name), "module \"stack\""), "ingestion_image", "var.ingestion_image");
        }
    }

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_runLogAlertsCoverRepeatedFailuresStaleSourcesAndMissingRuns() throws IOException {
        String monitoring = module("monitoring");
        String failing = block(monitoring, "resource \"google_monitoring_alert_policy\" \"source_failing\"");
        String stale = block(monitoring, "resource \"google_monitoring_alert_policy\" \"source_stale\"");
        String absent = block(monitoring, "resource \"google_monitoring_alert_policy\" \"ingestion_absent\"");
        String completed = block(monitoring, "resource \"google_logging_metric\" \"ingestion_runs_completed\"");
        String runner = Files.readString(RepoPaths.platformRoot().resolve("comply-ingestion/src/main/java/io/github/"
                + "mjh5153/comply/runtime/ingestion/IngestionRunner.java"));

        assertThat(failing).contains("condition_matched_log", "jsonPayload.event=\\\"source_check_recorded\\\"",
                "jsonPayload.consecutive_failures>=2", "EXTRACT(jsonPayload.source_id)");
        assertThat(stale).contains("condition_matched_log", "jsonPayload.event=\\\"source_check_recorded\\\"",
                "jsonPayload.stale=true", "EXTRACT(jsonPayload.source_id)");
        assertThat(completed).contains("jsonPayload.event=\\\"ingestion_run_completed\\\"");
        assertThat(absent).contains("condition_absent",
                "logging.googleapis.com/user/${google_logging_metric.ingestion_runs_completed.name}");
        assertSetting(absent, "duration", "\"84600s\"");
        // The alerts match what the job actually logs.
        assertThat(runner).contains("\"source_check_recorded\"", "\"consecutive_failures\"", "\"stale\"",
                "\"source_id\"", "\"ingestion_run_completed\"");
    }
```

- [ ] **Step 2: Run the infra policy tests to verify they fail**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. `GCP06_` and `GCP02_` fail with `NoSuchFileException` for `modules/gcs-raw/main.tf` and `modules/cloudrun-job/main.tf`; `OBS17_OBS18_` fails on the missing `source_failing` block; `OBS15_` fails on `hasSize(8)`; `GCP10_` fails on `scheduler`.

- [ ] **Step 3: Write the three new modules**

`infra/terraform/modules/gcs-raw/main.tf`:

```hcl
# implements: GCP-06, FR-03
# Raw artifacts are evidence: private, create-only, kept forever (moved to Nearline after a year, never deleted).
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "name" {
  type = string
}

variable "writer_email" {
  type        = string
  description = "The only principal that may create objects (the ingestion service account)"
}

resource "google_storage_bucket" "this" {
  project                     = var.project_id
  name                        = var.name
  location                    = var.region
  storage_class               = "STANDARD"
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  force_destroy               = false

  # Every write is create-only (ifGenerationMatch=0), so there is never an older generation to keep.
  versioning {
    enabled = false
  }

  # No rule deletes objects: deleting evidence is a reviewed human action.
  lifecycle_rule {
    condition {
      age = 365
    }
    action {
      type          = "SetStorageClass"
      storage_class = "NEARLINE"
    }
  }
}

# objectCreator creates objects and cannot overwrite or delete them.
resource "google_storage_bucket_iam_member" "writer" {
  bucket = google_storage_bucket.this.name
  role   = "roles/storage.objectCreator"
  member = "serviceAccount:${var.writer_email}"
}

output "name" {
  value = google_storage_bucket.this.name
}
```

`infra/terraform/modules/cloudrun-job/main.tf`:

```hcl
# implements: GCP-02, REL-01, TF-08
# One task at a time (the connection budget counts one ingestion pool); a failed task is rerun, and a rerun is
# idempotent for its scheduled date.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "name" {
  type = string
}

variable "image" {
  type        = string
  description = "Immutable image reference pinned by digest"
  validation {
    condition     = can(regex("@sha256:[0-9a-f]{64}$", var.image))
    error_message = "image must be pinned by digest (…@sha256:<64 hex>)."
  }
}

variable "service_account_email" {
  type = string
}

variable "subnetwork_id" {
  type = string
}

variable "env" {
  type    = map(string)
  default = {}
}

variable "env_from_sm" {
  type        = map(string)
  default     = {}
  description = "environment variable name -> Secret Manager secret id"
}

resource "google_cloud_run_v2_job" "this" {
  project  = var.project_id
  name     = var.name
  location = var.region

  template {
    task_count  = 1
    parallelism = 1

    template {
      service_account = var.service_account_email
      max_retries     = 3
      timeout         = "1800s"

      # Private ranges (Cloud SQL) go through the VPC; the registry hosts are reached directly.
      vpc_access {
        egress = "PRIVATE_RANGES_ONLY"
        network_interfaces {
          subnetwork = var.subnetwork_id
        }
      }

      containers {
        image = var.image

        resources {
          limits = {
            cpu    = "1"
            memory = "1Gi"
          }
        }

        dynamic "env" {
          for_each = var.env
          content {
            name  = env.key
            value = env.value
          }
        }

        dynamic "env" {
          for_each = var.env_from_sm
          iterator = each
          content {
            name = each.key
            value_source {
              secret_key_ref {
                secret  = each.value
                version = "latest"
              }
            }
          }
        }
      }
    }
  }
}

output "name" {
  value = google_cloud_run_v2_job.this.name
}
```

`infra/terraform/modules/scheduler/main.tf`:

```hcl
# implements: GCP-02
# Starts the ingestion job every 8 hours (UTC). A duplicate trigger is harmless: a run on a date that already has
# its rows makes no requests (ING-04).
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "job_name" {
  type = string
}

variable "service_account_email" {
  type        = string
  description = "Identity the scheduler calls the Cloud Run Admin API with; it may only run this job"
}

resource "google_cloud_scheduler_job" "this" {
  project   = var.project_id
  region    = var.region
  name      = "${var.job_name}-schedule"
  schedule  = "0 */8 * * *"
  time_zone = "Etc/UTC"

  retry_config {
    retry_count = 3
  }

  http_target {
    http_method = "POST"
    uri         = "https://run.googleapis.com/v2/projects/${var.project_id}/locations/${var.region}/jobs/${var.job_name}:run"

    oauth_token {
      service_account_email = var.service_account_email
      scope                 = "https://www.googleapis.com/auth/cloud-platform"
    }
  }
}

resource "google_cloud_run_v2_job_iam_member" "scheduler_runs_job" {
  project  = var.project_id
  location = var.region
  name     = var.job_name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${var.service_account_email}"
}
```

- [ ] **Step 4: Wire the modules, the scheduler account, the APIs and the alerts**

`infra/terraform/modules/iam/main.tf`: change the header to `# implements: SEC-21, GCP-10, GCP-11, GCP-02` and add to `local.roles`, after `deploy`:

```hcl
    # Holds no project role; its only grant is run.invoker on the ingestion job (modules/scheduler).
    scheduler = []
```

`infra/terraform/modules/project-services/main.tf`: add `"cloudscheduler.googleapis.com",` after `"artifactregistry.googleapis.com",` and `"storage.googleapis.com",` after `"sqladmin.googleapis.com",` (the list stays sorted).

`infra/terraform/modules/comply-stack/main.tf`: change the header to `# implements: GCP-10, REL-09, TF-08, SEC-21, GCP-02, GCP-06`, add after the `scan_worker_image` variable:

```hcl
variable "ingestion_image" {
  type = string
}
```

and add after `module "scan_worker"`:

```hcl
module "raw_bucket" {
  source       = "../gcs-raw"
  project_id   = var.project_id
  region       = var.region
  name         = "${var.project_id}-comply-raw"
  writer_email = module.iam.emails["ingestion"]
  depends_on   = [module.services]
}

# The ingestion job: no ingress at all (it is started through the Admin API by the scheduler).
module "ingestion_job" {
  source                = "../cloudrun-job"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-ingestion"
  image                 = var.ingestion_image
  service_account_email = module.iam.emails["ingestion"]
  subnetwork_id         = module.network.subnetwork_id
  env = {
    COMPLY_DB_URL     = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DB_USER    = "comply_ingestion"
    COMPLY_RAW_BUCKET = module.raw_bucket.name
  }
  env_from_sm = {
    COMPLY_DB_PASSWORD = module.secrets.ids["comply-db-ingestion-credential"]
  }
}

module "ingestion_schedule" {
  source                = "../scheduler"
  project_id            = var.project_id
  region                = var.region
  job_name              = module.ingestion_job.name
  service_account_email = module.iam.emails["scheduler"]
  depends_on            = [module.services]
}
```

`infra/terraform/env/dev/main.tf` and `infra/terraform/env/prod/main.tf`: add after the `scan_worker_image` variable

```hcl
variable "ingestion_image" {
  type = string
}
```

and in `module "stack"`, after `scan_worker_image = var.scan_worker_image`, add `ingestion_image = var.ingestion_image`.

`infra/terraform/modules/monitoring/main.tf`: change the header to `# implements: OBS-15, OBS-17, OBS-18` and append:

```hcl
# The ingestion job is short-lived and never scraped: these alerts read the one JSON log entry it writes per check
# (source_check_recorded) and per run (ingestion_run_completed). Cloud Run puts each stdout line in jsonPayload.

# OBS-18: the same request failed on two scheduled checks in a row.
resource "google_monitoring_alert_policy" "source_failing" {
  project               = var.project_id
  display_name          = "comply: source check failed twice in a row"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "consecutive_failures >= 2"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"source_check_recorded\" AND jsonPayload.consecutive_failures>=2"
      label_extractors = {
        source_id = "EXTRACT(jsonPayload.source_id)"
      }
    }
  }
  alert_strategy {
    notification_rate_limit {
      period = "3600s"
    }
    auto_close = "604800s"
  }
}

# OBS-17: the last non-failed check of a source is older than its freshnessPolicy.
resource "google_monitoring_alert_policy" "source_stale" {
  project               = var.project_id
  display_name          = "comply: source data is stale"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "stale = true"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"source_check_recorded\" AND jsonPayload.stale=true"
      label_extractors = {
        source_id = "EXTRACT(jsonPayload.source_id)"
      }
    }
  }
  alert_strategy {
    notification_rate_limit {
      period = "3600s"
    }
    auto_close = "604800s"
  }
}

resource "google_logging_metric" "ingestion_runs_completed" {
  project = var.project_id
  name    = "comply_ingestion_runs_completed"
  filter  = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"ingestion_run_completed\""
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

# A job that never runs, or never completes, writes no check entries: this catches it. 84600s (23.5 h) is the
# longest absence window Cloud Monitoring allows; runs are every 8 h.
resource "google_monitoring_alert_policy" "ingestion_absent" {
  project               = var.project_id
  display_name          = "comply: no completed ingestion run for 23.5 hours"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "ingestion_run_completed absent"
    condition_absent {
      filter   = "resource.type = \"cloud_run_job\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.ingestion_runs_completed.name}\""
      duration = "84600s"
      aggregations {
        alignment_period   = "3600s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }
}
```

- [ ] **Step 5: Format and validate (no plan, no apply)**

Run: `terraform -chdir=/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/infra/terraform fmt -recursive`
Then: `terraform -chdir=/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/infra/terraform fmt -check -recursive`
Expected: the second command prints nothing and exits 0.

Run, for `dev` and then `prod`:
`terraform -chdir=/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/infra/terraform/env/dev init -backend=false -input=false`
`terraform -chdir=/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/infra/terraform/env/dev validate`
Expected: `Success! The configuration is valid.` for both envs. The provider lock (`google` 6.50.0) already covers `google_cloud_run_v2_job`, `google_cloud_scheduler_job` and `condition_matched_log`; if `init` changes `.terraform.lock.hcl`, stop and report instead of committing the change. Do not commit the `.terraform/` directories (already git-ignored).

- [ ] **Step 6: Run the infra policy tests to verify they pass**

Run the Step 2 command.
Expected: PASS (InfraPolicyTest 9: the six existing tests, `OBS15_` with 8 and `GCP10_` with `scheduler`, plus `GCP06_`, `GCP02_`, `OBS17_OBS18_`). `REL09_TF08_` still passes: the job runs one task, which `INGESTION_PARALLELISM` already budgets.

- [ ] **Step 7: Commit**

```bash
git add infra/terraform/modules infra/terraform/env/dev/main.tf infra/terraform/env/prod/main.tf platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
git commit -m "Add Terraform for the raw bucket, the ingestion job, its schedule and run-log alerts"
```

---

### Task 12: Runbook, secret scan record and the P2a gate

**Files:**
- Create: `docs/runbooks/ingestion.md`
- Create: `docs/superpowers/evidence/P2a-gate.md`
- Modify: `docs/superpowers/evidence/P1-gate.md` (SEC-19 section: the scan result)
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (register: P2a rows that the checker reports `ready` become `IMPLEMENTED`)
- Modify: `.superpowers/sdd/2026-11-07-comply-crawler-normalizer-scan/progress.md`

**Interfaces:**
- Consumes: everything from Tasks 0 to 11; the matrix the build writes to `platform/target/traceability/matrix.md` (columns `ID | Phase | Source quote | Spec § | Verification | Status | State | Tests | Code`, where State is `open`, `ready`, `verified`, or `deferred`/`rejected`).
- Produces: the P2a gate evidence, with DEC-P2-SPLIT named in `P2a-gate.md` (its P verification), and a register where every P2a row is `IMPLEMENTED` and verified.

This task writes no production code. Two of its steps need the human: the gitleaks scan (Step 3) and the approval (Step 8). Stop at each one. Silence is not approval.

- [ ] **Step 1: Write the ingestion runbook**

`docs/runbooks/ingestion.md`:

````markdown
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
| `comply: no completed ingestion run for 23.5 hours` | No `ingestion_run_completed` entry for 84600 s (about three scheduled runs). | Check the scheduler job (`comply-ingestion-schedule`) and the job's executions in the console, then the exit status section above. |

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
````

- [ ] **Step 2: Run the phase check and confirm every P2a row is ready**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a`
Expected: BUILD SUCCESS.

Then list the P2a rows and their states:

Run: `grep "| P2a |" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/platform/target/traceability/matrix.md | cut -d'|' -f2,6,8`
Expected: 56 lines. Every T and C row shows `ready`. DEC-P2-SPLIT (P) shows `open` until Step 4 names it in `P2a-gate.md`. Any other row that is `open`: STOP and report the row with the checker's reason. Do not mark it implemented and do not change its verification kind.

- [ ] **Step 3: Secret scan (the human runs it)**

Ask the human to run this one command (gitleaks v8.28.0, the version CI pins), from the worktree root:

```
gitleaks git --config .gitleaks.toml --gitleaks-ignore-path .gitleaksignore --redact --no-banner --log-opts="--all" --report-format json --report-path /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/gitleaks-p2a.json .
```

Wait for the human to say it has run. Then read only these fields from the report, never `Secret` or `Match`: `RuleID`, `File`, `StartLine`, the first 7 characters of `Commit`, `Fingerprint`.

- No findings: record "0 findings, full history, all refs" with the gitleaks version and the HEAD commit in the SEC-19 sections of `P1-gate.md` and `P2a-gate.md`.
- Findings: STOP. List each one as rule, file:line and commit prefix. Do not add `.gitleaksignore` or allowlist entries; each needs an explicit human decision, and the DEC-CRED credential is never added. Record the human's decision per finding, then ask for the scan to be run again.

- [ ] **Step 4: Write the P2a gate record**

`docs/superpowers/evidence/P2a-gate.md`, following the `P1-gate.md` layout. Fill each section from what Steps 2, 3 and 6 actually printed. Never write a number that a command did not print:

```markdown
# P2a gate evidence

## DEC-P2-SPLIT: Phase 2 split
Phase 2 was split into P2a (fetch and store) and P2b (normalize and diff) by human decision on
2026-11-22. This gate covers the 56 register rows with Phase `P2a`. The P2b rows stay
`PLANNED` and are not due at this gate.

## Build results (<date>)
- Phase check: `<Step 2 command>` at HEAD <short sha>: <BUILD SUCCESS>. Unit tests <n> (<per module>), integration tests <n> (<per module>), 0 failures, 0 errors, 0 skipped.
- Gate: `<Step 6 command>` at HEAD <short sha>: <result>.
- Prototype: root `mvn -B verify`: <result> (DEC-PROTO; root `pom.xml`, `src/`, `Dockerfile`, `render.yaml` and `.github` not modified in P2a).
- Terraform: `fmt -check -recursive` and, for dev and prod, `init -backend=false` and `validate`: <results>. No plan or apply (PRE-05).

## PROC-01: sources of truth
Spec `docs/superpowers/specs/2026-11-22-phase-2a-fetch-and-store-design.md` (governed by the
umbrella spec) and plan `docs/superpowers/plans/2026-11-22-phase-2a-fetch-and-store.md`.
Deviations, each with its decision (log: `.superpowers/sdd/2026-11-07-comply-crawler-normalizer-scan/progress.md`):
- <one line per deviation, or "None">

## PROC-04: no weakened tests
<each test change the human approved, or "No assertion was removed or loosened.">

## Emulator fidelity (spec §10)
<Task 7 ING13_ result: whether fake-gcs-server enforced ifGenerationMatch=0, and the human's decision if it did not.>

## SEC-19: secret scan
<Step 3 result: gitleaks version, refs scanned, finding count, per-finding decisions by rule, file:line and commit prefix only.>

## Known limitations
- Meters live in the job's process only (SimpleMeterRegistry); alerting reads the run log.
- The raw bucket grant (`roles/storage.objectCreator`) is expected to answer an existing object with 412, not 403. This is checked on first deployment, which needs human approval (PRE-05).
- Identical bytes from two requests share one artifact key; each request still gets its own row.

## Still open (human-owned)
- Credential rotation before the first deployment (DEC-CRED).
- The three deviations marked PENDING in `P1-gate.md`.
```

- [ ] **Step 5: Mark the ready P2a rows implemented**

In the umbrella spec register, change the Status column from `PLANNED` to `IMPLEMENTED` for every P2a row that Step 2 reported `ready`, and for DEC-P2-SPLIT now that Step 4 names it. Change only that column, one row per ID, for exactly the 57 P2a IDs (OBS-28 added by human decision on 2026-11-23): FR-01, ING-01, ING-02, SEC-10, DATA-06, ARCH-11, NG-04, DEC-REGISTRY, ING-06, ING-07, ING-08, ING-09, ING-10, ING-11, SEC-09, SEC-11, SEC-12, SEC-13, SEC-14, SEC-15, SEC-16, NG-01, NG-02, DEC-CRAWL-SCOPE, REL-03, REL-04, REL-05, FR-03, ING-13, ING-15, ING-16, ING-17, DATA-07, DATA-08, DATA-09, GCP-06, REL-08, AC-02, FR-02, ING-04, ING-05, ING-12, REL-01, ARCH-12, GCP-02, DEC-ACK, DEC-TIME, AC-01, OBS-04, OBS-05, OBS-06, OBS-17, OBS-18, OBS-28, TEST-16, PRE-06, DEC-P2-SPLIT.

Check: `grep -c "| P2a | .* | IMPLEMENTED |$" /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
Expected: `56`.

- [ ] **Step 6: Run the gate**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2a -Dcomply.gate=true`
Expected: BUILD SUCCESS, and every P2a row is `verified` in `matrix.md` (rerun the Step 2 `grep`). A `gate:` or `rule 6:` error names the row: put that row back to `PLANNED`, STOP and report it.

Also run the prototype build: `mvn -B verify` from the worktree root. Expected: BUILD SUCCESS. Then fill in the Step 4 build lines from the actual output.

- [ ] **Step 7: Commit**

```bash
git add docs/runbooks/ingestion.md docs/superpowers/evidence/P2a-gate.md docs/superpowers/evidence/P1-gate.md docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Record Phase 2a evidence, the ingestion runbook and mark verified requirements implemented"
```

Update `progress.md` with the gate result and the commit.

- [ ] **Step 8: STOP for Phase 2a approval**

Report to the human: the gate result, the SEC-19 result, every deviation, the emulator-fidelity result, and the open items (credential rotation before the first deployment, the three PENDING P1 deviations). Do not start P2b until the human approves Phase 2a in writing. Record the approval (date, commit, the human's words) under `## PROC-08: Phase 2a approval` in `P2a-gate.md` and commit it.
