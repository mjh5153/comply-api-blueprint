# RGW-1 — Rule Governance Workbench read API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- Operators can find drafts and proposals without knowing an ID: a draft list, a draft detail with its decision history, a paged proposal summary view, and a proposal detail with the cited source units and model provenance.
- Every new read is server-authorized (reviewer or publisher in the operator tenant), bounded in queries, and sent with `Cache-Control: no-store`.
- The API accepts cross-origin calls only from exact origins in `COMPLY_WEB_ORIGINS` (default: none).
- Everything is proven on one machine. Nothing is planned, applied, pushed or deployed.

**Architecture:**
- `comply-core`:
  - `review.application.read`: the read records (`DraftKey`, `ProposalKey`, `Page`, `DraftSummary`, `DecisionEntry`, `DraftDetail`, `ProposalSummary`, `CitedUnit`, `ProposalDetail`).
  - `review.application.port.ReviewReadRepository` (port).
  - `review.application.ReviewReadService`: role check, limit check, `limit + 1` paging, not-found errors.
  - `ReviewActor.requireReader()`.
- `comply-adapters`:
  - `adapters.jdbc.JdbcReviewReadRepository`: read-only JDBC projections, a fixed number of statements per read.
  - `ReviewAdapters` gains its bean.
  - Test helpers: `CountingDataSource`, `AgentSeeds.stagedProposalOn/extraProposal/bulkProposals`, `ReviewSeeds.nistDraftCreatedAt`.
  - `V13__rule_proposal_by_draft_locator.sql` and `R13`, only if the EXPLAIN test shows a sequential scan (D3).
- `comply-api`:
  - `runtime.api.web.AdminDraftReadController` (draft list and detail).
  - `AdminAiProposalController` gains `?view=summary` and `/{proposalId}`.
  - `ReadCursor` and `ReadParams` (web), the response DTOs (dto), `ReviewConfiguration` gains the service bean.
  - `runtime.api.config.WebOriginsConfiguration`: the CORS filter.
  - `openapi/admin-catalog.yaml` documents the three new paths and the summary view.
- `comply-traceability-check`: `Phase.ORDER` gains `RGW-1`..`RGW-5` between `P5a` and `P5b`; `SpecRegister` treats `RGW-n` rows as register rows.
- Docs: the register rows, decision-log row and ADR index rows in the umbrella spec, a README row, and the evidence record.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, Spring `JdbcClient`, Spring Web `CorsFilter`, Flyway, JUnit 5, AssertJ, Testcontainers PostgreSQL 16 (`postgres:16-alpine`), ArchUnit 1.4.1, networknt json-schema-validator, `java.net.http.HttpClient` (CORS tests only, localhost).

**Specs:**
- This work: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` (§3 rows RGW-API-01..08, §5, §7, §8). Gate A was approved on 2026-12-05 and recorded in a8218ea.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs.
- The Gate B decisions below amend the RGW spec once approved.

**Status:** Approved at Gate B (human, 2026-12-05, "Approve gate b", on ff94907), with D1–D11 as written.

## Decisions for Gate B

These came out of reading the code while planning. D1, D3, D7 and D10 change or sharpen what the approved spec says, so they need a human answer.

1. **D1: RGW ranks between P5a and P5b, not after P5b.**
   - Spec §3 says `Phase.ORDER` gains `RGW-1`..`RGW-5` after `P5b`. A gate build at phase `RGW-1` would then make every P5b row due, and NFR-01 (P5b, production availability) stays PLANNED until launch, so every RGW gate would fail.
   - Proposal: `ORDER = P0, P1, P2a, P2b, P3a, P3b, P4a, P4b, P5a, RGW-1, RGW-2, RGW-3, RGW-4, RGW-5, P5b`. A new decision row, `DEC-RGW-ORDER`, records this. A later P5b gate makes every RGW row due, which is right: launch comes after the workbench.
   - `SpecRegister.isAttemptedRow` (line 51) accepts `RGW-[1-5]` as a phase, so a malformed RGW row is reported instead of silently skipped.
   - PROC-04 consequence: none. `DECP5SPLIT_PROC02_phaseFiveSlicesFollowP4bAndP5IsUnknown` still holds (P5a < P5b). One new test.
2. **D2: the admin contract path count moves from 7 to 10.**
   - `AdminCatalogContractIT.java:114` pins `document.at("/paths").size()` to `7`. The new paths are `/v1/admin/catalog-drafts`, `/v1/admin/catalog-drafts/{draftId}` and `/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}`. The summary view is a query on the existing `ai-proposals` path.
   - PROC-04 consequence: `isEqualTo(7)` becomes `isEqualTo(10)`, still an exact match. Listed in the evidence.
3. **D3: the proposal index stays conditional, with `proposal_id` as its third column.**
   - Spec §5 adds `rule_proposal (draft_id, unit_locator)` only if `EXPLAIN` on ≥ 15,000 proposals shows a sequential scan. Task 3 runs that test first. Expect it to fail without the index: the only existing index that starts with `draft_id` is the unique `(draft_id, agent_run_id, unit_locator)`, which cannot return rows in `unit_locator` order, and when one draft holds most of the table the planner prefers a sequential scan.
   - If the scan appears, `V13` creates `rule_proposal_by_draft_locator ON comply.rule_proposal (draft_id, unit_locator, proposal_id)`. `proposal_id` is the keyset tiebreak, so the page query reads the index in order and stops after `limit + 1` rows.
   - PROC-04 consequence, only if V13 is added: four version pins move from 12 to 13, each still an exact match: `SchemaIT.java:84` (version list gains `"13"`), `MigrationRollbackIT.java:33` (`LATEST = 13`), `ApiInfoIT.java:54` and `ApiRuntimeIT.java:119` (`schemaVersion` `"13"`). All are listed in the evidence, with the EXPLAIN output either way.
4. **D4: proposal reads check the AI flag first; draft reads have no flag.**
   - The summary view and proposal detail sit under `ai-proposals`, which answers 404 `FEATURE_DISABLED` to everyone when `comply.ai.proposals.enabled` is false (NG-05). The new proposal reads do the same, before identity. Draft reads always work: drafts exist without AI.
5. **D5: a new `ReviewActor.requireReader()`; the existing proposal list is unchanged.**
   - Spec RGW-API-05 lets a publisher read. `require(ReviewAction)` has no read action, so `requireReader()` accepts `CATALOG_REVIEWER` or `CATALOG_PUBLISHER`. The existing `GET …/ai-proposals` (no `view`) keeps `require(VALIDATE)`, so its behaviour does not change.
6. **D6: one 404 for any proposal that is not under the given draft.**
   - An unknown proposal ID, a proposal ID under another draft, and an unknown draft ID on the detail route all return 404 `PROPOSAL_NOT_FOUND` with the same body, from one query that joins on both IDs.
   - The summary view with an unknown draft returns 404 `DRAFT_NOT_FOUND`, like the existing list. Draft detail with an unknown ID returns `DRAFT_NOT_FOUND`.
7. **D7: CORS runs before authentication, and a refused origin gets Spring's plain 403.**
   - The filter runs at `HIGHEST_PRECEDENCE + 15`: after request logging (+10), before the body guard (+20) and authentication (+30). A preflight ends in the CORS filter and never reaches authentication.
   - The filter is always registered. With the default empty origin list, every cross-origin request to `/v1/*` is refused. Requests without `Origin`, and same-origin requests, are untouched.
   - A refused origin gets Spring's `403` with the text body `Invalid CORS request`, not `application/problem+json`. A browser cannot read either, and keeping Spring's processor avoids writing our own CORS code.
8. **D8: draft order tiebreak is `draftId` descending,** to match "newest first". Spec §3 says "newest first then `draftId`" without a direction.
9. **D9: draft history holds draft decisions only.**
   - Draft detail history is the draft's `review_decision` rows with `artifact_type = 'DRAFT'` (validate, approve, reject, publish). Proposal accept and reject decisions appear in each proposal's own history, so a draft with 500 proposals does not return 500 history rows.
10. **D10: bad parameters are 400, and read problems are not cached.**
    - `limit` must be an integer 1..100 written plainly (`[1-9][0-9]{0,2}`, at most 100); anything else, including an empty value, is 400 `INVALID_REQUEST`, not clamped.
    - An empty or unknown `state`, `status` or `view`, or a cursor that does not decode to a key of the right kind, is 400.
    - Problem responses from the draft read controller and the AI proposal controller also carry `Cache-Control: no-store` (both controllers' handlers; the POST routes gain the header on errors, which changes no existing assertion).
11. **D11: tests isolate themselves inside one shared database.**
    - All ITs share one database per module and rows are never cleared. A draft list test seeds its drafts at a random far-future instant (year 2300 or later) one second apart and reads from a cursor just after that window, so other tests' drafts never appear on its first page.
    - The 15,000 bulk proposals stay in the shared adapters database. Other tests assert on their own drafts only. If an existing gauge or count test breaks, investigate and report it; never loosen it.

## Global Constraints

### Code rules

- **Java 17 language level.** No pattern-matching `switch` and no record patterns; `instanceof` patterns are fine.
- **Requirement IDs in tests.**
  - A test method's name starts with the ID(s) without hyphens (`RGWAPI01_...`) and carries one `@Tag("RGW-API-01")` per ID.
  - The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An unknown tag is an error (rule 5), so Task 1 adds the register rows before any code cites them.
  - An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
  - IDs used here: `RGW-API-01`..`RGW-API-08`, `DEC-RGW-ORDER` (name prefix `DECRGWORDER`), `PROC-02`, `NG-05`.
- **Implements markers.** Every new class, including test classes, carries `@Implements({...})`. SQL files carry a first-line `implements:` comment. Add IDs to an existing marker; never remove any.
- **Verification kinds.** Never use JUnit assumptions on a tagged test, and never tag a test that the normal build does not run.
- **Test keys** are `declaringClass#method`. No tagged `@Test` methods in an abstract base class.

### Architecture rules

- **No slice cycles.** `inference` already depends on `review`, so nothing in `review` may import `inference..` (for example `inference.domain.ConfidenceLevel`). Confidence values are plain strings in the core records.
- **Ports are interfaces.** Every class in `..application.port..` is an interface, so the read records live in `review.application.read`.
- **Domain does not depend on application.**
- **Adapters never depend on runtimes.** `comply-adapters` does not import `runtime..`.
- **No entity is serialized.** Controllers map core records to DTO records in `runtime.api.dto`.
- **Every read is read-only.** `JdbcReviewReadRepository` runs each read inside a read-only `TransactionTemplate` and translates failures with `ReviewDataAccess.translate(e, ReviewErrorCode.UNAVAILABLE)`.
- **No Spring Security, no new library, no `@Transactional`.**
- **API code outside `runtime.api.security`** never calls `TenantId.of` and never takes a `TenantId` or `AuthenticatedPrincipal` parameter (`ArchitectureTest`).

### Safety

- **Network.** No test contacts any host other than `localhost`. The CORS tests use made-up origins under `.example.test`; nothing resolves them.
- **Cloud.** The P5b deploy approval does not cover this plan. No `terraform init`, `validate`, `plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning. Terraform for `COMPLY_WEB_ORIGINS` is RGW-5, not this plan.
- **Credentials.** Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. New gitleaks allowlist entries need a human decision.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. The root `Readme.md` is not edited. `.github/workflows/ci.yml` is not touched.
- **Git.**
  - Per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json`, `.superpowers/` or `ops/p5b/__pycache__/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own (the command guard refuses compound git commands).
- **Never weaken a test (PROC-04).** The only planned changes to existing assertions are D2 and, if V13 is added, D3. Any other change to an existing test is reported by the task and listed in the evidence (Task 6).
- **What responses may carry.** No prompt, no model output, no storage URL, no token. Proposal detail carries `modelId` and `promptVersion` only.
- **What telemetry may carry.** An unexpected read failure logs `event=draft_read_error` (draft controller) or the existing `event=ai_proposal_error` (proposal controller), plus `error_type=<simple class name>`. Never a message, a body, a locator, a subject or SQL.
- **Code blocks** show the body of each file. Add the obvious imports and the package line that matches the path.

### Build commands

Run from the worktree root; never `cd`. Check `pgrep -fl java | grep plexus-classworlds` first and never run two Maven builds at once.

- Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a`
- Gate (Task 6 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-1 -Dcomply.gate=true`
- Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ReviewReadServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
- Integration test: replace `test -Dtest=` with `verify -Dit.test=`, and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`.
- Run the full build once at the end of each task, not after every edit.

### Fixed values

- Routes (all `GET`, under the existing bearer filter):
  - `/v1/admin/catalog-drafts?state=&cursor=&limit=`
  - `/v1/admin/catalog-drafts/{draftId}`
  - `/v1/admin/catalog-drafts/{draftId}/ai-proposals?view=summary&status=&cursor=&limit=`
  - `/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}`
- Limits: `DEFAULT_LIMIT = 25`, `MAX_LIMIT = 100`; the repository is asked for `limit + 1` rows.
- Draft order: `created_at desc, draft_id desc`. Proposal order: `unit_locator, proposal_id`.
- Cursor: base64url without padding of `d1|<Instant.toString()>|<draftId>` or `p1|<proposalId>|<unitLocator>`; at most 4096 characters (worst valid cursor is 2784: 40-byte prefix + 512 code points × 4 UTF-8 bytes, base64url).
- Statements per read (counted on the connection): draft page 2 (1 when empty), draft detail 3, proposal page 2, proposal detail 3 (1 when not found).
- Every 200 from a new read and every problem from the two read controllers: `Cache-Control: no-store`.
- CORS: setting `comply.web.origins: ${COMPLY_WEB_ORIGINS:}`; filter order `HIGHEST_PRECEDENCE + 15`; URL pattern `/v1/*`; methods `GET`, `POST`; headers `Authorization`, `Content-Type`; no credentials; max age 600 seconds; origin pattern `^https://[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*(:[0-9]{1,5})?$|^http://localhost(:[0-9]{1,5})?$`.
- Test proposal body (`BODY`): `{"schemaVersion":"rule-proposal/1","unitLocator":"nist:ac-1","confidence":{"predicate":"HIGH","citation":"MEDIUM"},"supportingLocators":["nist:ac-1","nist:catalog","nist:missing"]}`. Its cited units are `nist:ac-1` (CONTROL), `nist:catalog` (PART) and `nist:missing` (no unit: kind and body null), with the repeated `nist:ac-1` removed.
- Test window start: `Instant.parse("2300-01-01T00:00:00Z").plusSeconds(ThreadLocalRandom.current().nextLong(1, 1_000_000_000L) * 100)`.

---

### Task 1: Register rows, phase order and the README row

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (decision log after the `DEC-LOG-METRICS` row at line 852; ADR index after the `ADR-011` row at line 880; new subsection at the end of the file)
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java`
- Modify: `platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/SpecRegister.java:51`
- Modify: `platform/README.md` (after line 35)
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java`

**Interfaces:**
- Consumes: nothing.
- Produces: register rows `RGW-API-01`..`RGW-API-08`, `RGW-WEB-01`..`03`, `RGW-UX-01`..`05`, `RGW-TF-01`, `RGW-OPS-01`, `DEC-RGW-ORDER`, all PLANNED; phase names `RGW-1`..`RGW-5` accepted by `Phase.rank`.

- [ ] **Step 1: Write the failing test**

Add to `RegisterRulesTest`, after `DECP5SPLIT_PROC02_phaseFiveSlicesFollowP4bAndP5IsUnknown`:

```java
    @Test
    @Tag("DEC-RGW-ORDER")
    @Tag("PROC-02")
    @Implements({"DEC-RGW-ORDER", "PROC-02"})
    void DECRGWORDER_PROC02_rgwSlicesSitBetweenP5aAndP5b() {
        List<String> order = List.of("P5a", "RGW-1", "RGW-2", "RGW-3", "RGW-4", "RGW-5", "P5b");
        for (int i = 1; i < order.size(); i++) {
            assertThat(Phase.rank(order.get(i - 1))).as(order.get(i)).isLessThan(Phase.rank(order.get(i)));
        }
        assertThat(Phase.isDue("RGW-1", "RGW-1")).isTrue();
        assertThat(Phase.isDue("P5a", "RGW-1")).isTrue();
        assertThat(Phase.isDue("RGW-2", "RGW-1")).isFalse();
        assertThat(Phase.isDue("P5b", "RGW-1")).isFalse();
        for (String bad : List.of("RGW", "RGW-0", "RGW-6", "RGW-1+", "rgw-1")) {
            assertThatThrownBy(() -> Phase.rank(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        // An RGW row with a broken ID is reported as malformed, not silently skipped.
        assertThat(SpecRegister.parse("| RGW-API 99 | RGW-1 | (session decision) | RGW | T | PLANNED |\n")
                .malformedLines()).hasSize(1);
    }
```

- [ ] **Step 2: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=RegisterRulesTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL. `Phase.rank("RGW-1")` throws `IllegalArgumentException: invalid phase: RGW-1`.

- [ ] **Step 3: Change `Phase`**

Replace the class marker, the Javadoc and `ORDER`:

```java
@Implements({"DEC-P4-SPLIT", "DEC-P5-SPLIT", "DEC-RGW-ORDER"})
public final class Phase {
    /** Used by DEFERRED/REJECTED rows that belong to no phase (spec Appendix A). */
    public static final String NONE = "—";
    /**
     * Delivery order; P1+ ranks as P1, Phase 2 is split into P2a then P2b (DEC-P2-SPLIT), Phase 3 into P3a then P3b
     * (DEC-P3-SPLIT), Phase 4 into P4a then P4b (DEC-P4-SPLIT).
     * P5 is split into P5a (local evidence) and P5b (deployed stack) by DEC-P5-SPLIT.
     * RGW-1..RGW-5 (DEC-RGW-ORDER) rank after P5a and before P5b.
     */
    private static final List<String> ORDER = List.of("P0", "P1", "P2a", "P2b", "P3a", "P3b", "P4a", "P4b", "P5a",
            "RGW-1", "RGW-2", "RGW-3", "RGW-4", "RGW-5", "P5b");
```

`rank` and `isDue` do not change.

- [ ] **Step 4: Change `SpecRegister.isAttemptedRow`**

```java
    private static boolean isAttemptedRow(String line) {
        Matcher m = ROW_LIKE.matcher(line);
        return m.matches() && m.group(2).strip().matches("P[0-5]\\+?|RGW-[1-5]")
                && line.chars().filter(c -> c == '|').count() >= 7;
    }
```

- [ ] **Step 5: Add the register rows**

In the umbrella spec:

1. In the decision log, directly after the `| DEC-LOG-METRICS | 2026-11-29 | … | 14 |` row (line 852), add:

```markdown
| DEC-RGW-ORDER | 2026-12-05 | RGW-1..RGW-5 rank after P5a and before P5b, so each RGW gate runs while NFR-01 (P5b) stays planned. Amends RGW spec §3. | 16, RGW |
```

2. In the ADR index, directly after `| ADR-011 | Cloud SQL sizing and connection budget (no managed pooling) |` (line 880), add:

```markdown
| ADR-012 | Angular single-page app for the operator workbench |
| ADR-013 | Separate Cloud Run service for the web app |
```

3. At the end of the file, after the `FUT-04` row, add a blank line and:

```markdown
### A.24 Rule Governance Workbench (RGW)

Rows from `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` §3.

| ID | Phase | Source quote | Spec § | Verification | Status |
|---|---|---|---|---|---|
| RGW-API-01 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-02 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-03 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-04 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-05 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-06 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-07 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-API-08 | RGW-1 | (session decision) | RGW | T | PLANNED |
| RGW-WEB-01 | RGW-2 | (session decision) | RGW | P | PLANNED |
| RGW-WEB-02 | RGW-2 | (session decision) | RGW | P | PLANNED |
| RGW-WEB-03 | RGW-2 | (session decision) | RGW | P | PLANNED |
| RGW-UX-01 | RGW-3 | (session decision) | RGW | P | PLANNED |
| RGW-UX-02 | RGW-3 | (session decision) | RGW | P | PLANNED |
| RGW-UX-03 | RGW-3 | (session decision) | RGW | P | PLANNED |
| RGW-UX-04 | RGW-4 | (session decision) | RGW | P | PLANNED |
| RGW-UX-05 | RGW-4 | (session decision) | RGW | P | PLANNED |
| RGW-TF-01 | RGW-5 | (session decision) | RGW | T | PLANNED |
| RGW-OPS-01 | RGW-5 | (session decision) | RGW | P | PLANNED |
| DEC-RGW-ORDER | RGW-1 | (session decision) | 16, RGW | T | PLANNED |
```

- [ ] **Step 6: Add the README row**

In `platform/README.md`, directly after the `| Production availability (99.9%) and launch | Planned | NFR-01 | - |` row (line 35), add:

```markdown
| Rule Governance Workbench: read API, operator web app, review and publication journey | Planned | phase:RGW-1, phase:RGW-2, phase:RGW-3, phase:RGW-4, phase:RGW-5 | - |
```

- [ ] **Step 7: Run the module tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS, including `RegisterRulesTest` and `ReadmeTruthLabelsTest`.

- [ ] **Step 8: Run the full build**

Run the normal build. Expected: BUILD SUCCESS. RGW rows are pending at phase P5a, so traceability reports no error for them.

- [ ] **Step 9: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git add platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/Phase.java
git add platform/comply-traceability-check/src/main/java/io/github/mjh5153/comply/trace/SpecRegister.java
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RegisterRulesTest.java
git add platform/README.md
git commit -m "Register the RGW rows and rank RGW-1..RGW-5 between P5a and P5b"
```

---

### Task 2: Core read records, port and service

**Files:**
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/read/DraftKey.java`
- Create: `.../review/application/read/ProposalKey.java`
- Create: `.../review/application/read/Page.java`
- Create: `.../review/application/read/DraftSummary.java`
- Create: `.../review/application/read/DecisionEntry.java`
- Create: `.../review/application/read/DraftDetail.java`
- Create: `.../review/application/read/ProposalSummary.java`
- Create: `.../review/application/read/CitedUnit.java`
- Create: `.../review/application/read/ProposalDetail.java`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/port/ReviewReadRepository.java`
- Create: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/ReviewReadService.java`
- Modify: `platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/ReviewActor.java`
- Test: `platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/ReviewReadServiceTest.java`

(`...` is `platform/comply-core/src/main/java/io/github/mjh5153/comply`.)

**Interfaces:**
- Consumes: `ReviewActor`, `ReviewRole`, `ReviewErrorCode`, `ReviewException(ReviewErrorCode)`, `DraftState`, `ProposalStatus` (all existing); test helpers `ReviewFakes.reviewer(String)` and `ReviewFakes.publisher(String)`.
- Produces (later tasks use these exact names):
  - `record DraftKey(Instant createdAt, UUID draftId)`, `record ProposalKey(String unitLocator, UUID proposalId)`, `record Page<T, K>(List<T> items, K next)`.
  - `record DraftSummary(UUID draftId, DraftState state, long version, Instant createdAt, String sourceId, String requestKey, String parserId, int unitCount, Instant sourcePublished, String editionNote, Map<ProposalStatus, Long> proposalCounts)` with `key()` and `withCounts(Map<ProposalStatus, Long>)`.
  - `record DecisionEntry(String action, String outcome, String role, String subjectRef, String reason, List<String> findings, Instant decidedAt)`.
  - `record DraftDetail(DraftSummary summary, DecisionEntry latestValidation, List<DecisionEntry> history)`.
  - `record ProposalSummary(UUID proposalId, String unitLocator, ProposalStatus status, String confidencePredicate, String confidenceCitation, int findingCount, Instant stagedAt)` with `key()`.
  - `record CitedUnit(String locator, String kind, String bodyJson)`.
  - `record ProposalDetail(UUID proposalId, UUID draftId, String unitLocator, ProposalStatus status, String bodyJson, String findingsJson, List<CitedUnit> citedUnits, List<DecisionEntry> history, String modelId, String promptVersion, Instant stagedAt)`.
  - `interface ReviewReadRepository` (methods below).
  - `ReviewReadService(ReviewReadRepository)` with `DEFAULT_LIMIT`, `MAX_LIMIT`, `drafts(ReviewActor, DraftState, DraftKey, int)`, `draft(ReviewActor, UUID)`, `proposals(ReviewActor, UUID, ProposalStatus, ProposalKey, int)`, `proposal(ReviewActor, UUID, UUID)`.
  - `ReviewActor.requireReader()`.

- [ ] **Step 1: Write the failing test**

`ReviewReadServiceTest.java` (package `io.github.mjh5153.comply.review.application`):

```java
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05"})
class ReviewReadServiceTest {
    static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

    /** In-memory port: returns what the test put in and records what the service asked for. */
    static final class FakeReads implements ReviewReadRepository {
        List<DraftSummary> drafts = List.of();
        Map<UUID, List<DecisionEntry>> history = new HashMap<>();
        List<ProposalSummary> proposals = List.of();
        Map<UUID, ProposalDetail> details = new HashMap<>();
        Set<UUID> knownDrafts = new HashSet<>();
        int lastFetch;
        Object lastAfter;
        Object lastFilter;

        @Override
        public List<DraftSummary> drafts(DraftState state, DraftKey after, int fetch) {
            lastFetch = fetch;
            lastAfter = after;
            lastFilter = state;
            return drafts.subList(0, Math.min(fetch, drafts.size()));
        }

        @Override
        public Optional<DraftSummary> draft(UUID draftId) {
            return drafts.stream().filter(d -> d.draftId().equals(draftId)).findFirst();
        }

        @Override
        public List<DecisionEntry> draftHistory(UUID draftId) {
            return history.getOrDefault(draftId, List.of());
        }

        @Override
        public List<ProposalSummary> proposals(UUID draftId, ProposalStatus status, ProposalKey after, int fetch) {
            if (!knownDrafts.contains(draftId)) {
                throw new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND);
            }
            lastFetch = fetch;
            lastAfter = after;
            lastFilter = status;
            return proposals.subList(0, Math.min(fetch, proposals.size()));
        }

        @Override
        public Optional<ProposalDetail> proposal(UUID draftId, UUID proposalId) {
            ProposalDetail d = details.get(proposalId);
            return d != null && d.draftId().equals(draftId) ? Optional.of(d) : Optional.empty();
        }
    }

    final FakeReads reads = new FakeReads();
    final ReviewReadService service = new ReviewReadService(reads);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");

    static DraftSummary draft(int secondsAfterT0) {
        return new DraftSummary(UUID.randomUUID(), DraftState.DRAFT_PARSED, 0, T0.plusSeconds(secondsAfterT0),
                "nist-sp-800-53-r5", "r1", "oscal-catalog-json", 2, null, null, Map.of());
    }

    static ProposalSummary proposal(String locator) {
        return new ProposalSummary(UUID.randomUUID(), locator, ProposalStatus.AI_PROPOSED, "HIGH", "MEDIUM", 0, T0);
    }

    static DecisionEntry decision(String action, String outcome, int secondsAfterT0) {
        return new DecisionEntry(action, outcome, "CATALOG_REVIEWER", "reviewer-1", null, List.of(),
                T0.plusSeconds(secondsAfterT0));
    }

    @Test
    @Tag("RGW-API-05")
    void RGWAPI05_readsNeedReviewerOrPublisher() {
        ReviewActor nobody = new ReviewActor("nobody", Set.of());
        UUID id = UUID.randomUUID();
        List<ThrowingCallable> calls = List.of(
                () -> service.drafts(nobody, null, null, 25),
                () -> service.draft(nobody, id),
                () -> service.proposals(nobody, id, null, null, 25),
                () -> service.proposal(nobody, id, id));
        for (ThrowingCallable call : calls) {
            assertThatThrownBy(call).isInstanceOfSatisfying(ReviewException.class,
                    e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.MISSING_ROLE));
        }
        assertThat(reads.lastFetch).as("the port is never reached without a role").isZero();
        assertThatCode(() -> service.drafts(ReviewFakes.publisher("publisher-1"), null, null, 25))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.drafts(reviewer, null, null, 25)).doesNotThrowAnyException();
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_draftPageFetchesOneExtraRowAndPointsNextAtTheLastItem() {
        reads.drafts = List.of(draft(3), draft(2), draft(1));
        DraftKey after = new DraftKey(T0.plusSeconds(10), UUID.randomUUID());

        Page<DraftSummary, DraftKey> page = service.drafts(reviewer, DraftState.DRAFT_PARSED, after, 2);

        assertThat(reads.lastFetch).isEqualTo(3);
        assertThat(reads.lastAfter).isEqualTo(after);
        assertThat(reads.lastFilter).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(page.items()).containsExactly(reads.drafts.get(0), reads.drafts.get(1));
        assertThat(page.next()).isEqualTo(reads.drafts.get(1).key());

        Page<DraftSummary, DraftKey> last = service.drafts(reviewer, null, null, 3);
        assertThat(last.items()).hasSize(3);
        assertThat(last.next()).isNull();
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_limitOutsideOneToOneHundredIsRefused() {
        for (int bad : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> service.drafts(reviewer, null, null, bad)).as("limit %s", bad)
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.proposals(reviewer, UUID.randomUUID(), null, null, bad))
                    .as("limit %s", bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatCode(() -> service.drafts(reviewer, null, null, 1)).doesNotThrowAnyException();
        assertThatCode(() -> service.drafts(reviewer, null, null, ReviewReadService.MAX_LIMIT))
                .doesNotThrowAnyException();
        assertThat(ReviewReadService.DEFAULT_LIMIT).isEqualTo(25);
        assertThat(ReviewReadService.MAX_LIMIT).isEqualTo(100);
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_draftSummaryCountsEveryStatusWithZeroForMissingOnes() {
        DraftSummary summary = draft(0).withCounts(Map.of(ProposalStatus.ACCEPTED, 4L));
        assertThat(summary.proposalCounts()).containsExactly(entry(ProposalStatus.AI_PROPOSED, 0L),
                entry(ProposalStatus.VERIFIER_FAILED, 0L), entry(ProposalStatus.ACCEPTED, 4L),
                entry(ProposalStatus.REJECTED, 0L));
        assertThatThrownBy(() -> summary.proposalCounts().put(ProposalStatus.REJECTED, 1L))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @Tag("RGW-API-02")
    void RGWAPI02_draftDetailCarriesTheLatestValidationAndUnknownDraftIsNotFound() {
        DraftSummary summary = draft(0);
        reads.drafts = List.of(summary);
        DecisionEntry failed = decision("VALIDATE", "FAILED", 1);
        DecisionEntry passed = decision("VALIDATE", "SUCCEEDED", 2);
        DecisionEntry approved = decision("APPROVE", "SUCCEEDED", 3);
        reads.history.put(summary.draftId(), List.of(failed, passed, approved));

        DraftDetail detail = service.draft(reviewer, summary.draftId());

        assertThat(detail.summary()).isEqualTo(summary);
        assertThat(detail.latestValidation()).isEqualTo(passed);
        assertThat(detail.history()).containsExactly(failed, passed, approved);

        DraftSummary fresh = draft(5);
        reads.drafts = List.of(fresh);
        assertThat(service.draft(reviewer, fresh.draftId()).latestValidation()).isNull();
        assertThatThrownBy(() -> service.draft(reviewer, UUID.randomUUID())).isInstanceOfSatisfying(
                ReviewException.class, e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RGW-API-03")
    void RGWAPI03_proposalPagePassesFilterAndCursorAndPropagatesUnknownDraft() {
        UUID draftId = UUID.randomUUID();
        reads.knownDrafts.add(draftId);
        reads.proposals = List.of(proposal("nist:a"), proposal("nist:b"));
        ProposalKey after = new ProposalKey("nist:0", UUID.randomUUID());

        Page<ProposalSummary, ProposalKey> page =
                service.proposals(reviewer, draftId, ProposalStatus.AI_PROPOSED, after, 1);

        assertThat(reads.lastFetch).isEqualTo(2);
        assertThat(reads.lastAfter).isEqualTo(after);
        assertThat(reads.lastFilter).isEqualTo(ProposalStatus.AI_PROPOSED);
        assertThat(page.items()).containsExactly(reads.proposals.get(0));
        assertThat(page.next()).isEqualTo(new ProposalKey("nist:a", reads.proposals.get(0).proposalId()));
        assertThatThrownBy(() -> service.proposals(reviewer, UUID.randomUUID(), null, null, 25))
                .isInstanceOfSatisfying(ReviewException.class,
                        e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RGW-API-04")
    void RGWAPI04_proposalDetailIsReturnedOnlyUnderItsOwnDraft() {
        UUID draftId = UUID.randomUUID();
        ProposalDetail detail = new ProposalDetail(UUID.randomUUID(), draftId, "nist:ac-1",
                ProposalStatus.AI_PROPOSED, "{}", "[]", List.of(new CitedUnit("nist:ac-1", "CONTROL", "{}")),
                List.of(), "scripted-model", "rule-proposal.v1", T0);
        reads.details.put(detail.proposalId(), detail);

        assertThat(service.proposal(reviewer, draftId, detail.proposalId())).isEqualTo(detail);
        for (UUID[] ids : new UUID[][] {{UUID.randomUUID(), detail.proposalId()}, {draftId, UUID.randomUUID()}}) {
            assertThatThrownBy(() -> service.proposal(reviewer, ids[0], ids[1])).isInstanceOfSatisfying(
                    ReviewException.class, e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.PROPOSAL_NOT_FOUND));
        }
    }
}
```

`ThrowingCallable` is `org.assertj.core.api.ThrowableAssert.ThrowingCallable`; `entry` is `org.assertj.core.api.Assertions.entry`.

- [ ] **Step 2: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dtest=ReviewReadServiceTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL to compile (`ReviewReadRepository`, `ReviewReadService` and the records do not exist).

- [ ] **Step 3: Add `requireReader` to `ReviewActor`**

Change the marker to `@Implements({"SCAN-23", "RGW-API-05"})` and add, after `require(ReviewAction)`:

```java
    /** Reads need a catalog role: a reviewer or a publisher (RGW-API-05). */
    public void requireReader() {
        if (!roles.contains(ReviewRole.CATALOG_REVIEWER) && !roles.contains(ReviewRole.CATALOG_PUBLISHER)) {
            throw new ReviewException(ReviewErrorCode.MISSING_ROLE);
        }
    }
```

- [ ] **Step 4: Write the read records**

All in package `io.github.mjh5153.comply.review.application.read`.

`DraftKey.java`:

```java
/** The draft keyset position: created_at descending, then draft_id descending. */
@Implements({"RGW-API-01"})
public record DraftKey(Instant createdAt, UUID draftId) {
    public DraftKey {
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(draftId, "draftId");
    }
}
```

`ProposalKey.java`:

```java
/** The proposal keyset position: unit_locator, then proposal_id. */
@Implements({"RGW-API-03"})
public record ProposalKey(String unitLocator, UUID proposalId) {
    public ProposalKey {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(proposalId, "proposalId");
    }
}
```

`Page.java`:

```java
/** One page of items; next is the key of the last item when more rows exist, else null. */
@Implements({"RGW-API-01", "RGW-API-03"})
public record Page<T, K>(List<T> items, K next) {
    public Page {
        items = List.copyOf(items);
    }
}
```

`DraftSummary.java`:

```java
/** A draft with its run's source fields and its proposal counts by status (every status present, 0 if none). */
@Implements({"RGW-API-01", "RGW-API-02"})
public record DraftSummary(UUID draftId, DraftState state, long version, Instant createdAt, String sourceId,
        String requestKey, String parserId, int unitCount, Instant sourcePublished, String editionNote,
        Map<ProposalStatus, Long> proposalCounts) {
    public DraftSummary {
        EnumMap<ProposalStatus, Long> counts = new EnumMap<>(ProposalStatus.class);
        for (ProposalStatus status : ProposalStatus.values()) {
            counts.put(status, 0L);
        }
        if (proposalCounts != null) {
            counts.putAll(proposalCounts);
        }
        proposalCounts = Collections.unmodifiableMap(counts);
    }

    public DraftSummary withCounts(Map<ProposalStatus, Long> counts) {
        return new DraftSummary(draftId, state, version, createdAt, sourceId, requestKey, parserId, unitCount,
                sourcePublished, editionNote, counts);
    }

    public DraftKey key() {
        return new DraftKey(createdAt, draftId);
    }
}
```

`DecisionEntry.java`:

```java
/** One review_decision row as an operator sees it. */
@Implements({"RGW-API-02", "RGW-API-04"})
public record DecisionEntry(String action, String outcome, String role, String subjectRef, String reason,
        List<String> findings, Instant decidedAt) {
    public DecisionEntry {
        findings = List.copyOf(findings);
    }
}
```

`DraftDetail.java`:

```java
/** A draft, its latest VALIDATE decision (null if never validated) and its draft-level decisions, oldest first. */
@Implements({"RGW-API-02"})
public record DraftDetail(DraftSummary summary, DecisionEntry latestValidation, List<DecisionEntry> history) {
    public DraftDetail {
        history = List.copyOf(history);
    }
}
```

`ProposalSummary.java`:

```java
/** One row of the proposal queue. Confidence values are the stored strings (LOW, MEDIUM, HIGH) or null. */
@Implements({"RGW-API-03"})
public record ProposalSummary(UUID proposalId, String unitLocator, ProposalStatus status, String confidencePredicate,
        String confidenceCitation, int findingCount, Instant stagedAt) {
    public ProposalKey key() {
        return new ProposalKey(unitLocator, proposalId);
    }
}
```

`CitedUnit.java`:

```java
/** A cited locator and the draft run's stored unit for it; kind and bodyJson are null when the run has no such unit. */
@Implements({"RGW-API-04"})
public record CitedUnit(String locator, String kind, String bodyJson) {
}
```

`ProposalDetail.java`:

```java
/** A proposal with its evidence and provenance. Never carries a prompt, model output or storage URL. */
@Implements({"RGW-API-04"})
public record ProposalDetail(UUID proposalId, UUID draftId, String unitLocator, ProposalStatus status,
        String bodyJson, String findingsJson, List<CitedUnit> citedUnits, List<DecisionEntry> history,
        String modelId, String promptVersion, Instant stagedAt) {
    public ProposalDetail {
        citedUnits = List.copyOf(citedUnits);
        history = List.copyOf(history);
    }
}
```

- [ ] **Step 5: Write the port**

`review/application/port/ReviewReadRepository.java`:

```java
/** Read-only projections for the workbench; each method runs a fixed number of statements (RGW-API-06). */
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-06"})
public interface ReviewReadRepository {
    /** Up to fetch drafts, newest first then draftId descending, strictly after the key when it is not null. */
    List<DraftSummary> drafts(DraftState state, DraftKey after, int fetch);

    Optional<DraftSummary> draft(UUID draftId);

    /** The draft's DRAFT decisions (not proposal decisions), oldest first. */
    List<DecisionEntry> draftHistory(UUID draftId);

    /**
     * Up to fetch proposals of the draft by unitLocator then proposalId, strictly after the key when it is not null.
     *
     * @throws ReviewException DRAFT_NOT_FOUND when the draft does not exist
     */
    List<ProposalSummary> proposals(UUID draftId, ProposalStatus status, ProposalKey after, int fetch);

    /** Empty unless the proposal exists and belongs to the draft. */
    Optional<ProposalDetail> proposal(UUID draftId, UUID proposalId);
}
```

- [ ] **Step 6: Write the service**

`review/application/ReviewReadService.java`:

```java
/** Workbench reads: role first, then the limit, then one port call per part (RGW-API-01..05). */
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05"})
public final class ReviewReadService {
    public static final int DEFAULT_LIMIT = 25;
    public static final int MAX_LIMIT = 100;

    private final ReviewReadRepository repository;

    public ReviewReadService(ReviewReadRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    public Page<DraftSummary, DraftKey> drafts(ReviewActor actor, DraftState state, DraftKey after, int limit) {
        actor.requireReader();
        requireLimit(limit);
        return page(repository.drafts(state, after, limit + 1), limit, DraftSummary::key);
    }

    public DraftDetail draft(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSummary summary = repository.draft(draftId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        List<DecisionEntry> history = repository.draftHistory(draftId);
        DecisionEntry latestValidation = null;
        for (DecisionEntry entry : history) {
            if ("VALIDATE".equals(entry.action())) {
                latestValidation = entry;
            }
        }
        return new DraftDetail(summary, latestValidation, history);
    }

    public Page<ProposalSummary, ProposalKey> proposals(ReviewActor actor, UUID draftId, ProposalStatus status,
            ProposalKey after, int limit) {
        actor.requireReader();
        requireLimit(limit);
        return page(repository.proposals(draftId, status, after, limit + 1), limit, ProposalSummary::key);
    }

    public ProposalDetail proposal(ReviewActor actor, UUID draftId, UUID proposalId) {
        actor.requireReader();
        return repository.proposal(draftId, proposalId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.PROPOSAL_NOT_FOUND));
    }

    private static void requireLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be 1.." + MAX_LIMIT);
        }
    }

    private static <T, K> Page<T, K> page(List<T> rows, int limit, Function<T, K> key) {
        if (rows.size() <= limit) {
            return new Page<>(rows, null);
        }
        List<T> items = rows.subList(0, limit);
        return new Page<>(items, key.apply(items.get(limit - 1)));
    }
}
```

- [ ] **Step 7: Run the test to verify it passes**

Run the Step 2 command. Expected: PASS (7 tests).

- [ ] **Step 8: Run the core module with ArchUnit**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-core -am test -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS, including `ArchitectureTest` (no slice cycle, the port is an interface).

- [ ] **Step 9: Run the full build**

Run the normal build. Expected: BUILD SUCCESS.

- [ ] **Step 10: Commit**

```bash
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/read
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/port/ReviewReadRepository.java
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/ReviewReadService.java
git add platform/comply-core/src/main/java/io/github/mjh5153/comply/review/application/ReviewActor.java
git add platform/comply-core/src/test/java/io/github/mjh5153/comply/review/application/ReviewReadServiceTest.java
git commit -m "Add the workbench read service and its port"
```

---

### Task 3: The JDBC read repository, its seeds and the query-plan check

**Files:**
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcReviewReadRepository.java`
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/ReviewAdapters.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/CountingDataSource.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/AgentSeeds.java`
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/ReviewSeeds.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcReviewReadRepositoryIT.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/ReviewReadPlanIT.java`
- Only if Step 9 shows a sequential scan (D3):
  - Create: `platform/comply-adapters/src/main/resources/db/migration/V13__rule_proposal_by_draft_locator.sql`
  - Create: `platform/comply-adapters/src/main/resources/db/rollback/R13__rule_proposal_by_draft_locator.sql`
  - Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java:84`
  - Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java:33`
  - Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:54`
  - Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java:119`

**Interfaces:**
- Consumes: Task 2's records and `ReviewReadRepository`; existing `ReviewDataAccess.translate(RuntimeException, ReviewErrorCode)` (package-private, same package), `PostgresTestDatabase`, `ReviewSeeds`, `AgentSeeds`.
- Produces:
  - `public final class JdbcReviewReadRepository implements ReviewReadRepository` with `public JdbcReviewReadRepository(DataSource)` and package-private `static String draftPageSql(boolean byState, boolean after)` and `static String proposalPageSql(boolean byStatus, boolean after)`.
  - Bean `JdbcReviewReadRepository jdbcReviewReadRepository(DataSource)` in `ReviewAdapters`.
  - Test helpers (test-jar, used by Task 4): `ReviewSeeds.nistDraftCreatedAt(Instant)`; `AgentSeeds.stagedProposalOn(PostgresTestDatabase, UUID draftId, String status, String bodyJson)`; `AgentSeeds.extraProposal(PostgresTestDatabase, Staged, String locator, String status, String findingsJson)` returning a `Staged` for the new proposal; `AgentSeeds.bulkProposals(PostgresTestDatabase, Staged, int count)`; `CountingDataSource(DataSource)` with `dataSource()`, `statements()`, `reset()`.

- [ ] **Step 1: Add the seed helpers**

In `ReviewSeeds`, add the public method and route the existing private `seed` through a new overload (the existing callers keep their behaviour):

```java
    /** A draft created at the given instant; tests use far-future instants to own the first page of the list. */
    public Seeded nistDraftCreatedAt(Instant createdAt) {
        return seed("SUCCEEDED", CONTROL_BODY, 0, createdAt);
    }

    private Seeded seed(String status, String controlBody, long ageSeconds) {
        return seed(status, controlBody, ageSeconds, null);
    }
```

Rename the existing `seed(String, String, long)` body to `seed(String status, String controlBody, long ageSeconds, Instant createdAt)` and change only its `catalog_draft` insert to:

```java
        db.admin().sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) values (:d, :r, "
                        + "'DRAFT_PARSED', 0, coalesce(cast(:at as timestamptz), now() - make_interval(secs => :age)))")
                .param("d", draft).param("r", run).param("age", ageSeconds)
                .param("at", createdAt == null ? null : createdAt.atOffset(ZoneOffset.UTC)).update();
```

In `AgentSeeds`, change `stagedProposal(db, status, bodyJson)` to delegate, and add three methods:

```java
    /** As above, with the given proposal body (a full rule-proposal/1 document when the test reads its predicate). */
    public static Staged stagedProposal(PostgresTestDatabase db, String status, String bodyJson) {
        return stagedProposalOn(db, new ReviewSeeds(db).nistDraft().draftId(), status, bodyJson);
    }

    /** A staged run and one proposal at nist:ac-1 on an existing DRAFT_PARSED or DRAFT_AI_PROPOSED draft. */
    public static Staged stagedProposalOn(PostgresTestDatabase db, UUID draft, String status, String bodyJson) {
        // the body of the former stagedProposal(db, status, bodyJson), from "UUID run = UUID.randomUUID();" on,
        // unchanged
    }

    /**
     * Another proposal in the same run and draft, at another locator, with the same body and inference. Insert rules
     * allow only AI_PROPOSED or VERIFIER_FAILED at version 0.
     */
    public static Staged extraProposal(PostgresTestDatabase db, Staged staged, String locator, String status,
            String findingsJson) {
        UUID proposal = UUID.randomUUID();
        db.admin().sql("""
                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                select :proposal, p.draft_id, p.agent_run_id, :locator, :status, 0, p.body, :bodyHash,
                    cast(:findings as jsonb), p.inference_ids, now()
                from comply.rule_proposal p where p.proposal_id = :p""")
                .param("proposal", proposal).param("locator", locator).param("status", status)
                .param("bodyHash", hash()).param("findings", findingsJson).param("p", staged.proposalId()).update();
        return new Staged(staged.draftId(), staged.runId(), proposal);
    }

    /** count AI_PROPOSED proposals at nist:bulk-00001.. in the staged proposal's draft and run (query-plan tests). */
    public static void bulkProposals(PostgresTestDatabase db, Staged staged, int count) {
        db.admin().sql("""
                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                select gen_random_uuid(), p.draft_id, p.agent_run_id, 'nist:bulk-' || lpad(g::text, 5, '0'),
                    'AI_PROPOSED', 0, p.body,
                    'sha256:' || encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'),
                    '[]'::jsonb, p.inference_ids, now()
                from comply.rule_proposal p cross join generate_series(1, :count) g
                where p.proposal_id = :p""")
                .param("count", count).param("p", staged.proposalId()).update();
    }
```

In `stagedProposalOn`, the body is the old method's body minus its first line (`UUID draft = new ReviewSeeds(db).nistDraft().draftId();`); `draft` is now the parameter. Add `"RGW-API-06"` to `AgentSeeds`' marker.

- [ ] **Step 2: Add `CountingDataSource`**

`adapters/jdbc/testing/CountingDataSource.java`:

```java
/** Counts statements created on connections from a DataSource, to prove a read is not N+1 (RGW-API-06). */
@Implements({"RGW-API-06"})
public final class CountingDataSource {
    private static final Set<String> STATEMENT_METHODS = Set.of("prepareStatement", "createStatement", "prepareCall");
    private final AtomicInteger statements = new AtomicInteger();
    private final DataSource proxy;

    public CountingDataSource(DataSource target) {
        this.proxy = (DataSource) Proxy.newProxyInstance(CountingDataSource.class.getClassLoader(),
                new Class<?>[] {DataSource.class}, (p, method, args) -> {
                    Object result = invoke(target, method, args);
                    return result instanceof Connection c ? counting(c) : result;
                });
    }

    private Connection counting(Connection target) {
        return (Connection) Proxy.newProxyInstance(CountingDataSource.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (p, method, args) -> {
                    if (STATEMENT_METHODS.contains(method.getName())) {
                        statements.incrementAndGet();
                    }
                    return invoke(target, method, args);
                });
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    public DataSource dataSource() {
        return proxy;
    }

    public int statements() {
        return statements.get();
    }

    public void reset() {
        statements.set(0);
    }
}
```

`JdbcTransactionManager` leaves `enforceReadOnly` false, so a read-only transaction adds no statement of its own.

- [ ] **Step 3: Write the failing repository IT**

`adapters/jdbc/JdbcReviewReadRepositoryIT.java`:

```java
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05", "RGW-API-06"})
class JdbcReviewReadRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final String BODY = "{\"schemaVersion\":\"rule-proposal/1\",\"unitLocator\":\"nist:ac-1\","
            + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"MEDIUM\"},"
            + "\"supportingLocators\":[\"nist:ac-1\",\"nist:catalog\",\"nist:missing\"]}";
    static final UUID ZERO = new UUID(0, 0);

    final CountingDataSource counting = new CountingDataSource(DB.loginAs("api_rw").dataSource());
    final JdbcReviewReadRepository repository = new JdbcReviewReadRepository(counting.dataSource());

    /** A random far-future window owned by one test (D11). */
    static Instant window() {
        return Instant.parse("2300-01-01T00:00:00Z")
                .plusSeconds(ThreadLocalRandom.current().nextLong(1, 1_000_000_000L) * 100);
    }

    static void decision(UUID draftId, String action, String outcome, String findings, int secondsAgo) {
        DB.admin().sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (:id, :d, :a, :o, 'reviewer-it', 'CATALOG_REVIEWER', now() - make_interval(secs => :ago),
                    cast(:f as text[]))""")
                .param("id", UUID.randomUUID()).param("d", draftId).param("a", action).param("o", outcome)
                .param("f", findings).param("ago", secondsAgo).update();
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-06")
    void RGWAPI01_RGWAPI06_draftPageIsNewestFirstWithRunFieldsAndCountsInTwoStatements() {
        Instant w = window();
        UUID d0 = SEEDS.nistDraftCreatedAt(w).draftId();
        UUID d1 = SEEDS.nistDraftCreatedAt(w.plusSeconds(1)).draftId();
        UUID d2 = SEEDS.nistDraftCreatedAt(w.plusSeconds(2)).draftId();
        AgentSeeds.Staged staged = AgentSeeds.stagedProposalOn(DB, d2, "AI_PROPOSED", BODY);
        AgentSeeds.extraProposal(DB, staged, "nist:catalog", "VERIFIER_FAILED", "[]");

        counting.reset();
        List<DraftSummary> page = repository.drafts(null, new DraftKey(w.plusSeconds(3), ZERO), 10);

        assertThat(counting.statements()).isEqualTo(2);
        assertThat(page).extracting(DraftSummary::draftId).startsWith(d2, d1, d0);
        DraftSummary newest = page.get(0);
        assertThat(newest.state()).isEqualTo(DraftState.DRAFT_AI_PROPOSED);
        assertThat(newest.version()).isEqualTo(1);
        assertThat(newest.createdAt()).isEqualTo(w.plusSeconds(2));
        assertThat(newest.sourceId()).isEqualTo("nist-sp-800-53-r5");
        assertThat(newest.parserId()).isEqualTo("oscal-catalog-json");
        assertThat(newest.requestKey()).startsWith("r");
        assertThat(newest.unitCount()).isEqualTo(2);
        assertThat(newest.sourcePublished()).isNull();
        assertThat(newest.editionNote()).isNull();
        assertThat(newest.proposalCounts()).containsExactly(entry(ProposalStatus.AI_PROPOSED, 1L),
                entry(ProposalStatus.VERIFIER_FAILED, 1L), entry(ProposalStatus.ACCEPTED, 0L),
                entry(ProposalStatus.REJECTED, 0L));
        assertThat(page.get(1).proposalCounts().values()).containsOnly(0L);

        counting.reset();
        assertThat(repository.drafts(null, new DraftKey(Instant.parse("1970-01-01T00:00:00Z"), ZERO), 10)).isEmpty();
        assertThat(counting.statements()).as("no count query for an empty page").isEqualTo(1);
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_stateFilterAndKeysetCursorAreStableAcrossInsertsAndTies() {
        Instant w = window();
        UUID d0 = SEEDS.nistDraftCreatedAt(w).draftId();
        UUID d1 = SEEDS.nistDraftCreatedAt(w.plusSeconds(1)).draftId();
        UUID d2 = SEEDS.nistDraftCreatedAt(w.plusSeconds(2)).draftId();
        UUID d3 = SEEDS.nistDraftCreatedAt(w.plusSeconds(3)).draftId();
        DraftKey start = new DraftKey(w.plusSeconds(4), ZERO);

        List<DraftSummary> first = repository.drafts(null, start, 2);
        assertThat(first).extracting(DraftSummary::draftId).containsExactly(d3, d2);
        SEEDS.nistDraftCreatedAt(w.plusSeconds(2).plusMillis(500)); // newer than the cursor: never on a later page
        List<DraftSummary> second = repository.drafts(null, first.get(1).key(), 2);
        assertThat(second).extracting(DraftSummary::draftId).containsExactly(d1, d0);

        DB.admin().sql("update comply.catalog_draft set state = 'VALIDATED', version = version + 1 where draft_id = :d")
                .param("d", d1).update();
        List<DraftSummary> validated = repository.drafts(DraftState.VALIDATED, start, 10);
        assertThat(validated.get(0).draftId()).isEqualTo(d1);
        assertThat(validated).extracting(DraftSummary::draftId).doesNotContain(d0, d2, d3);

        Instant tie = w.plusSeconds(50);
        UUID a = SEEDS.nistDraftCreatedAt(tie).draftId();
        UUID b = SEEDS.nistDraftCreatedAt(tie).draftId();
        List<DraftSummary> one = repository.drafts(null, new DraftKey(tie.plusSeconds(1), ZERO), 1);
        List<DraftSummary> other = repository.drafts(null, one.get(0).key(), 1);
        assertThat(List.of(one.get(0).draftId(), other.get(0).draftId())).containsExactlyInAnyOrder(a, b);
    }

    @Test
    @Tag("RGW-API-02")
    @Tag("RGW-API-06")
    void RGWAPI02_RGWAPI06_draftDetailAndDraftOnlyHistoryInThreeStatements() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.rejectProposal(DB, staged); // a RULE_PROPOSAL decision: not in the draft history (D9)
        decision(staged.draftId(), "VALIDATE", "FAILED", "{LOCATOR_MISSING}", 60);
        decision(staged.draftId(), "VALIDATE", "SUCCEEDED", "{}", 30);

        counting.reset();
        DraftSummary summary = repository.draft(staged.draftId()).orElseThrow();
        List<DecisionEntry> history = repository.draftHistory(staged.draftId());

        assertThat(counting.statements()).isEqualTo(3);
        assertThat(summary.proposalCounts().get(ProposalStatus.REJECTED)).isEqualTo(1L);
        assertThat(history).extracting(DecisionEntry::action, DecisionEntry::outcome)
                .containsExactly(tuple("VALIDATE", "FAILED"), tuple("VALIDATE", "SUCCEEDED"));
        assertThat(history.get(0).findings()).containsExactly("LOCATOR_MISSING");
        assertThat(history.get(0).role()).isEqualTo("CATALOG_REVIEWER");
        assertThat(history.get(0).subjectRef()).isEqualTo("reviewer-it");
        assertThat(history.get(0).reason()).isNull();
        assertThat(history.get(0).decidedAt()).isBefore(history.get(1).decidedAt());
        assertThat(repository.draft(UUID.randomUUID())).isEmpty();
        assertThat(repository.draftHistory(UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("RGW-API-03")
    @Tag("RGW-API-06")
    void RGWAPI03_RGWAPI06_proposalPageOrdersByLocatorFiltersAndUsesTwoStatements() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.extraProposal(DB, staged, "nist:catalog", "VERIFIER_FAILED",
                "[{\"code\":\"NOT_ENTAILED\",\"locator\":\"nist:catalog\"}]");
        AgentSeeds.extraProposal(DB, staged, "nist:zz", "AI_PROPOSED", "[]");

        counting.reset();
        List<ProposalSummary> all = repository.proposals(staged.draftId(), null, null, 10);

        assertThat(counting.statements()).isEqualTo(2);
        assertThat(all).extracting(ProposalSummary::unitLocator).containsExactly("nist:ac-1", "nist:catalog", "nist:zz");
        assertThat(all.get(0).confidencePredicate()).isEqualTo("HIGH");
        assertThat(all.get(0).confidenceCitation()).isEqualTo("MEDIUM");
        assertThat(all.get(0).findingCount()).isZero();
        assertThat(all.get(1).findingCount()).isEqualTo(1);
        assertThat(all.get(1).status()).isEqualTo(ProposalStatus.VERIFIER_FAILED);
        assertThat(all.get(0).stagedAt()).isNotNull();

        assertThat(repository.proposals(staged.draftId(), ProposalStatus.VERIFIER_FAILED, null, 10))
                .extracting(ProposalSummary::unitLocator).containsExactly("nist:catalog");
        assertThat(repository.proposals(staged.draftId(), null, all.get(0).key(), 1))
                .extracting(ProposalSummary::unitLocator).containsExactly("nist:catalog");
        assertThatThrownBy(() -> repository.proposals(UUID.randomUUID(), null, null, 10)).isInstanceOfSatisfying(
                ReviewException.class, e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RGW-API-04")
    @Tag("RGW-API-05")
    @Tag("RGW-API-06")
    void RGWAPI04_RGWAPI05_RGWAPI06_proposalDetailCitesUnitsAndHidesCrossDraftIds() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.rejectProposal(DB, staged);

        counting.reset();
        ProposalDetail detail = repository.proposal(staged.draftId(), staged.proposalId()).orElseThrow();

        assertThat(counting.statements()).isEqualTo(3);
        assertThat(detail.status()).isEqualTo(ProposalStatus.REJECTED);
        assertThat(detail.unitLocator()).isEqualTo("nist:ac-1");
        assertThat(detail.bodyJson()).contains("rule-proposal/1");
        assertThat(detail.findingsJson()).isEqualTo("[]");
        assertThat(detail.modelId()).isEqualTo("scripted-model");
        assertThat(detail.promptVersion()).isEqualTo("rule-proposal.v1");
        assertThat(detail.citedUnits()).extracting(CitedUnit::locator, CitedUnit::kind)
                .containsExactly(tuple("nist:ac-1", "CONTROL"), tuple("nist:catalog", "PART"),
                        tuple("nist:missing", null));
        assertThat(detail.citedUnits().get(0).bodyJson()).contains("Policy and Procedures");
        assertThat(detail.citedUnits().get(2).bodyJson()).isNull();
        assertThat(detail.history()).extracting(DecisionEntry::action, DecisionEntry::reason)
                .containsExactly(tuple("REJECT_PROPOSAL", "NOT_ENTAILED"));

        AgentSeeds.Staged other = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        counting.reset();
        assertThat(repository.proposal(other.draftId(), staged.proposalId())).isEmpty();
        assertThat(counting.statements()).as("nothing more is read for a miss").isEqualTo(1);
        assertThat(repository.proposal(UUID.randomUUID(), staged.proposalId())).isEmpty();
        assertThat(repository.proposal(staged.draftId(), UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("RGW-API-04")
    void RGWAPI04_aBodyWithoutSupportingLocatorsCitesOnlyItsUnit() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        ProposalDetail detail = repository.proposal(staged.draftId(), staged.proposalId()).orElseThrow();
        assertThat(detail.citedUnits()).extracting(CitedUnit::locator).containsExactly("nist:ac-1");
        assertThat(detail.history()).isEmpty();
    }
}
```

`entry` and `tuple` come from `org.assertj.core.api.Assertions`.

- [ ] **Step 4: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=JdbcReviewReadRepositoryIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: FAIL to compile (`JdbcReviewReadRepository` does not exist).

- [ ] **Step 5: Write the repository**

`adapters/jdbc/JdbcReviewReadRepository.java` (imports include `org.springframework.jdbc.core.RowCallbackHandler` and `org.springframework.jdbc.core.simple.JdbcClient`):

```java
/**
 * Workbench reads as JDBC projections, each in one read-only transaction with a fixed number of statements:
 * draft page 2 (1 when empty), draft 2 plus history 1, proposal page 2, proposal detail 3 (1 when absent)
 * (RGW-API-01..04, RGW-API-06).
 */
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-06"})
public final class JdbcReviewReadRepository implements ReviewReadRepository {
    static final String SUMMARY_SELECT = """
            select d.draft_id, d.state, d.version, d.created_at, r.source_id, r.request_key, r.parser_id,
                   r.unit_count, r.source_published, r.edition_note
            from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
            """;
    static final String COUNTS_SQL = """
            select draft_id, status, count(*) as n from comply.rule_proposal
            where draft_id in (:ids) group by draft_id, status""";
    static final String DETAIL_SQL = """
            select p.proposal_id, p.draft_id, p.unit_locator, p.status, p.body::text as body,
                   p.findings::text as findings, p.staged_at, i.model_id, i.prompt_version
            from comply.rule_proposal p
            join comply.catalog_draft d on d.draft_id = p.draft_id
            left join lateral (select model_id, prompt_version from comply.inference_run
                               where inference_id = any(p.inference_ids) and stage = 'RULE_PROPOSAL'
                               order by recorded_at desc, inference_id limit 1) i on true
            where p.draft_id = :d and p.proposal_id = :p""";
    /** The proposal's own unit first, then each supporting locator in order; units are read by primary key. */
    static final String UNITS_SQL = """
            select c.locator, u.kind, u.body::text as body
            from comply.rule_proposal p
            join comply.catalog_draft d on d.draft_id = p.draft_id
            cross join lateral (
                select p.unit_locator as locator, 0::bigint as position
                union all
                select e.value, e.ordinality
                from jsonb_array_elements_text(case when jsonb_typeof(p.body -> 'supportingLocators') = 'array'
                                                    then p.body -> 'supportingLocators' else '[]'::jsonb end)
                     with ordinality as e(value, ordinality)) c
            left join comply.normalized_unit u on u.run_id = d.run_id and u.locator = c.locator
            where p.proposal_id = :p
            order by c.position""";
    static final String DECISION_COLUMNS =
            "select action, outcome, role, subject_ref, reason, findings, decided_at from comply.review_decision ";

    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    public JdbcReviewReadRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readOnly = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        this.readOnly.setReadOnly(true);
    }

    static String draftPageSql(boolean byState, boolean after) {
        return SUMMARY_SELECT + "where true"
                + (byState ? " and d.state = :state" : "")
                + (after ? " and (d.created_at, d.draft_id) < (:createdAt, :draftId)" : "")
                + " order by d.created_at desc, d.draft_id desc limit :fetch";
    }

    static String proposalPageSql(boolean byStatus, boolean after) {
        return """
                select proposal_id, unit_locator, status,
                       body -> 'confidence' ->> 'predicate' as confidence_predicate,
                       body -> 'confidence' ->> 'citation' as confidence_citation,
                       jsonb_array_length(findings) as finding_count, staged_at
                from comply.rule_proposal
                where draft_id = :d"""
                + (byStatus ? " and status = :status" : "")
                + (after ? " and (unit_locator, proposal_id) > (:locator, :proposalId)" : "")
                + " order by unit_locator, proposal_id limit :fetch";
    }

    @Override
    public List<DraftSummary> drafts(DraftState state, DraftKey after, int fetch) {
        return guarded(() -> readOnly.execute(tx -> {
            JdbcClient.StatementSpec spec = jdbc.sql(draftPageSql(state != null, after != null)).param("fetch", fetch);
            if (state != null) {
                spec = spec.param("state", state.name());
            }
            if (after != null) {
                spec = spec.param("createdAt", utc(after.createdAt())).param("draftId", after.draftId());
            }
            return withCounts(spec.query(JdbcReviewReadRepository::summary).list());
        }));
    }

    @Override
    public Optional<DraftSummary> draft(UUID draftId) {
        return guarded(() -> readOnly.execute(tx -> withCounts(jdbc.sql(SUMMARY_SELECT + "where d.draft_id = :d")
                .param("d", draftId).query(JdbcReviewReadRepository::summary).list()).stream().findFirst()));
    }

    @Override
    public List<DecisionEntry> draftHistory(UUID draftId) {
        return guarded(() -> readOnly.execute(tx -> jdbc.sql(DECISION_COLUMNS
                        + "where draft_id = :d and artifact_type = 'DRAFT' order by decided_at, decision_id")
                .param("d", draftId).query(JdbcReviewReadRepository::decision).list()));
    }

    @Override
    public List<ProposalSummary> proposals(UUID draftId, ProposalStatus status, ProposalKey after, int fetch) {
        return guarded(() -> readOnly.execute(tx -> {
            Long drafts = jdbc.sql("select count(*) from comply.catalog_draft where draft_id = :d")
                    .param("d", draftId).query(Long.class).single();
            if (drafts == 0) {
                throw new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND);
            }
            JdbcClient.StatementSpec spec = jdbc.sql(proposalPageSql(status != null, after != null))
                    .param("d", draftId).param("fetch", fetch);
            if (status != null) {
                spec = spec.param("status", status.name());
            }
            if (after != null) {
                spec = spec.param("locator", after.unitLocator()).param("proposalId", after.proposalId());
            }
            return spec.query((rs, n) -> new ProposalSummary(rs.getObject("proposal_id", UUID.class),
                    rs.getString("unit_locator"), ProposalStatus.valueOf(rs.getString("status")),
                    rs.getString("confidence_predicate"), rs.getString("confidence_citation"),
                    rs.getInt("finding_count"), instant(rs, "staged_at"))).list();
        }));
    }

    @Override
    public Optional<ProposalDetail> proposal(UUID draftId, UUID proposalId) {
        return guarded(() -> readOnly.execute(tx -> {
            Optional<ProposalDetail> found = jdbc.sql(DETAIL_SQL).param("d", draftId).param("p", proposalId)
                    .query((rs, n) -> new ProposalDetail(rs.getObject("proposal_id", UUID.class),
                            rs.getObject("draft_id", UUID.class), rs.getString("unit_locator"),
                            ProposalStatus.valueOf(rs.getString("status")), rs.getString("body"),
                            rs.getString("findings"), List.of(), List.of(), rs.getString("model_id"),
                            rs.getString("prompt_version"), instant(rs, "staged_at")))
                    .optional();
            if (found.isEmpty()) {
                return found;
            }
            ProposalDetail d = found.get();
            List<CitedUnit> units = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            jdbc.sql(UNITS_SQL).param("p", proposalId).query((RowCallbackHandler) rs -> {
                String locator = rs.getString("locator");
                if (seen.add(locator)) {
                    units.add(new CitedUnit(locator, rs.getString("kind"), rs.getString("body")));
                }
            });
            List<DecisionEntry> history = jdbc.sql(DECISION_COLUMNS
                            + "where draft_id = :d and proposal_id = :p order by decided_at, decision_id")
                    .param("d", draftId).param("p", proposalId).query(JdbcReviewReadRepository::decision).list();
            return Optional.of(new ProposalDetail(d.proposalId(), d.draftId(), d.unitLocator(), d.status(),
                    d.bodyJson(), d.findingsJson(), units, history, d.modelId(), d.promptVersion(), d.stagedAt()));
        }));
    }

    /** One grouped count query for the whole page; none for an empty page. */
    private List<DraftSummary> withCounts(List<DraftSummary> page) {
        if (page.isEmpty()) {
            return page;
        }
        Map<UUID, Map<ProposalStatus, Long>> counts = new HashMap<>();
        jdbc.sql(COUNTS_SQL).param("ids", page.stream().map(DraftSummary::draftId).toList())
                .query((RowCallbackHandler) rs -> counts
                        .computeIfAbsent(rs.getObject("draft_id", UUID.class), k -> new EnumMap<>(ProposalStatus.class))
                        .put(ProposalStatus.valueOf(rs.getString("status")), rs.getLong("n")));
        return page.stream().map(s -> s.withCounts(counts.getOrDefault(s.draftId(), Map.of()))).toList();
    }

    private static DraftSummary summary(ResultSet rs, int row) throws SQLException {
        return new DraftSummary(rs.getObject("draft_id", UUID.class), DraftState.valueOf(rs.getString("state")),
                rs.getLong("version"), instant(rs, "created_at"), rs.getString("source_id"),
                rs.getString("request_key"), rs.getString("parser_id"), rs.getInt("unit_count"),
                instant(rs, "source_published"), rs.getString("edition_note"), Map.of());
    }

    private static DecisionEntry decision(ResultSet rs, int row) throws SQLException {
        Array findings = rs.getArray("findings");
        return new DecisionEntry(rs.getString("action"), rs.getString("outcome"), rs.getString("role"),
                rs.getString("subject_ref"), rs.getString("reason"),
                findings == null ? List.of() : List.of((String[]) findings.getArray()), instant(rs, "decided_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** A connection or transaction failure is UNAVAILABLE; a ReviewException passes through unchanged. */
    private static <T> T guarded(Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.UNAVAILABLE);
        }
    }
}
```

`Array` is `java.sql.Array`.

- [ ] **Step 6: Register the bean**

In `ReviewAdapters`, change the marker to `@Implements({"ARCH-02", "AGT-29", "DATA-17", "RGW-API-06"})` and add:

```java
    @Bean
    JdbcReviewReadRepository jdbcReviewReadRepository(DataSource dataSource) {
        return new JdbcReviewReadRepository(dataSource);
    }
```

- [ ] **Step 7: Run the repository IT to verify it passes**

Run the Step 4 command. Expected: PASS (6 tests).

- [ ] **Step 8: Write the query-plan IT**

`adapters/jdbc/ReviewReadPlanIT.java`:

```java
/** Spec §5: the proposal page must not scan rule_proposal sequentially on a draft with 15,000 proposals. */
@Implements({"RGW-API-06"})
class ReviewReadPlanIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String BODY = "{\"schemaVersion\":\"rule-proposal/1\",\"unitLocator\":\"nist:ac-1\","
            + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"MEDIUM\"},"
            + "\"supportingLocators\":[\"nist:ac-1\",\"nist:catalog\",\"nist:missing\"]}";

    @Test
    @Tag("RGW-API-06")
    void RGWAPI06_proposalPagesUseAnIndexOnADraftWithFifteenThousandProposals() throws IOException {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.bulkProposals(DB, staged, 15_000);
        JdbcClient superuser = JdbcClient.create(DB.superuser().dataSource());
        superuser.sql("analyze comply.rule_proposal").update();

        String first = plan(superuser, JdbcReviewReadRepository.proposalPageSql(false, false), staged, null);
        String next = plan(superuser, JdbcReviewReadRepository.proposalPageSql(false, true), staged, "nist:bulk-07500");
        Files.writeString(Path.of("target", "rgw-1-explain.txt"),
                "first page:\n" + first + "\n\nnext page:\n" + next + "\n");

        assertThat(first).doesNotContain("Seq Scan on rule_proposal");
        assertThat(next).doesNotContain("Seq Scan on rule_proposal");
    }

    private static String plan(JdbcClient jdbc, String sql, AgentSeeds.Staged staged, String afterLocator) {
        JdbcClient.StatementSpec spec = jdbc.sql("explain " + sql).param("d", staged.draftId()).param("fetch", 26);
        if (afterLocator != null) {
            spec = spec.param("locator", afterLocator).param("proposalId", new UUID(0, 0));
        }
        return String.join("\n", spec.query(String.class).list());
    }
}
```

- [ ] **Step 9: Run the query-plan IT**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=ReviewReadPlanIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Then read `platform/comply-adapters/target/rgw-1-explain.txt` and copy both plans into the task report.
- If it PASSES: skip Step 10. Record "no sequential scan without V13" in the report.
- If it FAILS on `Seq Scan on rule_proposal` (expected, D3): do Step 10.

- [ ] **Step 10 (only if Step 9 failed on a sequential scan): Add V13, R13 and move the four pins**

`db/migration/V13__rule_proposal_by_draft_locator.sql`:

```sql
-- implements: RGW-API-06
-- The workbench proposal page reads one draft's proposals by unit_locator then proposal_id (spec RGW §5, D3).
CREATE INDEX rule_proposal_by_draft_locator ON comply.rule_proposal (draft_id, unit_locator, proposal_id);
```

`db/rollback/R13__rule_proposal_by_draft_locator.sql`:

```sql
-- implements: AC-17
-- Rolls back V13; rehearsed by MigrationRollbackIT. Not a Flyway migration.
DROP INDEX IF EXISTS comply.rule_proposal_by_draft_locator;
DELETE FROM comply.flyway_schema_history WHERE version = '13';
```

Move the pins (D3), each still an exact match:
- `SchemaIT.java:84`: `containsExactly("1", …, "12")` becomes `containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13")`.
- `MigrationRollbackIT.java:33`: `static final int LATEST = 12;` becomes `static final int LATEST = 13;`.
- `ApiInfoIT.java:54`: `containsEntry("schemaVersion", "12")` becomes `containsEntry("schemaVersion", "13")`.
- `ApiRuntimeIT.java:119`: `containsEntry("schemaVersion", "12")` becomes `containsEntry("schemaVersion", "13")`.

Re-run Step 9 and expect PASS; copy the new plans into the report. Then run `SchemaIT` and `MigrationRollbackIT` with the integration-test command. Expected: PASS.

- [ ] **Step 11: Run the full build**

Run the normal build. Expected: BUILD SUCCESS. If an existing test that counts `rule_proposal` or `catalog_draft` rows breaks because of the shared database (D11), stop and report it with the failing assertion; do not change it.

- [ ] **Step 12: Commit**

```bash
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcReviewReadRepository.java
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/ReviewAdapters.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/CountingDataSource.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/AgentSeeds.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/ReviewSeeds.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcReviewReadRepositoryIT.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/ReviewReadPlanIT.java
git commit -m "Read drafts and proposals for the workbench with bounded queries"
```

If Step 10 ran, also stage the two SQL files and the four test files by path before committing, and use the message "Read drafts and proposals for the workbench with bounded queries and a proposal index".

---

### Task 4: Read endpoints, DTOs and the OpenAPI document

**Files:**
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/AdminDraftReadController.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/ReadCursor.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/ReadParams.java`
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/AdminAiProposalController.java`
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/DraftSummaryResponse.java`
- Create: `.../runtime/api/dto/DraftPageResponse.java`
- Create: `.../runtime/api/dto/DecisionResponse.java`
- Create: `.../runtime/api/dto/DraftDetailResponse.java`
- Create: `.../runtime/api/dto/ProposalSummaryPageResponse.java`
- Create: `.../runtime/api/dto/ProposalDetailResponse.java`
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ReviewConfiguration.java`
- Modify: `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`
- Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminCatalogContractIT.java:114` (D2)
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminReadApiIT.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminReadFlagOffIT.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/web/ReadCursorTest.java`

(`...` is `platform/comply-api/src/main/java/io/github/mjh5153/comply`.)

**Interfaces:**
- Consumes: Task 2's `ReviewReadService`, records and `requireReader()`; Task 3's `JdbcReviewReadRepository` bean and test helpers (`ReviewSeeds.nistDraftCreatedAt`, `AgentSeeds.stagedProposalOn`, `extraProposal`, `rejectProposal`); existing `OperatorAccess.actorFor(AuthenticatedPrincipal)`, `TenantContext.requireCurrent()`, `AdminProblems.of(ReviewErrorCode)`, `AdminProblems.invalidRequest()`, `AdminCatalogDraftController.id(String)` and `AdminCatalogDraftController.InvalidRequest`; test helpers `ApiTestDatabase`, `TestTenantAuthenticator.tokenFor`, `AiTestConfiguration.assertProblem/json`, `AdminCatalogContractIT.document()/schema(…)`.
- Produces: the four routes in Fixed values; `public final class ReadCursor` with `public static String draft(DraftKey)` and `public static String proposal(ProposalKey)` (used by tests and Task 5).

- [ ] **Step 1: Write the cursor unit test**

`runtime/api/web/ReadCursorTest.java`:

```java
@Implements({"RGW-API-01", "RGW-API-03"})
class ReadCursorTest {
    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-03")
    void RGWAPI01_RGWAPI03_cursorsRoundTripAndRejectAnythingElse() {
        DraftKey draft = new DraftKey(Instant.parse("2300-01-01T00:00:01.5Z"), UUID.randomUUID());
        ProposalKey proposal = new ProposalKey("nist:ac-1|odd", UUID.randomUUID());
        String d = ReadCursor.draft(draft);
        String p = ReadCursor.proposal(proposal);

        assertThat(d).matches("[A-Za-z0-9_-]+");
        assertThat(ReadCursor.draftKey(d)).isEqualTo(draft);
        assertThat(ReadCursor.proposalKey(p)).isEqualTo(proposal);
        assertThat(ReadCursor.draftKey(null)).isNull();
        assertThat(ReadCursor.proposalKey(null)).isNull();

        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        List<String> bad = List.of("", "!!!", "a".repeat(1025), p,
                b64.encodeToString("d1|not-a-time|x".getBytes(StandardCharsets.UTF_8)),
                b64.encodeToString(("d1|2300-01-01T00:00:00Z|" + "1-1-1-1-1").getBytes(StandardCharsets.UTF_8)),
                b64.encodeToString("d2|2300-01-01T00:00:00Z|00000000-0000-0000-0000-000000000000"
                        .getBytes(StandardCharsets.UTF_8)));
        for (String cursor : bad) {
            assertThatThrownBy(() -> ReadCursor.draftKey(cursor)).as(cursor)
                    .isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
        }
        assertThatThrownBy(() -> ReadCursor.proposalKey(d)).isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
        assertThatThrownBy(() -> ReadCursor.proposalKey(b64.encodeToString(
                ("p1|" + UUID.randomUUID() + "|").getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(AdminCatalogDraftController.InvalidRequest.class);
    }
}
```

- [ ] **Step 2: Write the API ITs**

`runtime/api/AdminReadApiIT.java`:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "comply.ai.proposals.enabled=true")
@ActiveProfiles("test")
@Import(AiTestConfiguration.class)
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05", "RGW-API-07"})
class AdminReadApiIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-1", "CATALOG_PUBLISHER");
    static final ObjectMapper JSON = new ObjectMapper();
    static final String BODY = "{\"schemaVersion\":\"rule-proposal/1\",\"unitLocator\":\"nist:ac-1\","
            + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"MEDIUM\"},"
            + "\"supportingLocators\":[\"nist:ac-1\",\"nist:catalog\",\"nist:missing\"]}";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static Instant window() {
        return Instant.parse("2300-01-01T00:00:00Z")
                .plusSeconds(ThreadLocalRandom.current().nextLong(1, 1_000_000_000L) * 100);
    }

    static String after(Instant instant) {
        return ReadCursor.draft(new DraftKey(instant, new UUID(0, 0)));
    }

    ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    static void assertOk(ResponseEntity<String> response, String component) throws IOException {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        JsonNode document = AdminCatalogContractIT.document();
        assertThat(AdminCatalogContractIT.schema(document, component).validate(JSON.readTree(response.getBody())))
                .as(response.getBody()).isEmpty();
    }

    static void assertReadProblem(ResponseEntity<String> response, int status, String code) {
        AiTestConfiguration.assertProblem(response, status, code);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    static void decision(UUID draftId, String action, String outcome, String findings, int secondsAgo) {
        DB.admin().sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (:id, :d, :a, :o, 'reviewer-it', 'CATALOG_REVIEWER', now() - make_interval(secs => :ago),
                    cast(:f as text[]))""")
                .param("id", UUID.randomUUID()).param("d", draftId).param("a", action).param("o", outcome)
                .param("f", findings).param("ago", secondsAgo).update();
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-07")
    void RGWAPI01_RGWAPI07_draftListPagesNewestFirstWithAnOpaqueCursor() throws IOException {
        Instant w = window();
        UUID d0 = SEEDS.nistDraftCreatedAt(w).draftId();
        UUID d1 = SEEDS.nistDraftCreatedAt(w.plusSeconds(1)).draftId();
        UUID d2 = SEEDS.nistDraftCreatedAt(w.plusSeconds(2)).draftId();
        AgentSeeds.stagedProposalOn(DB, d2, "AI_PROPOSED", BODY);
        String start = after(w.plusSeconds(3));

        ResponseEntity<String> first = get("/v1/admin/catalog-drafts?limit=2&cursor=" + start, REVIEWER);
        assertOk(first, "DraftPage");
        JsonNode page = AiTestConfiguration.json(first);
        assertThat(page.at("/items/0/draftId").asText()).isEqualTo(d2.toString());
        assertThat(page.at("/items/1/draftId").asText()).isEqualTo(d1.toString());
        assertThat(page.at("/items/0/state").asText()).isEqualTo("DRAFT_AI_PROPOSED");
        assertThat(page.at("/items/0/sourceId").asText()).isEqualTo("nist-sp-800-53-r5");
        assertThat(page.at("/items/0/proposalCounts/aiProposed").asLong()).isEqualTo(1);
        assertThat(page.at("/items/0/sourcePublished").isNull()).isTrue();
        assertThat(page.path("nextCursor").asText()).isNotEmpty();

        ResponseEntity<String> second = get("/v1/admin/catalog-drafts?limit=2&cursor="
                + page.path("nextCursor").asText(), REVIEWER);
        assertOk(second, "DraftPage");
        assertThat(AiTestConfiguration.json(second).at("/items/0/draftId").asText()).isEqualTo(d0.toString());

        ResponseEntity<String> filtered = get("/v1/admin/catalog-drafts?state=DRAFT_AI_PROPOSED&limit=1&cursor="
                + start, PUBLISHER);
        assertOk(filtered, "DraftPage");
        assertThat(AiTestConfiguration.json(filtered).at("/items/0/draftId").asText()).isEqualTo(d2.toString());

        ResponseEntity<String> defaults = get("/v1/admin/catalog-drafts", REVIEWER);
        assertOk(defaults, "DraftPage");
        assertThat(AiTestConfiguration.json(defaults).path("items").size()).isBetween(1, 25);
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-03")
    @Tag("RGW-API-07")
    void RGWAPI01_RGWAPI03_RGWAPI07_badParametersAreInvalidRequests() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        String drafts = "/v1/admin/catalog-drafts?";
        String proposals = "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=summary&";
        List<String> bad = List.of(drafts + "limit=0", drafts + "limit=101", drafts + "limit=abc", drafts + "limit=",
                drafts + "limit=1.5", drafts + "limit=-1", drafts + "limit=007", drafts + "state=", drafts + "state=NOPE",
                drafts + "cursor=!!!", drafts + "cursor=" + ReadCursor.proposal(new ProposalKey("nist:a", UUID.randomUUID())),
                proposals + "limit=0", proposals + "status=", proposals + "status=PUBLISHED",
                proposals + "cursor=" + after(Instant.EPOCH),
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=full",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=",
                "/v1/admin/catalog-drafts/not-a-uuid",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/not-a-uuid");
        for (String path : bad) {
            ResponseEntity<String> response = get(path, REVIEWER);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(400);
            assertReadProblem(response, 400, "INVALID_REQUEST");
        }
    }

    @Test
    @Tag("RGW-API-02")
    @Tag("RGW-API-07")
    void RGWAPI02_RGWAPI07_draftDetailShowsLatestValidationAndDraftHistory() throws IOException {
        UUID draftId = SEEDS.nistDraft().draftId();
        decision(draftId, "VALIDATE", "FAILED", "{LOCATOR_MISSING}", 60);
        decision(draftId, "VALIDATE", "SUCCEEDED", "{}", 30);
        SEEDS.approve(draftId, "reviewer-a");

        ResponseEntity<String> response = get("/v1/admin/catalog-drafts/" + draftId, PUBLISHER);

        assertOk(response, "DraftDetail");
        JsonNode body = AiTestConfiguration.json(response);
        assertThat(body.at("/draft/draftId").asText()).isEqualTo(draftId.toString());
        assertThat(body.at("/draft/state").asText()).isEqualTo("HUMAN_APPROVED");
        assertThat(body.at("/latestValidation/outcome").asText()).isEqualTo("SUCCEEDED");
        assertThat(body.path("history").findValuesAsText("action")).containsExactly("VALIDATE", "VALIDATE", "APPROVE");
        assertThat(body.at("/history/0/findings/0").asText()).isEqualTo("LOCATOR_MISSING");

        assertReadProblem(get("/v1/admin/catalog-drafts/" + UUID.randomUUID(), REVIEWER), 404, "DRAFT_NOT_FOUND");
    }

    @Test
    @Tag("RGW-API-03")
    @Tag("RGW-API-07")
    void RGWAPI03_RGWAPI07_proposalSummariesPageByLocatorAndTheFullListIsUnchanged() throws IOException {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.extraProposal(DB, staged, "nist:catalog", "VERIFIER_FAILED",
                "[{\"code\":\"NOT_ENTAILED\",\"locator\":\"nist:catalog\"}]");
        AgentSeeds.extraProposal(DB, staged, "nist:zz", "AI_PROPOSED", "[]");
        String base = "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals";

        ResponseEntity<String> first = get(base + "?view=summary&limit=2", REVIEWER);
        assertOk(first, "ProposalSummaryPage");
        JsonNode page = AiTestConfiguration.json(first);
        assertThat(page.path("draftId").asText()).isEqualTo(staged.draftId().toString());
        assertThat(page.path("items").findValuesAsText("unitLocator")).containsExactly("nist:ac-1", "nist:catalog");
        assertThat(page.at("/items/0/confidence/predicate").asText()).isEqualTo("HIGH");
        assertThat(page.at("/items/0/confidence/citation").asText()).isEqualTo("MEDIUM");
        assertThat(page.at("/items/1/findingCount").asInt()).isEqualTo(1);

        ResponseEntity<String> second = get(base + "?view=summary&limit=2&cursor=" + page.path("nextCursor").asText(),
                PUBLISHER);
        assertOk(second, "ProposalSummaryPage");
        assertThat(AiTestConfiguration.json(second).path("items").findValuesAsText("unitLocator"))
                .containsExactly("nist:zz");
        assertThat(AiTestConfiguration.json(second).path("nextCursor").isNull()).isTrue();

        ResponseEntity<String> failed = get(base + "?view=summary&status=VERIFIER_FAILED", REVIEWER);
        assertThat(AiTestConfiguration.json(failed).path("items").findValuesAsText("unitLocator"))
                .containsExactly("nist:catalog");

        ResponseEntity<String> full = get(base, REVIEWER);
        assertThat(full.getStatusCode().value()).isEqualTo(200);
        assertThat(AdminCatalogContractIT.schema(AdminCatalogContractIT.document(), "ProposalListResponse")
                .validate(JSON.readTree(full.getBody()))).isEmpty();

        assertReadProblem(get("/v1/admin/catalog-drafts/" + UUID.randomUUID() + "/ai-proposals?view=summary",
                REVIEWER), 404, "DRAFT_NOT_FOUND");
    }

    @Test
    @Tag("RGW-API-04")
    @Tag("RGW-API-07")
    void RGWAPI04_RGWAPI07_proposalDetailShowsEvidenceProvenanceAndHistoryOnly() throws IOException {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.rejectProposal(DB, staged);

        ResponseEntity<String> response = get("/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/"
                + staged.proposalId(), REVIEWER);

        assertOk(response, "ProposalDetail");
        JsonNode body = AiTestConfiguration.json(response);
        List<String> fields = new ArrayList<>();
        body.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("proposalId", "draftId", "unitLocator", "status", "proposal", "findings",
                "citedUnits", "history", "modelId", "promptVersion", "stagedAt");
        assertThat(body.path("status").asText()).isEqualTo("REJECTED");
        assertThat(body.at("/proposal/schemaVersion").asText()).isEqualTo("rule-proposal/1");
        assertThat(body.path("citedUnits").findValuesAsText("locator"))
                .containsExactly("nist:ac-1", "nist:catalog", "nist:missing");
        assertThat(body.at("/citedUnits/0/kind").asText()).isEqualTo("CONTROL");
        assertThat(body.at("/citedUnits/0/body/title").asText()).isEqualTo("Policy and Procedures");
        assertThat(body.at("/citedUnits/2/body").isNull()).isTrue();
        assertThat(body.path("modelId").asText()).isEqualTo("scripted-model");
        assertThat(body.path("promptVersion").asText()).isEqualTo("rule-proposal.v1");
        assertThat(body.at("/history/0/action").asText()).isEqualTo("REJECT_PROPOSAL");
        assertThat(body.at("/history/0/reason").asText()).isEqualTo("NOT_ENTAILED");
    }

    @Test
    @Tag("RGW-API-05")
    void RGWAPI05_readsAreForReviewersAndPublishersOfTheOperatorTenant() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        TenantId customer = TenantId.of(UUID.randomUUID().toString());
        DB.seedTenant(customer, "ACTIVE");
        String tenantUser = TestTenantAuthenticator.tokenFor(customer, "reviewer-1", "CATALOG_REVIEWER");
        String noRole = TestTenantAuthenticator.tokenFor(OPERATOR, "operator-1");
        List<String> paths = List.of("/v1/admin/catalog-drafts?limit=1&cursor=" + after(window()),
                "/v1/admin/catalog-drafts/" + staged.draftId(),
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=summary",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/" + staged.proposalId());
        for (String path : paths) {
            ResponseEntity<String> tenant = get(path, tenantUser);
            assertThat(tenant.getStatusCode().value()).as(path).isEqualTo(403);
            assertReadProblem(tenant, 403, "NOT_OPERATOR");
            ResponseEntity<String> missing = get(path, noRole);
            assertThat(missing.getStatusCode().value()).as(path).isEqualTo(403);
            assertReadProblem(missing, 403, "MISSING_ROLE");
            assertThat(get(path, PUBLISHER).getStatusCode().value()).as(path).isEqualTo(200);
            assertThat(get(path, REVIEWER).getStatusCode().value()).as(path).isEqualTo(200);
        }
    }

    @Test
    @Tag("RGW-API-05")
    void RGWAPI05_unknownAndCrossDraftProposalsGetTheSame404() {
        AgentSeeds.Staged a = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.Staged b = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        List<String> paths = List.of(
                "/v1/admin/catalog-drafts/" + a.draftId() + "/ai-proposals/" + b.proposalId(),
                "/v1/admin/catalog-drafts/" + a.draftId() + "/ai-proposals/" + UUID.randomUUID(),
                "/v1/admin/catalog-drafts/" + UUID.randomUUID() + "/ai-proposals/" + a.proposalId());
        Set<String> bodies = new HashSet<>();
        for (String path : paths) {
            ResponseEntity<String> response = get(path, REVIEWER);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(404);
            assertReadProblem(response, 404, "PROPOSAL_NOT_FOUND");
            bodies.add(response.getBody());
        }
        assertThat(bodies).as("one indistinguishable body").hasSize(1);
    }
}
```

`runtime/api/AdminReadFlagOffIT.java`:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"NG-05", "RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04"})
class AdminReadFlagOffIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    @Test
    @Tag("NG-05")
    @Tag("RGW-API-03")
    @Tag("RGW-API-04")
    void NG05_RGWAPI03_RGWAPI04_proposalReadsAreHiddenWhenTheFlagIsOff() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        TenantId customer = TenantId.of(UUID.randomUUID().toString());
        DB.seedTenant(customer, "ACTIVE");
        String tenantUser = TestTenantAuthenticator.tokenFor(customer, "reviewer-1", "CATALOG_REVIEWER");
        for (String path : List.of(
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=summary",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=bogus",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/" + staged.proposalId())) {
            for (String token : List.of(REVIEWER, tenantUser)) {
                ResponseEntity<String> response = get(path, token);
                assertThat(response.getStatusCode().value()).as(path).isEqualTo(404);
                AiTestConfiguration.assertProblem(response, 404, "FEATURE_DISABLED");
                assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            }
        }
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-02")
    void RGWAPI01_RGWAPI02_draftReadsDoNotDependOnTheAiFlag() {
        UUID draftId = new ReviewSeeds(DB).nistDraft().draftId();
        assertThat(get("/v1/admin/catalog-drafts?limit=1", REVIEWER).getStatusCode().value()).isEqualTo(200);
        assertThat(get("/v1/admin/catalog-drafts/" + draftId, REVIEWER).getStatusCode().value()).isEqualTo(200);
    }
}
```

- [ ] **Step 3: Pin the new path count (D2)**

In `AdminCatalogContractIT.java:114`, change `assertThat(document.at("/paths").size()).isEqualTo(7);` to `assertThat(document.at("/paths").size()).isEqualTo(10);`.

- [ ] **Step 4: Run the tests to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='AdminReadApiIT,AdminReadFlagOffIT,AdminCatalogContractIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: FAIL to compile (`ReadCursor` does not exist).

- [ ] **Step 5: Write `ReadCursor` and `ReadParams`**

`runtime/api/web/ReadCursor.java`:

```java
/** Opaque keyset cursors: base64url (no padding) of "d1|instant|draftId" or "p1|proposalId|unitLocator". */
@Implements({"RGW-API-01", "RGW-API-03"})
public final class ReadCursor {
    static final int MAX_LENGTH = 4096;
    private static final int MAX_LOCATOR = 512;

    private ReadCursor() {
    }

    public static String draft(DraftKey key) {
        return encode("d1|" + key.createdAt() + "|" + key.draftId());
    }

    public static String proposal(ProposalKey key) {
        return encode("p1|" + key.proposalId() + "|" + key.unitLocator());
    }

    static DraftKey draftKey(String cursor) {
        if (cursor == null) {
            return null;
        }
        String[] parts = decode(cursor).split("\\|", 3);
        if (parts.length != 3 || !parts[0].equals("d1")) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            return new DraftKey(Instant.parse(parts[1]), uuid(parts[2]));
        } catch (DateTimeParseException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    static ProposalKey proposalKey(String cursor) {
        if (cursor == null) {
            return null;
        }
        String[] parts = decode(cursor).split("\\|", 3);
        if (parts.length != 3 || !parts[0].equals("p1") || parts[2].isEmpty() || parts[2].codePointCount(0, parts[2].length()) > MAX_LOCATOR) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        return new ProposalKey(parts[2], uuid(parts[1]));
    }

    /** Only the canonical form: UUID.fromString also accepts short groups such as 1-1-1-1-1. */
    private static UUID uuid(String text) {
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equals(text)) {
                throw new AdminCatalogDraftController.InvalidRequest();
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String cursor) {
        if (cursor.isEmpty() || cursor.length() > MAX_LENGTH) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }
}
```

`runtime/api/web/ReadParams.java`:

```java
/** Query parameters and response headers shared by the workbench reads (RGW-API-01, -03, -07; D10). */
@Implements({"RGW-API-01", "RGW-API-03", "RGW-API-07"})
final class ReadParams {
    private static final Pattern LIMIT = Pattern.compile("[1-9][0-9]{0,2}");

    private ReadParams() {
    }

    /** Absent means the default; anything but a plain 1..100 is INVALID_REQUEST, never clamped. */
    static int limit(String value) {
        if (value == null) {
            return ReviewReadService.DEFAULT_LIMIT;
        }
        if (!LIMIT.matcher(value).matches() || Integer.parseInt(value) > ReviewReadService.MAX_LIMIT) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        return Integer.parseInt(value);
    }

    /** Absent means no filter; an empty or unknown name is INVALID_REQUEST. */
    static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        throw new AdminCatalogDraftController.InvalidRequest();
    }

    static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    static ResponseEntity<Map<String, Object>> noStore(ResponseEntity<Map<String, Object>> problem) {
        return ResponseEntity.status(problem.getStatusCode()).headers(problem.getHeaders())
                .cacheControl(CacheControl.noStore()).body(problem.getBody());
    }
}
```

- [ ] **Step 6: Write the DTOs**

All in `runtime.api.dto`. Timestamps are ISO-8601 strings (`Instant.toString()`); nulls are serialized.

`DraftSummaryResponse.java`:

```java
@Implements({"RGW-API-01"})
public record DraftSummaryResponse(String draftId, String state, long version, String createdAt, String sourceId,
        String requestKey, String parserId, int unitCount, String sourcePublished, String editionNote,
        ProposalCounts proposalCounts) {
    public record ProposalCounts(long aiProposed, long verifierFailed, long accepted, long rejected) {
    }

    public static DraftSummaryResponse of(DraftSummary s) {
        Map<ProposalStatus, Long> c = s.proposalCounts();
        return new DraftSummaryResponse(s.draftId().toString(), s.state().name(), s.version(),
                s.createdAt().toString(), s.sourceId(), s.requestKey(), s.parserId(), s.unitCount(),
                s.sourcePublished() == null ? null : s.sourcePublished().toString(), s.editionNote(),
                new ProposalCounts(c.get(ProposalStatus.AI_PROPOSED), c.get(ProposalStatus.VERIFIER_FAILED),
                        c.get(ProposalStatus.ACCEPTED), c.get(ProposalStatus.REJECTED)));
    }
}
```

`DraftPageResponse.java`:

```java
@Implements({"RGW-API-01"})
public record DraftPageResponse(List<DraftSummaryResponse> items, String nextCursor) {
}
```

`DecisionResponse.java`:

```java
@Implements({"RGW-API-02", "RGW-API-04"})
public record DecisionResponse(String action, String outcome, String role, String subjectRef, String reason,
        List<String> findings, String decidedAt) {
    public static DecisionResponse of(DecisionEntry e) {
        return new DecisionResponse(e.action(), e.outcome(), e.role(), e.subjectRef(), e.reason(), e.findings(),
                e.decidedAt().toString());
    }

    public static List<DecisionResponse> list(List<DecisionEntry> entries) {
        return entries.stream().map(DecisionResponse::of).toList();
    }
}
```

`DraftDetailResponse.java`:

```java
@Implements({"RGW-API-02"})
public record DraftDetailResponse(DraftSummaryResponse draft, DecisionResponse latestValidation,
        List<DecisionResponse> history) {
    public static DraftDetailResponse of(DraftDetail d) {
        return new DraftDetailResponse(DraftSummaryResponse.of(d.summary()),
                d.latestValidation() == null ? null : DecisionResponse.of(d.latestValidation()),
                DecisionResponse.list(d.history()));
    }
}
```

`ProposalSummaryPageResponse.java`:

```java
@Implements({"RGW-API-03"})
public record ProposalSummaryPageResponse(String draftId, List<Item> items, String nextCursor) {
    public record Item(String proposalId, String unitLocator, String status, Confidence confidence, int findingCount,
            String stagedAt) {
        public static Item of(ProposalSummary s) {
            return new Item(s.proposalId().toString(), s.unitLocator(), s.status().name(),
                    new Confidence(s.confidencePredicate(), s.confidenceCitation()), s.findingCount(),
                    s.stagedAt().toString());
        }
    }

    public record Confidence(String predicate, String citation) {
    }
}
```

`ProposalDetailResponse.java`:

```java
/** A proposal with its cited units and provenance. No prompt, model output or storage URL (RGW-API-04). */
@Implements({"RGW-API-04"})
public record ProposalDetailResponse(String proposalId, String draftId, String unitLocator, String status,
        JsonNode proposal, List<ProposalListResponse.Finding> findings, List<CitedUnit> citedUnits,
        List<DecisionResponse> history, String modelId, String promptVersion, String stagedAt) {
    public record CitedUnit(String locator, String kind, JsonNode body) {
    }
}
```

- [ ] **Step 7: Write the draft read controller**

`runtime/api/web/AdminDraftReadController.java`:

```java
/** Workbench draft reads for catalog reviewers and publishers (RGW-API-01, -02, -05, -07). */
@RestController
@RequestMapping("/v1/admin/catalog-drafts")
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-05", "RGW-API-07"})
public class AdminDraftReadController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminDraftReadController.class);
    private final ReviewReadService reads;
    private final OperatorAccess operators;

    public AdminDraftReadController(ReviewReadService reads, OperatorAccess operators) {
        this.reads = reads;
        this.operators = operators;
    }

    @GetMapping
    public ResponseEntity<DraftPageResponse> list(@RequestParam(required = false) String state,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String limit) {
        ReviewActor actor = reader();
        DraftState filter = ReadParams.enumValue(DraftState.class, state);
        DraftKey after = ReadCursor.draftKey(cursor);
        int size = ReadParams.limit(limit);
        Page<DraftSummary, DraftKey> page = reads.drafts(actor, filter, after, size);
        return ReadParams.ok(new DraftPageResponse(page.items().stream().map(DraftSummaryResponse::of).toList(),
                page.next() == null ? null : ReadCursor.draft(page.next())));
    }

    @GetMapping("/{draftId}")
    public ResponseEntity<DraftDetailResponse> detail(@PathVariable String draftId) {
        ReviewActor actor = reader();
        return ReadParams.ok(DraftDetailResponse.of(reads.draft(actor, AdminCatalogDraftController.id(draftId))));
    }

    /** Identity and role before any parameter, so a caller without access never learns which input was bad. */
    private ReviewActor reader() {
        ReviewActor actor = operators.actorFor(TenantContext.requireCurrent());
        actor.requireReader();
        return actor;
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return ReadParams.noStore(AdminProblems.of(e.code()));
    }

    @ExceptionHandler(AdminCatalogDraftController.InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return ReadParams.noStore(AdminProblems.invalidRequest());
    }

    /** Only the simple class name is logged: a message could carry SQL or stored text (OBS-03). */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        LOG.error("draft read failed", kv("event", "draft_read_error"), kv("error_type", e.getClass().getSimpleName()));
        return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));
    }
}
```

`kv` is `net.logstash.logback.argument.StructuredArguments.kv`.

- [ ] **Step 8: Add the proposal reads**

In `AdminAiProposalController`:
- Marker: `@Implements({"FR-06", "NG-05", "OBS-27", "DATA-17", "RGW-API-03", "RGW-API-04", "RGW-API-05", "RGW-API-07"})`.
- Add a field `private final ReviewReadService reads;` and a constructor parameter `ReviewReadService reads` after `OperatorAccess operators`; assign it.
- Add the two handlers after `list`:

```java
    /** The proposal queue: summaries by unitLocator, paged (RGW-API-03). The flag first, then identity (D4). */
    @GetMapping(params = "view")
    public ResponseEntity<ProposalSummaryPageResponse> summaries(@PathVariable String draftId,
            @RequestParam String view, @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String limit) {
        ReviewActor actor = actor();
        actor.requireReader();
        if (!"summary".equals(view)) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        UUID id = AdminCatalogDraftController.id(draftId);
        ProposalStatus filter = ReadParams.enumValue(ProposalStatus.class, status);
        ProposalKey after = ReadCursor.proposalKey(cursor);
        int size = ReadParams.limit(limit);
        Page<ProposalSummary, ProposalKey> page = reads.proposals(actor, id, filter, after, size);
        return ReadParams.ok(new ProposalSummaryPageResponse(id.toString(),
                page.items().stream().map(ProposalSummaryPageResponse.Item::of).toList(),
                page.next() == null ? null : ReadCursor.proposal(page.next())));
    }

    /** One proposal with its cited units, history and model provenance (RGW-API-04); one 404 for any miss (D6). */
    @GetMapping("/{proposalId}")
    public ResponseEntity<ProposalDetailResponse> detail(@PathVariable String draftId,
            @PathVariable String proposalId) {
        ReviewActor actor = actor();
        actor.requireReader();
        ProposalDetail d = reads.proposal(actor, AdminCatalogDraftController.id(draftId),
                AdminCatalogDraftController.id(proposalId));
        List<ProposalDetailResponse.CitedUnit> units = new ArrayList<>();
        for (CitedUnit u : d.citedUnits()) {
            units.add(new ProposalDetailResponse.CitedUnit(u.locator(), u.kind(),
                    u.bodyJson() == null ? null : tree(u.bodyJson())));
        }
        return ReadParams.ok(new ProposalDetailResponse(d.proposalId().toString(), d.draftId().toString(),
                d.unitLocator(), d.status().name(), tree(d.bodyJson()), findings(d.findingsJson()), units,
                DecisionResponse.list(d.history()), d.modelId(), d.promptVersion(), d.stagedAt().toString()));
    }
```

- Wrap the three exception handlers' results in `ReadParams.noStore(...)` (D10): `return ReadParams.noStore(AdminProblems.of(e.code()));`, `return ReadParams.noStore(AdminProblems.invalidRequest());` and `return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));`. Nothing else in those handlers changes.

`CitedUnit` here is `io.github.mjh5153.comply.review.application.read.CitedUnit`.

- [ ] **Step 9: Wire the service**

In `ReviewConfiguration`, change the marker to `@Implements({"FR-07", "SCAN-23", "RGW-API-01", "RGW-API-03"})` and add:

```java
    @Bean
    ReviewReadService reviewReadService(JdbcReviewReadRepository repository) {
        return new ReviewReadService(repository);
    }
```

- [ ] **Step 10: Document the routes**

In `openapi/admin-catalog.yaml`:

1. First line becomes `# implements: TEST-17, SCAN-07, FR-13, FR-06, NG-05, RGW-API-01, RGW-API-02, RGW-API-03, RGW-API-04, RGW-API-07`.
2. Directly under `paths:`, before `/v1/admin/catalog-drafts/{draftId}/validate:`, add:

```yaml
  /v1/admin/catalog-drafts:
    get:
      operationId: listDrafts
      parameters:
        - name: state
          in: query
          required: false
          schema: {enum: [DRAFT_PARSED, DRAFT_AI_PROPOSED, VALIDATED, HUMAN_APPROVED, PUBLISHED, SUPERSEDED, WITHDRAWN, REJECTED]}
        - {$ref: '#/components/parameters/cursor'}
        - {$ref: '#/components/parameters/limit'}
      responses:
        "200": {description: Drafts, newest first, content: {application/json: {schema: {$ref: '#/components/schemas/DraftPage'}}}}
        "400": {$ref: '#/components/responses/Problem'}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "503": {$ref: '#/components/responses/Problem'}
  /v1/admin/catalog-drafts/{draftId}:
    get:
      operationId: getDraft
      parameters: [{$ref: '#/components/parameters/draftId'}]
      responses:
        "200": {description: Draft with its decisions, content: {application/json: {schema: {$ref: '#/components/schemas/DraftDetail'}}}}
        "400": {$ref: '#/components/responses/Problem'}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "404": {$ref: '#/components/responses/Problem'}
        "503": {$ref: '#/components/responses/Problem'}
```

3. Replace the `listAiProposals` operation's `parameters` and `"200"` lines with:

```yaml
      parameters:
        - {$ref: '#/components/parameters/draftId'}
        - {name: view, in: query, required: false, schema: {const: summary}}
        - {name: status, in: query, required: false, schema: {enum: [AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED]}}
        - {$ref: '#/components/parameters/cursor'}
        - {$ref: '#/components/parameters/limit'}
      responses:
        "200":
          description: Without view, every proposal with its document; with view=summary, a page of summaries
          content:
            application/json:
              schema:
                oneOf: [{$ref: '#/components/schemas/ProposalListResponse'}, {$ref: '#/components/schemas/ProposalSummaryPage'}]
```

(The `"400"`..`"503"` lines of that operation stay.)

4. After the `rejectAiProposal` path, before `components:`, add:

```yaml
  /v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}:
    get:
      operationId: getAiProposal
      parameters: [{$ref: '#/components/parameters/draftId'}, {$ref: '#/components/parameters/proposalId'}]
      responses:
        "200": {description: Proposal with evidence and provenance, content: {application/json: {schema: {$ref: '#/components/schemas/ProposalDetail'}}}}
        "400": {$ref: '#/components/responses/Problem'}
        "401": {$ref: '#/components/responses/Problem'}
        "403": {$ref: '#/components/responses/Problem'}
        "404": {$ref: '#/components/responses/Problem'}
        "503": {$ref: '#/components/responses/Problem'}
```

5. Under `components.parameters`, after `proposalId`, add:

```yaml
    cursor: {name: cursor, in: query, required: false, schema: {type: string, minLength: 1, maxLength: 4096, pattern: '^[A-Za-z0-9_-]+$'}}
    limit: {name: limit, in: query, required: false, schema: {type: integer, minimum: 1, maximum: 100, default: 25}}
```

6. In `ProposalListResponse`, replace the inline `findings.items` object with `items: {$ref: '#/components/schemas/ProposalFinding'}` and add the component (same shape, moved):

```yaml
    ProposalFinding:
      type: object
      additionalProperties: false
      required: [code, locator]
      properties:
        code: {enum: [NOT_ENTAILED, MISSING_CONDITION, LOGIC_ERROR, OVERGENERALIZED, CONFLICT, CITATION_WRONG, SOURCE_STALE]}
        locator: {type: string}
```

7. After `ProposalDecisionResponse`, add:

```yaml
    ProposalCounts:
      type: object
      additionalProperties: false
      required: [aiProposed, verifierFailed, accepted, rejected]
      properties:
        aiProposed: {type: integer, minimum: 0}
        verifierFailed: {type: integer, minimum: 0}
        accepted: {type: integer, minimum: 0}
        rejected: {type: integer, minimum: 0}
    DraftSummary:
      type: object
      additionalProperties: false
      required: [draftId, state, version, createdAt, sourceId, requestKey, parserId, unitCount, sourcePublished,
                 editionNote, proposalCounts]
      properties:
        draftId: {type: string, format: uuid}
        state: {enum: [DRAFT_PARSED, DRAFT_AI_PROPOSED, VALIDATED, HUMAN_APPROVED, PUBLISHED, SUPERSEDED, WITHDRAWN, REJECTED]}
        version: {type: integer, minimum: 0}
        createdAt: {type: string, format: date-time}
        sourceId: {type: string}
        requestKey: {type: string}
        parserId: {type: string}
        unitCount: {type: integer, minimum: 0}
        sourcePublished: {type: [string, "null"], format: date-time}
        editionNote: {type: [string, "null"]}
        proposalCounts: {$ref: '#/components/schemas/ProposalCounts'}
    DraftPage:
      type: object
      additionalProperties: false
      required: [items, nextCursor]
      properties:
        items: {type: array, maxItems: 100, items: {$ref: '#/components/schemas/DraftSummary'}}
        nextCursor: {type: [string, "null"], maxLength: 4096}
    Decision:
      type: object
      additionalProperties: false
      required: [action, outcome, role, subjectRef, reason, findings, decidedAt]
      properties:
        action: {type: string}
        outcome: {enum: [SUCCEEDED, FAILED]}
        role: {type: [string, "null"]}
        subjectRef: {type: string}
        reason: {type: [string, "null"]}
        findings: {type: array, items: {type: string}}
        decidedAt: {type: string, format: date-time}
    DraftDetail:
      type: object
      additionalProperties: false
      required: [draft, latestValidation, history]
      properties:
        draft: {$ref: '#/components/schemas/DraftSummary'}
        latestValidation: {oneOf: [{type: "null"}, {$ref: '#/components/schemas/Decision'}]}
        history: {type: array, items: {$ref: '#/components/schemas/Decision'}}
    ProposalSummary:
      type: object
      additionalProperties: false
      required: [proposalId, unitLocator, status, confidence, findingCount, stagedAt]
      properties:
        proposalId: {type: string, format: uuid}
        unitLocator: {type: string, minLength: 1, maxLength: 512}
        status: {enum: [AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED]}
        confidence:
          type: object
          additionalProperties: false
          required: [predicate, citation]
          properties:
            predicate: {enum: [null, LOW, MEDIUM, HIGH]}
            citation: {enum: [null, LOW, MEDIUM, HIGH]}
        findingCount: {type: integer, minimum: 0}
        stagedAt: {type: string, format: date-time}
    ProposalSummaryPage:
      type: object
      additionalProperties: false
      required: [draftId, items, nextCursor]
      properties:
        draftId: {type: string, format: uuid}
        items: {type: array, maxItems: 100, items: {$ref: '#/components/schemas/ProposalSummary'}}
        nextCursor: {type: [string, "null"], maxLength: 4096}
    CitedUnit:
      type: object
      additionalProperties: false
      required: [locator, kind, body]
      properties:
        locator: {type: string}
        kind: {type: [string, "null"]}
        body: {type: [object, "null"]}
    ProposalDetail:
      type: object
      additionalProperties: false
      required: [proposalId, draftId, unitLocator, status, proposal, findings, citedUnits, history, modelId,
                 promptVersion, stagedAt]
      properties:
        proposalId: {type: string, format: uuid}
        draftId: {type: string, format: uuid}
        unitLocator: {type: string, minLength: 1, maxLength: 512}
        status: {enum: [AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED]}
        proposal: {type: object}
        findings: {type: array, items: {$ref: '#/components/schemas/ProposalFinding'}}
        citedUnits: {type: array, maxItems: 11, items: {$ref: '#/components/schemas/CitedUnit'}}
        history: {type: array, items: {$ref: '#/components/schemas/Decision'}}
        modelId: {type: [string, "null"]}
        promptVersion: {type: [string, "null"]}
        stagedAt: {type: string, format: date-time}
```

- [ ] **Step 11: Run the tests to verify they pass**

Run the cursor unit test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am test -Dtest=ReadCursorTest -Dsurefire.failIfNoSpecifiedTests=false`. Expected: PASS.
Then run the Step 4 command, adding `AdminAiProposalApiIT` to `-Dit.test`. Expected: PASS for all four classes.

- [ ] **Step 12: Run the full build**

Run the normal build. Expected: BUILD SUCCESS, including `ArchitectureTest` and `TraceabilityIT`.

- [ ] **Step 13: Commit**

```bash
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/AdminDraftReadController.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/ReadCursor.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/ReadParams.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/web/AdminAiProposalController.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/DraftSummaryResponse.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/DraftPageResponse.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/DecisionResponse.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/DraftDetailResponse.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/ProposalSummaryPageResponse.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/ProposalDetailResponse.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/ReviewConfiguration.java
git add platform/comply-api/src/main/resources/openapi/admin-catalog.yaml
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminCatalogContractIT.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminReadApiIT.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminReadFlagOffIT.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/web/ReadCursorTest.java
git commit -m "Serve the workbench draft and proposal reads"
```

---

### Task 5: Exact-origin CORS

**Files:**
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/WebOriginsConfiguration.java`
- Modify: `platform/comply-api/src/main/resources/application.yaml` (the `comply:` block, line 47)
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/config/WebOriginsConfigurationTest.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/WebOriginsApiIT.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/WebOriginsDefaultIT.java`

**Interfaces:**
- Consumes: Task 4's `GET /v1/admin/catalog-drafts` and `ReadCursor.draft(DraftKey)`; `RuntimeConfiguration.REQUEST_LOGGING_ORDER` (+10), `BODY_GUARD_ORDER` (+20), `AUTHENTICATION_ORDER` (+30).
- Produces: `WebOriginsConfiguration.CORS_ORDER` and `static List<String> parse(String)`; setting `comply.web.origins`.

- [ ] **Step 1: Write the failing unit test**

`runtime/api/config/WebOriginsConfigurationTest.java`:

```java
@Implements({"RGW-API-08"})
class WebOriginsConfigurationTest {
    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_onlyExactHttpsOriginsOrLocalhostAreAccepted() {
        assertThat(WebOriginsConfiguration.parse("")).isEmpty();
        assertThat(WebOriginsConfiguration.parse("  ")).isEmpty();
        assertThat(WebOriginsConfiguration.parse(null)).isEmpty();
        assertThat(WebOriginsConfiguration.parse(" https://workbench.example.test , http://localhost:4200,https://a.example.test:8443"))
                .containsExactly("https://workbench.example.test", "http://localhost:4200", "https://a.example.test:8443");
        for (String bad : List.of("*", "https://*.example.test", "http://workbench.example.test",
                "https://workbench.example.test/", "https://Workbench.example.test", "https://evil.example.test x",
                "https://-x.example.test", "null", "http://localhost.evil.example.test")) {
            assertThatThrownBy(() -> WebOriginsConfiguration.parse("https://ok.example.test," + bad)).as(bad)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("entry 2")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("evil", "Workbench", "*"));
        }
        assertThat(WebOriginsConfiguration.CORS_ORDER)
                .isGreaterThan(RuntimeConfiguration.REQUEST_LOGGING_ORDER)
                .isLessThan(RuntimeConfiguration.BODY_GUARD_ORDER)
                .isLessThan(RuntimeConfiguration.AUTHENTICATION_ORDER);
    }
}
```

- [ ] **Step 2: Write the failing ITs**

`runtime/api/WebOriginsApiIT.java`:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "comply.web.origins=https://workbench.example.test")
@ActiveProfiles("test")
@Implements({"RGW-API-08"})
class WebOriginsApiIT {
    static final String ALLOWED = "https://workbench.example.test";
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "reviewer-1",
            "CATALOG_REVIEWER");
    static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @LocalServerPort
    int port;

    HttpResponse<String> send(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_theConfiguredOriginGetsPreflightAndResponseHeadersWithoutCredentials() throws Exception {
        HttpResponse<String> preflight = send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", ALLOWED,
                "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "authorization,content-type");
        assertThat(preflight.statusCode()).as("a preflight never reaches authentication").isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Headers").orElseThrow().toLowerCase(Locale.ROOT))
                .contains("authorization").contains("content-type");
        assertThat(preflight.headers().firstValue("Access-Control-Max-Age")).contains("600");
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

        HttpResponse<String> actual = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", ALLOWED,
                "Authorization", "Bearer " + REVIEWER);
        assertThat(actual.statusCode()).isEqualTo(200);
        assertThat(actual.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED);
        assertThat(actual.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_otherOriginsMethodsAndHeadersAreRefused() throws Exception {
        HttpResponse<String> evil = send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", "https://evil.example.test",
                "Access-Control-Request-Method", "GET");
        assertThat(evil.statusCode()).isEqualTo(403);
        assertThat(evil.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();

        HttpResponse<String> evilGet = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin",
                "https://evil.example.test", "Authorization", "Bearer " + REVIEWER);
        assertThat(evilGet.statusCode()).isEqualTo(403);
        assertThat(evilGet.body()).isEqualTo("Invalid CORS request");

        assertThat(send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", ALLOWED,
                "Access-Control-Request-Method", "DELETE").statusCode()).isEqualTo(403);
        assertThat(send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", ALLOWED,
                "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "x-other").statusCode())
                .isEqualTo(403);
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_requestsWithoutAnOriginAreUnaffected() throws Exception {
        HttpResponse<String> plain = send("GET", "/v1/admin/catalog-drafts?limit=1", "Authorization",
                "Bearer " + REVIEWER);
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        assertThat(send("GET", "/v1/admin/catalog-drafts?limit=1").statusCode()).isEqualTo(401);
    }
}
```

`runtime/api/WebOriginsDefaultIT.java`:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"RGW-API-08"})
class WebOriginsDefaultIT {
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "reviewer-1",
            "CATALOG_REVIEWER");
    static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @LocalServerPort
    int port;

    HttpResponse<String> send(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_withNoConfiguredOriginEveryCrossOriginRequestIsRefused() throws Exception {
        for (String origin : List.of("https://workbench.example.test", "http://localhost:4200")) {
            assertThat(send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", origin,
                    "Access-Control-Request-Method", "GET").statusCode()).as(origin).isEqualTo(403);
            assertThat(send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", origin,
                    "Authorization", "Bearer " + REVIEWER).statusCode()).as(origin).isEqualTo(403);
        }
        HttpResponse<String> plain = send("GET", "/v1/admin/catalog-drafts?limit=1", "Authorization",
                "Bearer " + REVIEWER);
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }
}
```

- [ ] **Step 3: Run them to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am test -Dtest=WebOriginsConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL to compile (`WebOriginsConfiguration` does not exist).

- [ ] **Step 4: Write the configuration**

`runtime/api/config/WebOriginsConfiguration.java`:

```java
/**
 * Exact-origin CORS for /v1 (RGW-API-08, D7). Always registered: with no configured origin every cross-origin request
 * is refused with Spring's plain 403. Runs before the body guard and authentication, so a preflight never needs a token.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"RGW-API-08"})
public class WebOriginsConfiguration {
    public static final int CORS_ORDER = Ordered.HIGHEST_PRECEDENCE + 15;
    private static final Pattern ORIGIN = Pattern.compile(
            "^https://[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*(:[0-9]{1,5})?$"
                    + "|^http://localhost(:[0-9]{1,5})?$");

    @Bean
    FilterRegistrationBean<CorsFilter> corsFilter(@Value("${comply.web.origins:}") String origins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(parse(origins));
        config.setAllowedMethods(List.of("GET", "POST"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setAllowCredentials(false);
        config.setMaxAge(600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/v1/**", config);
        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.addUrlPatterns("/v1/*");
        registration.setOrder(CORS_ORDER);
        return registration;
    }

    /** Comma-separated exact origins; a bad entry stops startup and is named by position only, never by value. */
    static List<String> parse(String origins) {
        if (origins == null || origins.isBlank()) {
            return List.of();
        }
        List<String> parsed = new ArrayList<>();
        String[] entries = origins.split(",", -1);
        for (int i = 0; i < entries.length; i++) {
            String origin = entries[i].strip();
            if (!ORIGIN.matcher(origin).matches()) {
                throw new IllegalStateException("comply.web.origins entry " + (i + 1)
                        + " is not an exact https origin or http://localhost");
            }
            parsed.add(origin);
        }
        return List.copyOf(parsed);
    }
}
```

`CorsFilter` is `org.springframework.web.filter.CorsFilter`; `CorsConfiguration` and `UrlBasedCorsConfigurationSource` are from `org.springframework.web.cors`.

- [ ] **Step 5: Add the setting**

In `application.yaml`, inside the `comply:` block after the `identity:` entry:

```yaml
  # Exact browser origins allowed to call /v1 (RGW-API-08), comma-separated. Empty refuses every cross-origin request.
  web:
    origins: ${COMPLY_WEB_ORIGINS:}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run the Step 3 command. Expected: PASS.
Then: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='WebOriginsApiIT,WebOriginsDefaultIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: PASS (4 tests).

- [ ] **Step 7: Run the full build**

Run the normal build. Expected: BUILD SUCCESS. No existing IT sends an `Origin` header; if one does and now gets 403, stop and report it.

- [ ] **Step 8: Commit**

```bash
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/WebOriginsConfiguration.java
git add platform/comply-api/src/main/resources/application.yaml
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/config/WebOriginsConfigurationTest.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/WebOriginsApiIT.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/WebOriginsDefaultIT.java
git commit -m "Allow cross-origin calls only from configured workbench origins"
```

---

### Task 6: Evidence and the gate build

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (section A.24 and the `DEC-RGW-ORDER` row)
- Modify: `platform/README.md`
- Create: `docs/superpowers/evidence/RGW-1-gate.md`

**Interfaces:**
- Consumes: the commits of Tasks 1–5 and the final-review fix commit, if there is one; each task report's list of changed existing assertions; Task 3's EXPLAIN output.
- Produces: the evidence record for PROC-08.

- [ ] **Step 1: Mark the RGW-1 rows implemented**

In section A.24, change the status of `RGW-API-01` through `RGW-API-08` and `DEC-RGW-ORDER` from `PLANNED` to `IMPLEMENTED`. Nothing else changes.

In `platform/README.md`, replace the Rule Governance Workbench row from Task 1 with two rows:

```markdown
| Rule Governance Workbench read API: draft list and detail, proposal queue and detail, exact-origin CORS | Implemented | phase:RGW-1 | RGW-1-gate.md |
| Rule Governance Workbench: operator web app, review and publication journey | Planned | phase:RGW-2, phase:RGW-3, phase:RGW-4, phase:RGW-5 | - |
```

- [ ] **Step 2: Security pass**

Spec §8 asks for a security check before each gate. Check each item against the code and record the result (pass, or the finding) in the evidence:
- Every new route calls `OperatorAccess.actorFor` and `requireReader` before reading any parameter (both controllers).
- Proposal reads check the AI flag before identity.
- No response carries a prompt, model output, storage URL or token (`ProposalDetailResponse` fields; `AdminReadApiIT` field list).
- No log line carries a message, body, locator or subject (`grep -n 'LOG\.' ` on the two controllers).
- Every SQL value is a bound parameter; the only concatenated SQL fragments are the fixed strings in `draftPageSql`, `proposalPageSql` and `DECISION_COLUMNS`.
- The cursor is decoded, length-capped and parsed strictly; a bad cursor is 400.
- CORS: no wildcard, no credentials, refused by default.

- [ ] **Step 3: Run the gate build**

Check that no other Maven build is running, then run:
`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-1 -Dcomply.gate=true`
Expected: BUILD SUCCESS. Every row due at RGW-1 (P0..P5a and the RGW-1 rows) is IMPLEMENTED and verified; P5b and RGW-2..RGW-5 rows are pending. Record the commit, the finish time, the total time, and the summed test counts (unit and integration, across all modules).

- [ ] **Step 4: Write the evidence**

`docs/superpowers/evidence/RGW-1-gate.md`, with the same sections as `docs/superpowers/evidence/P5a-service-identity.md`:
1. **Commits:** a table of task, commit and subject.
2. **What is now verified locally:** a table of requirement, route or component and proof, naming each new test (`Class#method`) for RGW-API-01..08 and DEC-RGW-ORDER.
3. **Gaps closed:** operators can list drafts and proposals and read a proposal's evidence without an ID or database access; the API can serve a browser app from an exact origin.
4. **Gate B decisions applied:** D1–D11, with the human's approval words.
5. **PROC-04: changed assertions:** one row per change, with the test, the line, before, after and why. Expected rows: `AdminCatalogContractIT:114` (D2) and, if V13 was added, `SchemaIT:84`, `MigrationRollbackIT:33`, `ApiInfoIT:54` and `ApiRuntimeIT:119` (D3). Any other changed assertion found in the task reports is listed too. Test-helper refactors (`ReviewSeeds.seed`, `AgentSeeds.stagedProposal`) are listed separately as "no assertion changed".
6. **Query plans:** both EXPLAIN outputs from Task 3 and whether V13 was added.
7. **Security pass:** the Step 2 results.
8. **Gate build:** the command, commit, result, finish time, total time and test counts.
9. **Still open:**
   - `COMPLY_WEB_ORIGINS` is not set in any environment; Terraform for it is RGW-5.
   - Dev has no proposals (AI proposals are off); the read API is exercised against fixtures only until RGW-OPS-01.
   - The web app (RGW-2..RGW-4) and its deployment (RGW-5).
10. **PROC-08:** left as "Pending human approval."

- [ ] **Step 5: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git add platform/README.md
git add docs/superpowers/evidence/RGW-1-gate.md
git commit -m "Record the RGW-1 read API gate evidence"
```

Then stop for PROC-08. Silence is not approval.
