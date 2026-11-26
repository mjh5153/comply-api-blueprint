# Phase 3a — Review and Publish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Take a `DRAFT_PARSED` catalog draft from P2b through a deterministic, human-only workflow (validate, approve, reject, publish) to an immutable published catalog version with an empty bound ruleset. Publication is one atomic `SERIALIZABLE` transaction under the `publisher` role, and the approver and publisher are different people.

**Architecture:** `comply-core/review` holds the I/O-free workflow: ids, the review record, immutable version records, membership rules, the validator, and two services (`ReviewService`, `PublicationService`) behind ports. `review` never depends on `normalization`: the slice-cycle rule forbids it, because `normalization` already depends on `review.domain.DraftState`. The JDBC adapter that loads a draft therefore runs the canonical-schema check itself and hands core a plain per-unit result. `comply-adapters` adds the V7 migration, a reviewer repository on the API pool, and a publication repository on a separate, small `publisher` pool. `comply-api` adds the admin controller, operator authorization, an OpenAPI document with contract tests, and the review telemetry and gauges.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, Spring JDBC `JdbcClient` and `TransactionTemplate` (no `@Transactional`), HikariCP (Boot-managed), Flyway, PostgreSQL in Testcontainers, networknt `json-schema-validator` 1.5.9 (already present), SnakeYAML (Boot-managed), Micrometer Observation, ArchUnit 1.4.1.

**Specs:** `docs/superpowers/specs/2026-11-25-phase-3a-review-publish-design.md` (P3a, Gate A approved 2026-11-26), governed by `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (umbrella). Where they disagree, the umbrella governs.

**Status:** Approved at Gate B (human, 2026-11-26, "approve gate b, subagent-driven"; decisions 1–7 approved as written).

## Global Constraints

- Java 17 language level: no pattern-matching `switch`, no record patterns; `instanceof` patterns are fine.
- Every requirement has an ID. A test method's name starts with the ID(s) without hyphens (`NORM17_...`) and carries one `@Tag("NORM-17")` per ID; the uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
- Every implementing class or file carries `@Implements({...})` (Java, including test Java) or a first-line `# implements:` / `-- implements:` comment (`.yaml`, `.yml`, `.sql`). JSON files cannot carry a comment: the class that loads them carries the IDs.
- Verification kinds: `T` needs a passing tagged test **and** an implements location; `C` needs a location or a test; `P` needs a mention in `docs/superpowers/evidence/*`. A skipped or not-run mapped test blocks `verified`, so never use JUnit assumptions on a tagged test.
- Test keys are `declaringClass#method`. No tagged `@Test` methods in an abstract base class; shared test logic lives in static helpers.
- `comply-core` stays framework-free (no Spring, Jackson, Micrometer, OpenTelemetry, Google classes). Package `..review..` must not depend on `..normalization..` (ArchitectureTest `beFreeOfCycles`, because `normalization` already depends on `review.domain`).
- No test contacts a live authority or any network (PRE-06, TEST-16). Nothing is downloaded.
- No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning (PRE-05). P3a changes no Terraform file.
- Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Never add the DEC-CRED credential to any allowlist or ignore file. New `.gitleaksignore` or allowlist entries need an explicit human decision.
- The Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `.github` except append-only `ci.yml`) is not touched.
- Per-task local commits on `worktree-comply-crawler-normalizer-scan`. Stage files by explicit path; never stage `infra/terraform/env/dev/.terraform.lock.hcl` or `infra/terraform/env/prod/.terraform.lock.hcl`. Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
- Never weaken a test (PROC-04). Every changed assertion in an existing test is listed in `docs/superpowers/evidence/P3a-gate.md` with the reason (Task 7 collects them; each task notes its own).
- No unit text, document content, exception message, credential or raw subject reference in any log, span, metric, problem response or audit field other than `actor_ref`/`subject_ref` columns (OBS-03). Exceptions are logged by simple class name only.
- Code blocks show the body of each file; add the obvious imports and the package line matching the path.
- Build commands (run from the worktree root; never `cd`):
  - Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P2b`
  - Phase check while building P3a (reports, does not fail on open rows): same with `-Dcomply.phase=P3a`
  - Gate (Task 7 only): same with `-Dcomply.phase=P3a -Dcomply.gate=true`
  - Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=DraftTransitionTest -Dsurefire.failIfNoSpecifiedTests=false`
  - Integration test: replace `test -Dtest=` with `verify -Dit.test=` and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`.
- Fixed values:
  - Endpoints: `POST /v1/admin/catalog-drafts/{draftId}/validate`, `/approve`, `/reject` (body `{"reason": "<RejectReason>"}`), `/publish`. No other body is accepted.
  - Roles (token role strings): `CATALOG_REVIEWER` (validate, approve, reject), `CATALOG_PUBLISHER` (publish).
  - Finding codes: `RUN_NOT_SUCCEEDED`, `UNIT_SCHEMA_INVALID`, `LOCATOR_MISSING`, `DUPLICATE_CITATION`, `CURRENT_CONFLICT`.
  - Reject reasons: `SOURCE_DEFECT`, `PARSER_DEFECT`, `SUPERSEDED_BY_NEWER_DRAFT`, `OUT_OF_SCOPE`, `OTHER`.
  - Error codes and statuses: 400 `INVALID_REQUEST`; 401 (existing `unauthenticated` problem); 403 `NOT_OPERATOR`, `MISSING_ROLE`, `SEPARATION_OF_DUTIES`; 404 `DRAFT_NOT_FOUND`; 409 `ILLEGAL_TRANSITION`, `CONCURRENT_UPDATE`, `PUBLICATION_CONFLICT`; 503 `UNAVAILABLE`. Problem `type` is `urn:comply:problem:` + the code in lower case with `_` replaced by `-`; the body also carries `code` with the upper-case code.
  - Publish acknowledgment: `PUBLISHED_COMMITTED`.
  - Ids: `catalog_<yyyy>_<mm>_<dd>_<n>` and `ruleset_<yyyy>_<mm>_<dd>_<n>` (same date and `n`), `n` ≥ 1, date in UTC.
  - Audit: table `comply.catalog_audit_event`, action `catalog.publish`, target type `catalog_version`, target ref the catalog id, target version the ruleset id.
  - Configuration: `COMPLY_OPERATOR_TENANT_ID` → `comply.operator-tenant-id`; `COMPLY_PUBLISHER_DB_URL`, `COMPLY_PUBLISHER_DB_USER`, `COMPLY_PUBLISHER_DB_PASSWORD` → `comply.publisher-db.url|user|password`; `comply.publisher-pool-size: 2`. All default to empty except the pool size.
  - Telemetry: observation (span) `comply.review` (low-cardinality key `outcome` only); log event `review_action` with keys `review_action`, `draft_id`, `subject_ref`, `outcome`, `reason`, `duration_ms`; gauges `comply.review.draft.age` (tag `status`: `draft_parsed`, `validated`, `human_approved`; seconds) and `comply.review.publication.lag` (seconds). Subject refs are logged only as `sr_` + 32 hex characters (HMAC-SHA256, first 16 bytes, the tenant-ref key).

## Spec corrections and decisions for Gate B

Items marked **human** need an explicit decision at Gate B; the rest are corrections this plan makes, recorded in `P3a-gate.md`.

1. **human. Catalog membership.** A catalog version is cumulative and its members are *runs*: table `comply.catalog_version_member(catalog_version_id, run_id)`, replacing the spec's `catalog_version_unit` (units are already immutable per run, so referencing the run references its units exactly). Next members = previous members, minus any run with the same `(source_id, request_key)` as the draft's run, plus the draft's run. `CURRENT_CONFLICT` = the current catalog already holds a run with the same source, request key and content hash.
2. **human. `CatalogVersionId` becomes a string.** `record CatalogVersionId(UUID)` becomes `record CatalogVersionId(String value)` with pattern `^catalog_\d{4}_\d{2}_\d{2}_[1-9]\d*$` (≤ 64 characters), factories `of(String)` and `on(LocalDate, int)`; `random()` is removed. Its only use is `KernelTypesTest:101`, whose assertion `CatalogVersionId.random().value()).isNotNull()` is replaced by a stronger one (exact value plus a malformed-id rejection) — listed under PROC-04. A new `RulesetVersionId` follows the same pattern with `ruleset_`.
3. **human. Phase `P3` no longer exists.** `Phase.ORDER` becomes `P0, P1, P2a, P2b, P3a, P3b, P4, P5` and `"P3"` throws. `RegisterRulesTest.DECP2SPLIT_PROC02...` lines 68 and 72 use `"P3"`; they change to `"P3a"` (same meaning: the slice after P2b) — listed under PROC-04.
4. **human. Test tokens carry roles.** `TestTenantAuthenticator` accepts an optional fourth part, comma-separated roles: `test:<uuid>:<sub>:<ROLE,ROLE>`; new `tokenFor(TenantId, String, String...)`. The three-part form still yields `Set.of("analyst")`, so existing tests are unchanged.
5. **human. `SchemaIT.SHARED_TABLES`** (an exact list) gains `review_decision`, `catalog_version`, `catalog_version_member`, `ruleset_version`, `catalog_version_status`, `current_published`.
6. **human. REL-09 budget.** `InfraPolicyTest.connectionBudget` adds `apiInstances × publisherPoolSize`, read from `^\s*publisher-pool-size:\s*(\d+)\s*$` in comply-api's `application.yaml` (value 2). Prod: 3·5 + 2·5 + 1·2 + 2·3 + 3 = 36, + 3·2 = 42 ≤ 50. Dev: 1·5 + 1·5 + 1·2 + 2·1 + 3 = 17, + 2 = 19 ≤ 50.
7. **human. `PurposeRegisterIT` log vocabulary.** The test-local allow-list in `assertLogAttributesWithinAllowList` gains `review_action`, `draft_id`, `subject_ref`, `outcome`, `reason` (an addition to an exact list; the real enforcement stays in `ObservabilityIT` against the register).
8. Correction: the audit table is `comply.catalog_audit_event` (V3, already granted `SELECT, INSERT` to `publisher`), not `audit_event`. V7 adds no audit grant.
9. Correction: `DraftValidator` stays in `review.domain` and takes a `DraftSnapshot` whose units carry a precomputed `schemaValid` flag. The JDBC adapter computes it through a new normalization port `UnitSchemaCheck { boolean valid(ParserId, NormalizedUnit); }`, implemented by `NetworkntCanonicalValidator` (its existing loop is refactored to call it). This keeps `review` free of `normalization` types.
10. The publisher pool is not a `DataSource` bean (a second one would switch off Boot's DataSource auto-configuration). `ReviewAdapters` (a separate `@Configuration` imported only by `ComplyApiApplication`) owns a `PublisherPool` (`AutoCloseable`, Hikari, max `comply.publisher-pool-size`). A blank URL gives a repository that throws `UNAVAILABLE` (503), so an unconfigured service fails closed.
11. Transactions are programmatic (`TransactionTemplate`), never `@Transactional`. Publication runs at `ISOLATION_SERIALIZABLE`. SQLSTATE `40001`, `40P01` and `23505`, and a lost compare-and-set, become `PUBLICATION_CONFLICT`; a connection failure (SQLSTATE class `08` or `CannotGetJdbcConnectionException`) becomes `UNAVAILABLE`.
12. One exception type, `ReviewException(ReviewErrorCode)`, in `review.domain`, carries every workflow error code. Its message is the code only (OBS-03). HTTP statuses are mapped in `comply-api` only.
13. Reject reasons are a fixed enum (no free text, OBS-03).
14. `OperatorAccess` compares the tenant id only; it does not require a tenant row. Unset, blank and malformed values are covered by the unit test `OperatorAccessTest`; API tests run with a fixed operator tenant.
15. `TenantRefHasher` gains `refForSubject(String)` → `sr_` + 32 hex characters, same key.
16. Retention: `review_decision` and the five published tables use `POL-REG-EVIDENCE`. The `catalog_draft` register comment is replaced: REJECTED drafts (identified by `state = 'REJECTED'`) follow `POL-OPS-ATTEMPT`; the class keeps `POL-REG-EVIDENCE` for the rest. This closes P2b decision 7.
17. `ApiInfoIT:54` and `ApiRuntimeIT:119` expect `schemaVersion` `"6"`; V7 makes it `"7"` — listed under PROC-04.
18. The FR-13 register row gets the note from spec §2 (P3a covers administrative publication; P4 names FR-13 again).
19. The previous catalog version's *draft* stays `PUBLISHED`; supersession is recorded only in `catalog_version_status` (spec §4 step 5).

## File Structure

**comply-traceability-check**
- Modify `src/main/java/.../trace/Phase.java` — phase order.
- Modify `src/test/java/.../trace/RegisterRulesTest.java` — P3a literal, new DEC-P3-SPLIT test.
- Modify `src/test/java/.../trace/InfraPolicyTest.java` — publisher pool in the budget.

**comply-core** (`io.github.mjh5153.comply`)
- Modify `shared/domain/CatalogVersionId.java`; create `shared/domain/RulesetVersionId.java`.
- Create in `review/domain/`: `DraftTransition`, `ReviewErrorCode`, `ReviewException`, `ReviewAction`, `ReviewRole`, `ReviewOutcome`, `FindingCode`, `RejectReason`, `ReviewDecision`, `MemberRun`, `CatalogMembership`, `CatalogVersion`, `CatalogVersionStatus`, `RulesetVersion`, `UnitCheck`, `DraftSnapshot`, `DraftValidator`.
- Create in `review/application/`: `ReviewActor`, `ReviewResult`, `ReviewService`, `PublicationService`.
- Create in `review/application/port/`: `DraftRepository`, `ReviewDecisionRepository`, `PublicationRepository`, `PublicationTx`, `LockedDraft`, `RunRecord`, `CurrentPointer`, `ReviewTelemetry`, `ReviewMetricsSource`.
- Create `normalization/application/port/UnitSchemaCheck.java`.
- Tests in `src/test/java/.../review/`: `domain/DraftTransitionTest`, `domain/ReviewDecisionTest`, `domain/VersionRecordsTest`, `domain/DraftValidatorTest`, `application/ReviewServiceTest`, `application/PublicationServiceTest`, `application/ReviewFakes`. Modify `shared/domain/KernelTypesTest`.

**comply-adapters**
- Create `src/main/resources/db/migration/V7__review_and_publication.sql`.
- Create in `adapters/jdbc/`: `ReviewDataAccess`, `JdbcReviewRepository`, `JdbcPublicationRepository`, `JdbcPublicationTx`, `PublisherPool`, `ReviewAdapters`.
- Modify `adapters/normalize/schema/NetworkntCanonicalValidator.java`.
- Modify `platform/data-dictionary/purpose-register.yaml`.
- Tests: create `adapters/jdbc/testing/ReviewSeeds.java`, `JdbcReviewRepositoryIT`, `JdbcPublicationRepositoryIT`, `PublishedTablesIT`; modify `SchemaIT`, `PurposeRegisterIT`.

**comply-observability**
- Modify `TenantRefHasher.java` (+ its test).

**comply-api**
- Create `security/OperatorAccess.java`, `web/AdminCatalogDraftController.java`, `web/AdminProblems.java`, `dto/RejectRequest.java`, `dto/ReviewResponse.java`, `config/ReviewConfiguration.java`, `observability/MicrometerReviewTelemetry.java`, `observability/ReviewGauges.java`, `src/main/resources/openapi/admin-catalog.yaml`.
- Modify `ComplyApiApplication.java`, `web/Problems.java`, `src/main/resources/application.yaml`.
- Tests: modify `security/TestTenantAuthenticator.java`, `ApiTestDatabase.java`, `ApiInfoIT.java`, `ApiRuntimeIT.java`; create `security/OperatorAccessTest.java`, `AdminCatalogApiIT.java`, `AdminCatalogContractIT.java`, `AdminCatalogUnconfiguredPublisherIT.java`, `ReviewObservabilityIT.java`.

**docs**
- Modify the umbrella spec (register relabels, §15.6, §16, DEC-P3-SPLIT row, FR-13 note, statuses at the gate).
- Create `docs/runbooks/review-publish.md`, `docs/superpowers/evidence/P3a-gate.md`.

## Requirement map

| ID | Task | Implements location | Verifying test(s) |
|---|---|---|---|
| DEC-P3-SPLIT | 1 | `Phase.java` | `RegisterRulesTest#DECP3SPLIT_PROC02_phaseThreeSlicesOrderBetweenP2bAndP4`; evidence `P3a-gate.md` |
| FR-07 | 3, 5 | `ReviewService` | `ReviewServiceTest#FR07_AGT05_approveMovesValidatedToHumanApprovedAndRecordsTheApprover`, `AdminCatalogApiIT#FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished` |
| AGT-05 | 3 | `ReviewService`, `PublicationService` | `ReviewServiceTest#FR07_AGT05_approveMovesValidatedToHumanApprovedAndRecordsTheApprover`, `PublicationServiceTest#AGT05_FR07_onlyAHumanApprovedDraftCanBePublished` |
| SCAN-23 | 3, 5 | `PublicationService`, `OperatorAccess` | `PublicationServiceTest#SCAN23_theApproverCannotPublishTheDraftTheyApproved`, `AdminCatalogApiIT#SCAN23_separationOfDutiesHoldsEvenForAPrincipalWithBothRoles` |
| DATA-18 | 2, 4 | `ReviewDecision`, V7 | `ReviewDecisionTest#DATA18_oneReviewRecordCarriesActionOutcomeActorRoleTimeReasonAndFindings`, `JdbcReviewRepositoryIT#DATA18_DATA11_decisionsAreStoredInsertOnly` |
| FR-13 | 5 | `AdminCatalogDraftController` | `AdminCatalogApiIT#FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished` |
| SCAN-07 | 5 | `AdminCatalogDraftController` | `AdminCatalogApiIT#FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished` |
| TEST-17 | 6 | `admin-catalog.yaml`, `AdminCatalogContractIT` | `AdminCatalogContractIT#TEST17_everyAdminResponseMatchesTheOpenApiDocument`, `#TEST17_everyErrorCodeHasADocumentedProblemResponse` |
| DATA-11 | 4 | V7 | `PublishedTablesIT#DATA11_INV01_publishedRowsRejectUpdateDeleteAndTruncateEvenForTheSuperuser`, `JdbcReviewRepositoryIT#DATA18_DATA11_decisionsAreStoredInsertOnly` |
| INV-01 | 2, 4 | `CatalogVersion`, V7 | `VersionRecordsTest#INV01_AGT22_versionRecordsAreImmutableAndSharedCatalogScoped`, `PublishedTablesIT#DATA11_INV01_publishedRowsRejectUpdateDeleteAndTruncateEvenForTheSuperuser` |
| AGT-22 | 2 | `CatalogVersion`, `RulesetVersion` | `VersionRecordsTest#INV01_AGT22_versionRecordsAreImmutableAndSharedCatalogScoped` |
| ING-19 | 3, 4 | `PublicationService`, V7 | `PublicationServiceTest#NORM19_ING19_publishAdvancesThePointerAndSupersedesThePrevious`, `JdbcPublicationRepositoryIT#ING19_NORM19_concurrentPublishesCommitExactlyOnePointerAdvance` |
| NORM-15 | 4 | `JdbcPublicationRepository` | `JdbcPublicationRepositoryIT#NORM15_AC06_INV03_aFailureAtAnyStepLeavesNoPartialPublication` |
| NORM-16 | 3 | `PublicationService` | `PublicationServiceTest#NORM16_publishReverifiesTheRunAndItsStoredUnits` |
| NORM-17 | 2, 3 | `CatalogVersion`, `RulesetVersion`, `PublicationService` | `PublicationServiceTest#NORM17_NORM18_publishCreatesCatalogAndEmptyRulesetVersionsAndAnAuditEvent`, `JdbcPublicationRepositoryIT#NORM17_NORM18_TF12_publishStoresVersionsMembersStatusAuditAndDecision` |
| NORM-18 | 3, 4 | `PublicationService`, `JdbcPublicationTx` | same as NORM-17 |
| NORM-19 | 3, 4 | `PublicationService`, V7 | `PublicationServiceTest#NORM19_ING19_publishAdvancesThePointerAndSupersedesThePrevious`, `JdbcPublicationRepositoryIT#ING19_NORM19_concurrentPublishesCommitExactlyOnePointerAdvance` |
| AC-06 | 4 | `JdbcPublicationRepository` | `JdbcPublicationRepositoryIT#NORM15_AC06_INV03_aFailureAtAnyStepLeavesNoPartialPublication`, `AdminCatalogApiIT#AC06_INV03_twoConcurrentPublishesGiveOne200AndOne409` |
| INV-03 | 4 | `JdbcPublicationRepository` | same as AC-06 |
| TF-12 | 4 | `JdbcPublicationTx`, `PublicationService` | `JdbcPublicationRepositoryIT#NORM17_NORM18_TF12_publishStoresVersionsMembersStatusAuditAndDecision` |
| AGT-29 | 4, 5 | V7, `PublisherPool` | `PublishedTablesIT#AGT29_onlyThePublisherRoleCanWritePublishedTablesOrMoveThePointer`, `AdminCatalogUnconfiguredPublisherIT#AGT29_anUnconfiguredPublisherPoolFailsClosedWith503` |
| OBS-08 | 5, 6 | `MicrometerReviewTelemetry` (5), `ReviewGauges` (6) | `ReviewObservabilityIT#OBS08_draftAgeAndPublicationLagGaugesAndOneReviewActionLogPerAction` |

## Task 1: DEC-P3-SPLIT — phase order and register relabel

**Files:**
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java:8-9`
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java:65-76`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (lines 819, 845, 1028, 1520 and every `| P3 |` register row)

**Interfaces:**
- Produces: phase strings `P3a`, `P3b`; register rows labelled `P3a` (21) and `P3b` (65); register row `DEC-P3-SPLIT`.

- [ ] **Step 1: Write the failing test.** In `RegisterRulesTest`, change line 68 to `assertThat(Phase.rank("P2b")).isLessThan(Phase.rank("P3a"));` and line 72 to `assertThat(Phase.isDue("P2b", "P3a")).isTrue();`, rename that method's suffix only if needed (keep `DECP2SPLIT_PROC02_phaseTwoSlicesOrderBetweenP1AndP3` unchanged), and add:

```java
    @Test
    @Tag("DEC-P3-SPLIT")
    @Tag("PROC-02")
    void DECP3SPLIT_PROC02_phaseThreeSlicesOrderBetweenP2bAndP4() {
        assertThat(Phase.rank("P2b")).isLessThan(Phase.rank("P3a"));
        assertThat(Phase.rank("P3a")).isLessThan(Phase.rank("P3b"));
        assertThat(Phase.rank("P3b")).isLessThan(Phase.rank("P4"));
        assertThat(Phase.isDue("P3a", "P3a")).isTrue();
        assertThat(Phase.isDue("P3b", "P3a")).isFalse();
        assertThat(Phase.isDue("P3a", "P3b")).isTrue();
        assertThat(Phase.isDue("P2b", "P3a")).isTrue();
        assertThatThrownBy(() -> Phase.rank("P3")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P3c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P3a+")).isInstanceOf(IllegalArgumentException.class);
    }
```

- [ ] **Step 2: Run it and see it fail.** `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=RegisterRulesTest -Dsurefire.failIfNoSpecifiedTests=false` → FAIL (`invalid phase: P3a`).

- [ ] **Step 3: Change the phase order.** In `Phase.java`:

```java
    /** Delivery order; P1+ ranks as P1, Phase 2 is split into P2a then P2b (DEC-P2-SPLIT), Phase 3 into P3a then P3b (DEC-P3-SPLIT). */
    private static final List<String> ORDER = List.of("P0", "P1", "P2a", "P2b", "P3a", "P3b", "P4", "P5");
```

- [ ] **Step 4: Relabel the register.** Write this script to the scratchpad (not the repo) and run it with `python3 -I <script> docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`:

```python
import re, sys
P3A = {"FR-07", "AGT-05", "SCAN-23", "DATA-18", "FR-13", "SCAN-07", "TEST-17", "DATA-11", "INV-01", "AGT-22",
       "ING-19", "NORM-15", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "AC-06", "INV-03", "TF-12", "AGT-29", "OBS-08"}
path = sys.argv[1]
lines = open(path, encoding="utf-8").read().split("\n")
row = re.compile(r"^\| ([A-Z][A-Z0-9]*(?:-[A-Z0-9]+)+) \| P3 \|")
a = b = 0
for i, line in enumerate(lines):
    m = row.match(line)
    if not m:
        continue
    slice_ = "P3a" if m.group(1) in P3A else "P3b"
    a += slice_ == "P3a"
    b += slice_ == "P3b"
    lines[i] = line.replace(" | P3 | ", " | " + slice_ + " | ", 1)
assert (a, b) == (21, 65), (a, b)
open(path, "w", encoding="utf-8").write("\n".join(lines))
print(a, b)
```

Expected output: `21 65`. Then `grep -c "| P3 |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` → `1` (only the §15.6 phase-map row).

- [ ] **Step 5: Edit the umbrella text.** With the Edit tool:
  - Replace the §15.6 row `| P3 | Validation, review/approve/publish APIs, SoD, atomic publication, audit; agent stages behind flag; safe-output; adversarial tests | Phase 3 approval |` with two rows:
    ```
    | P3a | Deterministic validation, review/approve/reject/publish admin APIs, SoD, atomic publication, audit, OpenAPI contract tests (DEC-P3-SPLIT) | Phase 3a approval |
    | P3b | Agent stages behind `comply.ai.proposals.enabled=false`, safe-output, adversarial tests, evaluations (DEC-P3-SPLIT) | Phase 3b approval |
    ```
  - After the §16 `| DEC-P2-SPLIT | 2026-11-22 | ...` row add:
    ```
    | DEC-P3-SPLIT | 2026-11-25 | Phase 3 is delivered as two gated slices: P3a (deterministic review and publication) then P3b (agent stages behind `comply.ai.proposals.enabled=false`). Each register row names its slice; per-slice specs under `docs/superpowers/specs/`. Phase order P0 < P1 (P1+) < P2a < P2b < P3a < P3b < P4 < P5. | Human decision; refines §15.6 |
    ```
  - Replace the FR-13 row text with `| FR-13 | P3a | Expose status, result, cancellation, and administrative publication APIs. P3a delivers the administrative publication API; status, result and cancellation arrive with P4, whose spec names FR-13 again (DEC-P3-SPLIT). | 9.2, 11.1 | T | PLANNED |`
  - After the register row `| DEC-P2-SPLIT | P2a | (session decision) | 15.6, 16 | P | IMPLEMENTED |` add `| DEC-P3-SPLIT | P3a | (session decision) | 15.6, 16 | P | PLANNED |`.

- [ ] **Step 6: Run the module tests.** `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am verify -Dcomply.phase=P2b` → PASS (TraceabilityIT accepts every row's phase; P3a rows are not yet due).

- [ ] **Step 7: Commit.**

```bash
git add platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Split Phase 3 into P3a and P3b (DEC-P3-SPLIT)"
```

PROC-04 note for the gate record: `RegisterRulesTest` lines 68 and 72 change `"P3"` to `"P3a"`; the phase they name is still "the slice right after P2b".

## Task 2: Core review domain and version ids

**Files:**
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/CatalogVersionId.java`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/RulesetVersionId.java`
- Create (all in `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain/`): `DraftTransition.java`, `ReviewErrorCode.java`, `ReviewException.java`, `ReviewAction.java`, `ReviewRole.java`, `ReviewOutcome.java`, `FindingCode.java`, `RejectReason.java`, `ReviewDecision.java`, `MemberRun.java`, `CatalogMembership.java`, `CatalogVersion.java`, `CatalogVersionStatus.java`, `RulesetVersion.java`, `UnitCheck.java`, `DraftSnapshot.java`, `DraftValidator.java`
- Modify: `platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/KernelTypesTest.java:101`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain/DraftTransitionTest.java`, `ReviewDecisionTest.java`, `VersionRecordsTest.java`, `DraftValidatorTest.java`

**Interfaces:**
- Consumes: `DraftState` (existing, `review.domain`), `RecordedInstant`, `SourceId`, `ContentHash`, `Scope` (`shared.domain`).
- Produces (exact signatures used by Tasks 3–6):
  - `CatalogVersionId.of(String)`, `CatalogVersionId.on(LocalDate, int)`, `value()`; `RulesetVersionId.of(String)`, `RulesetVersionId.boundTo(CatalogVersionId)`, `value()`.
  - `DraftTransition.require(DraftState from, DraftState to)` throws `ReviewException(ILLEGAL_TRANSITION)`.
  - `enum ReviewErrorCode { NOT_OPERATOR, MISSING_ROLE, SEPARATION_OF_DUTIES, DRAFT_NOT_FOUND, ILLEGAL_TRANSITION, CONCURRENT_UPDATE, PUBLICATION_CONFLICT, UNAVAILABLE }`; `ReviewException(ReviewErrorCode)`, `ReviewException(ReviewErrorCode, Throwable)`, `code()`.
  - `enum ReviewAction { VALIDATE, APPROVE, REJECT, PUBLISH; ReviewRole requiredRole(); }`, `enum ReviewRole { CATALOG_REVIEWER, CATALOG_PUBLISHER }`, `enum ReviewOutcome { SUCCEEDED, FAILED }`, `enum FindingCode {...5}`, `enum RejectReason {...5}`, `enum CatalogVersionStatus { PUBLISHED, SUPERSEDED }`.
  - `record ReviewDecision(UUID decisionId, UUID draftId, ReviewAction action, ReviewOutcome outcome, String subjectRef, ReviewRole role, RecordedInstant decidedAt, RejectReason reason, List<FindingCode> findings)`.
  - `record MemberRun(UUID runId, SourceId sourceId, String requestKey, ContentHash contentHash)`.
  - `CatalogMembership.conflicts(List<MemberRun> current, MemberRun candidate)`, `CatalogMembership.next(List<MemberRun> current, MemberRun added)` → `List<UUID>`.
  - `record CatalogVersion(CatalogVersionId id, UUID draftId, CatalogVersionId previous, List<UUID> memberRunIds, String publishedBy, RecordedInstant publishedAt, Scope scope)`.
  - `record RulesetVersion(RulesetVersionId id, CatalogVersionId catalogVersionId, int ruleCount, Scope scope)`, `RulesetVersion.emptyFor(CatalogVersion)`.
  - `record UnitCheck(String locator, String parentLocator, boolean schemaValid)`.
  - `record DraftSnapshot(UUID draftId, DraftState state, long version, RecordedInstant createdAt, MemberRun run, boolean runSucceeded, int recordedUnitCount, List<UnitCheck> units)`.
  - `DraftValidator.check(DraftSnapshot, List<MemberRun> currentMembers)` → `List<FindingCode>` in enum order.

- [ ] **Step 1: Write the failing tests.**

`KernelTypesTest.java` line 101 — replace `assertThat(CatalogVersionId.random().value()).isNotNull();` with:

```java
        assertThat(CatalogVersionId.of("catalog_2026_11_26_1").value()).isEqualTo("catalog_2026_11_26_1");
        assertThatThrownBy(() -> CatalogVersionId.of("catalog_2026_11_26_0")).isInstanceOf(IllegalArgumentException.class);
```

`DraftTransitionTest.java`:

```java
@Implements({"FR-07", "AGT-05"})
class DraftTransitionTest {
    @Test
    @Tag("FR-07")
    @Tag("AGT-05")
    void FR07_AGT05_onlyTheReviewPathReachesPublishedAndIllegalMovesThrow() {
        DraftTransition.require(DraftState.DRAFT_PARSED, DraftState.VALIDATED);
        DraftTransition.require(DraftState.VALIDATED, DraftState.HUMAN_APPROVED);
        DraftTransition.require(DraftState.HUMAN_APPROVED, DraftState.PUBLISHED);
        for (DraftState pre : List.of(DraftState.DRAFT_PARSED, DraftState.VALIDATED, DraftState.HUMAN_APPROVED)) {
            DraftTransition.require(pre, DraftState.REJECTED);
        }
        for (DraftState from : DraftState.values()) {
            for (DraftState to : DraftState.values()) {
                if (from.canMoveTo(to)) {
                    continue;
                }
                assertThatThrownBy(() -> DraftTransition.require(from, to))
                        .isInstanceOfSatisfying(ReviewException.class,
                                e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION));
            }
        }
        assertThat(DraftState.DRAFT_PARSED.canMoveTo(DraftState.PUBLISHED)).isFalse();
        assertThat(DraftState.VALIDATED.canMoveTo(DraftState.PUBLISHED)).isFalse();
        assertThat(DraftState.REJECTED.isTerminal()).isTrue();
    }

    @Test
    @Tag("FR-07")
    void FR07_reviewExceptionsCarryTheCodeOnly() {
        ReviewException e = new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE, new IllegalStateException("secret text"));
        assertThat(e.getMessage()).isEqualTo("CONCURRENT_UPDATE");
        assertThat(ReviewAction.PUBLISH.requiredRole()).isEqualTo(ReviewRole.CATALOG_PUBLISHER);
        assertThat(List.of(ReviewAction.VALIDATE, ReviewAction.APPROVE, ReviewAction.REJECT))
                .allSatisfy(a -> assertThat(a.requiredRole()).isEqualTo(ReviewRole.CATALOG_REVIEWER));
    }
}
```

`ReviewDecisionTest.java`:

```java
@Implements({"DATA-18"})
class ReviewDecisionTest {
    static final UUID DRAFT = UUID.fromString("5f0e8c2a-1b7d-4c55-9a43-0c1d2e3f4a5b");
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z"));

    static ReviewDecision decision(ReviewAction action, ReviewOutcome outcome, RejectReason reason, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), DRAFT, action, outcome, "reviewer-1", action.requiredRole(), AT,
                reason, findings);
    }

    @Test
    @Tag("DATA-18")
    void DATA18_oneReviewRecordCarriesActionOutcomeActorRoleTimeReasonAndFindings() {
        ReviewDecision failed = decision(ReviewAction.VALIDATE, ReviewOutcome.FAILED, null,
                List.of(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.LOCATOR_MISSING));
        assertThat(failed.findings()).containsExactly(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.LOCATOR_MISSING);
        assertThat(decision(ReviewAction.REJECT, ReviewOutcome.SUCCEEDED, RejectReason.OUT_OF_SCOPE, List.of()).reason())
                .isEqualTo(RejectReason.OUT_OF_SCOPE);
        assertThat(failed.toString()).doesNotContain("reviewer-1");

        assertThatThrownBy(() -> decision(ReviewAction.REJECT, ReviewOutcome.SUCCEEDED, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.APPROVE, ReviewOutcome.SUCCEEDED, RejectReason.OTHER, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.PUBLISH, ReviewOutcome.FAILED, null, List.of(FindingCode.CURRENT_CONFLICT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.VALIDATE, ReviewOutcome.FAILED, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, null, List.of(FindingCode.LOCATOR_MISSING)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.PUBLISH, ReviewOutcome.SUCCEEDED,
                "p", ReviewRole.CATALOG_REVIEWER, AT, null, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.APPROVE, ReviewOutcome.SUCCEEDED,
                " ", ReviewRole.CATALOG_REVIEWER, AT, null, List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
```

`VersionRecordsTest.java`:

```java
@Implements({"INV-01", "AGT-22", "NORM-17"})
class VersionRecordsTest {
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z"));
    static final ContentHash H1 = ContentHash.parse("sha256:" + "a".repeat(64));
    static final ContentHash H2 = ContentHash.parse("sha256:" + "b".repeat(64));

    static MemberRun run(String source, String request, ContentHash hash) {
        return new MemberRun(UUID.randomUUID(), SourceId.of(source), request, hash);
    }

    @Test
    @Tag("INV-01")
    @Tag("AGT-22")
    void INV01_AGT22_versionRecordsAreImmutableAndSharedCatalogScoped() {
        CatalogVersionId id = CatalogVersionId.on(LocalDate.of(2026, 11, 26), 3);
        assertThat(id.value()).isEqualTo("catalog_2026_11_26_3");
        assertThat(RulesetVersionId.boundTo(id).value()).isEqualTo("ruleset_2026_11_26_3");
        List<UUID> members = new ArrayList<>(List.of(UUID.randomUUID()));
        CatalogVersion version = new CatalogVersion(id, UUID.randomUUID(), null, members, "publisher-1", AT,
                Scope.sharedCatalog());
        members.clear();
        assertThat(version.memberRunIds()).hasSize(1);
        assertThatThrownBy(() -> version.memberRunIds().add(UUID.randomUUID()))
                .isInstanceOf(UnsupportedOperationException.class);
        RulesetVersion ruleset = RulesetVersion.emptyFor(version);
        assertThat(ruleset.ruleCount()).isZero();
        assertThat(ruleset.catalogVersionId()).isEqualTo(id);
        assertThat(ruleset.scope()).isEqualTo(Scope.sharedCatalog());

        Scope tenant = Scope.tenant(TenantId.of("0b6d1c1e-8c1e-4f43-9d55-1f0d0a7f3c21"));
        assertThatThrownBy(() -> new CatalogVersion(id, UUID.randomUUID(), null, List.of(UUID.randomUUID()), "p", AT, tenant))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.boundTo(id), id, 0, tenant))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.boundTo(id), id, 1, Scope.sharedCatalog()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.of("ruleset_2026_11_26_4"), id, 0, Scope.sharedCatalog()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CatalogVersion(id, UUID.randomUUID(), null, List.of(), "p", AT, Scope.sharedCatalog()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CatalogVersionId.on(LocalDate.of(2026, 11, 26), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CatalogVersionId.of("catalog_2026_1_26_1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RulesetVersionId.of("catalog_2026_11_26_1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("NORM-17")
    void NORM17_membershipReplacesTheSameRequestAndKeepsTheRest() {
        MemberRun nistOld = run("nist-sp-800-53-r5", "catalog", H1);
        MemberRun hipaa = run("hipaa-45-cfr", "part-164", H1);
        MemberRun nistNew = run("nist-sp-800-53-r5", "catalog", H2);

        assertThat(CatalogMembership.next(List.of(), nistOld)).containsExactly(nistOld.runId());
        assertThat(CatalogMembership.next(List.of(nistOld, hipaa), nistNew)).containsExactly(hipaa.runId(), nistNew.runId());
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), run("nist-sp-800-53-r5", "catalog", H1))).isTrue();
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), nistNew)).isFalse();
        assertThatThrownBy(() -> CatalogMembership.next(List.of(nistOld), nistOld)).isInstanceOf(IllegalArgumentException.class);
    }
}
```

`DraftValidatorTest.java` (one test per finding code, plus the clean case):

```java
@Implements({"NORM-16"})
class DraftValidatorTest {
    static final ContentHash H1 = ContentHash.parse("sha256:" + "a".repeat(64));
    static final MemberRun RUN = new MemberRun(UUID.randomUUID(), SourceId.of("nist-sp-800-53-r5"), "catalog", H1);

    static DraftSnapshot draft(boolean runSucceeded, UnitCheck... units) {
        return new DraftSnapshot(UUID.randomUUID(), DraftState.DRAFT_PARSED, 0,
                new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z")), RUN, runSucceeded, units.length, List.of(units));
    }

    static final UnitCheck ROOT = new UnitCheck("nist:ac-1", null, true);
    static final UnitCheck CHILD = new UnitCheck("nist:ac-1_smt", "nist:ac-1", true);

    @Test
    @Tag("NORM-16")
    void NORM16_aCleanDraftHasNoFindings() {
        assertThat(DraftValidator.check(draft(true, ROOT, CHILD), List.of())).isEmpty();
    }

    @Test
    @Tag("NORM-16")
    void NORM16_runNotSucceeded() {
        assertThat(DraftValidator.check(draft(false, ROOT), List.of())).containsExactly(FindingCode.RUN_NOT_SUCCEEDED);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_unitSchemaInvalid() {
        assertThat(DraftValidator.check(draft(true, ROOT, new UnitCheck("nist:ac-2", null, false)), List.of()))
                .containsExactly(FindingCode.UNIT_SCHEMA_INVALID);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_locatorMissing() {
        assertThat(DraftValidator.check(draft(true, ROOT, new UnitCheck("nist:ac-9_smt", "nist:ac-9", true)), List.of()))
                .containsExactly(FindingCode.LOCATOR_MISSING);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_duplicateCitation() {
        assertThat(DraftValidator.check(draft(true, ROOT, new UnitCheck("nist:ac-1", null, true)), List.of()))
                .containsExactly(FindingCode.DUPLICATE_CITATION);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_currentConflictAndFindingsComeInCodeOrder() {
        MemberRun sameContent = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), H1);
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(sameContent))).containsExactly(FindingCode.CURRENT_CONFLICT);
        assertThat(DraftValidator.check(draft(false, ROOT, new UnitCheck("nist:ac-1", "nist:zz", false)), List.of(sameContent)))
                .containsExactly(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.UNIT_SCHEMA_INVALID,
                        FindingCode.LOCATOR_MISSING, FindingCode.DUPLICATE_CITATION, FindingCode.CURRENT_CONFLICT);
    }
}
```

- [ ] **Step 2: Run them and see them fail.** `... -pl comply-core -am test -Dtest='DraftTransitionTest,ReviewDecisionTest,VersionRecordsTest,DraftValidatorTest,KernelTypesTest' -Dsurefire.failIfNoSpecifiedTests=false` → compilation failure (types missing).

- [ ] **Step 3: Implement.**

`shared/domain/CatalogVersionId.java`:

```java
/** {@code catalog_<yyyy>_<mm>_<dd>_<n>}: the UTC publication date and that day's sequence, n >= 1 (spec §3). */
@Implements({"NORM-17", "INV-01"})
public record CatalogVersionId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^catalog_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*$");

    public CatalogVersionId {
        if (value == null || value.length() > 64 || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("catalog version id must match " + FORMAT.pattern());
        }
    }

    public static CatalogVersionId of(String value) {
        return new CatalogVersionId(value);
    }

    public static CatalogVersionId on(LocalDate day, int sequence) {
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be at least 1");
        }
        return new CatalogVersionId(String.format(Locale.ROOT, "catalog_%04d_%02d_%02d_%d",
                day.getYear(), day.getMonthValue(), day.getDayOfMonth(), sequence));
    }
}
```

`shared/domain/RulesetVersionId.java`:

```java
/** {@code ruleset_<yyyy>_<mm>_<dd>_<n>}: always the same date and n as the catalog version it binds. */
@Implements({"NORM-17", "INV-01"})
public record RulesetVersionId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^ruleset_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*$");

    public RulesetVersionId {
        if (value == null || value.length() > 64 || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("ruleset version id must match " + FORMAT.pattern());
        }
    }

    public static RulesetVersionId of(String value) {
        return new RulesetVersionId(value);
    }

    public static RulesetVersionId boundTo(CatalogVersionId catalog) {
        return new RulesetVersionId("ruleset_" + catalog.value().substring("catalog_".length()));
    }
}
```

`review/domain/ReviewErrorCode.java`:

```java
/** Fixed workflow error codes (spec §6). HTTP statuses are mapped in the API only. */
@Implements({"SCAN-23", "AC-06"})
public enum ReviewErrorCode {
    NOT_OPERATOR,
    MISSING_ROLE,
    SEPARATION_OF_DUTIES,
    DRAFT_NOT_FOUND,
    ILLEGAL_TRANSITION,
    CONCURRENT_UPDATE,
    PUBLICATION_CONFLICT,
    UNAVAILABLE
}
```

`review/domain/ReviewException.java`:

```java
/** The message is the code only: never document text, SQL or a cause's message (OBS-03). */
@Implements({"SCAN-23", "AC-06", "OBS-03"})
public final class ReviewException extends RuntimeException {
    private final ReviewErrorCode code;

    public ReviewException(ReviewErrorCode code) {
        this(code, null);
    }

    public ReviewException(ReviewErrorCode code, Throwable cause) {
        super(Objects.requireNonNull(code, "code").name(), cause);
        this.code = code;
    }

    public ReviewErrorCode code() {
        return code;
    }
}
```

`review/domain/DraftTransition.java`:

```java
/** Every draft state change goes through here; DraftState.canMoveTo is the single source of legal moves. */
@Implements({"FR-07", "AGT-05"})
public final class DraftTransition {
    private DraftTransition() {
    }

    public static void require(DraftState from, DraftState to) {
        if (!from.canMoveTo(to)) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
    }
}
```

`review/domain/ReviewRole.java`, `ReviewOutcome.java`, `FindingCode.java`, `RejectReason.java`, `CatalogVersionStatus.java`:

```java
@Implements({"SCAN-23"})
public enum ReviewRole {
    CATALOG_REVIEWER,
    CATALOG_PUBLISHER
}
```

```java
@Implements({"DATA-18"})
public enum ReviewOutcome {
    SUCCEEDED,
    FAILED
}
```

```java
/** Fixed validation finding codes (spec §5), in the order the validator reports them. Never document text. */
@Implements({"NORM-16", "OBS-03"})
public enum FindingCode {
    RUN_NOT_SUCCEEDED,
    UNIT_SCHEMA_INVALID,
    LOCATOR_MISSING,
    DUPLICATE_CITATION,
    CURRENT_CONFLICT
}
```

```java
/** Fixed reject reasons; free text is not accepted (OBS-03). */
@Implements({"DATA-18", "OBS-03"})
public enum RejectReason {
    SOURCE_DEFECT,
    PARSER_DEFECT,
    SUPERSEDED_BY_NEWER_DRAFT,
    OUT_OF_SCOPE,
    OTHER
}
```

```java
/** Append-only status rows for a catalog version; the version row itself never changes (INV-01). */
@Implements({"INV-01", "ING-19"})
public enum CatalogVersionStatus {
    PUBLISHED,
    SUPERSEDED
}
```

`review/domain/ReviewAction.java`:

```java
@Implements({"SCAN-23", "DATA-18"})
public enum ReviewAction {
    VALIDATE(ReviewRole.CATALOG_REVIEWER),
    APPROVE(ReviewRole.CATALOG_REVIEWER),
    REJECT(ReviewRole.CATALOG_REVIEWER),
    PUBLISH(ReviewRole.CATALOG_PUBLISHER);

    private final ReviewRole requiredRole;

    ReviewAction(ReviewRole requiredRole) {
        this.requiredRole = requiredRole;
    }

    public ReviewRole requiredRole() {
        return requiredRole;
    }
}
```

`review/domain/ReviewDecision.java`:

```java
/** The one general review record (DATA-18). Insert-only. */
@Implements({"DATA-18", "FR-07", "AGT-05"})
public record ReviewDecision(UUID decisionId, UUID draftId, ReviewAction action, ReviewOutcome outcome, String subjectRef,
                             ReviewRole role, RecordedInstant decidedAt, RejectReason reason, List<FindingCode> findings) {
    public ReviewDecision {
        Objects.requireNonNull(decisionId, "decisionId");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(decidedAt, "decidedAt");
        findings = List.copyOf(findings);
        if (subjectRef == null || subjectRef.isBlank() || subjectRef.length() > 200) {
            throw new IllegalArgumentException("subjectRef must be 1..200 characters");
        }
        if (role != action.requiredRole()) {
            throw new IllegalArgumentException("role does not match the action");
        }
        if ((action == ReviewAction.REJECT) != (reason != null)) {
            throw new IllegalArgumentException("a reason is required for REJECT and only for REJECT");
        }
        if (outcome == ReviewOutcome.FAILED && action != ReviewAction.VALIDATE) {
            throw new IllegalArgumentException("only VALIDATE can fail");
        }
        if ((outcome == ReviewOutcome.FAILED) != !findings.isEmpty()) {
            throw new IllegalArgumentException("findings are required for a failed VALIDATE and only then");
        }
    }

    /** Never prints the subject reference (OBS-03). */
    @Override
    public String toString() {
        return "ReviewDecision[decisionId=" + decisionId + ", action=" + action + ", outcome=" + outcome + "]";
    }
}
```

`review/domain/MemberRun.java`:

```java
/** A normalization run as a catalog member: lineage only, never content (DATA-23). */
@Implements({"NORM-17"})
public record MemberRun(UUID runId, SourceId sourceId, String requestKey, ContentHash contentHash) {
    public MemberRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(contentHash, "contentHash");
    }

    boolean sameRequest(MemberRun other) {
        return sourceId.equals(other.sourceId) && requestKey.equals(other.requestKey);
    }
}
```

`review/domain/CatalogMembership.java`:

```java
/** A catalog version is cumulative: one run per (source, request key), the newest published one (decision 1). */
@Implements({"NORM-17", "NORM-16"})
public final class CatalogMembership {
    private CatalogMembership() {
    }

    public static boolean conflicts(List<MemberRun> current, MemberRun candidate) {
        return current.stream().anyMatch(m -> m.sameRequest(candidate) && m.contentHash().equals(candidate.contentHash()));
    }

    public static List<UUID> next(List<MemberRun> current, MemberRun added) {
        if (current.stream().anyMatch(m -> m.runId().equals(added.runId()))) {
            throw new IllegalArgumentException("run is already a member");
        }
        List<UUID> next = new ArrayList<>();
        for (MemberRun member : current) {
            if (!member.sameRequest(added)) {
                next.add(member.runId());
            }
        }
        next.add(added.runId());
        return List.copyOf(next);
    }
}
```

`review/domain/CatalogVersion.java`:

```java
/** Immutable published catalog version (INV-01). Scope is explicit and always the shared catalog (AGT-22, INV-06). */
@Implements({"INV-01", "AGT-22", "NORM-17", "DATA-11"})
public record CatalogVersion(CatalogVersionId id, UUID draftId, CatalogVersionId previous, List<UUID> memberRunIds,
                             String publishedBy, RecordedInstant publishedAt, Scope scope) {
    public CatalogVersion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(publishedAt, "publishedAt");
        memberRunIds = List.copyOf(memberRunIds);
        if (memberRunIds.isEmpty() || Set.copyOf(memberRunIds).size() != memberRunIds.size()) {
            throw new IllegalArgumentException("members must be non-empty and distinct");
        }
        if (publishedBy == null || publishedBy.isBlank() || publishedBy.length() > 200) {
            throw new IllegalArgumentException("publishedBy must be 1..200 characters");
        }
        if (!(scope instanceof Scope.SharedCatalog)) {
            throw new IllegalArgumentException("a catalog version is shared-catalog scoped");
        }
    }

    @Override
    public String toString() {
        return "CatalogVersion[id=" + id.value() + ", members=" + memberRunIds.size() + "]";
    }
}
```

`review/domain/RulesetVersion.java`:

```java
/** Binds exactly one catalog version. P3a rulesets hold zero rules by design until rules exist (spec §1). */
@Implements({"INV-01", "AGT-22", "NORM-17", "DATA-11"})
public record RulesetVersion(RulesetVersionId id, CatalogVersionId catalogVersionId, int ruleCount, Scope scope) {
    public RulesetVersion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(catalogVersionId, "catalogVersionId");
        if (!id.equals(RulesetVersionId.boundTo(catalogVersionId))) {
            throw new IllegalArgumentException("ruleset id must match its catalog version");
        }
        if (ruleCount != 0) {
            throw new IllegalArgumentException("P3a rulesets are empty");
        }
        if (!(scope instanceof Scope.SharedCatalog)) {
            throw new IllegalArgumentException("a ruleset version is shared-catalog scoped");
        }
    }

    public static RulesetVersion emptyFor(CatalogVersion catalog) {
        return new RulesetVersion(RulesetVersionId.boundTo(catalog.id()), catalog.id(), 0, Scope.sharedCatalog());
    }
}
```

`review/domain/UnitCheck.java` and `DraftSnapshot.java`:

```java
/** One unit as the validator sees it: citation locators and a precomputed canonical-schema result (decision 9). */
@Implements({"NORM-16"})
public record UnitCheck(String locator, String parentLocator, boolean schemaValid) {
    public UnitCheck {
        Objects.requireNonNull(locator, "locator");
    }
}
```

```java
/** A draft with its run and units, as loaded for validation. */
@Implements({"NORM-16"})
public record DraftSnapshot(UUID draftId, DraftState state, long version, RecordedInstant createdAt, MemberRun run,
                            boolean runSucceeded, int recordedUnitCount, List<UnitCheck> units) {
    public DraftSnapshot {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(run, "run");
        units = List.copyOf(units);
    }
}
```

`review/domain/DraftValidator.java`:

```java
/** Spec §5, catalog part. Returns fixed finding codes in declaration order; never document text (OBS-03). */
@Implements({"NORM-16", "OBS-03"})
public final class DraftValidator {
    private DraftValidator() {
    }

    public static List<FindingCode> check(DraftSnapshot draft, List<MemberRun> currentMembers) {
        Set<String> locators = new HashSet<>();
        boolean duplicate = false;
        for (UnitCheck unit : draft.units()) {
            duplicate |= !locators.add(unit.locator());
        }
        List<FindingCode> findings = new ArrayList<>();
        if (!draft.runSucceeded()) {
            findings.add(FindingCode.RUN_NOT_SUCCEEDED);
        }
        if (draft.units().stream().anyMatch(u -> !u.schemaValid())) {
            findings.add(FindingCode.UNIT_SCHEMA_INVALID);
        }
        if (draft.units().stream().anyMatch(u -> u.parentLocator() != null && !locators.contains(u.parentLocator()))) {
            findings.add(FindingCode.LOCATOR_MISSING);
        }
        if (duplicate) {
            findings.add(FindingCode.DUPLICATE_CITATION);
        }
        if (CatalogMembership.conflicts(currentMembers, draft.run())) {
            findings.add(FindingCode.CURRENT_CONFLICT);
        }
        return List.copyOf(findings);
    }
}
```

- [ ] **Step 4: Run them and see them pass.** Same command as Step 2 → PASS. Then `... -pl comply-core -am verify -Dcomply.phase=P2b` and `... -pl comply-traceability-check -am verify -Dcomply.phase=P2b` (ArchitectureTest: `review` must not reach `normalization`) → PASS.

- [ ] **Step 5: Commit.**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/CatalogVersionId.java platform/comply-core/src/main/java/io/github/mjh5153/comply/shared/domain/RulesetVersionId.java platform/comply-core/src/main/java/io/github/mjh5153/comply/review/domain platform/comply-core/src/test/java/io/github/mjh5153/comply/review/domain platform/comply-core/src/test/java/io/github/mjh5153/comply/shared/domain/KernelTypesTest.java
git commit -m "Add the review domain: transitions, review record, version ids and records, validator"
```

PROC-04 note: `KernelTypesTest:101` replaces a not-null check on a random UUID id with an exact-value check plus a malformed-id rejection (stronger).

## Task 3: Core review and publication services

**Files:**
- Create (all in `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/`): `ReviewActor.java`, `ReviewResult.java`, `ReviewService.java`, `PublicationService.java`
- Create (all in `.../review/application/port/`): `DraftRepository.java`, `ReviewDecisionRepository.java`, `PublicationRepository.java`, `PublicationTx.java`, `LockedDraft.java`, `RunRecord.java`, `CurrentPointer.java`, `ReviewTelemetry.java`, `ReviewMetricsSource.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/ReviewFakes.java`, `ReviewServiceTest.java`, `PublicationServiceTest.java`

**Interfaces:**
- Consumes: everything Task 2 produces; `AuditEvent(UUID auditId, Scope scope, String actorRef, String action, String targetType, String targetRef, String targetVersion, AuditOutcome outcome, Instant occurredAt, String traceRef)` and `AuditOutcome` (`audit.domain`, existing).
- Produces (used by Tasks 4–6):
  - `record ReviewActor(String subjectRef, Set<ReviewRole> roles)` with `void require(ReviewAction)`.
  - `record ReviewResult(UUID draftId, DraftState state, long version, ReviewOutcome outcome, List<FindingCode> findings, CatalogVersionId catalogVersionId, RulesetVersionId rulesetVersionId)`.
  - `ReviewService(DraftRepository, ReviewDecisionRepository, ReviewTelemetry, Clock)`: `validate(UUID, ReviewActor)`, `approve(UUID, ReviewActor)`, `reject(UUID, ReviewActor, RejectReason)`.
  - `PublicationService(PublicationRepository, ReviewTelemetry, Clock)`: `publish(UUID, ReviewActor)`.
  - Ports exactly as written in Step 3. `PublicationTx` method order is the publication order; Task 4's atomicity test injects a failure at each write method.
  - `ReviewTelemetry.observe(ReviewAction action, UUID draftId, String subjectRef, RejectReason reason, Supplier<ReviewResult> work)`.
  - `ReviewMetricsSource`: `Map<DraftState, Instant> oldestUnpublished()` and `Optional<Duration> lastPublicationLag()`.

- [ ] **Step 1: Write the test fakes.** `ReviewFakes.java` (test source, package `io.github.mjh5153.comply.review.application`):

```java
/** In-memory ports for the service tests. Rollback is not modelled here; Task 4 proves atomicity on PostgreSQL. */
final class ReviewFakes {
    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final ReviewTelemetry DIRECT = (action, draftId, subjectRef, reason, work) -> work.get();

    private ReviewFakes() {
    }

    static ReviewActor reviewer(String subject) {
        return new ReviewActor(subject, Set.of(ReviewRole.CATALOG_REVIEWER));
    }

    static ReviewActor publisher(String subject) {
        return new ReviewActor(subject, Set.of(ReviewRole.CATALOG_PUBLISHER));
    }

    static MemberRun run(String source, String request, char hash) {
        return new MemberRun(UUID.randomUUID(), SourceId.of(source), request,
                ContentHash.parse("sha256:" + String.valueOf(hash).repeat(64)));
    }

    static final class Store implements DraftRepository, ReviewDecisionRepository, PublicationRepository, PublicationTx {
        final Map<UUID, DraftSnapshot> drafts = new LinkedHashMap<>();
        final Map<UUID, MemberRun> runs = new HashMap<>();
        final List<ReviewDecision> decisions = new ArrayList<>();
        final List<CatalogVersion> catalogs = new ArrayList<>();
        final List<RulesetVersion> rulesets = new ArrayList<>();
        final List<AuditEvent> audits = new ArrayList<>();
        final List<String> statuses = new ArrayList<>();
        final Map<CatalogVersionId, List<MemberRun>> members = new HashMap<>();
        CatalogVersionId pointer;
        RulesetVersionId rulesetPointer;
        long pointerVersion;
        int storedUnitDelta;
        boolean loseNextCompareAndSet;

        UUID add(DraftState state, MemberRun run, boolean runSucceeded, UnitCheck... units) {
            UUID id = UUID.randomUUID();
            runs.put(run.runId(), run);
            drafts.put(id, new DraftSnapshot(id, state, 0, new RecordedInstant(NOW), run, runSucceeded, units.length,
                    List.of(units)));
            return id;
        }

        UUID addClean(MemberRun run) {
            return add(DraftState.DRAFT_PARSED, run, true, new UnitCheck("nist:ac-1", null, true));
        }

        DraftState state(UUID draftId) {
            return drafts.get(draftId).state();
        }

        private boolean move(UUID draftId, long expected, DraftState from, DraftState to) {
            DraftSnapshot d = drafts.get(draftId);
            if (loseNextCompareAndSet || d == null || d.version() != expected || d.state() != from) {
                loseNextCompareAndSet = false;
                return false;
            }
            drafts.put(draftId, new DraftSnapshot(draftId, to, expected + 1, d.createdAt(), d.run(), d.runSucceeded(),
                    d.recordedUnitCount(), d.units()));
            return true;
        }

        @Override
        public Optional<DraftSnapshot> snapshot(UUID draftId) {
            return Optional.ofNullable(drafts.get(draftId));
        }

        @Override
        public List<MemberRun> currentMembers() {
            return pointer == null ? List.of() : members.get(pointer);
        }

        @Override
        public boolean decide(ReviewDecision decision, long expectedVersion, DraftState from, DraftState to) {
            if (!move(decision.draftId(), expectedVersion, from, to)) {
                return false;
            }
            decisions.add(decision);
            return true;
        }

        @Override
        public void record(ReviewDecision decision) {
            decisions.add(decision);
        }

        @Override
        public <T> T inTransaction(Function<PublicationTx, T> work) {
            return work.apply(this);
        }

        @Override
        public Optional<LockedDraft> lockDraft(UUID draftId) {
            return snapshot(draftId).map(d -> new LockedDraft(d.draftId(), d.run().runId(), d.state(), d.version()));
        }

        @Override
        public Optional<String> approverOf(UUID draftId) {
            String approver = null;
            for (ReviewDecision d : decisions) {
                if (d.draftId().equals(draftId) && d.action() == ReviewAction.APPROVE) {
                    approver = d.subjectRef();
                }
            }
            return Optional.ofNullable(approver);
        }

        @Override
        public RunRecord run(UUID runId) {
            DraftSnapshot d = drafts.values().stream().filter(s -> s.run().runId().equals(runId)).findFirst().orElseThrow();
            return new RunRecord(d.run(), d.runSucceeded(), d.recordedUnitCount());
        }

        @Override
        public int storedUnitCount(UUID runId) {
            return run(runId).recordedUnitCount() + storedUnitDelta;
        }

        @Override
        public CurrentPointer currentPointer() {
            return new CurrentPointer(pointer, pointerVersion);
        }

        @Override
        public List<MemberRun> membersOf(CatalogVersionId id) {
            return members.get(id);
        }

        @Override
        public int nextCatalogSequence(LocalDate day) {
            return catalogs.size() + 1;
        }

        @Override
        public void insertCatalogVersion(CatalogVersion version) {
            catalogs.add(version);
        }

        @Override
        public void insertMembers(CatalogVersion version) {
            members.put(version.id(), version.memberRunIds().stream().map(runs::get).collect(Collectors.toList()));
        }

        @Override
        public void insertRulesetVersion(RulesetVersion version) {
            rulesets.add(version);
        }

        @Override
        public void audit(AuditEvent event) {
            audits.add(event);
        }

        @Override
        public void appendStatus(CatalogVersionId id, CatalogVersionStatus status, RecordedInstant at) {
            statuses.add(id.value() + ":" + status);
        }

        @Override
        public boolean casPointer(long expectedVersion, CatalogVersionId catalog, RulesetVersionId ruleset) {
            if (expectedVersion != pointerVersion) {
                return false;
            }
            pointer = catalog;
            rulesetPointer = ruleset;
            pointerVersion++;
            return true;
        }

        @Override
        public boolean casDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
            return move(draftId, expectedVersion, from, to);
        }

        @Override
        public void insertDecision(ReviewDecision decision) {
            decisions.add(decision);
        }
    }
}
```

- [ ] **Step 2: Write the failing tests.**

`ReviewServiceTest.java`:

```java
@Implements({"FR-07", "AGT-05", "DATA-18"})
class ReviewServiceTest {
    final ReviewFakes.Store store = new ReviewFakes.Store();
    final ReviewService service = new ReviewService(store, store, ReviewFakes.DIRECT, ReviewFakes.CLOCK);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");

    static void assertCode(ThrowingCallable call, ReviewErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ReviewException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    @Tag("FR-07")
    @Tag("AGT-05")
    void FR07_AGT05_approveMovesValidatedToHumanApprovedAndRecordsTheApprover() {
        UUID draft = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));

        assertCode(() -> service.approve(draft, reviewer), ReviewErrorCode.ILLEGAL_TRANSITION);
        ReviewResult validated = service.validate(draft, reviewer);
        assertThat(validated.state()).isEqualTo(DraftState.VALIDATED);
        assertThat(validated.version()).isEqualTo(1);
        assertThat(validated.outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);

        ReviewResult approved = service.approve(draft, reviewer);
        assertThat(approved.state()).isEqualTo(DraftState.HUMAN_APPROVED);
        assertThat(approved.version()).isEqualTo(2);
        assertThat(store.approverOf(draft)).contains("reviewer-1");
        assertThat(store.decisions).extracting(ReviewDecision::action)
                .containsExactly(ReviewAction.VALIDATE, ReviewAction.APPROVE);
        assertThat(store.decisions).allSatisfy(d -> assertThat(d.role()).isEqualTo(ReviewRole.CATALOG_REVIEWER));

        assertCode(() -> service.approve(UUID.randomUUID(), reviewer), ReviewErrorCode.DRAFT_NOT_FOUND);
        assertCode(() -> service.approve(draft, ReviewFakes.publisher("p")), ReviewErrorCode.MISSING_ROLE);
    }

    @Test
    @Tag("FR-07")
    @Tag("DATA-18")
    void FR07_DATA18_aFailedValidationRecordsFindingsAndLeavesTheDraftWhereItWas() {
        UUID draft = store.add(DraftState.DRAFT_PARSED, ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'), false,
                new UnitCheck("nist:ac-1", null, true));

        ReviewResult result = service.validate(draft, reviewer);

        assertThat(result.outcome()).isEqualTo(ReviewOutcome.FAILED);
        assertThat(result.findings()).containsExactly(FindingCode.RUN_NOT_SUCCEEDED);
        assertThat(result.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(store.state(draft)).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(store.decisions).singleElement().satisfies(d -> {
            assertThat(d.outcome()).isEqualTo(ReviewOutcome.FAILED);
            assertThat(d.findings()).containsExactly(FindingCode.RUN_NOT_SUCCEEDED);
        });
    }

    @Test
    @Tag("FR-07")
    @Tag("DATA-18")
    void FR07_DATA18_rejectNeedsAFixedReasonAndIsTerminal() {
        UUID draft = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));

        assertThatThrownBy(() -> service.reject(draft, reviewer, null)).isInstanceOf(NullPointerException.class);
        ReviewResult rejected = service.reject(draft, reviewer, RejectReason.SOURCE_DEFECT);

        assertThat(rejected.state()).isEqualTo(DraftState.REJECTED);
        assertThat(store.decisions).singleElement().satisfies(d -> assertThat(d.reason()).isEqualTo(RejectReason.SOURCE_DEFECT));
        assertCode(() -> service.validate(draft, reviewer), ReviewErrorCode.ILLEGAL_TRANSITION);
    }

    @Test
    @Tag("FR-07")
    void FR07_aLostCompareAndSetIsAConcurrentUpdateAndRecordsNothing() {
        UUID draft = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        store.loseNextCompareAndSet = true;

        assertCode(() -> service.validate(draft, reviewer), ReviewErrorCode.CONCURRENT_UPDATE);
        assertThat(store.decisions).isEmpty();
        assertThat(store.state(draft)).isEqualTo(DraftState.DRAFT_PARSED);
    }
}
```

`PublicationServiceTest.java`:

```java
@Implements({"AGT-05", "FR-07", "SCAN-23", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "ING-19"})
class PublicationServiceTest {
    final ReviewFakes.Store store = new ReviewFakes.Store();
    final ReviewService review = new ReviewService(store, store, ReviewFakes.DIRECT, ReviewFakes.CLOCK);
    final PublicationService publication = new PublicationService(store, ReviewFakes.DIRECT, ReviewFakes.CLOCK);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");
    final ReviewActor publisher = ReviewFakes.publisher("publisher-1");

    UUID approved(MemberRun run) {
        UUID draft = store.addClean(run);
        review.validate(draft, reviewer);
        review.approve(draft, reviewer);
        return draft;
    }

    @Test
    @Tag("AGT-05")
    @Tag("FR-07")
    void AGT05_FR07_onlyAHumanApprovedDraftCanBePublished() {
        UUID parsed = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        ReviewServiceTest.assertCode(() -> publication.publish(parsed, publisher), ReviewErrorCode.ILLEGAL_TRANSITION);
        review.validate(parsed, reviewer);
        ReviewServiceTest.assertCode(() -> publication.publish(parsed, publisher), ReviewErrorCode.ILLEGAL_TRANSITION);
        ReviewServiceTest.assertCode(() -> publication.publish(UUID.randomUUID(), publisher), ReviewErrorCode.DRAFT_NOT_FOUND);
        ReviewServiceTest.assertCode(() -> publication.publish(parsed, reviewer), ReviewErrorCode.MISSING_ROLE);
        assertThat(store.catalogs).isEmpty();
    }

    @Test
    @Tag("SCAN-23")
    void SCAN23_theApproverCannotPublishTheDraftTheyApproved() {
        UUID draft = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        ReviewActor both = new ReviewActor("reviewer-1", Set.of(ReviewRole.CATALOG_REVIEWER, ReviewRole.CATALOG_PUBLISHER));

        ReviewServiceTest.assertCode(() -> publication.publish(draft, both), ReviewErrorCode.SEPARATION_OF_DUTIES);
        assertThat(store.catalogs).isEmpty();
        assertThat(store.state(draft)).isEqualTo(DraftState.HUMAN_APPROVED);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_publishReverifiesTheRunAndItsStoredUnits() {
        UUID draft = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        store.storedUnitDelta = -1;
        ReviewServiceTest.assertCode(() -> publication.publish(draft, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        store.storedUnitDelta = 0;

        MemberRun first = ReviewFakes.run("hipaa-45-cfr", "part-164", 'b');
        publication.publish(approved(first), publisher);
        UUID sameContent = approved(new MemberRun(UUID.randomUUID(), first.sourceId(), first.requestKey(), first.contentHash()));
        ReviewServiceTest.assertCode(() -> publication.publish(sameContent, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.catalogs).hasSize(1);
    }

    @Test
    @Tag("NORM-17")
    @Tag("NORM-18")
    void NORM17_NORM18_publishCreatesCatalogAndEmptyRulesetVersionsAndAnAuditEvent() {
        MemberRun run = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a');
        UUID draft = approved(run);

        ReviewResult result = publication.publish(draft, publisher);

        assertThat(result.state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(result.version()).isEqualTo(3);
        assertThat(result.catalogVersionId().value()).isEqualTo("catalog_2026_11_26_1");
        assertThat(result.rulesetVersionId().value()).isEqualTo("ruleset_2026_11_26_1");
        assertThat(store.catalogs).singleElement().satisfies(c -> {
            assertThat(c.memberRunIds()).containsExactly(run.runId());
            assertThat(c.previous()).isNull();
            assertThat(c.publishedBy()).isEqualTo("publisher-1");
        });
        assertThat(store.rulesets).singleElement().satisfies(r -> assertThat(r.ruleCount()).isZero());
        assertThat(store.audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("catalog.publish");
            assertThat(a.targetType()).isEqualTo("catalog_version");
            assertThat(a.targetRef()).isEqualTo("catalog_2026_11_26_1");
            assertThat(a.targetVersion()).isEqualTo("ruleset_2026_11_26_1");
            assertThat(a.actorRef()).isEqualTo("publisher-1");
            assertThat(a.scope()).isEqualTo(Scope.sharedCatalog());
            assertThat(a.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
        });
        assertThat(store.decisions).last().satisfies(d -> {
            assertThat(d.action()).isEqualTo(ReviewAction.PUBLISH);
            assertThat(d.role()).isEqualTo(ReviewRole.CATALOG_PUBLISHER);
        });
    }

    @Test
    @Tag("NORM-19")
    @Tag("ING-19")
    void NORM19_ING19_publishAdvancesThePointerAndSupersedesThePrevious() {
        MemberRun nistOld = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a');
        MemberRun hipaa = ReviewFakes.run("hipaa-45-cfr", "part-164", 'b');
        MemberRun nistNew = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'c');

        publication.publish(approved(nistOld), publisher);
        publication.publish(approved(hipaa), publisher);
        ReviewResult third = publication.publish(approved(nistNew), publisher);

        assertThat(store.pointer).isEqualTo(third.catalogVersionId());
        assertThat(store.rulesetPointer).isEqualTo(third.rulesetVersionId());
        assertThat(store.pointerVersion).isEqualTo(3);
        assertThat(store.catalogs.get(2).previous()).isEqualTo(store.catalogs.get(1).id());
        assertThat(store.catalogs.get(2).memberRunIds()).containsExactly(hipaa.runId(), nistNew.runId());
        assertThat(store.statuses).containsExactly(
                "catalog_2026_11_26_1:PUBLISHED",
                "catalog_2026_11_26_1:SUPERSEDED", "catalog_2026_11_26_2:PUBLISHED",
                "catalog_2026_11_26_2:SUPERSEDED", "catalog_2026_11_26_3:PUBLISHED");

        UUID racing = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'd'));
        store.pointerVersion = 99;
        ReviewServiceTest.assertCode(() -> publication.publish(racing, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
    }
}
```

- [ ] **Step 3: Run them and see them fail.** `... -pl comply-core -am test -Dtest='ReviewServiceTest,PublicationServiceTest' -Dsurefire.failIfNoSpecifiedTests=false` → compilation failure.

- [ ] **Step 4: Implement the ports.** Package `io.github.mjh5153.comply.review.application.port`; each file carries `@Implements` as shown.

```java
@Implements({"FR-07", "NORM-16"})
public interface DraftRepository {
    Optional<DraftSnapshot> snapshot(UUID draftId);

    /** Members of the current published catalog version, empty before the first publication. */
    List<MemberRun> currentMembers();
}
```

```java
@Implements({"DATA-18", "FR-07"})
public interface ReviewDecisionRepository {
    /** In one transaction: compare-and-set the draft from (expectedVersion, from) to (version + 1, to), then insert the decision. False when the draft moved. */
    boolean decide(ReviewDecision decision, long expectedVersion, DraftState from, DraftState to);

    /** Insert a decision that does not move the draft (a failed VALIDATE). */
    void record(ReviewDecision decision);
}
```

```java
/** One SERIALIZABLE transaction under the publisher role (NORM-15, AGT-29). Rolls back on any exception. */
@Implements({"NORM-15", "AGT-29"})
public interface PublicationRepository {
    <T> T inTransaction(Function<PublicationTx, T> work);
}
```

```java
@Implements({"FR-07"})
public record LockedDraft(UUID draftId, UUID runId, DraftState state, long version) {
}
```

```java
@Implements({"NORM-16"})
public record RunRecord(MemberRun run, boolean succeeded, int recordedUnitCount) {
}
```

```java
/** catalogVersionId is null before the first publication; version starts at 0. */
@Implements({"ING-19", "NORM-19"})
public record CurrentPointer(CatalogVersionId catalogVersionId, long version) {
}
```

```java
/** The publication steps, in order (spec §4). Reads lock what they read. */
@Implements({"NORM-15", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "TF-12"})
public interface PublicationTx {
    Optional<LockedDraft> lockDraft(UUID draftId);

    Optional<String> approverOf(UUID draftId);

    RunRecord run(UUID runId);

    int storedUnitCount(UUID runId);

    CurrentPointer currentPointer();

    List<MemberRun> membersOf(CatalogVersionId catalogVersionId);

    int nextCatalogSequence(LocalDate day);

    void insertCatalogVersion(CatalogVersion version);

    void insertMembers(CatalogVersion version);

    void insertRulesetVersion(RulesetVersion version);

    void audit(AuditEvent event);

    void appendStatus(CatalogVersionId catalogVersionId, CatalogVersionStatus status, RecordedInstant at);

    boolean casPointer(long expectedVersion, CatalogVersionId catalog, RulesetVersionId ruleset);

    boolean casDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to);

    void insertDecision(ReviewDecision decision);
}
```

```java
/** Wraps one review action in a span, a log line and the outcome (OBS-08). Never sees document content. */
@Implements({"OBS-08"})
public interface ReviewTelemetry {
    ReviewResult observe(ReviewAction action, UUID draftId, String subjectRef, RejectReason reason,
                         Supplier<ReviewResult> work);
}
```

```java
@Implements({"OBS-08"})
public interface ReviewMetricsSource {
    /** Oldest created_at among drafts in DRAFT_PARSED, VALIDATED and HUMAN_APPROVED; states with no draft are absent. */
    Map<DraftState, Instant> oldestUnpublished();

    /** published_at minus the draft's created_at for the current catalog version; empty before the first publication. */
    Optional<Duration> lastPublicationLag();
}
```

- [ ] **Step 5: Implement the services.** Package `io.github.mjh5153.comply.review.application`.

`ReviewActor.java`:

```java
/** An authenticated operator acting on the shared catalog. Built by the API from the principal (SCAN-23). */
@Implements({"SCAN-23"})
public record ReviewActor(String subjectRef, Set<ReviewRole> roles) {
    public ReviewActor {
        if (subjectRef == null || subjectRef.isBlank() || subjectRef.length() > 200) {
            throw new IllegalArgumentException("subjectRef must be 1..200 characters");
        }
        roles = Set.copyOf(roles);
    }

    public void require(ReviewAction action) {
        if (!roles.contains(action.requiredRole())) {
            throw new ReviewException(ReviewErrorCode.MISSING_ROLE);
        }
    }

    @Override
    public String toString() {
        return "ReviewActor[roles=" + roles + "]";
    }
}
```

`ReviewResult.java`:

```java
@Implements({"FR-07", "FR-13"})
public record ReviewResult(UUID draftId, DraftState state, long version, ReviewOutcome outcome, List<FindingCode> findings,
                           CatalogVersionId catalogVersionId, RulesetVersionId rulesetVersionId) {
    public ReviewResult {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(outcome, "outcome");
        findings = List.copyOf(findings);
    }
}
```

`ReviewService.java`:

```java
/** Validate, approve and reject: human-only, one review record per action (FR-07, AGT-05, DATA-18). */
@Implements({"FR-07", "AGT-05", "DATA-18", "NORM-16"})
public final class ReviewService {
    private final DraftRepository drafts;
    private final ReviewDecisionRepository decisions;
    private final ReviewTelemetry telemetry;
    private final Clock clock;

    public ReviewService(DraftRepository drafts, ReviewDecisionRepository decisions, ReviewTelemetry telemetry, Clock clock) {
        this.drafts = drafts;
        this.decisions = decisions;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    public ReviewResult validate(UUID draftId, ReviewActor actor) {
        return telemetry.observe(ReviewAction.VALIDATE, draftId, actor.subjectRef(), null, () -> {
            actor.require(ReviewAction.VALIDATE);
            DraftSnapshot draft = load(draftId);
            DraftTransition.require(draft.state(), DraftState.VALIDATED);
            List<FindingCode> findings = DraftValidator.check(draft, drafts.currentMembers());
            if (!findings.isEmpty()) {
                decisions.record(decision(draftId, ReviewAction.VALIDATE, ReviewOutcome.FAILED, actor, null, findings));
                return new ReviewResult(draftId, draft.state(), draft.version(), ReviewOutcome.FAILED, findings, null, null);
            }
            return move(draft, ReviewAction.VALIDATE, actor, null, DraftState.VALIDATED);
        });
    }

    public ReviewResult approve(UUID draftId, ReviewActor actor) {
        return telemetry.observe(ReviewAction.APPROVE, draftId, actor.subjectRef(), null, () -> {
            actor.require(ReviewAction.APPROVE);
            DraftSnapshot draft = load(draftId);
            DraftTransition.require(draft.state(), DraftState.HUMAN_APPROVED);
            return move(draft, ReviewAction.APPROVE, actor, null, DraftState.HUMAN_APPROVED);
        });
    }

    public ReviewResult reject(UUID draftId, ReviewActor actor, RejectReason reason) {
        Objects.requireNonNull(reason, "reason");
        return telemetry.observe(ReviewAction.REJECT, draftId, actor.subjectRef(), reason, () -> {
            actor.require(ReviewAction.REJECT);
            DraftSnapshot draft = load(draftId);
            DraftTransition.require(draft.state(), DraftState.REJECTED);
            return move(draft, ReviewAction.REJECT, actor, reason, DraftState.REJECTED);
        });
    }

    private DraftSnapshot load(UUID draftId) {
        return drafts.snapshot(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    private ReviewResult move(DraftSnapshot draft, ReviewAction action, ReviewActor actor, RejectReason reason, DraftState to) {
        ReviewDecision decision = decision(draft.draftId(), action, ReviewOutcome.SUCCEEDED, actor, reason, List.of());
        if (!decisions.decide(decision, draft.version(), draft.state(), to)) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return new ReviewResult(draft.draftId(), to, draft.version() + 1, ReviewOutcome.SUCCEEDED, List.of(), null, null);
    }

    private ReviewDecision decision(UUID draftId, ReviewAction action, ReviewOutcome outcome, ReviewActor actor,
                                    RejectReason reason, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), draftId, action, outcome, actor.subjectRef(), action.requiredRole(),
                RecordedInstant.now(clock), reason, findings);
    }
}
```

`PublicationService.java`:

```java
/**
 * Spec §4: one transaction that re-verifies the draft, creates immutable catalog and ruleset versions, writes the
 * audit event, appends statuses and advances the current pointer, or changes nothing.
 */
@Implements({"NORM-15", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "ING-19", "INV-03", "AC-06", "SCAN-23", "AGT-05",
        "FR-07", "TF-12", "AGT-22"})
public final class PublicationService {
    static final String AUDIT_ACTION = "catalog.publish";
    static final String AUDIT_TARGET = "catalog_version";

    private final PublicationRepository repository;
    private final ReviewTelemetry telemetry;
    private final Clock clock;

    public PublicationService(PublicationRepository repository, ReviewTelemetry telemetry, Clock clock) {
        this.repository = repository;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    public ReviewResult publish(UUID draftId, ReviewActor actor) {
        return telemetry.observe(ReviewAction.PUBLISH, draftId, actor.subjectRef(), null, () -> {
            actor.require(ReviewAction.PUBLISH);
            return repository.inTransaction(tx -> publishIn(tx, draftId, actor));
        });
    }

    private ReviewResult publishIn(PublicationTx tx, UUID draftId, ReviewActor actor) {
        LockedDraft draft = tx.lockDraft(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        DraftTransition.require(draft.state(), DraftState.PUBLISHED);
        String approver = tx.approverOf(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION));
        if (approver.equals(actor.subjectRef())) {
            throw new ReviewException(ReviewErrorCode.SEPARATION_OF_DUTIES);
        }

        RunRecord run = tx.run(draft.runId());
        CurrentPointer pointer = tx.currentPointer();
        List<MemberRun> current = pointer.catalogVersionId() == null ? List.of() : tx.membersOf(pointer.catalogVersionId());
        if (!run.succeeded() || tx.storedUnitCount(draft.runId()) != run.recordedUnitCount()
                || CatalogMembership.conflicts(current, run.run())) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }

        Instant now = clock.instant();
        RecordedInstant at = new RecordedInstant(now);
        LocalDate day = now.atOffset(ZoneOffset.UTC).toLocalDate();
        CatalogVersion catalog = new CatalogVersion(CatalogVersionId.on(day, tx.nextCatalogSequence(day)), draftId,
                pointer.catalogVersionId(), CatalogMembership.next(current, run.run()), actor.subjectRef(), at,
                Scope.sharedCatalog());
        RulesetVersion ruleset = RulesetVersion.emptyFor(catalog);

        tx.insertCatalogVersion(catalog);
        tx.insertMembers(catalog);
        tx.insertRulesetVersion(ruleset);
        tx.audit(new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), AUDIT_ACTION, AUDIT_TARGET,
                catalog.id().value(), ruleset.id().value(), AuditOutcome.SUCCEEDED, now, null));
        if (pointer.catalogVersionId() != null) {
            tx.appendStatus(pointer.catalogVersionId(), CatalogVersionStatus.SUPERSEDED, at);
        }
        tx.appendStatus(catalog.id(), CatalogVersionStatus.PUBLISHED, at);
        if (!tx.casPointer(pointer.version(), catalog.id(), ruleset.id())) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }
        if (!tx.casDraft(draftId, draft.version(), DraftState.HUMAN_APPROVED, DraftState.PUBLISHED)) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }
        tx.insertDecision(new ReviewDecision(UUID.randomUUID(), draftId, ReviewAction.PUBLISH, ReviewOutcome.SUCCEEDED,
                actor.subjectRef(), ReviewRole.CATALOG_PUBLISHER, at, null, List.of()));
        return new ReviewResult(draftId, DraftState.PUBLISHED, draft.version() + 1, ReviewOutcome.SUCCEEDED, List.of(),
                catalog.id(), ruleset.id());
    }
}
```

- [ ] **Step 6: Run them and see them pass.** Same command as Step 3 → PASS. Then `... -pl comply-traceability-check -am verify -Dcomply.phase=P2b` → PASS (ArchitectureTest: `review` reaches only `review`, `audit`, `shared`).

- [ ] **Step 7: Commit.**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application
git commit -m "Add the review and publication services and their ports"
```

## Task 4: V7 schema, JDBC adapters and the publisher pool

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V7__review_and_publication.sql`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/normalization/application/port/UnitSchemaCheck.java`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/normalize/schema/NetworkntCanonicalValidator.java`
- Create (all in `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/`): `ReviewDataAccess.java`, `JdbcReviewRepository.java`, `JdbcPublicationTx.java`, `JdbcPublicationRepository.java`, `PublisherPool.java`, `ReviewAdapters.java`
- Modify: `platform/data-dictionary/purpose-register.yaml`
- Test: create `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/ReviewSeeds.java` (in `testing`, so the comply-api ITs can use it through the existing test-jar), `JdbcReviewRepositoryIT.java`, `JdbcPublicationRepositoryIT.java`, `PublishedTablesIT.java` (in `adapters/jdbc/`); modify `SchemaIT.java`, `PurposeRegisterIT.java`

**Interfaces:**
- Consumes: the Task 2 domain types; the Task 3 ports and services; `JdbcAuditLog(DataSource)`; `PostgresTestDatabase` (`get()`, `admin()`, `loginAs(role)`, `Login.dataSource()`).
- Produces (used by Task 5):
  - `ReviewAdapters` — a `@Configuration` with beans `JdbcReviewRepository` (implements `DraftRepository`, `ReviewDecisionRepository` and `ReviewMetricsSource`), `PublisherPool` and `PublicationRepository`. Properties: `comply.publisher-db.url`, `comply.publisher-db.user`, `comply.publisher-db.password` (all default to empty) and `comply.publisher-pool-size` (default 2).
  - `ReviewSeeds` (public, test-jar): `Seeded nistDraft()`, `Seeded nistDraftWithInvalidUnit()`, `Seeded failedRunDraft()`, `void approve(UUID draftId, String subjectRef)`, `String state(UUID draftId)`, `long count(String table)`; `record Seeded(UUID draftId, UUID runId)`.

- [ ] **Step 1: Write the migration.** `V7__review_and_publication.sql`:

```sql
-- implements: DATA-18, DATA-11, INV-01, AGT-29, ING-19, NORM-19, NORM-17, AGT-22
-- Review decisions (insert-only) and the published shared catalog: immutable catalog and ruleset versions, their
-- members, an append-only status history and a single current pointer advanced by compare-and-set (spec §7).
-- Triggers fire for every role, the superuser included (DATA-11, INV-01).

CREATE TABLE comply.review_decision (
    decision_id uuid        PRIMARY KEY,
    draft_id    uuid        NOT NULL REFERENCES comply.catalog_draft (draft_id),
    action      text        NOT NULL CHECK (action IN ('VALIDATE', 'APPROVE', 'REJECT', 'PUBLISH')),
    outcome     text        NOT NULL CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    subject_ref text        NOT NULL CHECK (length(subject_ref) BETWEEN 1 AND 200),
    role        text        NOT NULL CHECK (role IN ('CATALOG_REVIEWER', 'CATALOG_PUBLISHER')),
    decided_at  timestamptz NOT NULL,
    reason      text        CHECK (reason IN ('SOURCE_DEFECT', 'PARSER_DEFECT', 'SUPERSEDED_BY_NEWER_DRAFT',
                                'OUT_OF_SCOPE', 'OTHER')),
    findings    text[]      NOT NULL,
    CONSTRAINT review_decision_reason_iff_reject CHECK ((action = 'REJECT') = (reason IS NOT NULL)),
    CONSTRAINT review_decision_findings_iff_failed CHECK ((outcome = 'FAILED') = (cardinality(findings) > 0)),
    CONSTRAINT review_decision_findings_known CHECK (findings <@ ARRAY['RUN_NOT_SUCCEEDED', 'UNIT_SCHEMA_INVALID',
        'LOCATOR_MISSING', 'DUPLICATE_CITATION', 'CURRENT_CONFLICT']::text[])
);
CREATE INDEX review_decision_by_draft ON comply.review_decision (draft_id, action);

CREATE TABLE comply.catalog_version (
    catalog_version_id text        PRIMARY KEY
        CHECK (length(catalog_version_id) <= 64 AND catalog_version_id ~ '^catalog_\d{4}_\d{2}_\d{2}_[1-9]\d*$'),
    draft_id           uuid        NOT NULL UNIQUE REFERENCES comply.catalog_draft (draft_id),
    previous_id        text        REFERENCES comply.catalog_version (catalog_version_id),
    published_by       text        NOT NULL CHECK (length(published_by) BETWEEN 1 AND 200),
    published_at       timestamptz NOT NULL
);

-- Members are runs; a run's units are already immutable (decision 1).
CREATE TABLE comply.catalog_version_member (
    catalog_version_id text NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    run_id             uuid NOT NULL REFERENCES comply.normalization_run (run_id),
    PRIMARY KEY (catalog_version_id, run_id)
);

CREATE TABLE comply.ruleset_version (
    ruleset_version_id text    PRIMARY KEY
        CHECK (length(ruleset_version_id) <= 64 AND ruleset_version_id ~ '^ruleset_\d{4}_\d{2}_\d{2}_[1-9]\d*$'),
    catalog_version_id text    NOT NULL UNIQUE REFERENCES comply.catalog_version (catalog_version_id),
    -- P3a rulesets are empty by design until rules exist (spec §11).
    rule_count         integer NOT NULL CHECK (rule_count = 0),
    CONSTRAINT ruleset_version_bound CHECK (substr(ruleset_version_id, 9) = substr(catalog_version_id, 9))
);

CREATE TABLE comply.catalog_version_status (
    catalog_version_id text        NOT NULL REFERENCES comply.catalog_version (catalog_version_id),
    status             text        NOT NULL CHECK (status IN ('PUBLISHED', 'SUPERSEDED')),
    recorded_at        timestamptz NOT NULL,
    PRIMARY KEY (catalog_version_id, status)
);

CREATE TABLE comply.current_published (
    singleton          boolean PRIMARY KEY CHECK (singleton),
    catalog_version_id text    REFERENCES comply.catalog_version (catalog_version_id),
    ruleset_version_id text    REFERENCES comply.ruleset_version (ruleset_version_id),
    version            bigint  NOT NULL CHECK (version >= 0),
    CONSTRAINT current_published_both_or_neither CHECK ((catalog_version_id IS NULL) = (ruleset_version_id IS NULL))
);
INSERT INTO comply.current_published (singleton, catalog_version_id, ruleset_version_id, version)
VALUES (true, NULL, NULL, 0);

-- The pointer moves forward one version at a time; the row itself is never replaced or removed.
CREATE FUNCTION comply.check_current_published_advance() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.singleton IS DISTINCT FROM OLD.singleton OR NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'current_published only advances by one version' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN NEW;
END
$$;
REVOKE EXECUTE ON FUNCTION comply.check_current_published_advance() FROM PUBLIC;

CREATE TRIGGER review_decision_append_only BEFORE UPDATE OR DELETE ON comply.review_decision
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER review_decision_no_truncate BEFORE TRUNCATE ON comply.review_decision
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_append_only BEFORE UPDATE OR DELETE ON comply.catalog_version
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_no_truncate BEFORE TRUNCATE ON comply.catalog_version
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_member_append_only BEFORE UPDATE OR DELETE ON comply.catalog_version_member
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_member_no_truncate BEFORE TRUNCATE ON comply.catalog_version_member
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER ruleset_version_append_only BEFORE UPDATE OR DELETE ON comply.ruleset_version
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER ruleset_version_no_truncate BEFORE TRUNCATE ON comply.ruleset_version
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_status_append_only BEFORE UPDATE OR DELETE ON comply.catalog_version_status
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER catalog_version_status_no_truncate BEFORE TRUNCATE ON comply.catalog_version_status
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER current_published_advance BEFORE UPDATE ON comply.current_published
    FOR EACH ROW EXECUTE FUNCTION comply.check_current_published_advance();
CREATE TRIGGER current_published_no_insert_or_delete BEFORE INSERT OR DELETE ON comply.current_published
    FOR EACH ROW EXECUTE FUNCTION comply.reject_mutation();
CREATE TRIGGER current_published_no_truncate BEFORE TRUNCATE ON comply.current_published
    FOR EACH STATEMENT EXECUTE FUNCTION comply.reject_mutation();

-- AGT-29: publisher is the only role that writes published tables or moves the pointer.
GRANT SELECT ON comply.review_decision, comply.catalog_version, comply.catalog_version_member, comply.ruleset_version,
    comply.catalog_version_status, comply.current_published TO api_rw, publisher;
GRANT INSERT ON comply.catalog_version, comply.catalog_version_member, comply.ruleset_version,
    comply.catalog_version_status TO publisher;
GRANT UPDATE (catalog_version_id, ruleset_version_id, version) ON comply.current_published TO publisher;
-- Reviewers (API pool) and the publisher both read drafts and record decisions; ingestion_rw keeps its P2b grants.
GRANT SELECT ON comply.normalization_run, comply.normalized_unit, comply.catalog_draft TO api_rw, publisher;
GRANT UPDATE (state, version) ON comply.catalog_draft TO api_rw, publisher;
GRANT INSERT ON comply.review_decision TO api_rw, publisher;
```

The `current_published_no_insert_or_delete` trigger is created after the seed `INSERT`, so the seed row goes in and no later row can.

- [ ] **Step 2: Add the schema-check port and refactor the validator.**

`UnitSchemaCheck.java` (package `io.github.mjh5153.comply.normalization.application.port`):

```java
/** Whether one stored unit still validates against its canonical schema. Review uses it without depending on normalization (decision 9). */
@Implements({"NORM-16", "FR-05"})
public interface UnitSchemaCheck {
    boolean valid(ParserId parser, NormalizedUnit unit);
}
```

In `NetworkntCanonicalValidator`, add `UnitSchemaCheck` to `implements`, add `"NORM-16"` to `@Implements`, and replace the unit loop with a call to the new method (behaviour unchanged, so `NetworkntCanonicalValidatorTest` passes untouched):

```java
    @Override
    public void validate(ParserId parser, NormalizedDocument document) throws NormalizationException {
        for (NormalizedUnit unit : document.units()) {
            if (!valid(parser, unit)) {
                throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
            }
        }
        if (!run.validate(CanonicalJson.tree(CanonicalJson.run(parser, document))).isEmpty()) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }

    @Override
    public boolean valid(ParserId parser, NormalizedUnit unit) {
        JsonSchema unitSchema = parser == ParserId.OSCAL_CATALOG_JSON ? nistUnit : hipaaUnit;
        return unit.kind().emittedBy(parser)
                && unitSchema.validate(CanonicalJson.tree(CanonicalJson.unit(unit))).isEmpty();
    }
```

- [ ] **Step 3: Write the test seeds.** `testing/ReviewSeeds.java`. It writes through the superuser (`DB.admin()`); triggers still apply, and the superuser has every grant. Each draft gets its own random request key and content hash, so seeds never collide on the reuse key or on `CURRENT_CONFLICT`. Tests share one database, so they never assume an empty published catalog or a particular sequence number.

```java
/** Seeds runs, units and drafts for the review and publication ITs (comply-adapters and comply-api). */
@Implements({"FR-07"})
public final class ReviewSeeds {
    public record Seeded(UUID draftId, UUID runId) {
    }

    private static final String CATALOG_BODY = "{\"name\": \"catalog\", \"uuid\": \"u\"}";
    private static final String CONTROL_BODY = "{\"id\": \"ac-1\", \"title\": \"Policy and Procedures\", \"withdrawn\": false}";
    private static final String INVALID_CONTROL_BODY = "{\"unexpected\": true}";

    private final PostgresTestDatabase db;

    public ReviewSeeds(PostgresTestDatabase db) {
        this.db = db;
    }

    /** A two-connection publisher pool for a test login; main code only takes url, user and password. */
    public static PublisherPool publisherPool(PostgresTestDatabase.Login login) {
        return PublisherPool.configured(login.url(), login.username(), login.password(), 2);
    }

    public Seeded nistDraft() {
        return seed("SUCCEEDED", CONTROL_BODY);
    }

    public Seeded nistDraftWithInvalidUnit() {
        return seed("SUCCEEDED", INVALID_CONTROL_BODY);
    }

    /** A draft over a FAILED run: impossible through ingestion, so it exercises RUN_NOT_SUCCEEDED. */
    public Seeded failedRunDraft() {
        return seed("FAILED", null);
    }

    /** Moves a draft to HUMAN_APPROVED as if the reviewer had validated and approved it. */
    public void approve(UUID draftId, String subjectRef) {
        db.admin().sql("update comply.catalog_draft set state = 'HUMAN_APPROVED', version = version + 2 where draft_id = :d")
                .param("d", draftId).update();
        db.admin().sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role, decided_at, findings)
                values (:id, :d, 'APPROVE', 'SUCCEEDED', :s, 'CATALOG_REVIEWER', now(), '{}')""")
                .param("id", UUID.randomUUID()).param("d", draftId).param("s", subjectRef).update();
    }

    public String state(UUID draftId) {
        return db.admin().sql("select state from comply.catalog_draft where draft_id = :d").param("d", draftId)
                .query(String.class).single();
    }

    public long count(String table) {
        return db.admin().sql("select count(*) from comply." + table).query(Long.class).single();
    }

    private Seeded seed(String status, String controlBody) {
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        boolean succeeded = status.equals("SUCCEEDED");
        db.admin().sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, 'nist-sp-800-53-r5', :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    :status, :reason, :count, now())""")
                .param("run", run).param("request", "r" + run.toString().replace("-", "").substring(0, 12))
                .param("hash", randomHash()).param("registry", randomHash()).param("status", status)
                .param("reason", succeeded ? null : "PARSE_ERROR").param("count", succeeded ? 2 : 0).update();
        if (succeeded) {
            unit(run, "nist:catalog", null, "PART", CATALOG_BODY);
            unit(run, "nist:ac-1", "nist:catalog", "CONTROL", controlBody);
        }
        db.admin().sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) values (:d, :r, 'DRAFT_PARSED', 0, now())")
                .param("d", draft).param("r", run).update();
        return new Seeded(draft, run);
    }

    private void unit(UUID run, String locator, String parent, String kind, String body) {
        db.admin().sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (:run, :locator, :parent, 1, :kind, cast(:body as jsonb))""")
                .param("run", run).param("locator", locator).param("parent", parent).param("kind", kind)
                .param("body", body).update();
    }

    private static String randomHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
```

The seeded NIST unit bodies are the ones `NetworkntCanonicalValidatorTest` already proves valid; `{"unexpected": true}` lacks the control's required `id`. If the CONTROL schema accepts it, use a body the schema rejects and say so in the report.

- [ ] **Step 4: Write the failing ITs.**

`JdbcReviewRepositoryIT.java`:

```java
@Implements({"DATA-18", "DATA-11", "FR-07", "NORM-16"})
class JdbcReviewRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    final DataSource api = DB.loginAs("api_rw").dataSource();
    final JdbcReviewRepository repository = new JdbcReviewRepository(api, new NetworkntCanonicalValidator());

    static ReviewDecision decision(UUID draft, ReviewAction action, ReviewOutcome outcome, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), draft, action, outcome, "reviewer-it", action.requiredRole(),
                new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z")), null, findings);
    }

    @Test
    @Tag("FR-07")
    @Tag("NORM-16")
    void FR07_NORM16_aSnapshotCarriesTheRunAndAPerUnitSchemaResult() {
        ReviewSeeds.Seeded good = SEEDS.nistDraft();
        ReviewSeeds.Seeded bad = SEEDS.nistDraftWithInvalidUnit();

        DraftSnapshot snapshot = repository.snapshot(good.draftId()).orElseThrow();
        assertThat(snapshot.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(snapshot.run().runId()).isEqualTo(good.runId());
        assertThat(snapshot.runSucceeded()).isTrue();
        assertThat(snapshot.recordedUnitCount()).isEqualTo(2);
        assertThat(snapshot.units()).extracting(UnitCheck::locator, UnitCheck::schemaValid)
                .containsExactly(tuple("nist:ac-1", true), tuple("nist:catalog", true));
        assertThat(repository.snapshot(bad.draftId()).orElseThrow().units()).extracting(UnitCheck::schemaValid)
                .containsExactly(false, true);
        assertThat(repository.snapshot(UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("DATA-18")
    @Tag("DATA-11")
    void DATA18_DATA11_decisionsAreStoredInsertOnly() {
        UUID draft = SEEDS.nistDraft().draftId();

        assertThat(repository.decide(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, List.of()), 1,
                DraftState.DRAFT_PARSED, DraftState.VALIDATED)).isFalse();
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_PARSED");
        assertThat(repository.decide(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, List.of()), 0,
                DraftState.DRAFT_PARSED, DraftState.VALIDATED)).isTrue();
        repository.record(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.FAILED, List.of(FindingCode.LOCATOR_MISSING)));
        assertThat(SEEDS.state(draft)).isEqualTo("VALIDATED");

        List<Map<String, Object>> rows = DB.admin().sql("""
                select action, outcome, subject_ref, role, array_to_string(findings, ',') as findings
                from comply.review_decision where draft_id = :d order by outcome desc""")
                .param("d", draft).query().listOfRows();
        assertThat(rows).extracting(r -> r.get("outcome") + ":" + r.get("findings"))
                .containsExactly("SUCCEEDED:", "FAILED:LOCATOR_MISSING");
        assertThat(rows).allSatisfy(r -> assertThat(r.get("role")).isEqualTo("CATALOG_REVIEWER"));

        JdbcClient asApi = JdbcClient.create(api);
        assertThatThrownBy(() -> asApi.sql("update comply.review_decision set outcome = 'FAILED' where draft_id = :d")
                .param("d", draft).update()).isInstanceOf(DataAccessException.class);
        for (String dml : List.of("update comply.review_decision set subject_ref = 'x' where draft_id = :d",
                "delete from comply.review_decision where draft_id = :d")) {
            assertThatThrownBy(() -> DB.admin().sql(dml).param("d", draft).update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        }
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.review_decision").update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
    }
}
```

`PublishedTablesIT.java`:

```java
@Implements({"DATA-11", "INV-01", "AGT-29"})
class PublishedTablesIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final List<String> PUBLISHED = List.of("catalog_version", "catalog_version_member", "ruleset_version",
            "catalog_version_status");

    /** Publishes one draft through the real service and repository, so every published table has a row. */
    static ReviewResult publishOne() {
        ReviewSeeds.Seeded seeded = SEEDS.nistDraft();
        SEEDS.approve(seeded.draftId(), "reviewer-it");
        PublisherPool pool = ReviewSeeds.publisherPool(DB.loginAs("publisher"));
        return new PublicationService(new JdbcPublicationRepository(pool), (a, d, s, r, work) -> work.get(),
                Clock.systemUTC()).publish(seeded.draftId(), new ReviewActor("publisher-it", Set.of(ReviewRole.CATALOG_PUBLISHER)));
    }

    static void assertRejected(JdbcClient jdbc, String sql) {
        assertThatThrownBy(() -> jdbc.sql(sql).update()).as(sql).isInstanceOf(DataAccessException.class);
    }

    @Test
    @Tag("DATA-11")
    @Tag("INV-01")
    void DATA11_INV01_publishedRowsRejectUpdateDeleteAndTruncateEvenForTheSuperuser() {
        String id = publishOne().catalogVersionId().value();
        JdbcClient admin = DB.admin();

        for (String table : PUBLISHED) {
            assertRejected(admin, "update comply." + table + " set catalog_version_id = catalog_version_id where catalog_version_id = '" + id + "'");
            assertRejected(admin, "delete from comply." + table + " where catalog_version_id = '" + id + "'");
            assertRejected(admin, "truncate comply." + table + " cascade");
        }
        assertRejected(admin, "delete from comply.current_published");
        assertRejected(admin, "truncate comply.current_published");
        assertRejected(admin, "insert into comply.current_published (singleton, version) values (true, 0)");
        assertRejected(admin, "update comply.current_published set version = version");
        assertRejected(admin, "update comply.current_published set version = version + 2");
        assertThat(admin.sql("select catalog_version_id from comply.current_published").query(String.class).single())
                .isEqualTo(id);
    }

    @Test
    @Tag("AGT-29")
    void AGT29_onlyThePublisherRoleCanWritePublishedTablesOrMoveThePointer() {
        String id = publishOne().catalogVersionId().value();
        String insertStatus = "insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) values ('"
                + id + "', 'SUPERSEDED', now())";
        String movePointer = "update comply.current_published set version = version + 1";

        for (String role : List.of("api_rw", "worker_rw", "ingestion_rw")) {
            JdbcClient jdbc = JdbcClient.create(DB.loginAs(role).dataSource());
            assertThatThrownBy(() -> jdbc.sql(insertStatus).update()).as(role)
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql(movePointer).update()).as(role)
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("permission denied");
        }

        DataSource publisher = DB.loginAs("publisher").dataSource();
        TransactionTemplate rollback = new TransactionTemplate(new DataSourceTransactionManager(publisher));
        rollback.executeWithoutResult(status -> {
            JdbcClient jdbc = JdbcClient.create(publisher);
            assertThat(jdbc.sql(insertStatus).update()).isEqualTo(1);
            assertThat(jdbc.sql(movePointer).update()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(DB.admin().sql("select count(*) from comply.catalog_version_status where catalog_version_id = :id and status = 'SUPERSEDED'")
                .param("id", id).query(Long.class).single()).isZero();
    }
}
```

`JdbcPublicationRepositoryIT.java`:

```java
@Implements({"NORM-15", "AC-06", "INV-03", "ING-19", "NORM-19", "NORM-17", "NORM-18", "TF-12"})
class JdbcPublicationRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final List<String> TABLES = List.of("catalog_version", "catalog_version_member", "ruleset_version",
            "catalog_version_status", "catalog_audit_event", "review_decision");
    static final List<String> WRITES = List.of("insertCatalogVersion", "insertMembers", "insertRulesetVersion", "audit",
            "appendStatus", "casPointer", "casDraft", "insertDecision");
    static final ReviewActor PUBLISHER = new ReviewActor("publisher-it", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final ReviewTelemetry DIRECT = (a, d, s, r, work) -> work.get();

    final PublisherPool pool = ReviewSeeds.publisherPool(DB.loginAs("publisher"));

    PublicationService service(UnaryOperator<PublicationTx> decorator) {
        return new PublicationService(new JdbcPublicationRepository(pool, decorator), DIRECT, Clock.systemUTC());
    }

    UUID approvedDraft() {
        UUID draft = SEEDS.nistDraft().draftId();
        SEEDS.approve(draft, "reviewer-it");
        return draft;
    }

    static Map<String, Long> counts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        TABLES.forEach(t -> counts.put(t, SEEDS.count(t)));
        return counts;
    }

    static Map<String, Object> pointer() {
        return DB.admin().sql("select catalog_version_id, version from comply.current_published").query().singleRow();
    }

    /** Wraps a transaction so the named method throws, or so every call waits at a barrier before it runs. */
    static UnaryOperator<PublicationTx> intercept(String method, Runnable before) {
        return tx -> (PublicationTx) Proxy.newProxyInstance(PublicationTx.class.getClassLoader(),
                new Class<?>[] {PublicationTx.class}, (proxy, m, args) -> {
                    if (m.getName().equals(method)) {
                        before.run();
                    }
                    try {
                        return m.invoke(tx, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    @Tag("NORM-17")
    @Tag("NORM-18")
    @Tag("TF-12")
    void NORM17_NORM18_TF12_publishStoresVersionsMembersStatusAuditAndDecision() {
        UUID first = approvedDraft();
        ReviewResult a = service(UnaryOperator.identity()).publish(first, PUBLISHER);
        UUID second = approvedDraft();
        ReviewResult b = service(UnaryOperator.identity()).publish(second, PUBLISHER);

        assertThat(b.catalogVersionId().value()).matches("catalog_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*");
        assertThat(b.rulesetVersionId()).isEqualTo(RulesetVersionId.boundTo(b.catalogVersionId()));
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("select previous_id from comply.catalog_version where catalog_version_id = :id")
                .param("id", b.catalogVersionId().value()).query(String.class).single()).isEqualTo(a.catalogVersionId().value());
        assertThat(admin.sql("select count(*) from comply.catalog_version_member where catalog_version_id = :id")
                .param("id", b.catalogVersionId().value()).query(Long.class).single())
                .isEqualTo(admin.sql("select count(*) from comply.catalog_version_member where catalog_version_id = :id")
                        .param("id", a.catalogVersionId().value()).query(Long.class).single() + 1);
        assertThat(admin.sql("select rule_count from comply.ruleset_version where ruleset_version_id = :id")
                .param("id", b.rulesetVersionId().value()).query(Integer.class).single()).isZero();
        assertThat(admin.sql("select status from comply.catalog_version_status where catalog_version_id = :id order by status")
                .param("id", a.catalogVersionId().value()).query(String.class).list()).containsExactly("PUBLISHED", "SUPERSEDED");
        assertThat(admin.sql("""
                select actor_ref || '|' || action || '|' || target_type || '|' || target_version || '|' || outcome
                from comply.catalog_audit_event where target_ref = :id""")
                .param("id", b.catalogVersionId().value()).query(String.class).single())
                .isEqualTo("publisher-it|catalog.publish|catalog_version|" + b.rulesetVersionId().value() + "|SUCCEEDED");
        assertThat(admin.sql("select role from comply.review_decision where draft_id = :d and action = 'PUBLISH'")
                .param("d", second).query(String.class).single()).isEqualTo("CATALOG_PUBLISHER");
        assertThat(SEEDS.state(second)).isEqualTo("PUBLISHED");
        assertThat(SEEDS.state(first)).isEqualTo("PUBLISHED");
        assertThat(pointer().get("catalog_version_id")).isEqualTo(b.catalogVersionId().value());
    }

    @Test
    @Tag("NORM-15")
    @Tag("AC-06")
    @Tag("INV-03")
    void NORM15_AC06_INV03_aFailureAtAnyStepLeavesNoPartialPublication() {
        service(UnaryOperator.identity()).publish(approvedDraft(), PUBLISHER);
        for (String step : WRITES) {
            UUID draft = approvedDraft();
            Map<String, Long> before = counts();
            Map<String, Object> pointerBefore = pointer();

            assertThatThrownBy(() -> service(intercept(step, () -> {
                throw new IllegalStateException("injected");
            })).publish(draft, PUBLISHER)).as(step).isInstanceOf(IllegalStateException.class);

            assertThat(counts()).as(step).isEqualTo(before);
            assertThat(pointer()).as(step).isEqualTo(pointerBefore);
            assertThat(SEEDS.state(draft)).as(step).isEqualTo("HUMAN_APPROVED");
        }
    }

    @Test
    @Tag("ING-19")
    @Tag("NORM-19")
    void ING19_NORM19_concurrentPublishesCommitExactlyOnePointerAdvance() throws Exception {
        long versionBefore = (Long) pointer().get("version");
        UUID one = approvedDraft();
        UUID two = approvedDraft();
        CyclicBarrier bothReadThePointer = new CyclicBarrier(2);
        PublicationService racing = service(intercept("nextCatalogSequence", () -> {
            try {
                bothReadThePointer.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e.getClass().getSimpleName());
            }
        }));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ReviewResult>> results = pool.invokeAll(List.of(
                    () -> racing.publish(one, PUBLISHER), () -> racing.publish(two, PUBLISHER)));
            List<Object> outcomes = new ArrayList<>();
            for (Future<ReviewResult> result : results) {
                try {
                    outcomes.add(result.get().state());
                } catch (ExecutionException e) {
                    outcomes.add(e.getCause() instanceof ReviewException r ? r.code() : e.getCause());
                }
            }
            assertThat(outcomes).containsExactlyInAnyOrder(DraftState.PUBLISHED, ReviewErrorCode.PUBLICATION_CONFLICT);
        } finally {
            pool.shutdownNow();
        }
        assertThat((Long) pointer().get("version")).isEqualTo(versionBefore + 1);
        assertThat(List.of(SEEDS.state(one), SEEDS.state(two))).containsExactlyInAnyOrder("PUBLISHED", "HUMAN_APPROVED");
    }
}
```

- [ ] **Step 5: Run them and see them fail.** `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='JdbcReviewRepositoryIT,PublishedTablesIT,JdbcPublicationRepositoryIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` → compilation failure.

- [ ] **Step 6: Implement the adapters.** Package `io.github.mjh5153.comply.adapters.jdbc`.

`ReviewDataAccess.java`:

```java
/** SQL and error translation shared by the reviewer repository (API pool) and the publication transaction (publisher pool). */
@Implements({"FR-07", "DATA-18", "AC-06"})
final class ReviewDataAccess {
    private ReviewDataAccess() {
    }

    static MemberRun memberRun(ResultSet rs) throws SQLException {
        return new MemberRun(rs.getObject("run_id", UUID.class), SourceId.of(rs.getString("source_id")),
                rs.getString("request_key"), ContentHash.parse(rs.getString("content_hash")));
    }

    static CurrentPointer currentPointer(JdbcClient jdbc, boolean lock) {
        return jdbc.sql("select catalog_version_id, version from comply.current_published" + (lock ? " for update" : ""))
                .query((rs, n) -> new CurrentPointer(
                        rs.getString(1) == null ? null : CatalogVersionId.of(rs.getString(1)), rs.getLong(2)))
                .single();
    }

    static List<MemberRun> membersOf(JdbcClient jdbc, CatalogVersionId id) {
        return jdbc.sql("""
                        select r.run_id, r.source_id, r.request_key, r.content_hash
                        from comply.catalog_version_member m join comply.normalization_run r on r.run_id = m.run_id
                        where m.catalog_version_id = :id order by r.source_id, r.request_key""")
                .param("id", id.value()).query((rs, n) -> memberRun(rs)).list();
    }

    static boolean casDraft(JdbcClient jdbc, UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        return jdbc.sql("""
                        update comply.catalog_draft set state = :to, version = version + 1
                        where draft_id = :id and version = :expected and state = :from""")
                .param("to", to.name()).param("id", draftId).param("expected", expectedVersion).param("from", from.name())
                .update() == 1;
    }

    static void insertDecision(JdbcClient jdbc, ReviewDecision d) {
        jdbc.sql("""
                        insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                            decided_at, reason, findings)
                        values (:id, :draft, :action, :outcome, :subject, :role, :at, :reason, :findings)""")
                .param("id", d.decisionId()).param("draft", d.draftId()).param("action", d.action().name())
                .param("outcome", d.outcome().name()).param("subject", d.subjectRef()).param("role", d.role().name())
                .param("at", d.decidedAt().value().atOffset(ZoneOffset.UTC))
                .param("reason", d.reason() == null ? null : d.reason().name())
                .param("findings", d.findings().stream().map(Enum::name).toArray(String[]::new))
                .update();
    }

    /**
     * A database that cannot be reached is UNAVAILABLE (503); a serialization failure, deadlock or unique violation is
     * the given conflict (409). Anything else, a ReviewException included, passes through unchanged.
     */
    static RuntimeException translate(RuntimeException e, ReviewErrorCode conflict) {
        if (e instanceof CannotGetJdbcConnectionException || e instanceof CannotCreateTransactionException) {
            return new ReviewException(ReviewErrorCode.UNAVAILABLE, e);
        }
        if (!(e instanceof DataAccessException)) {
            return e;
        }
        String state = sqlState(e);
        if (state != null && state.startsWith("08")) {
            return new ReviewException(ReviewErrorCode.UNAVAILABLE, e);
        }
        if ("40001".equals(state) || "40P01".equals(state) || "23505".equals(state)) {
            return new ReviewException(conflict, e);
        }
        return e;
    }

    private static String sqlState(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s && s.getSQLState() != null) {
                return s.getSQLState();
            }
        }
        return null;
    }
}
```

`JdbcReviewRepository.java`:

```java
/**
 * Reviewer reads and writes on the API pool. Shared-catalog tables carry no tenant column or RLS policy, so no tenant
 * binding applies; grants govern access (V7). Loading a draft re-runs the canonical schema check per unit (NORM-16).
 */
@Implements({"FR-07", "DATA-18", "NORM-16", "OBS-08"})
public final class JdbcReviewRepository implements DraftRepository, ReviewDecisionRepository, ReviewMetricsSource {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> BODY = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final UnitSchemaCheck schema;

    public JdbcReviewRepository(DataSource dataSource, UnitSchemaCheck schema) {
        this.jdbc = JdbcClient.create(dataSource);
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        this.schema = schema;
    }

    @Override
    public Optional<DraftSnapshot> snapshot(UUID draftId) {
        return guarded(() -> jdbc.sql("""
                        select d.draft_id, d.state, d.version, d.created_at, r.run_id, r.source_id, r.request_key,
                            r.content_hash, r.parser_id, r.status, r.unit_count
                        from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
                        where d.draft_id = :id""")
                .param("id", draftId)
                .query((rs, n) -> {
                    MemberRun run = ReviewDataAccess.memberRun(rs);
                    Optional<ParserId> parser = ParserId.fromWire(rs.getString("parser_id"));
                    return new DraftSnapshot(draftId, DraftState.valueOf(rs.getString("state")), rs.getLong("version"),
                            new RecordedInstant(rs.getObject("created_at", OffsetDateTime.class).toInstant()), run,
                            rs.getString("status").equals("SUCCEEDED"), rs.getInt("unit_count"),
                            units(run.runId(), parser));
                })
                .optional());
    }

    private List<UnitCheck> units(UUID runId, Optional<ParserId> parser) {
        return jdbc.sql("""
                        select locator, parent_locator, ordinal, kind, body::text as body
                        from comply.normalized_unit where run_id = :run order by locator""")
                .param("run", runId)
                .query((rs, n) -> new UnitCheck(rs.getString("locator"), rs.getString("parent_locator"),
                        parser.isPresent() && schemaValid(parser.get(), rs)))
                .list();
    }

    private boolean schemaValid(ParserId parser, ResultSet rs) throws SQLException {
        try {
            NormalizedUnit unit = new NormalizedUnit(rs.getString("locator"), rs.getString("parent_locator"),
                    rs.getInt("ordinal"), UnitKind.valueOf(rs.getString("kind")), JSON.readValue(rs.getString("body"), BODY));
            return schema.valid(parser, unit);
        } catch (IllegalArgumentException | JsonProcessingException e) {
            return false;
        }
    }

    @Override
    public List<MemberRun> currentMembers() {
        return guarded(() -> {
            CurrentPointer pointer = ReviewDataAccess.currentPointer(jdbc, false);
            return pointer.catalogVersionId() == null ? List.of() : ReviewDataAccess.membersOf(jdbc, pointer.catalogVersionId());
        });
    }

    @Override
    public boolean decide(ReviewDecision decision, long expectedVersion, DraftState from, DraftState to) {
        return guarded(() -> transactions.execute(status -> {
            if (!ReviewDataAccess.casDraft(jdbc, decision.draftId(), expectedVersion, from, to)) {
                return false;
            }
            ReviewDataAccess.insertDecision(jdbc, decision);
            return true;
        }));
    }

    @Override
    public void record(ReviewDecision decision) {
        guarded(() -> {
            ReviewDataAccess.insertDecision(jdbc, decision);
            return null;
        });
    }

    @Override
    public Map<DraftState, Instant> oldestUnpublished() {
        Map<DraftState, Instant> oldest = new EnumMap<>(DraftState.class);
        jdbc.sql("""
                        select state, min(created_at) as oldest from comply.catalog_draft
                        where state in ('DRAFT_PARSED', 'VALIDATED', 'HUMAN_APPROVED') group by state""")
                .query((RowCallbackHandler) rs -> oldest.put(DraftState.valueOf(rs.getString("state")),
                        rs.getObject("oldest", OffsetDateTime.class).toInstant()));
        return oldest;
    }

    @Override
    public Optional<Duration> lastPublicationLag() {
        return jdbc.sql("""
                        select v.published_at, d.created_at from comply.current_published p
                        join comply.catalog_version v on v.catalog_version_id = p.catalog_version_id
                        join comply.catalog_draft d on d.draft_id = v.draft_id""")
                .query((rs, n) -> Duration.between(rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("published_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }
}
```

The gauge reads are not guarded: a gauge that cannot read reports nothing (Task 6 catches and keeps the last value).

`JdbcPublicationTx.java`:

```java
/** One publication's statements, all inside the caller's SERIALIZABLE transaction on the publisher pool. */
@Implements({"NORM-16", "NORM-17", "NORM-18", "NORM-19", "TF-12", "AGT-29"})
final class JdbcPublicationTx implements PublicationTx {
    private final JdbcClient jdbc;
    private final JdbcAuditLog auditLog;

    JdbcPublicationTx(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        // Same DataSource, so the audit insert joins this transaction.
        this.auditLog = new JdbcAuditLog(dataSource);
    }

    @Override
    public Optional<LockedDraft> lockDraft(UUID draftId) {
        return jdbc.sql("select run_id, state, version from comply.catalog_draft where draft_id = :id for update")
                .param("id", draftId)
                .query((rs, n) -> new LockedDraft(draftId, rs.getObject("run_id", UUID.class),
                        DraftState.valueOf(rs.getString("state")), rs.getLong("version")))
                .optional();
    }

    @Override
    public Optional<String> approverOf(UUID draftId) {
        return jdbc.sql("""
                        select subject_ref from comply.review_decision
                        where draft_id = :id and action = 'APPROVE' and outcome = 'SUCCEEDED'
                        order by decided_at desc limit 1""")
                .param("id", draftId).query(String.class).optional();
    }

    @Override
    public RunRecord run(UUID runId) {
        return jdbc.sql("""
                        select run_id, source_id, request_key, content_hash, status, unit_count
                        from comply.normalization_run where run_id = :id""")
                .param("id", runId)
                .query((rs, n) -> new RunRecord(ReviewDataAccess.memberRun(rs), rs.getString("status").equals("SUCCEEDED"),
                        rs.getInt("unit_count")))
                .single();
    }

    @Override
    public int storedUnitCount(UUID runId) {
        return jdbc.sql("select count(*) from comply.normalized_unit where run_id = :id").param("id", runId)
                .query(Integer.class).single();
    }

    @Override
    public CurrentPointer currentPointer() {
        return ReviewDataAccess.currentPointer(jdbc, true);
    }

    @Override
    public List<MemberRun> membersOf(CatalogVersionId catalogVersionId) {
        return ReviewDataAccess.membersOf(jdbc, catalogVersionId);
    }

    @Override
    public int nextCatalogSequence(LocalDate day) {
        String prefix = CatalogVersionId.on(day, 1).value();
        return jdbc.sql("select count(*) from comply.catalog_version where starts_with(catalog_version_id, :prefix)")
                .param("prefix", prefix.substring(0, prefix.length() - 1)).query(Integer.class).single() + 1;
    }

    @Override
    public void insertCatalogVersion(CatalogVersion v) {
        jdbc.sql("""
                        insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                        values (:id, :draft, :previous, :by, :at)""")
                .param("id", v.id().value()).param("draft", v.draftId())
                .param("previous", v.previous() == null ? null : v.previous().value())
                .param("by", v.publishedBy()).param("at", v.publishedAt().value().atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public void insertMembers(CatalogVersion v) {
        for (UUID run : v.memberRunIds()) {
            jdbc.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:id, :run)")
                    .param("id", v.id().value()).param("run", run).update();
        }
    }

    @Override
    public void insertRulesetVersion(RulesetVersion r) {
        jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) values (:id, :c, :n)")
                .param("id", r.id().value()).param("c", r.catalogVersionId().value()).param("n", r.ruleCount()).update();
    }

    @Override
    public void audit(AuditEvent event) {
        auditLog.append(event);
    }

    @Override
    public void appendStatus(CatalogVersionId id, CatalogVersionStatus status, RecordedInstant at) {
        jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) values (:id, :s, :at)")
                .param("id", id.value()).param("s", status.name()).param("at", at.value().atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public boolean casPointer(long expectedVersion, CatalogVersionId catalog, RulesetVersionId ruleset) {
        return jdbc.sql("""
                        update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                            version = version + 1
                        where version = :expected""")
                .param("c", catalog.value()).param("r", ruleset.value()).param("expected", expectedVersion).update() == 1;
    }

    @Override
    public boolean casDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        return ReviewDataAccess.casDraft(jdbc, draftId, expectedVersion, from, to);
    }

    @Override
    public void insertDecision(ReviewDecision decision) {
        ReviewDataAccess.insertDecision(jdbc, decision);
    }
}
```

`PublisherPool.java`:

```java
/**
 * The publisher role's own small pool, with its own credentials (AGT-29). Not a DataSource bean: a second DataSource
 * bean would switch off Boot's DataSource auto-configuration (decision 10). Unconfigured means publish is UNAVAILABLE.
 */
@Implements({"AGT-29"})
public final class PublisherPool implements AutoCloseable {
    private final HikariDataSource dataSource;
    private final DataSourceTransactionManager transactionManager;

    private PublisherPool(HikariDataSource dataSource) {
        this.dataSource = dataSource;
        this.transactionManager = dataSource == null ? null : new DataSourceTransactionManager(dataSource);
    }

    public static PublisherPool configured(String url, String user, String password, int maximumPoolSize) {
        if (url == null || url.isBlank()) {
            return new PublisherPool(null);
        }
        HikariConfig config = new HikariConfig();
        config.setPoolName("comply-publisher");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(maximumPoolSize);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(3000);
        config.setValidationTimeout(1000);
        // Start even when the database is down; each publish then fails with UNAVAILABLE.
        config.setInitializationFailTimeout(-1);
        return new PublisherPool(new HikariDataSource(config));
    }

    Optional<DataSource> dataSource() {
        return Optional.ofNullable(dataSource);
    }

    DataSourceTransactionManager transactionManager() {
        return transactionManager;
    }

    @Override
    public void close() {
        if (dataSource != null) {
            dataSource.close();
        }
    }
}
```

`JdbcPublicationRepository.java`:

```java
/** Runs a publication in one SERIALIZABLE transaction on the publisher pool; any exception rolls all of it back (NORM-15). */
@Implements({"NORM-15", "AC-06", "INV-03", "AGT-29"})
public final class JdbcPublicationRepository implements PublicationRepository {
    private final PublisherPool pool;
    private final UnaryOperator<PublicationTx> decorator;

    public JdbcPublicationRepository(PublisherPool pool) {
        this(pool, UnaryOperator.identity());
    }

    /** The decorator lets the atomicity IT inject a failure at any step. */
    JdbcPublicationRepository(PublisherPool pool, UnaryOperator<PublicationTx> decorator) {
        this.pool = pool;
        this.decorator = decorator;
    }

    @Override
    public <T> T inTransaction(Function<PublicationTx, T> work) {
        DataSource dataSource = pool.dataSource().orElseThrow(() -> new ReviewException(ReviewErrorCode.UNAVAILABLE));
        TransactionTemplate transaction = new TransactionTemplate(pool.transactionManager());
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        try {
            return transaction.execute(status -> work.apply(decorator.apply(new JdbcPublicationTx(dataSource))));
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.PUBLICATION_CONFLICT);
        }
    }
}
```

`ReviewAdapters.java`:

```java
/** Review and publication adapters; imported by comply-api only (decision 10). */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02", "AGT-29"})
public class ReviewAdapters {
    @Bean
    JdbcReviewRepository jdbcReviewRepository(DataSource dataSource) {
        return new JdbcReviewRepository(dataSource, new NetworkntCanonicalValidator());
    }

    @Bean(destroyMethod = "close")
    PublisherPool publisherPool(@Value("${comply.publisher-db.url:}") String url,
                                @Value("${comply.publisher-db.user:}") String user,
                                @Value("${comply.publisher-db.password:}") String password,
                                @Value("${comply.publisher-pool-size:2}") int poolSize) {
        return PublisherPool.configured(url, user, password, poolSize);
    }

    @Bean
    PublicationRepository publicationRepository(PublisherPool pool) {
        return new JdbcPublicationRepository(pool);
    }
}
```

- [ ] **Step 7: Update the register, `SchemaIT` and `PurposeRegisterIT`.**
  - `purpose-register.yaml`:
    - Add `review_action`, `draft_id`, `subject_ref`, `outcome` and `reason` to `logAttributes`.
    - Add an `indexes` entry: `{name: review_decision_by_draft, table: review_decision, accessPath: who approved this draft (JdbcPublicationTx.approverOf)}`.
    - Add `accessPaths` entries (each on a constraint-backed or listed index):
      - `draft by id` on `catalog_draft`, predicate `draft_id = ?`, columns `[draft_id]`, index `catalog_draft_pkey`, reader `JdbcReviewRepository.snapshot, JdbcPublicationTx.lockDraft`.
      - `units of a run` on `normalized_unit`, `run_id = ?`, `[run_id]`, `normalized_unit_pkey`, `JdbcReviewRepository.snapshot, JdbcPublicationTx.storedUnitCount`.
      - `approver of a draft` on `review_decision`, `draft_id = ? and action = 'APPROVE'`, `[draft_id, action]`, `review_decision_by_draft`, `JdbcPublicationTx.approverOf`.
      - `members of a catalog version` on `catalog_version_member`, `catalog_version_id = ?`, `[catalog_version_id]`, `catalog_version_member_pkey`, `ReviewDataAccess.membersOf`.
      - `idempotent status append` on `catalog_version_status`, `(catalog_version_id, status)` conflict check, `[catalog_version_id, status]`, `catalog_version_status_pkey`, `JdbcPublicationTx.appendStatus`.
    - Add one `classes` entry per new table, in the `catalog_audit_event` format:
      - `review_decision`, `catalog_version`, `catalog_version_member`, `ruleset_version`, `catalog_version_status`, `current_published`.
      - Each has `scope: SHARED_CATALOG`, `classification: operational`, `sensitivity: internal`, `owner: platform-team`, `systemOfRecord: true` and `dispositionPolicyId: POL-REG-EVIDENCE` (decision 16).
      - Each declares every column with a purpose. NULL rules: `reason` stores SQL NULL unless the action is REJECT; `previous_id` stores SQL NULL for the first version; `catalog_version_id` and `ruleset_version_id` on `current_published` store SQL NULL before the first publication.
      - Consumers: `review_decision`: review accountability (DATA-18, FR-07), separation of duties (SCAN-23). `catalog_version*` and `ruleset_version`: published catalog for scans (NORM-17, INV-01). `current_published`: which version scans read (NORM-19, ING-19).
    - Replace the `catalog_draft` "Provisional" comment with: `# REJECTED drafts (state = 'REJECTED') follow POL-OPS-ATTEMPT; every other draft follows POL-REG-EVIDENCE (P3a decision 16, closes P2b decision 7).`
  - `SchemaIT.SHARED_TABLES`: add the six tables (decision 5). If `SchemaIT` asserts an exact trigger or grant list, extend it with the V7 objects and record each changed assertion for PROC-04.
  - `PurposeRegisterIT.assertLogAttributesWithinAllowList`: add the five log keys to the test-local allow-list (decision 7).

- [ ] **Step 8: Run them and see them pass.** The Step 5 command → PASS. Then run all comply-adapters tests: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dcomply.phase=P2b` → PASS. That covers `SchemaIT`, `PurposeRegisterIT`, `NetworkntCanonicalValidatorTest` and the Flyway migration of the empty and P2b schemas.

- [ ] **Step 9: Commit.**

```bash
git add platform/comply-adapters/src/main/resources/db/migration/V7__review_and_publication.sql platform/comply-core/src/main/java/io/github/mjh5153/comply/normalization/application/port/UnitSchemaCheck.java platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc platform/data-dictionary/purpose-register.yaml
git commit -m "Add the V7 review and publication schema, JDBC adapters and the publisher pool"
```

## Task 5: Admin API, operator access and review telemetry

**Files:**
- Create (in `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/`):
  - `security/OperatorAccess.java`
  - `web/AdminCatalogDraftController.java`, `web/AdminProblems.java`
  - `dto/RejectRequest.java`, `dto/ReviewResponse.java`
  - `config/ReviewConfiguration.java`
  - `observability/MicrometerReviewTelemetry.java`
- Modify:
  - `ComplyApiApplication.java` (import `ReviewAdapters`), `web/Problems.java`, `src/main/resources/application.yaml`
  - `platform/comply-observability/src/main/java/io/github/mjh5153/comply/observability/TenantRefHasher.java` (+ `TenantRefHasherTest.java`)
- Test (in `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/`):
  - Modify `security/TestTenantAuthenticator.java`, `ApiTestDatabase.java`, `ApiInfoIT.java:54`, `ApiRuntimeIT.java:119`
  - Create `security/OperatorAccessTest.java`, `AdminCatalogApiIT.java`, `AdminCatalogUnconfiguredPublisherIT.java`
- Modify `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java` (decision 6).

**Interfaces:**
- Consumes:
  - From Task 3: `ReviewService` and `PublicationService`, with their constructors, `validate/approve/reject/publish`, `ReviewTelemetry.observe(action, draftId, subjectRef, reason, work)`, `ReviewResult` and `ReviewActor`.
  - From Task 4: `ReviewAdapters`, its beans `JdbcReviewRepository` and `PublicationRepository`, and `ReviewSeeds` (test-jar).
  - Existing: `AuthenticatedPrincipal` (`io.github.mjh5153.comply.tenancy.domain`) with `tenantId()`, `subjectRef()` and `roles()`; `TenantContext.requireCurrent()`; `TenantRefHasher`.
- Produces:
  - `TenantRefHasher.refForSubject(String)`, which gives `sr_` plus 32 hex characters.
  - `MicrometerReviewTelemetry(ObservationRegistry, TenantRefHasher)`.
  - `AdminProblems.of(ReviewErrorCode)` and `AdminProblems.invalidRequest()`, which give `ResponseEntity<Map<String, Object>>`.
  - `ApiTestDatabase.OPERATOR_TENANT` (a `TenantId`).
  - `TestTenantAuthenticator.tokenFor(TenantId, String, String...)`.

- [ ] **Step 1: Test tokens with roles, operator config, and the subject hash.**

`TestTenantAuthenticator` (decision 4):

```java
/** Accepts "test:<tenant-uuid>:<subject-ref>[:<ROLE,ROLE>]" only under the test profile. */
@Component
@Profile("test")
@Implements({"SCAN-23"})
public class TestTenantAuthenticator implements TenantAuthenticator {

    public static String tokenFor(TenantId tenant, String subjectRef) {
        return "test:" + tenant.value().toString() + ":" + subjectRef;
    }

    public static String tokenFor(TenantId tenant, String subjectRef, String... roles) {
        return tokenFor(tenant, subjectRef) + ":" + String.join(",", roles);
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        String[] parts = bearerToken.split(":");
        if ((parts.length != 3 && parts.length != 4) || !parts[0].equals("test")) {
            return Optional.empty();
        }
        Set<String> roles = parts.length == 3 ? Set.of("analyst") : Set.of(parts[3].split(","));
        try {
            return Optional.of(new AuthenticatedPrincipal(TenantId.of(parts[1]), parts[2], roles));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
```

In `ApiTestDatabase`, add:

```java
    /** The operator tenant every API IT runs with; seeded ACTIVE (seedTenant is idempotent). */
    static final TenantId OPERATOR_TENANT = TenantId.of("0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a");
```

In `properties()`, after the tenant-ref key:

```java
        Login publisher = DB.loginAs("publisher");
        props.put("COMPLY_OPERATOR_TENANT_ID", OPERATOR_TENANT.value().toString());
        props.put("COMPLY_PUBLISHER_DB_URL", publisher.url());
        props.put("COMPLY_PUBLISHER_DB_USER", publisher.username());
        props.put("COMPLY_PUBLISHER_DB_PASSWORD", publisher.password());
```

Then add `DB.seedTenant(OPERATOR_TENANT, "ACTIVE");` as the first line of `register(...)`.

Make two changes to comply-api `application.yaml`:
- Add `AGT-29, SCAN-07` to the first-line `# implements:` comment.
- Under `comply:` add:

```yaml
  operator-tenant-id: ${COMPLY_OPERATOR_TENANT_ID:}
  publisher-pool-size: 2
  publisher-db:
    url: ${COMPLY_PUBLISHER_DB_URL:}
    user: ${COMPLY_PUBLISHER_DB_USER:}
    password: ${COMPLY_PUBLISHER_DB_PASSWORD:}
```

`TenantRefHasher`: extract the HMAC into `private String hmac(String prefix, String value)`, and have `refFor` call `hmac("tr_", tenantId.value().toString())`. Then add:

```java
    /** Subject refs are logged only as this keyed hash (OBS-03); same key as tenant refs, different prefix. */
    public String refForSubject(String subjectRef) {
        return hmac("sr_", subjectRef);
    }
```

In `TenantRefHasherTest`, add a test. It computes the expected value independently, as `ObservabilityIT.expectedRef` does:

```java
    @Test
    @Tag("OBS-03")
    void OBS03_subjectRefsAreKeyedSrPrefixedAndDistinctFromTenantRefs() throws Exception {
        String key = "0123456789abcdef0123456789abcdef";
        TenantRefHasher hasher = TenantRefHasher.fromConfiguredKey(key);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = "sr_" + HexFormat.of().formatHex(mac.doFinal("alice".getBytes(StandardCharsets.UTF_8)), 0, 16);

        assertThat(hasher.refForSubject("alice")).isEqualTo(expected).matches("sr_[0-9a-f]{32}");
        assertThat(hasher.refForSubject("bob")).isNotEqualTo(expected);
    }
```

`InfraPolicyTest` (decision 6) needs two changes:
- Add `+ apiInstances * publisherPoolSize()` to `connectionBudget`.
- Add a `publisherPoolSize()` helper that reads comply-api's `application.yaml` with the regex `^\s*publisher-pool-size:\s*(\d+)\s*$`, in the same way as `poolSize`. It fails if the key is missing.

List it under PROC-04 (the budget grows; the ≤ 50 assertion is unchanged).

- [ ] **Step 2: Write the failing tests.**

`OperatorAccessTest.java`:

```java
@Implements({"SCAN-23"})
class OperatorAccessTest {
    static final TenantId OPERATOR = TenantId.of("0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a");

    static AuthenticatedPrincipal principal(TenantId tenant, String... roles) {
        return new AuthenticatedPrincipal(tenant, "alice", Set.of(roles));
    }

    static ReviewErrorCode codeOf(Runnable call) {
        try {
            call.run();
        } catch (ReviewException e) {
            return e.code();
        }
        throw new AssertionError("expected a ReviewException");
    }

    @Test
    @Tag("SCAN-23")
    void SCAN23_onlyTheConfiguredOperatorTenantActsAndUnknownRolesAreIgnored() {
        OperatorAccess access = new OperatorAccess(OPERATOR.value().toString());

        ReviewActor actor = access.actorFor(principal(OPERATOR, "CATALOG_REVIEWER", "analyst", "catalog_publisher"));
        assertThat(actor.subjectRef()).isEqualTo("alice");
        assertThat(actor.roles()).containsExactly(ReviewRole.CATALOG_REVIEWER);

        TenantId other = new TenantId(UUID.randomUUID());
        assertThat(codeOf(() -> access.actorFor(principal(other, "CATALOG_REVIEWER")))).isEqualTo(ReviewErrorCode.NOT_OPERATOR);
        for (String configured : Arrays.asList(null, "", "  ", "not-a-uuid")) {
            assertThat(codeOf(() -> new OperatorAccess(configured).actorFor(principal(OPERATOR, "CATALOG_REVIEWER"))))
                    .as(String.valueOf(configured)).isEqualTo(ReviewErrorCode.NOT_OPERATOR);
        }
    }
}
```

`AdminCatalogApiIT.java`:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"FR-07", "FR-13", "SCAN-07", "SCAN-23", "AC-06", "INV-03"})
class AdminCatalogApiIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-1", "CATALOG_PUBLISHER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<JsonNode> post(UUID draft, String action, String token, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + draft + "/" + action, HttpMethod.POST,
                new HttpEntity<>(json, headers), JsonNode.class);
    }

    static void assertProblem(ResponseEntity<JsonNode> response, int status, String code) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(response.getBody().path("code").asText()).isEqualTo(code);
        assertThat(response.getBody().path("type").asText())
                .isEqualTo("urn:comply:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    @Test
    @Tag("FR-07")
    @Tag("FR-13")
    @Tag("SCAN-07")
    void FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished() {
        UUID draft = SEEDS.nistDraft().draftId();

        ResponseEntity<JsonNode> validated = post(draft, "validate", REVIEWER, null);
        assertThat(validated.getStatusCode().value()).isEqualTo(200);
        assertThat(validated.getBody().path("state").asText()).isEqualTo("VALIDATED");
        assertThat(validated.getBody().path("outcome").asText()).isEqualTo("SUCCEEDED");
        assertThat(post(draft, "approve", REVIEWER, null).getBody().path("state").asText()).isEqualTo("HUMAN_APPROVED");

        ResponseEntity<JsonNode> published = post(draft, "publish", PUBLISHER, null);
        assertThat(published.getStatusCode().value()).isEqualTo(200);
        assertThat(published.getBody().path("state").asText()).isEqualTo("PUBLISHED");
        assertThat(published.getBody().path("acknowledgment").asText()).isEqualTo("PUBLISHED_COMMITTED");
        assertThat(published.getBody().path("catalogVersionId").asText()).matches("catalog_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*");
        assertThat(published.getBody().path("rulesetVersionId").asText())
                .isEqualTo(published.getBody().path("catalogVersionId").asText().replace("catalog_", "ruleset_"));

        UUID rejected = SEEDS.nistDraftWithInvalidUnit().draftId();
        ResponseEntity<JsonNode> failed = post(rejected, "validate", REVIEWER, null);
        assertThat(failed.getBody().path("outcome").asText()).isEqualTo("FAILED");
        assertThat(failed.getBody().path("findings").toString()).contains("UNIT_SCHEMA_INVALID");
        assertThat(post(rejected, "reject", REVIEWER, "{\"reason\": \"PARSER_DEFECT\"}").getBody().path("state").asText())
                .isEqualTo("REJECTED");

        assertProblem(post(rejected, "approve", REVIEWER, null), 409, "ILLEGAL_TRANSITION");
        assertProblem(post(UUID.randomUUID(), "validate", REVIEWER, null), 404, "DRAFT_NOT_FOUND");
        assertProblem(post(draft, "reject", REVIEWER, "{\"reason\": \"free text\"}"), 400, "INVALID_REQUEST");
        assertProblem(post(draft, "reject", REVIEWER, "{\"reason\": \"OTHER\", \"note\": \"x\"}"), 400, "INVALID_REQUEST");
        assertProblem(post(draft, "validate", REVIEWER, "{\"x\": 1}"), 400, "INVALID_REQUEST");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(REVIEWER);
        assertProblem(http.exchange("/v1/admin/catalog-drafts/not-a-uuid/validate", HttpMethod.POST,
                new HttpEntity<>(null, headers), JsonNode.class), 400, "INVALID_REQUEST");
        assertProblem(post(draft, "publish", REVIEWER, null), 403, "MISSING_ROLE");

        TenantId customer = new TenantId(UUID.randomUUID());
        DB.seedTenant(customer, "ACTIVE");
        assertProblem(post(draft, "validate", TestTenantAuthenticator.tokenFor(customer, "x", "CATALOG_REVIEWER"), null),
                403, "NOT_OPERATOR");
    }

    @Test
    @Tag("SCAN-23")
    void SCAN23_separationOfDutiesHoldsEvenForAPrincipalWithBothRoles() {
        String both = TestTenantAuthenticator.tokenFor(OPERATOR, "both-1", "CATALOG_REVIEWER", "CATALOG_PUBLISHER");
        UUID draft = SEEDS.nistDraft().draftId();
        post(draft, "validate", both, null);
        post(draft, "approve", both, null);

        assertProblem(post(draft, "publish", both, null), 403, "SEPARATION_OF_DUTIES");
        assertThat(SEEDS.state(draft)).isEqualTo("HUMAN_APPROVED");
        assertThat(post(draft, "publish", PUBLISHER, null).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @Tag("AC-06")
    @Tag("INV-03")
    void AC06_INV03_twoConcurrentPublishesGiveOne200AndOne409() throws Exception {
        UUID draft = SEEDS.nistDraft().draftId();
        SEEDS.approve(draft, "reviewer-1");
        String second = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-2", "CATALOG_PUBLISHER");
        long publishedBefore = SEEDS.count("catalog_version");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ResponseEntity<JsonNode>>> calls = new ArrayList<>();
            for (String token : List.of(PUBLISHER, second)) {
                calls.add(pool.submit(() -> {
                    go.await();
                    return post(draft, "publish", token, null);
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<ResponseEntity<JsonNode>> call : calls) {
                ResponseEntity<JsonNode> response = call.get(30, TimeUnit.SECONDS);
                statuses.add(response.getStatusCode().value());
                if (response.getStatusCode().value() == 409) {
                    assertThat(response.getBody().path("code").asText()).isIn("PUBLICATION_CONFLICT", "ILLEGAL_TRANSITION");
                }
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(SEEDS.count("catalog_version")).isEqualTo(publishedBefore + 1);
    }
}
```

The loser of the race sees one of two codes. If it arrives after the winner commits, it sees `ILLEGAL_TRANSITION` (the draft is already PUBLISHED). If the two overlap, it sees `PUBLICATION_CONFLICT`. Both are 409 and both leave exactly one version. This is the spec's "one 200 and one 409".

`AdminCatalogUnconfiguredPublisherIT.java` is a separate Spring context with the publisher URL blanked (AGT-29, decision 10):

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"AGT-29"})
class AdminCatalogUnconfiguredPublisherIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
        registry.add("COMPLY_PUBLISHER_DB_URL", () -> "");
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @Tag("AGT-29")
    void AGT29_anUnconfiguredPublisherPoolFailsClosedWith503() {
        ReviewSeeds seeds = new ReviewSeeds(ApiTestDatabase.DB);
        UUID draft = seeds.nistDraft().draftId();
        seeds.approve(draft, "reviewer-1");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "publisher-1", "CATALOG_PUBLISHER"));

        ResponseEntity<JsonNode> response = http.exchange("/v1/admin/catalog-drafts/" + draft + "/publish",
                HttpMethod.POST, new HttpEntity<>(null, headers), JsonNode.class);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().path("code").asText()).isEqualTo("UNAVAILABLE");
        assertThat(seeds.state(draft)).isEqualTo("HUMAN_APPROVED");
    }
}
```

`register` adds the publisher URL first and this test then overrides it. A later `registry.add` for the same key wins in `DynamicPropertyRegistry`. If it does not, give `register` a `boolean withPublisher` overload instead, and say so in the report.


- [ ] **Step 3: Run them and see them fail.** Run `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='AdminCatalogApiIT,AdminCatalogUnconfiguredPublisherIT' -Dtest='OperatorAccessTest,TenantRefHasherTest' -DskipTests=false -Dsurefire.failIfNoSpecifiedTests=false`. Expected: a compilation failure.

- [ ] **Step 4: Implement.**

`Problems`: extract the body map so the admin handler reuses it. `write` keeps its behaviour.

```java
    public static Map<String, Object> body(int status, String type, String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "urn:comply:problem:" + type);
        body.put("title", title);
        body.put("status", status);
        return body;
    }

    public static void write(HttpServletResponse response, ObjectMapper mapper, int status, String type, String title)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        mapper.writeValue(response.getOutputStream(), body(status, type, title));
    }
```

`web/AdminProblems.java`:

```java
/** Maps workflow error codes to problem responses: fixed titles, never a cause or request content (OBS-03). */
@Implements({"FR-13", "SCAN-07", "OBS-03"})
public final class AdminProblems {
    private AdminProblems() {
    }

    public static ResponseEntity<Map<String, Object>> of(ReviewErrorCode code) {
        return problem(status(code), code.name(), title(code));
    }

    public static ResponseEntity<Map<String, Object>> invalidRequest() {
        return problem(400, "INVALID_REQUEST", "The request is not valid for this endpoint");
    }

    static int status(ReviewErrorCode code) {
        switch (code) {
            case NOT_OPERATOR:
            case MISSING_ROLE:
            case SEPARATION_OF_DUTIES:
                return 403;
            case DRAFT_NOT_FOUND:
                return 404;
            case ILLEGAL_TRANSITION:
            case CONCURRENT_UPDATE:
            case PUBLICATION_CONFLICT:
                return 409;
            case UNAVAILABLE:
                return 503;
            default:
                throw new IllegalArgumentException("unmapped code");
        }
    }

    static String title(ReviewErrorCode code) {
        switch (code) {
            case NOT_OPERATOR:
                return "Only the operator tenant may review the shared catalog";
            case MISSING_ROLE:
                return "The caller lacks the role this action requires";
            case SEPARATION_OF_DUTIES:
                return "The approver of a draft cannot publish it";
            case DRAFT_NOT_FOUND:
                return "No such catalog draft";
            case ILLEGAL_TRANSITION:
                return "The draft is not in a state that allows this action";
            case CONCURRENT_UPDATE:
                return "The draft changed concurrently; retry";
            case PUBLICATION_CONFLICT:
                return "Another publication committed first; retry";
            case UNAVAILABLE:
                return "Review storage is unavailable";
            default:
                throw new IllegalArgumentException("unmapped code");
        }
    }

    private static ResponseEntity<Map<String, Object>> problem(int status, String code, String title) {
        Map<String, Object> body = Problems.body(status, code.toLowerCase(Locale.ROOT).replace('_', '-'), title);
        body.put("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
```

`security/OperatorAccess.java`:

```java
/**
 * Review is an operator action on the shared catalog: only principals of the configured operator tenant act, and only
 * the review roles they hold count. Unset or malformed configuration denies everyone (decision 14).
 */
@Implements({"SCAN-23", "AGT-05"})
public final class OperatorAccess {
    private final Optional<UUID> operatorTenant;

    public OperatorAccess(String configuredTenantId) {
        this.operatorTenant = parse(configuredTenantId);
    }

    private static Optional<UUID> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public ReviewActor actorFor(AuthenticatedPrincipal principal) {
        if (operatorTenant.isEmpty() || !operatorTenant.get().equals(principal.tenantId().value())) {
            throw new ReviewException(ReviewErrorCode.NOT_OPERATOR);
        }
        Set<ReviewRole> roles = EnumSet.noneOf(ReviewRole.class);
        for (ReviewRole role : ReviewRole.values()) {
            if (principal.roles().contains(role.name())) {
                roles.add(role);
            }
        }
        return new ReviewActor(principal.subjectRef(), roles);
    }
}
```

`dto/RejectRequest.java` and `dto/ReviewResponse.java`:

```java
/** The only accepted body: a fixed reason, no free text (decision 13); unknown properties are rejected. */
@Implements({"SCAN-07", "OBS-03"})
@JsonIgnoreProperties(ignoreUnknown = false)
public record RejectRequest(RejectReason reason) {
}
```

```java
@Implements({"FR-13", "SCAN-07"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReviewResponse(String draftId, String state, long version, String outcome, List<String> findings,
                             String catalogVersionId, String rulesetVersionId, String acknowledgment) {
    public static ReviewResponse of(ReviewResult r, String acknowledgment) {
        return new ReviewResponse(r.draftId().toString(), r.state().name(), r.version(), r.outcome().name(),
                r.findings().stream().map(Enum::name).toList(),
                r.catalogVersionId() == null ? null : r.catalogVersionId().value(),
                r.rulesetVersionId() == null ? null : r.rulesetVersionId().value(), acknowledgment);
    }
}
```

`web/AdminCatalogDraftController.java`:

```java
/** The four review actions (SCAN-07, FR-13). Validate, approve and publish take no body; reject takes a fixed reason. */
@RestController
@RequestMapping("/v1/admin/catalog-drafts/{draftId}")
@Implements({"FR-13", "SCAN-07", "FR-07", "SCAN-23"})
public class AdminCatalogDraftController {
    static final String PUBLISHED_COMMITTED = "PUBLISHED_COMMITTED";

    private final ReviewService reviews;
    private final PublicationService publications;
    private final OperatorAccess operators;

    public AdminCatalogDraftController(ReviewService reviews, PublicationService publications, OperatorAccess operators) {
        this.reviews = reviews;
        this.publications = publications;
        this.operators = operators;
    }

    @PostMapping("/validate")
    public ReviewResponse validate(@PathVariable String draftId, @RequestBody(required = false) String body) {
        requireNoBody(body);
        return ReviewResponse.of(reviews.validate(id(draftId), actor()), null);
    }

    @PostMapping("/approve")
    public ReviewResponse approve(@PathVariable String draftId, @RequestBody(required = false) String body) {
        requireNoBody(body);
        return ReviewResponse.of(reviews.approve(id(draftId), actor()), null);
    }

    @PostMapping("/reject")
    public ReviewResponse reject(@PathVariable String draftId, @RequestBody RejectRequest body) {
        if (body.reason() == null) {
            throw new InvalidRequest();
        }
        return ReviewResponse.of(reviews.reject(id(draftId), actor(), body.reason()), null);
    }

    @PostMapping("/publish")
    public ReviewResponse publish(@PathVariable String draftId, @RequestBody(required = false) String body) {
        requireNoBody(body);
        return ReviewResponse.of(publications.publish(id(draftId), actor()), PUBLISHED_COMMITTED);
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return AdminProblems.of(e.code());
    }

    @ExceptionHandler({InvalidRequest.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return AdminProblems.invalidRequest();
    }

    private ReviewActor actor() {
        return operators.actorFor(TenantContext.requireCurrent());
    }

    private static UUID id(String draftId) {
        try {
            return UUID.fromString(draftId);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest();
        }
    }

    private static void requireNoBody(String body) {
        if (body != null && !body.isBlank()) {
            throw new InvalidRequest();
        }
    }

    /** Carries no message: the response is the fixed INVALID_REQUEST problem. */
    static final class InvalidRequest extends RuntimeException {
        InvalidRequest() {
            super(null, null, false, false);
        }
    }
}
```

If `JsonBodyGuardFilter` rejects a body-less POST or a POST without a JSON content type before the controller runs, keep the filter. In that case send `Content-Type: application/json` with no body in the tests, and record the behaviour in the report.

`observability/MicrometerReviewTelemetry.java`:

```java
/**
 * One span (comply.review, low-cardinality outcome only) and one JSON log line per review action (OBS-08). The subject
 * is logged only as its keyed hash; exceptions are never attached to the span or logged with a message (OBS-03).
 */
@Implements({"OBS-08", "OBS-03"})
public final class MicrometerReviewTelemetry implements ReviewTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(MicrometerReviewTelemetry.class);

    private final ObservationRegistry registry;
    private final TenantRefHasher hasher;

    public MicrometerReviewTelemetry(ObservationRegistry registry, TenantRefHasher hasher) {
        this.registry = registry;
        this.hasher = hasher;
    }

    @Override
    public ReviewResult observe(ReviewAction action, UUID draftId, String subjectRef, RejectReason reason,
                                Supplier<ReviewResult> work) {
        long start = System.nanoTime();
        Observation observation = Observation.start("comply.review", registry);
        String outcome = "ERROR";
        try (Observation.Scope scope = observation.openScope()) {
            ReviewResult result = work.get();
            outcome = result.outcome().name();
            return result;
        } catch (ReviewException e) {
            outcome = e.code().name();
            throw e;
        } finally {
            observation.lowCardinalityKeyValue("outcome", outcome.toLowerCase(Locale.ROOT));
            observation.stop();
            LOG.info("review action completed",
                    kv("event", "review_action"),
                    kv("review_action", action.name()),
                    kv("draft_id", draftId.toString()),
                    kv("subject_ref", hasher.refForSubject(subjectRef)),
                    kv("outcome", outcome),
                    kv("reason", reason == null ? "" : reason.name()),
                    kv("duration_ms", (System.nanoTime() - start) / 1_000_000));
        }
    }
}
```

`config/ReviewConfiguration.java`:

```java
@Configuration(proxyBeanMethods = false)
@Implements({"FR-07", "SCAN-23"})
public class ReviewConfiguration {
    @Bean
    OperatorAccess operatorAccess(@Value("${comply.operator-tenant-id:}") String operatorTenantId) {
        return new OperatorAccess(operatorTenantId);
    }

    @Bean
    ReviewTelemetry reviewTelemetry(ObservationRegistry registry, TenantRefHasher hasher) {
        return new MicrometerReviewTelemetry(registry, hasher);
    }

    @Bean
    ReviewService reviewService(JdbcReviewRepository repository, ReviewTelemetry telemetry) {
        return new ReviewService(repository, repository, telemetry, Clock.systemUTC());
    }

    @Bean
    PublicationService publicationService(PublicationRepository repository, ReviewTelemetry telemetry) {
        return new PublicationService(repository, telemetry, Clock.systemUTC());
    }
}
```

`ComplyApiApplication`: `@Import({JdbcAdapters.class, ReviewAdapters.class})`.

`ApiInfoIT:54` and `ApiRuntimeIT:119`: change `"6"` to `"7"` (decision 17, PROC-04).

- [ ] **Step 5: Run them and see them pass.** Run the Step 3 command. Expected: PASS. Then run `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api,comply-observability,comply-traceability-check -am verify -Dcomply.phase=P2b`. Expected: PASS. That run includes `ApiSecurityIT`, `ObservabilityIT` and `InfraPolicyTest`. `ObservabilityIT` must stay green unchanged: the new log keys are in the register (Task 4).

- [ ] **Step 6: Commit.**

```bash
git add platform/comply-api/src platform/comply-observability/src platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java docs/superpowers/plans/2026-11-26-phase-3a-review-publish.md
git commit -m "Add the admin catalog review API, operator access and review telemetry"
```

## Task 6: OpenAPI contract and review gauges

**Files:**
- Create: `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`, `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/observability/ReviewGauges.java`
- Test: create `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminCatalogContractIT.java`, `ReviewObservabilityIT.java`

**Interfaces:**
- Consumes:
  - From Task 5: the endpoints, `ReviewResponse`, `AdminProblems.status/title` and `ApiTestDatabase.OPERATOR_TENANT`.
  - From Task 4: `ReviewMetricsSource` (the `JdbcReviewRepository` bean) and `ReviewSeeds`.
  - networknt `json-schema-validator` (already on comply-api's classpath through comply-adapters) and SnakeYAML.
- Produces: `ReviewGauges(ReviewMetricsSource, MeterRegistry, Clock)`, registered as a bean in `ReviewConfiguration`.

- [ ] **Step 1: Write the OpenAPI document.** The file is `admin-catalog.yaml`, OpenAPI `3.1.0`. Its component schemas are JSON Schema 2020-12, which the contract test validates directly.

```yaml
# implements: TEST-17, SCAN-07, FR-13
openapi: 3.1.0
info:
  title: Comply admin catalog review
  version: "1"
paths:
  /v1/admin/catalog-drafts/{draftId}/validate:
    post:
      operationId: validateDraft
      parameters: [{$ref: '#/components/parameters/draftId'}]
      responses: &actionResponses
        "200": {description: Action recorded, content: {application/json: {schema: {$ref: '#/components/schemas/ReviewResponse'}}}}
        "400": {$ref: '#/components/responses/Problem'}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "404": {$ref: '#/components/responses/Problem'}
        "409": {$ref: '#/components/responses/Problem'}
        "503": {$ref: '#/components/responses/Problem'}
  /v1/admin/catalog-drafts/{draftId}/approve:
    post:
      operationId: approveDraft
      parameters: [{$ref: '#/components/parameters/draftId'}]
      responses: *actionResponses
  /v1/admin/catalog-drafts/{draftId}/reject:
    post:
      operationId: rejectDraft
      parameters: [{$ref: '#/components/parameters/draftId'}]
      requestBody:
        required: true
        content: {application/json: {schema: {$ref: '#/components/schemas/RejectRequest'}}}
      responses: *actionResponses
  /v1/admin/catalog-drafts/{draftId}/publish:
    post:
      operationId: publishDraft
      parameters: [{$ref: '#/components/parameters/draftId'}]
      responses: *actionResponses
components:
  securitySchemes:
    bearer: {type: http, scheme: bearer}
  parameters:
    draftId: {name: draftId, in: path, required: true, schema: {type: string, format: uuid}}
  responses:
    Problem:
      description: RFC 9457 problem
      content: {application/problem+json: {schema: {$ref: '#/components/schemas/Problem'}}}
  schemas:
    RejectRequest:
      type: object
      additionalProperties: false
      required: [reason]
      properties:
        reason: {enum: [SOURCE_DEFECT, PARSER_DEFECT, SUPERSEDED_BY_NEWER_DRAFT, OUT_OF_SCOPE, OTHER]}
    ReviewResponse:
      type: object
      additionalProperties: false
      required: [draftId, state, version, outcome, findings]
      properties:
        draftId: {type: string, format: uuid}
        state: {enum: [DRAFT_PARSED, DRAFT_AI_PROPOSED, VALIDATED, HUMAN_APPROVED, PUBLISHED, SUPERSEDED, WITHDRAWN, REJECTED]}
        version: {type: integer, minimum: 0}
        outcome: {enum: [SUCCEEDED, FAILED]}
        findings:
          type: array
          items: {enum: [RUN_NOT_SUCCEEDED, UNIT_SCHEMA_INVALID, LOCATOR_MISSING, DUPLICATE_CITATION, CURRENT_CONFLICT]}
        catalogVersionId: {type: string, pattern: '^catalog_\d{4}_\d{2}_\d{2}_[1-9]\d*$', maxLength: 64}
        rulesetVersionId: {type: string, pattern: '^ruleset_\d{4}_\d{2}_\d{2}_[1-9]\d*$', maxLength: 64}
        acknowledgment: {const: PUBLISHED_COMMITTED}
    Problem:
      type: object
      required: [type, title, status]
      properties:
        type: {type: string, pattern: '^urn:comply:problem:[a-z-]+$'}
        title: {type: string}
        status: {type: integer}
        code:
          enum: [INVALID_REQUEST, NOT_OPERATOR, MISSING_ROLE, SEPARATION_OF_DUTIES, DRAFT_NOT_FOUND,
                 ILLEGAL_TRANSITION, CONCURRENT_UPDATE, PUBLICATION_CONFLICT, UNAVAILABLE]
security: [{bearer: []}]
```

The `state` enum lists all eight `DraftState` constants, so any draft the API returns validates.

- [ ] **Step 2: Write the failing contract IT.** `AdminCatalogContractIT.java`:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"TEST-17"})
class AdminCatalogContractIT {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String SPEC = "/openapi/admin-catalog.yaml";
    static final ReviewSeeds SEEDS = new ReviewSeeds(ApiTestDatabase.DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static JsonNode document() throws IOException {
        try (InputStream in = AdminCatalogContractIT.class.getResourceAsStream(SPEC)) {
            return JSON.valueToTree(new Yaml().load(in));
        }
    }

    /** A 2020-12 schema for one component, with every #/components/... ref resolvable against the whole document. */
    static JsonSchema schema(JsonNode document, String component) {
        ObjectNode root = document.deepCopy();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        root.put("$ref", "#/components/schemas/" + component);
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root);
    }

    ResponseEntity<String> post(UUID draft, String action, String token, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + draft + "/" + action, HttpMethod.POST,
                new HttpEntity<>(json, headers), String.class);
    }

    static void assertMatches(JsonNode document, ResponseEntity<String> response) throws IOException {
        int status = response.getStatusCode().value();
        JsonNode documented = document.at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1validate/post/responses/" + status);
        assertThat(documented.isMissingNode()).as("status %s is documented", status).isFalse();
        String component = status == 200 ? "ReviewResponse" : "Problem";
        String mediaType = status == 200 ? "application/json" : "application/problem+json";
        assertThat(response.getHeaders().getContentType().toString()).startsWith(mediaType);
        Set<ValidationMessage> errors = schema(document, component).validate(JSON.readTree(response.getBody()));
        assertThat(errors).as("%s %s", status, response.getBody()).isEmpty();
    }

    @Test
    @Tag("TEST-17")
    void TEST17_everyAdminResponseMatchesTheOpenApiDocument() throws IOException {
        JsonNode document = document();
        String reviewer = TestTenantAuthenticator.tokenFor(OPERATOR, "contract-reviewer", "CATALOG_REVIEWER");
        String publisher = TestTenantAuthenticator.tokenFor(OPERATOR, "contract-publisher", "CATALOG_PUBLISHER");
        UUID good = SEEDS.nistDraft().draftId();
        UUID bad = SEEDS.nistDraftWithInvalidUnit().draftId();

        List<ResponseEntity<String>> responses = List.of(
                post(good, "validate", reviewer, null),
                post(good, "approve", reviewer, null),
                post(good, "publish", publisher, null),
                post(bad, "validate", reviewer, null),
                post(bad, "reject", reviewer, "{\"reason\": \"SOURCE_DEFECT\"}"),
                post(bad, "approve", reviewer, null),
                post(UUID.randomUUID(), "validate", reviewer, null),
                post(good, "reject", reviewer, "{\"reason\": \"nope\"}"),
                post(good, "publish", reviewer, null),
                post(good, "validate", "test:not-a-token", null));
        assertThat(responses).extracting(r -> r.getStatusCode().value())
                .containsExactly(200, 200, 200, 200, 200, 409, 404, 400, 403, 401);
        for (ResponseEntity<String> response : responses) {
            assertMatches(document, response);
        }
        assertThat(document.at("/paths").size()).isEqualTo(4);
        for (String action : List.of("validate", "approve", "reject", "publish")) {
            assertThat(document.at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1" + action + "/post").isMissingNode())
                    .as(action).isFalse();
        }
    }

    @Test
    @Tag("TEST-17")
    void TEST17_everyErrorCodeHasADocumentedProblemResponse() throws IOException {
        JsonNode document = document();
        JsonNode codes = document.at("/components/schemas/Problem/properties/code/enum");
        Set<String> documented = new TreeSet<>();
        codes.forEach(c -> documented.add(c.asText()));
        Set<String> expected = new TreeSet<>(Set.of("INVALID_REQUEST"));
        for (ReviewErrorCode code : ReviewErrorCode.values()) {
            expected.add(code.name());
            String status = String.valueOf(AdminProblems.of(code).getStatusCode().value());
            assertThat(document.at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1publish/post/responses/" + status)
                    .isMissingNode()).as(code.name()).isFalse();
            assertThat(schema(document, "Problem").validate(JSON.valueToTree(AdminProblems.of(code).getBody())))
                    .as(code.name()).isEmpty();
        }
        assertThat(documented).isEqualTo(expected);
    }
}
```

The 401 body is the existing `unauthenticated` problem. It carries no `code`, which the schema allows because `code` is optional. Every action shares one response map (`*actionResponses`), so checking the `validate` path's statuses covers all four.

- [ ] **Step 3: Write the failing observability IT.** `ReviewObservabilityIT.java` follows `ObservabilityIT`'s setup: `@AutoConfigureObservability`, `@ExtendWith(OutputCaptureExtension.class)` and an `ObservationHandler` bean that records contexts named `comply.review`.

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureObservability
@ExtendWith(OutputCaptureExtension.class)
@Implements({"OBS-08"})
class ReviewObservabilityIT {
    static final ObjectMapper JSON = new ObjectMapper();
    static final ReviewSeeds SEEDS = new ReviewSeeds(ApiTestDatabase.DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Probe {
        static final List<Map<String, String>> REVIEW_SPANS = new CopyOnWriteArrayList<>();

        @Bean
        ObservationHandler<Observation.Context> reviewSpanRecorder() {
            return new ObservationHandler<>() {
                @Override
                public boolean supportsContext(Observation.Context context) {
                    return "comply.review".equals(context.getName());
                }

                @Override
                public void onStop(Observation.Context context) {
                    Map<String, String> keys = new LinkedHashMap<>();
                    context.getAllKeyValues().forEach(kv -> keys.put(kv.getKey(), kv.getValue()));
                    REVIEW_SPANS.add(keys);
                }
            };
        }
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    MeterRegistry meters;

    @Autowired
    ReviewGauges gauges;

    int post(UUID draft, String action, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + draft + "/" + action, HttpMethod.POST,
                new HttpEntity<>(null, headers), String.class).getStatusCode().value();
    }

    static List<JsonNode> reviewLines(CapturedOutput output, int from) throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                JsonNode json = JSON.readTree(line);
                if ("review_action".equals(json.path("event").asText())) {
                    lines.add(json);
                }
            }
        }
        return lines;
    }

    @Test
    @Tag("OBS-08")
    void OBS08_draftAgeAndPublicationLagGaugesAndOneReviewActionLogPerAction(CapturedOutput output) throws Exception {
        String reviewer = TestTenantAuthenticator.tokenFor(OPERATOR, "obs-reviewer-secret-subject", "CATALOG_REVIEWER");
        String publisher = TestTenantAuthenticator.tokenFor(OPERATOR, "obs-publisher", "CATALOG_PUBLISHER");
        UUID waiting = SEEDS.nistDraft().draftId();
        UUID draft = SEEDS.nistDraft().draftId();
        int from = output.getOut().length();
        Probe.REVIEW_SPANS.clear();

        assertThat(List.of(post(draft, "validate", reviewer), post(draft, "approve", reviewer),
                post(draft, "publish", publisher), post(draft, "publish", publisher))).containsExactly(200, 200, 200, 409);

        await().atMost(Duration.ofSeconds(5)).until(() -> reviewLines(output, from).size() == 4);
        List<JsonNode> lines = reviewLines(output, from);
        assertThat(lines).extracting(l -> l.path("review_action").asText() + ":" + l.path("outcome").asText())
                .containsExactly("VALIDATE:SUCCEEDED", "APPROVE:SUCCEEDED", "PUBLISH:SUCCEEDED", "PUBLISH:ILLEGAL_TRANSITION");
        for (JsonNode line : lines) {
            assertThat(line.path("draft_id").asText()).isEqualTo(draft.toString());
            assertThat(line.path("subject_ref").asText()).matches("sr_[0-9a-f]{32}");
            assertThat(line.has("duration_ms")).isTrue();
        }
        assertThat(output.getOut().substring(from)).doesNotContain("obs-reviewer-secret-subject");
        assertThat(Probe.REVIEW_SPANS).hasSize(4)
                .allSatisfy(span -> assertThat(span.keySet()).containsExactly("outcome"));

        gauges.refresh();
        Gauge age = meters.get("comply.review.draft.age").tag("status", "draft_parsed").gauge();
        assertThat(age.value()).isGreaterThanOrEqualTo(0.0);
        assertThat(meters.get("comply.review.publication.lag").gauge().value()).isGreaterThanOrEqualTo(0.0);
        assertThat(meters.find("comply.review.draft.age").gauges()).extracting(g -> g.getId().getTag("status"))
                .containsExactlyInAnyOrder("draft_parsed", "validated", "human_approved");
        assertThat(waiting).isNotNull();
    }
}
```

- [ ] **Step 4: Run them and see them fail.** Run `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='AdminCatalogContractIT,ReviewObservabilityIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false`. Expected: the contract IT fails on the missing resource, and the observability IT fails to compile because `ReviewGauges` does not exist yet.

- [ ] **Step 5: Implement the gauges.** `ReviewGauges.java`:

```java
/**
 * Draft age by unpublished status and the last publication's lag, in seconds (OBS-08). Values are cached and refreshed
 * on a schedule, so a scrape never hits the database; a failed read keeps the last values.
 */
@Implements({"OBS-08"})
public final class ReviewGauges {
    private static final Logger LOG = LoggerFactory.getLogger(ReviewGauges.class);
    private static final List<DraftState> TRACKED = List.of(DraftState.DRAFT_PARSED, DraftState.VALIDATED,
            DraftState.HUMAN_APPROVED);

    private final ReviewMetricsSource source;
    private final Clock clock;
    private final Map<DraftState, AtomicReference<Double>> ages = new EnumMap<>(DraftState.class);
    private final AtomicReference<Double> lag = new AtomicReference<>(0.0);

    public ReviewGauges(ReviewMetricsSource source, MeterRegistry registry, Clock clock) {
        this.source = source;
        this.clock = clock;
        for (DraftState state : TRACKED) {
            AtomicReference<Double> value = new AtomicReference<>(0.0);
            ages.put(state, value);
            Gauge.builder("comply.review.draft.age", value, AtomicReference::get).baseUnit("seconds")
                    .tag("status", state.name().toLowerCase(Locale.ROOT)).register(registry);
        }
        Gauge.builder("comply.review.publication.lag", lag, AtomicReference::get).baseUnit("seconds").register(registry);
    }

    @Scheduled(fixedDelayString = "PT30S")
    public void refresh() {
        try {
            Map<DraftState, Instant> oldest = source.oldestUnpublished();
            Instant now = clock.instant();
            for (DraftState state : TRACKED) {
                Instant created = oldest.get(state);
                ages.get(state).set(created == null ? 0.0 : Math.max(0, Duration.between(created, now).toMillis()) / 1000.0);
            }
            source.lastPublicationLag().ifPresent(d -> lag.set(d.toMillis() / 1000.0));
        } catch (RuntimeException e) {
            LOG.warn("review gauge refresh failed", kv("event", "review_gauge_refresh_failed"),
                    kv("failure_reason", e.getClass().getSimpleName()));
        }
    }
}
```

In `ReviewConfiguration`, add:

```java
    @Bean
    ReviewGauges reviewGauges(JdbcReviewRepository source, MeterRegistry registry) {
        return new ReviewGauges(source, registry, Clock.systemUTC());
    }
```

comply-api has no `@EnableScheduling` today, so add it to `ReviewConfiguration`. Put `review_gauge_refresh_failed` in the register only if `ObservabilityIT` checks event values. `failure_reason` and `event` are already in the register.

- [ ] **Step 6: Run them and see them pass.** Run the Step 4 command. Expected: PASS. Then run the comply-api module: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dcomply.phase=P2b`. Expected: PASS.

- [ ] **Step 7: Commit.**

```bash
git add platform/comply-api/src
git commit -m "Add the admin catalog OpenAPI contract tests and the review gauges"
```

## Task 7: Runbook, gate record and the P3a gate build

**Files:**
- Create: `docs/runbooks/review-publish.md`, `docs/superpowers/evidence/P3a-gate.md`
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (the 21 P3a rows to `IMPLEMENTED`)

**Interfaces:**
- Consumes: every earlier task's commit and test names, and each task report's PROC-04 notes.
- Produces: the gate record that the human signs at PROC-08.

- [ ] **Step 1: Write the runbook.** The file is `docs/runbooks/review-publish.md`, and its first line is `<!-- implements: TF-12, FR-13, AGT-29 -->` (match the P2b runbook's first-line format if it differs). It has these sections:
  - **Prerequisites.** Two deployment secrets: `COMPLY_OPERATOR_TENANT_ID` (the operator tenant UUID) and `COMPLY_PUBLISHER_DB_URL`/`_USER`/`_PASSWORD` (a LOGIN member of `publisher`). Without them, review is denied (403 `NOT_OPERATOR`) or publish returns 503 `UNAVAILABLE`. The section says who issues tokens with `CATALOG_REVIEWER` and `CATALOG_PUBLISHER`, and that one person must not approve and publish the same draft.
  - **Workflow.** The four `curl` calls with `Authorization: Bearer <token>` placeholders (never real values): validate, approve, publish, and reject with a fixed reason. It shows the expected states and the `PUBLISHED_COMMITTED` acknowledgment.
  - **Errors.** The table of codes, statuses and operator actions. For `PUBLICATION_CONFLICT`, re-read and retry once. For `CONCURRENT_UPDATE`, retry. For `UNAVAILABLE`, check the publisher pool secret and database health.
  - **Audit and evidence (TF-12).** Publication is the audited one-off command. Every publish writes `comply.catalog_audit_event` with `action = 'catalog.publish'`, and a read-only SQL query lists the publish history. Published rows can't be changed or deleted by anyone, the superuser included.
  - **Observability.** The `review_action` log fields, the `comply.review` span, and the two gauges. Suggested alerts: `comply.review.draft.age{status="human_approved"}` above 7 days; publication lag above 14 days.
  - **Rollback.** No version is ever edited. To withdraw a bad catalog, publish a corrected draft, which supersedes the old version. Restoring an earlier version is P4 (not in P3a).

- [ ] **Step 2: Mark the rows implemented.** In the umbrella register, set the status column of all 21 P3a rows to `IMPLEMENTED`: FR-07, FR-13, DATA-11, DATA-18, ING-19, NORM-15, NORM-16, NORM-17, NORM-18, NORM-19, AGT-05, AGT-22, AGT-29, SCAN-07, SCAN-23, OBS-08, TEST-17, TF-12, AC-06, INV-01, INV-03. Then run `grep -c "| P3a |.*| IMPLEMENTED |" docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. Expected: 21.

- [ ] **Step 3: Run the gate build.** Run `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P3a -Dcomply.gate=true 2>&1 | tee /private/tmp/claude-501/p3a-gate.log | tail -60`. Expected: BUILD SUCCESS, and the traceability report shows 21/21 P3a rows verified with no open row at or before P3a. If a row is not verified, fix its tag or `@Implements` location; never loosen a check. Record the test counts (tests, failures, errors, skipped) per module from the log.

- [ ] **Step 4: Write the gate record.** `docs/superpowers/evidence/P3a-gate.md` follows `P2b-gate.md`'s layout and has these sections:
  - **Scope:** DEC-P3-SPLIT and the 21 rows, each with its verifying test keys (copy the requirement map, updated with the final names).
  - **Build evidence:** the command, the commit, BUILD SUCCESS, the per-module test counts, and the traceability summary line.
  - **Decisions:** Gate B decisions 1–19 with the human answers.
  - **PROC-04, changed assertions** (each with file:line, old, new, and the reason):
    - `KernelTypesTest:101` (`CatalogVersionId.random()` is replaced by an exact-value and malformed-id check).
    - `RegisterRulesTest:68,72` (`"P3"` becomes `"P3a"`).
    - `SchemaIT.SHARED_TABLES` (plus six tables).
    - `PurposeRegisterIT` allow-list (plus five keys).
    - `InfraPolicyTest.connectionBudget` (plus the publisher pool; the ≤ 50 limit is unchanged).
    - `ApiInfoIT:54` and `ApiRuntimeIT:119` (`"6"` becomes `"7"`).
    - Any others the task reports list.
  - **Carry-overs, open for the human:**
    - **DEC-CRED:** two leaked database passwords remain in git history. Rotate before the first deployment; refer to them only by path:line, SHA-256 prefix and length.
    - SEC-19 was not run (P2b decision 41).
    - The M-3 test question.
    - The P1 deviations and the `source_check` disposition.
    - The modified terraform lock files (never staged).
    - The deferred minors from the task ledger.
    - New this phase: the deployment secrets `COMPLY_OPERATOR_TENANT_ID` and `COMPLY_PUBLISHER_DB_*`, which are needed before deployment.
  - **Closed:** P2b decision 7 (draft retention, via decision 16).
  - **Approval:** `PROC-08 human approval: pending`.

- [ ] **Step 5: Commit, then STOP.**

```bash
git add docs/runbooks/review-publish.md docs/superpowers/evidence/P3a-gate.md docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git commit -m "Record Phase 3a evidence, add the review and publish runbook and mark the P3a rows implemented"
```

Stop here. Present the gate record to the human for PROC-08 approval, and surface DEC-CRED. Silence is not approval. Do not start P3b.
