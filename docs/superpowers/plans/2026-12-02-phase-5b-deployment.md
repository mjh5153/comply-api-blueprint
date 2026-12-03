# Phase 5b — Dev Deployment and Deployed Acceptance Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- Build everything the dev deployment needs, and prove it locally:
  - the anonymous sign-in guard;
  - the scheduler-route IT;
  - the Terraform wiring (operator tenant, publisher login, bootstrap job, API invoker setting, outputs);
  - the database bootstrap script;
  - the `ops/p5b/` scripts;
  - the first-deploy runbook.
- Then deploy to dev with the human, step by step (spec §6), and record the §5 checks in the evidence.
- Tasks 1–7 are local only. Task 8 is the deployment. Every apply in Task 8 follows a plan the human has approved.

**Architecture:**
- `comply-adapters`:
  - `IdentityPlatformVerifier` gains the reason `ANONYMOUS`.
  - New `DatabaseBootstrapIT` runs the bootstrap script in a `postgres:16-alpine` Testcontainer.
- `comply-api`: new `SchedulerRouteTenantTokenIT`, and one new case in `TenantSignInIT`.
- Terraform (`infra/terraform`):
  - `cloudrun-job` gains `command` and `args`;
  - `cloudrun-service` gains `invoker_iam_disabled`;
  - `iam` gains the `bootstrap` account;
  - `comply-stack` gains the operator tenant variable, the publisher login and secret, the admin secret, the `comply-db-bootstrap` job (running `db-bootstrap.sh`), and outputs;
  - `env/dev` and `env/prod` pass the new variables through and expose the outputs.

  All of it is checked as text by `InfraPolicyTest`. Only Task 8 plans or applies, and only with the human.
- `ops/p5b/`: standard-library Python 3 scripts that call dev. They are not part of the Maven build or CI.
- Docs: a first-deploy section in `docs/runbooks/operations.md`, a correction in `docs/runbooks/review-publish.md`, the `cloudsql` module header, and the evidence.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, JUnit 5, AssertJ, Testcontainers PostgreSQL 16 (`postgres:16-alpine`), Flyway, Terraform with Google provider 6.50.0 (lock file), POSIX `sh` and `psql` 16, Python 3 standard library.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-02-phase-5b-deployment-design.md`. Gate A was approved on 2026-12-02 (recorded at b39b631). Amendment 1 was approved (recorded at 6721cbf).
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs.
- The Gate B decisions below amend the deployment spec once approved.

**Status:** Gate B approved by the human on 2026-12-02 ("Yes"), on 31e2d7e, including D1, D2 and D3.

## Decisions for Gate B

These came out of reading the code while planning. D1, D2 and D3 change an existing assertion or what the approved spec says, so they need a human answer.

1. **D1: the bootstrap account reads every login secret, so the disposer secret's accessor assertion changes.**
   - The bootstrap job sets each runtime login's password from its secret (spec §4.4). So every login secret gains the `bootstrap` accessor:
     - `comply-db-api-credential`, `comply-db-migrator-credential`, `comply-db-relay-credential`, `comply-db-disposer-credential` and the new `comply-db-publisher-credential`: `["api", "bootstrap"]`;
     - `comply-db-worker-credential`: `["scan", "bootstrap"]`;
     - `comply-db-ingestion-credential`: `["ingestion", "bootstrap"]`;
     - the new `comply-db-admin-credential`: `["bootstrap"]` only.
   - `comply-tenant-ref-key` is not a login secret and is unchanged.
   - `InfraPolicyTest.DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily` pins the disposer secret. Two assertions change; both stay exact:
     - line 135: the accessor list `\["api"\]` becomes `\["api", "bootstrap"\]`;
     - line 154: the secret's reference count `2` becomes `3`.
   - One assertion is added next to them: the third reference is the bootstrap job's `COMPLY_DISPOSER_DB_PASSWORD`. The check that `scan` and `ingestion` never read the disposer secret is unchanged.
   - Both changes are listed in the evidence (PROC-04).
2. **D2 (new, a spec gap): the API turns off Cloud Run's invoker IAM check.**
   - A tenant user's Identity Platform ID token cannot pass Cloud Run's invoker check. Cloud Run accepts only Google-signed OIDC tokens for principals that hold `roles/run.invoker`, and a tenant user is neither. So with the current Terraform, no tenant could reach the deployed API, and AC-16 cannot run.
   - Proposal:
     - `cloudrun-service` gains `variable "invoker_iam_disabled"` (bool, default `false`), passed to the resource.
     - Only `module "api"` sets it to `true`. The worker keeps its IAM check and its internal-only ingress.
     - There is still no `allUsers` or `allAuthenticatedUsers` binding anywhere. The API authenticates every caller itself, as it already does (`BearerAuthenticationFilter`).
     - The comment above `module "api"` in `comply-stack` is rewritten to say this.
     - `InfraPolicyTest` gains a test for it.
   - Consequence for spec §5.1, "Custom audiences accepted": a token with a wrong audience is still refused before the application on the **worker** leg (Cloud Run IAM). On the **API** leg, the application refuses it with 401 and logs the refusal. The evidence records the check that way.
   - Residual risk: an organization policy (`run.managed.requireInvokerIam`) can forbid this setting. The new project has no organization policy that we know of. If the apply is refused, Task 8 stops and asks.
   - Alternative considered: an API Gateway or a load balancer with IAP in front of the API. Rejected for P5b: it adds infrastructure and a second token check that the spec does not describe.
3. **D3: build the anonymous sign-in guard, so the refusal reason list gains `anonymous` and one exact assertion changes.**
   - The tenant sign-in evidence (§7.2) left this guard unbuilt, pending a human decision. Approving D3 is that decision. Without it, Task 1 is dropped and the runbook's "keep anonymous sign-in off" stays the only defence.
   - `IdentityPlatformVerifierTest.SEC04_aVerifierWithoutAProjectRefusesEverything`, lines 148–149, pins every reason code with `containsExactly(...)`.
   - It becomes `containsExactly("missing", "malformed", "signature", "issuer", "audience", "expired", "subject", "tenant", "anonymous", "unconfigured")`. It is still an exact match.
   - Listed in the evidence (PROC-04).
4. **Notes (no decision needed):**
   - **Bootstrap image:** the stack takes a new variable, `bootstrap_image`, set to `postgres:16-alpine` pinned by digest (`docker.io/library/postgres@sha256:<digest>`). The `cloudrun-job` module already refuses an image without a digest. Task 8 reads the digest with `docker buildx imagetools inspect postgres:16-alpine` and the human confirms it. If Cloud Run cannot pull from Docker Hub, the image is copied into the dev registry instead, and the human approves that.
   - **Exact login list (spec §10):** `comply_migrator`, then `comply_api`, `comply_worker`, `comply_ingestion`, `comply_relay`, `comply_disposer` and `comply_publisher`. Each joins the group role named in spec §4.4.
   - **`pre-v1` also grants `CREATE ON DATABASE comply`** to `comply_migrator`. Flyway needs it to create the `comply` schema. The tests do the same (`PostgresTestDatabase`).
   - **The restore-compare tables (spec §5.5):** there is no `finding` table. The checksums cover `scan`, `scan_result` and `catalog_version`. The row counts cover every table in `comply`.
   - **Reading tenant-scoped tables:** `comply.tenant` and the tenant tables force row-level security, even for the table owner. So the `counts` step counts tenant tables once per tenant listed in `COMPLY_BOOTSTRAP_TENANTS`.
   - **Connection budget:** unchanged. The bootstrap job runs by hand, one connection at a time, and only during setup. The publisher pool is already counted (`InfraPolicyTest.connectionBudget`).
   - **Retries:** the bootstrap job inherits `max_retries = 3` from `cloudrun-job`. Every step can be rerun safely.
   - **Requirement IDs:** the bootstrap tests carry `GCP-08` (no credential in infrastructure or output) and `GCP-10` (its own service account), and the tenant-row test carries `DEC-IDP`. No P5b row is tagged on a local test, so the P5a gate build still passes. No new register rows.
   - **The dead-letter replay (spec §5.5):** to force one scan command into the dead-letter topic, the human briefly removes the push identity's `roles/run.invoker` binding on the worker. Pub/Sub then fails 5 deliveries and dead-letters the message. The binding is added back right after. Removing it is a deletion, so it needs its own yes.

## Global Constraints

### Code rules

- **Java 17 language level.** No pattern-matching `switch` and no record patterns; `instanceof` patterns are fine.
- **Requirement IDs in tests.**
  - A test method's name starts with the ID(s) without hyphens (`SEC04_...`) and carries one `@Tag("SEC-04")` per ID.
  - The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An unknown tag is an error (rule 5).
  - An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
  - IDs used here: `SEC-01`, `SEC-04`, `DEC-IDP` (name prefix `DECIDP`), `GCP-08`, `GCP-10`, `DATA-14`, `DEC-DISPOSER-ROLE`. No new register rows. The register, `Phase.ORDER` and the README do not change in Tasks 1–7.
- **Implements markers.** Every new Java class, including test classes, carries `@Implements({...})`. Terraform files carry a first-line `implements:` comment. Add IDs to an existing marker; never remove any. `CodeScanner` does not scan `.sh` or `.py` files, but each new script still starts with an `implements:` comment for readers.
- **Verification kinds.** Never use JUnit assumptions on a tagged test, and never tag a test that the normal build does not run.

### Safety

- **Network.** No test contacts Google, GCP or any host other than `localhost` and the Testcontainers Docker daemon. Only `ops/p5b/` scripts call dev, and only in Task 8.
- **Cloud.** Tasks 1–7: no `terraform init`, `validate`, `plan` or `apply`, no `gcloud`, no GCP authentication. `terraform fmt -check` (local text only) is allowed if `terraform` is installed. Task 8: the deploy is approved (2026-12-02), but every apply follows a plan the human has approved, every deletion needs its own yes, and interactive authentication is run by the human with `! <command>`.
- **Credentials.**
  - Never print, log, write to a file or commit a password, token, API key or secret value. Refer to one by its secret ID, or by path:line, SHA-256 prefix and length.
  - Passwords reach the bootstrap job only as Secret Manager references, and reach `psql` only through `\getenv`. The connection password goes in `PGPASSWORD`, never in argv.
  - Test-user passwords and the web API key live only in the scratchpad config file, mode 0600.
  - Never add the DEC-CRED credential to an allowlist or ignore file. New gitleaks allowlist entries need a human decision.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. `.github/workflows/ci.yml` is not touched.
- **Live sources.** The one ingestion run in Task 8 is a deployment run (decision 8). No test crawls. Sources are never re-downloaded locally.
- **Git.**
  - Per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json` or `.superpowers/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own.
- **Never weaken a test (PROC-04).** The only planned changes to existing assertions are D1 and D3. Any other change to an existing test is reported by the task and listed in the evidence.
- **Code blocks** show the body of each file. Add the obvious imports and the package line that matches the path.

### Build commands

Run from the worktree root; never `cd`. Check `pgrep -fl java | grep plexus-classworlds` first and never run two Maven builds at once.

- Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a`
- Gate (Task 7): the same with `-Dcomply.gate=true`. It uses `P5a` because no P5b row is `IMPLEMENTED` yet.
- Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=IdentityPlatformVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
- Integration test: replace `test -Dtest=` with `verify -Dit.test=`, and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`.
- Python: `python3 -I ops/p5b/<script>.py ...`. A syntax check is `python3 -I -m py_compile ops/p5b/<script>.py`.
- Run the full build once at the end of each task, not after every edit.

### Fixed values

| Name | Value |
|---|---|
| Bootstrap job | `comply-db-bootstrap` |
| Bootstrap service account key / id | `bootstrap` / `comply-bootstrap` |
| Bootstrap steps | `pre-v1`, `post-v1`, `tenants`, `counts` |
| Admin secret | `comply-db-admin-credential` (Cloud SQL user `postgres`) |
| Publisher secret / login / group | `comply-db-publisher-credential` / `comply_publisher` / `publisher` |
| Tenant list env | `COMPLY_BOOTSTRAP_TENANTS`: whitespace-separated `<uuid>` or `<uuid>:<idp-tenant-id>` |
| Output line format (`counts`) | `count\|<tenant or ->\|<table>\|<n>`, `checksum\|<tenant or ->\|<table>\|<md5>`, `latest\|<tenant>\|scan\|<timestamp UTC>` |
| New refusal reason | `anonymous` (enum `ANONYMOUS`, after `TENANT`) |
| Test tenants (Task 8) | `p5b-operator`, `p5b-load-01` … `p5b-load-13`; users at `example.com` |

---

### Task 1: Anonymous sign-in guard

**Files:**
- Modify: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifier.java` (Javadoc lines 24–28, enum line 39, tenant block lines 161–166)
- Modify: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifierTest.java` (lines 148–149, D3; one new method)
- Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/TenantSignInIT.java` (one new method)
- Modify: `docs/runbooks/operations.md:209` (the reason list)

**Interfaces:**
- Produces: `IdentityPlatformVerifier.Reason.ANONYMOUS`, with code `anonymous`. No signature changes.

- [ ] **Step 1: Write the failing unit test.** Add to `IdentityPlatformVerifierTest`:

```java
    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anAnonymousSignInIsRefused() {
        JsonWebToken.Payload anonymous = IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1");
        anonymous.set("firebase", Map.of("tenant", "tenant-a1b2", "sign_in_provider", "anonymous"));

        IdentityPlatformVerifier.Outcome outcome = verifier.check(TOKENS.sign(anonymous));
        assertThat(outcome.isAccepted()).isFalse();
        assertThat(outcome.reason()).isEqualTo(Reason.ANONYMOUS);
        assertThat(verifier.verify(TOKENS.sign(anonymous))).isEmpty();

        // Any other provider, or none, is unchanged.
        Map<String, Map<String, Object>> accepted = new LinkedHashMap<>();
        accepted.put("password", Map.of("tenant", "tenant-a1b2", "sign_in_provider", "password"));
        accepted.put("custom", Map.of("tenant", "tenant-a1b2", "sign_in_provider", "custom"));
        accepted.put("no provider", Map.of("tenant", "tenant-a1b2"));
        accepted.put("provider not a string", Map.of("tenant", "tenant-a1b2", "sign_in_provider", 7));
        for (Map.Entry<String, Map<String, Object>> c : accepted.entrySet()) {
            JsonWebToken.Payload payload = IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1");
            payload.set("firebase", c.getValue());
            IdentityPlatformVerifier.Outcome result = verifier.check(TOKENS.sign(payload));
            assertThat(result.isAccepted()).as(c.getKey()).isTrue();
            assertThat(result.identity().idpTenant()).as(c.getKey()).isEqualTo("tenant-a1b2");
        }
    }
```

If the `Identity` record's accessor is not `idpTenant()`, use its actual name and report it.

- [ ] **Step 2: Apply D3.** In `SEC04_aVerifierWithoutAProjectRefusesEverything`, change lines 148–149 to:

```java
        assertThat(Arrays.stream(Reason.values()).map(Reason::code)).containsExactly("missing", "malformed",
                "signature", "issuer", "audience", "expired", "subject", "tenant", "anonymous", "unconfigured");
```

- [ ] **Step 3: Run the tests and see them fail.**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=IdentityPlatformVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compile failure, `ANONYMOUS` not found.

- [ ] **Step 4: Implement.** In `IdentityPlatformVerifier`:

The enum (line 39):

```java
        MISSING, MALFORMED, SIGNATURE, ISSUER, AUDIENCE, EXPIRED, SUBJECT, TENANT, ANONYMOUS, UNCONFIGURED;
```

The tenant block (replacing lines 161–166):

```java
        Object firebase = claims.get("firebase");
        Map<?, ?> fields = firebase instanceof Map<?, ?> map ? map : Map.of();
        Object tenant = fields.get("tenant");
        if (!(tenant instanceof String idpTenant) || idpTenant.isBlank()) {
            return refused(Reason.TENANT);
        }
        // An anonymous sign-in proves no identity: refuse it even in a mapped tenant (spec 4.1).
        if ("anonymous".equals(fields.get("sign_in_provider"))) {
            return refused(Reason.ANONYMOUS);
        }
        return new Outcome(new Identity(idpTenant, subject, roles(claims.get("roles"))), null);
```

The class Javadoc: after "a non-blank firebase.tenant" add ", and a firebase.sign_in_provider other than anonymous".

- [ ] **Step 5: Run the unit tests and see them pass.** Same command as Step 3. Expected: all tests in `IdentityPlatformVerifierTest` pass.

- [ ] **Step 6: Add the IT case.** Add to `TenantSignInIT`:

```java
    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anAnonymousTokenForAMappedTenantIsUnauthorized() {
        String idp = idpTenant();
        mapped(idp);
        JsonWebToken.Payload anonymous = IdpTestTokens.claims(PROJECT, idp, "anon-" + idp);
        anonymous.set("firebase", Map.of("tenant", idp, "sign_in_provider", "anonymous"));

        ResponseEntity<String> refused = call(HttpMethod.GET, TOKENS.sign(anonymous), null, String.class);
        assertThat(refused.getStatusCode().value()).isEqualTo(401);
        assertThat(refused.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("Bearer");
        // The same tenant with a password sign-in still works.
        assertThat(call(HttpMethod.GET, token(idp), null, String.class).getStatusCode().value()).isEqualTo(200);
    }
```

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=TenantSignInIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: 4 tests, all pass.

- [ ] **Step 7: Update the runbook.** In `docs/runbooks/operations.md` line 209, the reason list becomes: `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `subject`, `tenant`, `anonymous`, `unconfigured` or `unmapped`. In step 2 of the same section, after "Keep anonymous sign-in off for each tenant (`enableAnonymousUser` false, the default).", add: "The API also refuses any token whose `firebase.sign_in_provider` is `anonymous` (reason `anonymous`)."

- [ ] **Step 8: Full build.** Run the normal build. Expected: BUILD SUCCESS.

- [ ] **Step 9: Commit.**

```bash
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifier.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifierTest.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/TenantSignInIT.java
git add docs/runbooks/operations.md
git commit -m "Refuse anonymous Identity Platform sign-ins"
```

---

### Task 2: A tenant token is refused on the scheduler routes

**Files:**
- Create: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/SchedulerRouteTenantTokenIT.java`

**Interfaces:**
- Consumes (existing, unchanged):
  - `TenantSignInIT.SignedTenantTokens`, `TenantSignInIT.TOKENS`, `TenantSignInIT.PROJECT`, `TenantSignInIT.idpTenant()`, `TenantSignInIT.mapped(String)`;
  - `SchedulerAuthIT.SignedSchedulerTokens`, `SchedulerAuthIT.TOKENS`, `SchedulerAuthIT.AUDIENCE`;
  - `DerivedStateCheckIT.publishAndAudit()`; `ScanIntake.send(...)`; `ApiTestDatabase.register(...)`;
  - `IdpTestTokens.claims(project, idpTenant, subject, roles...)`, `OidcTestTokens.SCHEDULER_EMAIL`.

This test needs no production change: `BearerAuthenticationFilter` tries the scheduler token first on these three routes, then the tenant authenticator, and each controller's `access.require(ROLE)` refuses a non-operator tenant with 403 `NOT_OPERATOR`. The test pins that behaviour with the production tenant authenticator.

- [ ] **Step 1: Write the test.**

```java
/** A real Identity Platform tenant token on the three scheduler routes (spec 4.2), with test signing keys. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({TenantSignInIT.SignedTenantTokens.class, SchedulerAuthIT.SignedSchedulerTokens.class})
@Implements({"SEC-01", "SEC-04", "DEC-IDP"})
class SchedulerRouteTenantTokenIT {
    static final Map<String, String> ROUTES = new LinkedHashMap<>();

    static {
        ROUTES.put("/internal/outbox/drain", "OUTBOX_RELAY");
        ROUTES.put("/internal/disposition/run", "DATA_DISPOSER");
        ROUTES.put("/internal/derived-state/check", "DERIVED_STATE_CHECK");
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<String> post(String path, String token) {
        return ScanIntake.send(http, HttpMethod.POST, path, token, null, null);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC01_SEC04_DECIDP_aMappedTenantTokenIsRefusedOnEverySchedulerRouteEvenWithTheRole() {
        String idp = TenantSignInIT.idpTenant();
        TenantSignInIT.mapped(idp);
        for (Map.Entry<String, String> route : ROUTES.entrySet()) {
            String plain = TenantSignInIT.TOKENS.sign(
                    IdpTestTokens.claims(TenantSignInIT.PROJECT, idp, "user-" + idp));
            String withRole = TenantSignInIT.TOKENS.sign(
                    IdpTestTokens.claims(TenantSignInIT.PROJECT, idp, "user-" + idp, route.getValue()));
            for (String token : List.of(plain, withRole)) {
                ResponseEntity<String> response = post(route.getKey(), token);
                assertThat(response.getStatusCode().value()).as(route.getKey()).isEqualTo(403);
                assertThat(response.getBody()).as(route.getKey()).contains("NOT_OPERATOR");
            }
        }
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_theSchedulerTokenIsStillAcceptedBesideTheTenantAuthenticator() {
        DerivedStateCheckIT.publishAndAudit();
        String scheduler = SchedulerAuthIT.TOKENS.token(SchedulerAuthIT.AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);

        ResponseEntity<String> check = post("/internal/derived-state/check", scheduler);
        assertThat(check.getStatusCode().value()).as(check.getBody()).isEqualTo(200);
        for (String path : List.of("/internal/outbox/drain", "/internal/disposition/run")) {
            // Authenticated and authorized; the body depends on the relay and disposer pools (their own ITs).
            assertThat(post(path, scheduler).getStatusCode().value()).as(path).isNotIn(401, 403);
        }
    }
}
```

- [ ] **Step 2: Run it.**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=SchedulerRouteTenantTokenIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: 2 tests pass. This test pins existing behaviour, so it may pass at once. To see it fail, temporarily change the expected status `403` to `200`, run once, see the failure, and put `403` back. If a route answers something other than 403 `NOT_OPERATOR` for the tenant token, stop and report it: that is a finding, not something to loosen.

- [ ] **Step 3: Full build.** Run the normal build. Expected: BUILD SUCCESS.

- [ ] **Step 4: Commit.**

```bash
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/SchedulerRouteTenantTokenIT.java
git commit -m "Prove a tenant token is refused on the scheduler routes"
```

---

### Task 3: Database bootstrap script

**Files:**
- Create: `infra/terraform/modules/comply-stack/db-bootstrap.sh`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java`

**Interfaces:**
- Produces: the script `db-bootstrap.sh <step>`, read by Task 4's `bootstrap_job` with `file("${path.module}/db-bootstrap.sh")`.
  - Env: `COMPLY_DB_HOST` (required), `PGSSLMODE` (default `require`), `PGDATABASE` (default `comply`), `PGPORT` (default `5432`).
  - Secret env, each required only by the steps that use it: `COMPLY_DB_ADMIN_PASSWORD` (`pre-v1`), `COMPLY_MIGRATOR_PASSWORD` (all steps), `COMPLY_API_DB_PASSWORD`, `COMPLY_WORKER_DB_PASSWORD`, `COMPLY_INGESTION_DB_PASSWORD`, `COMPLY_RELAY_DB_PASSWORD`, `COMPLY_DISPOSER_DB_PASSWORD`, `COMPLY_PUBLISHER_DB_PASSWORD` (`post-v1`).
  - `COMPLY_BOOTSTRAP_TENANTS` (`tenants`, `counts`).
  - Exit codes: 0 on success; 2 for an unknown step or an invalid tenant entry; non-zero (psql's 3, or 1) for any SQL failure.

- [ ] **Step 1: Write the failing IT.**

```java
/**
 * Runs infra/terraform/modules/comply-stack/db-bootstrap.sh inside a fresh postgres:16-alpine container, as the
 * comply-db-bootstrap Cloud Run job runs it: logins and passwords from the environment, never printed.
 */
@Implements({"GCP-08", "GCP-10", "DEC-IDP"})
class DatabaseBootstrapIT {
    static final Path SCRIPT = Path.of("../../infra/terraform/modules/comply-stack/db-bootstrap.sh");
    static final String IN_CONTAINER = "/opt/db-bootstrap.sh";
    static final Map<String, String> LOGIN_GROUPS = new LinkedHashMap<>();
    static final Map<String, String> LOGIN_ENV = new LinkedHashMap<>();
    static final Map<String, String> SECRETS = new LinkedHashMap<>();
    static PostgreSQLContainer<?> db;

    static {
        LOGIN_GROUPS.put("comply_api", "api_rw");
        LOGIN_GROUPS.put("comply_worker", "worker_rw");
        LOGIN_GROUPS.put("comply_ingestion", "ingestion_rw");
        LOGIN_GROUPS.put("comply_relay", "outbox_relay");
        LOGIN_GROUPS.put("comply_disposer", "data_disposer");
        LOGIN_GROUPS.put("comply_publisher", "publisher");
        LOGIN_ENV.put("comply_api", "COMPLY_API_DB_PASSWORD");
        LOGIN_ENV.put("comply_worker", "COMPLY_WORKER_DB_PASSWORD");
        LOGIN_ENV.put("comply_ingestion", "COMPLY_INGESTION_DB_PASSWORD");
        LOGIN_ENV.put("comply_relay", "COMPLY_RELAY_DB_PASSWORD");
        LOGIN_ENV.put("comply_disposer", "COMPLY_DISPOSER_DB_PASSWORD");
        LOGIN_ENV.put("comply_publisher", "COMPLY_PUBLISHER_DB_PASSWORD");
    }

    @BeforeAll
    static void start() throws Exception {
        assertThat(SCRIPT).exists();
        SECRETS.put("COMPLY_DB_ADMIN_PASSWORD", secret());
        SECRETS.put("COMPLY_MIGRATOR_PASSWORD", secret());
        for (String env : LOGIN_ENV.values()) {
            SECRETS.put(env, secret());
        }
        db = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                .withDatabaseName("comply").withUsername("postgres")
                .withPassword(SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"))
                .withCopyFileToContainer(MountableFile.forHostPath(SCRIPT), IN_CONTAINER);
        db.start();
    }

    @AfterAll
    static void stop() {
        if (db != null) {
            db.stop();
        }
    }

    /** A password with a quote, a backslash and a colon, so quoting mistakes fail loudly. */
    static String secret() {
        return "p'w\\:" + UUID.randomUUID();
    }

    static Container.ExecResult run(String step, Map<String, String> extra) throws Exception {
        List<String> command = new ArrayList<>(List.of("env", "COMPLY_DB_HOST=localhost", "PGSSLMODE=disable"));
        SECRETS.forEach((k, v) -> command.add(k + "=" + v));
        extra.forEach((k, v) -> command.add(k + "=" + v));
        command.addAll(List.of("/bin/sh", IN_CONTAINER, step));
        Container.ExecResult result = db.execInContainer(command.toArray(String[]::new));
        String output = result.getStdout() + result.getStderr();
        for (String value : SECRETS.values()) {
            assertThat(output).as("%s output never holds a password", step).doesNotContain(value);
        }
        return result;
    }

    static void migrate() {
        Flyway.configure().dataSource(db.getJdbcUrl(), "comply_migrator", SECRETS.get("COMPLY_MIGRATOR_PASSWORD"))
                .schemas("comply").locations("classpath:db/migration").load().migrate();
    }

    static JdbcClient as(String login, String password) {
        return JdbcClient.create(new DriverManagerDataSource(db.getJdbcUrl(), login, password));
    }

    static synchronized void bootstrapped() throws Exception {
        if (as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"))
                .sql("select count(*) from pg_roles where rolname = 'comply_api'").query(Integer.class).single() == 0) {
            assertThat(run("pre-v1", Map.of()).getExitCode()).isZero();
            migrate();
            assertThat(run("post-v1", Map.of()).getExitCode()).isZero();
        }
    }

    @Test
    @Tag("GCP-08")
    @Tag("GCP-10")
    void GCP08_GCP10_theBootstrapCreatesEachLoginWithItsGroupAndSecretPasswordAndNeverPrintsOne() throws Exception {
        assertThat(run("post-v1", Map.of()).getExitCode()).as("post-v1 before V1 fails").isNotZero();
        bootstrapped();

        for (Map.Entry<String, String> login : LOGIN_GROUPS.entrySet()) {
            JdbcClient client = as(login.getKey(), SECRETS.get(LOGIN_ENV.get(login.getKey())));
            assertThat(client.sql("select pg_has_role(current_user, :g, 'MEMBER')").param("g", login.getValue())
                    .query(Boolean.class).single()).as(login.getKey()).isTrue();
        }
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        assertThat(admin.sql("select rolcreaterole and rolcanlogin from pg_roles where rolname = 'comply_migrator'")
                .query(Boolean.class).single()).isTrue();
        assertThat(admin.sql("select rolsuper or rolbypassrls from pg_roles where rolname like 'comply\\_%'")
                .query(Boolean.class).list()).containsOnly(false);

        // A rerun changes nothing; a new secret value rotates the password.
        assertThat(run("pre-v1", Map.of()).getExitCode()).isZero();
        assertThat(run("post-v1", Map.of()).getExitCode()).isZero();
        String rotated = secret();
        SECRETS.put("COMPLY_API_DB_PASSWORD", rotated);
        assertThat(run("post-v1", Map.of()).getExitCode()).isZero();
        assertThat(as("comply_api", rotated).sql("select 1").query(Integer.class).single()).isEqualTo(1);

        assertThat(run("drop-everything", Map.of()).getExitCode()).isEqualTo(2);
        assertThat(run("", Map.of()).getExitCode()).isEqualTo(2);
    }

    @Test
    @Tag("DEC-IDP")
    void DECIDP_theBootstrapAddsActiveTenantsAndMappingsOnceAndRefusesConflicts() throws Exception {
        bootstrapped();
        String a = UUID.randomUUID().toString();
        String b = UUID.randomUUID().toString();
        String idp = "tenant-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, String> tenants = Map.of("COMPLY_BOOTSTRAP_TENANTS", a + "\n " + b + ":" + idp);

        assertThat(run("tenants", tenants).getExitCode()).isZero();
        assertThat(run("tenants", tenants).getExitCode()).as("rerun").isZero();
        JdbcClient migrator = as("comply_migrator", SECRETS.get("COMPLY_MIGRATOR_PASSWORD"));
        DataSource ds = new DriverManagerDataSource(db.getJdbcUrl(), "comply_migrator",
                SECRETS.get("COMPLY_MIGRATOR_PASSWORD"));
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        for (String tenant : List.of(a, b)) {
            // comply.tenant forces row-level security, so the read sets the tenant first, in one transaction.
            String status = tx.execute(t -> {
                JdbcClient jdbc = JdbcClient.create(ds);
                jdbc.sql("select set_config('app.tenant_id', :t, true)").param("t", tenant).query().singleRow();
                return jdbc.sql("select status from comply.tenant where tenant_id = cast(:t as uuid)")
                        .param("t", tenant).query(String.class).single();
            });
            assertThat(status).as(tenant).isEqualTo("ACTIVE");
        }
        assertThat(migrator.sql("select comply_tenant_id::text from comply.idp_tenant where idp_tenant_id = :i")
                .param("i", idp).query(String.class).list()).containsExactly(b);

        // The same IdP tenant for another Comply tenant, and malformed entries, fail without writing.
        String c = UUID.randomUUID().toString();
        assertThat(run("tenants", Map.of("COMPLY_BOOTSTRAP_TENANTS", c + ":" + idp)).getExitCode()).isNotZero();
        for (String bad : List.of("not-a-uuid", a + ":", a + ":bad id", a.toUpperCase(Locale.ROOT), "")) {
            assertThat(run("tenants", Map.of("COMPLY_BOOTSTRAP_TENANTS", c + " " + bad)).getExitCode())
                    .as("[%s]", bad).isEqualTo(2);
        }
        assertThat(migrator.sql("select count(*) from comply.idp_tenant where comply_tenant_id = cast(:c as uuid)")
                .param("c", c).query(Integer.class).single()).isZero();

        Container.ExecResult counts = run("counts", tenants);
        assertThat(counts.getExitCode()).isZero();
        assertThat(counts.getStdout()).contains("count|-|catalog_version|0", "count|" + a + "|scan|0",
                "count|" + b + "|tenant|1", "checksum|" + a + "|scan|", "checksum|-|catalog_version|",
                "latest|" + a + "|scan|");
        assertThat(counts.getStdout().lines().filter(l -> !l.isBlank()))
                .allMatch(l -> l.matches("(count|checksum|latest)\\|[^|]+\\|[a-z_]+\\|.*"));
    }
}
```

`DataSourceTransactionManager` binds the connection to the thread, so both statements in the tenant read share it. If `comply-adapters` already has a helper for "run as tenant" in its test sources (search `set_config('app.tenant_id'`), use it instead and report which.

- [ ] **Step 2: Run it and see it fail.**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=DatabaseBootstrapIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: FAIL, the script does not exist.

- [ ] **Step 3: Write the script.**

```sh
#!/bin/sh
# implements: GCP-08, GCP-10, DEC-IDP
# comply-db-bootstrap: database logins and tenant rows, run inside the VPC as the Cloud Run job comply-db-bootstrap
# (spec 2026-12-02-phase-5b-deployment-design.md, 4.4). One step per execution:
#   pre-v1   as postgres:        comply_migrator LOGIN CREATEROLE, its password, CREATE on the database
#   post-v1  as comply_migrator: the six runtime logins, their passwords and group roles (after Flyway V1)
#   tenants  as comply_migrator: ACTIVE comply.tenant rows and comply.idp_tenant mappings from COMPLY_BOOTSTRAP_TENANTS
#   counts   as comply_migrator, read-only: row counts, checksums and latest scan time (DATA-43 restore drill)
# Passwords come only from Secret Manager env references. psql reads them with \getenv, so they never appear in
# this script, its arguments or its output. Every step can be rerun.
set -eu

step="${1:-}"
: "${COMPLY_DB_HOST:?COMPLY_DB_HOST is not set}"
export PGHOST="$COMPLY_DB_HOST"
export PGPORT="${PGPORT:-5432}"
export PGDATABASE="${PGDATABASE:-comply}"
export PGSSLMODE="${PGSSLMODE:-require}"
export PGCONNECT_TIMEOUT=10

UUID_RE='[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'

require() {
  for name in "$@"; do
    eval "value=\${$name:-}"
    if [ -z "$value" ]; then
      echo "db-bootstrap: $name is not set" >&2
      exit 1
    fi
  done
}

# sql_as <login> <password env name> [psql -v args...]; the SQL is read from stdin.
sql_as() {
  login="$1"
  password_env="$2"
  shift 2
  eval "PGPASSWORD=\${$password_env}"
  export PGPASSWORD
  PGUSER="$login" psql -q -X -A -t -v ON_ERROR_STOP=1 -v VERBOSITY=terse -v SHOW_CONTEXT=never "$@"
  unset PGPASSWORD
}

tenant_entries() {
  entries="${COMPLY_BOOTSTRAP_TENANTS:-}"
  if [ -z "$(printf '%s' "$entries" | tr -d ' \t\n')" ]; then
    echo "db-bootstrap: COMPLY_BOOTSTRAP_TENANTS is empty" >&2
    exit 2
  fi
  for entry in $entries; do
    if ! printf '%s\n' "$entry" | grep -Eqx "$UUID_RE(:[A-Za-z0-9-]{1,128})?"; then
      echo "db-bootstrap: invalid tenant entry (expected <uuid> or <uuid>:<idp-tenant-id>)" >&2
      exit 2
    fi
  done
  printf '%s\n' $entries
}

case "$step" in
  pre-v1)
    require COMPLY_DB_ADMIN_PASSWORD COMPLY_MIGRATOR_PASSWORD
    sql_as postgres COMPLY_DB_ADMIN_PASSWORD <<'SQL'
SET client_min_messages = warning;
\getenv pw COMPLY_MIGRATOR_PASSWORD
SELECT 'CREATE ROLE comply_migrator LOGIN CREATEROLE'
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'comply_migrator')
\gexec
ALTER ROLE comply_migrator WITH LOGIN CREATEROLE PASSWORD :'pw';
GRANT CREATE ON DATABASE comply TO comply_migrator;
SQL
    ;;
  post-v1)
    require COMPLY_MIGRATOR_PASSWORD COMPLY_API_DB_PASSWORD COMPLY_WORKER_DB_PASSWORD \
      COMPLY_INGESTION_DB_PASSWORD COMPLY_RELAY_DB_PASSWORD COMPLY_DISPOSER_DB_PASSWORD COMPLY_PUBLISHER_DB_PASSWORD
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD <<'SQL'
SET client_min_messages = warning;
SELECT ('group role missing, run Flyway V1 first: ' || g)::int
  FROM unnest(ARRAY['api_rw', 'worker_rw', 'ingestion_rw', 'outbox_relay', 'data_disposer', 'publisher']) AS g
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = g);
SELECT format('CREATE ROLE %I LOGIN', r)
  FROM unnest(ARRAY['comply_api', 'comply_worker', 'comply_ingestion', 'comply_relay', 'comply_disposer',
                    'comply_publisher']) AS r
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r)
\gexec
\getenv pw_api COMPLY_API_DB_PASSWORD
\getenv pw_worker COMPLY_WORKER_DB_PASSWORD
\getenv pw_ingestion COMPLY_INGESTION_DB_PASSWORD
\getenv pw_relay COMPLY_RELAY_DB_PASSWORD
\getenv pw_disposer COMPLY_DISPOSER_DB_PASSWORD
\getenv pw_publisher COMPLY_PUBLISHER_DB_PASSWORD
ALTER ROLE comply_api WITH LOGIN PASSWORD :'pw_api';
ALTER ROLE comply_worker WITH LOGIN PASSWORD :'pw_worker';
ALTER ROLE comply_ingestion WITH LOGIN PASSWORD :'pw_ingestion';
ALTER ROLE comply_relay WITH LOGIN PASSWORD :'pw_relay';
ALTER ROLE comply_disposer WITH LOGIN PASSWORD :'pw_disposer';
ALTER ROLE comply_publisher WITH LOGIN PASSWORD :'pw_publisher';
GRANT api_rw TO comply_api;
GRANT worker_rw TO comply_worker;
GRANT ingestion_rw TO comply_ingestion;
GRANT outbox_relay TO comply_relay;
GRANT data_disposer TO comply_disposer;
GRANT publisher TO comply_publisher;
SQL
    ;;
  tenants)
    require COMPLY_MIGRATOR_PASSWORD
    entries="$(tenant_entries)"
    for entry in $entries; do
      tid="${entry%%:*}"
      idp=""
      case "$entry" in *:*) idp="${entry#*:}" ;; esac
      sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v tid="$tid" -v idp="$idp" <<'SQL'
SET client_min_messages = warning;
BEGIN;
SELECT set_config('app.tenant_id', :'tid', true) \g /dev/null
INSERT INTO comply.tenant (tenant_id, status) VALUES (:'tid'::uuid, 'ACTIVE') ON CONFLICT (tenant_id) DO NOTHING;
SELECT ('tenant is not ACTIVE: ' || :'tid')::int
 WHERE NOT EXISTS (SELECT 1 FROM comply.tenant WHERE tenant_id = :'tid'::uuid AND status = 'ACTIVE');
SELECT :'idp' <> '' AS has_idp \gset
\if :has_idp
INSERT INTO comply.idp_tenant (idp_tenant_id, comply_tenant_id) VALUES (:'idp', :'tid'::uuid) ON CONFLICT DO NOTHING;
SELECT ('mapping conflicts with an existing row for tenant ' || :'tid')::int
 WHERE NOT EXISTS (SELECT 1 FROM comply.idp_tenant WHERE idp_tenant_id = :'idp' AND comply_tenant_id = :'tid'::uuid);
\endif
COMMIT;
SQL
      echo "tenant|$tid|ok"
    done
    ;;
  counts)
    require COMPLY_MIGRATOR_PASSWORD
    entries="$(tenant_entries)"
    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD <<'SQL'
SET default_transaction_read_only = on;
SELECT format('SELECT %L || count(*) FROM comply.%I', 'count|-|' || c.relname || '|', c.relname)
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'comply' AND c.relkind IN ('r', 'p') AND NOT c.relispartition AND NOT c.relrowsecurity
 ORDER BY c.relname
\gexec
SELECT 'checksum|-|catalog_version|' || md5(coalesce(string_agg(t::text, E'\n' ORDER BY t.catalog_version_id), ''))
  FROM comply.catalog_version t;
SQL
    for entry in $entries; do
      tid="${entry%%:*}"
      sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v tid="$tid" <<'SQL'
SET default_transaction_read_only = on;
BEGIN;
SELECT set_config('app.tenant_id', :'tid', true) \g /dev/null
SELECT format('SELECT %L || count(*) FROM comply.%I', 'count|' || :'tid' || '|' || c.relname || '|', c.relname)
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'comply' AND c.relkind IN ('r', 'p') AND NOT c.relispartition AND c.relrowsecurity
 ORDER BY c.relname
\gexec
SELECT 'checksum|' || :'tid' || '|scan|' || md5(coalesce(string_agg(t::text, E'\n' ORDER BY t.scan_id), ''))
  FROM comply.scan t;
SELECT 'checksum|' || :'tid' || '|scan_result|'
       || md5(coalesce(string_agg(t::text, E'\n' ORDER BY t.scan_id), ''))
  FROM comply.scan_result t;
SELECT 'latest|' || :'tid' || '|scan|'
       || coalesce(to_char(max(greatest(t.status_changed_at, t.accepted_at)) AT TIME ZONE 'UTC',
                           'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), '-')
  FROM comply.scan t;
COMMIT;
SQL
    done
    ;;
  *)
    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants or counts)" >&2
    exit 2
    ;;
esac
```

Notes for the implementer:
- `tenant_entries` runs in a command substitution, so its `exit 2` ends only the subshell. Keep `entries="$(tenant_entries)"` as a plain assignment: with `set -e`, a failed command substitution in an assignment ends the script with the same status. Check this with the IT (`isEqualTo(2)`).
- `VERBOSITY=terse` and `SHOW_CONTEXT=never` keep psql from echoing a failing statement. A failing `ALTER ROLE` could still be logged by the server (`log_min_error_statement`). This residual risk is recorded in the runbook.
- If the `comply` schema has no `scan.status_changed_at` or `scan.accepted_at` column of that name, read V9 and use the real names, and report it.
- If any group role name differs from V1's, use V1's and report it.

- [ ] **Step 4: Run the IT and see it pass.** Same command as Step 2. Expected: 2 tests pass.

- [ ] **Step 5: Full build.** Run the normal build. Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit.**

```bash
git add infra/terraform/modules/comply-stack/db-bootstrap.sh
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
git commit -m "Add the database bootstrap script and prove it on PostgreSQL 16"
```

---

### Task 4: Terraform wiring

**Files:**
- Modify: `infra/terraform/modules/cloudrun-job/main.tf` (two variables; `command` and `args` in `containers`)
- Modify: `infra/terraform/modules/cloudrun-service/main.tf` (one variable; one resource argument)
- Modify: `infra/terraform/modules/iam/main.tf` (`bootstrap` in `locals.roles`)
- Modify: `infra/terraform/modules/comply-stack/main.tf` (variables, secrets, API, bootstrap job, outputs, comment, `implements:` line)
- Modify: `infra/terraform/modules/cloudsql/main.tf` (header lines 2–12)
- Modify: `infra/terraform/env/dev/main.tf`, `infra/terraform/env/prod/main.tf` (variables, stack inputs, outputs)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java` (D1; three new methods)

**Interfaces:**
- Consumes: `db-bootstrap.sh` from Task 3 and its env names.
- Produces (used by Task 6's runbook and Task 8):
  - stack variables `operator_tenant_id` (string, default `""`) and `bootstrap_image` (string, no default);
  - stack outputs `api_uri`, `dlq_subscription_id`, `bootstrap_job_name`; env outputs with the same names;
  - Cloud Run job `comply-db-bootstrap`, run as `comply-bootstrap@<project>.iam.gserviceaccount.com`.

- [ ] **Step 1: Write the failing tests.** Apply D1 in `DATA14_DECDISPOSERROLE_theDisposerLoginIsWiredFromSecretManagerAndRunsDaily`:

Line 135:

```java
                .containsPattern("(?m)^\\s*\"comply-db-disposer-credential\"\\s*=\\s*\\[\"api\", \"bootstrap\"\\]\\s*$");
```

Lines 151–154 (the comment, the unchanged `doesNotContainPattern`, and the count):

```java
        // The disposer secret is read by the api and the bootstrap job, and referenced only in their env_from_sm.
        assertThat(block(block(stack, "module \"secrets\""), "accessors = {"))
                .doesNotContainPattern("(?m)^\\s*\"comply-db-disposer-credential\"\\s*=\\s*\\[[^\\]]*\"(scan|ingestion)\"");
        assertThat(stack.split(Pattern.quote("comply-db-disposer-credential"), -1).length - 1).isEqualTo(3);
        assertSetting(block(block(stack, "module \"bootstrap_job\""), "env_from_sm = {"),
                "COMPLY_DISPOSER_DB_PASSWORD", "module.secrets.ids[\"comply-db-disposer-credential\"]");
```

Add three methods:

```java
    @Test
    @Tag("GCP-08")
    @Tag("GCP-10")
    void GCP08_GCP10_theBootstrapJobRunsTheLoginScriptWithSecretReferencesOnly() throws IOException {
        String stack = module("comply-stack");
        String job = block(stack, "module \"bootstrap_job\"");
        String accessors = block(block(stack, "module \"secrets\""), "accessors = {");

        assertSetting(job, "source", "\"../cloudrun-job\"");
        assertSetting(job, "name", "\"comply-db-bootstrap\"");
        assertSetting(job, "image", "var.bootstrap_image");
        assertSetting(job, "service_account_email", "module.iam.emails[\"bootstrap\"]");
        assertSetting(job, "command",
                "[\"/bin/sh\", \"-c\", file(\"${path.module}/db-bootstrap.sh\"), \"db-bootstrap\"]");
        assertSetting(block(job, "env = {"), "COMPLY_DB_HOST", "module.cloudsql.private_ip");
        assertSetting(block(job, "env = {"), "PGSSLMODE", "\"require\"");
        assertThat(block(job, "env = {")).doesNotContain("PASSWORD");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("COMPLY_DB_ADMIN_PASSWORD", "comply-db-admin-credential");
        secrets.put("COMPLY_MIGRATOR_PASSWORD", "comply-db-migrator-credential");
        secrets.put("COMPLY_API_DB_PASSWORD", "comply-db-api-credential");
        secrets.put("COMPLY_WORKER_DB_PASSWORD", "comply-db-worker-credential");
        secrets.put("COMPLY_INGESTION_DB_PASSWORD", "comply-db-ingestion-credential");
        secrets.put("COMPLY_RELAY_DB_PASSWORD", "comply-db-relay-credential");
        secrets.put("COMPLY_DISPOSER_DB_PASSWORD", "comply-db-disposer-credential");
        secrets.put("COMPLY_PUBLISHER_DB_PASSWORD", "comply-db-publisher-credential");
        String fromSm = block(job, "env_from_sm = {");
        for (Map.Entry<String, String> s : secrets.entrySet()) {
            assertSetting(fromSm, s.getKey(), "module.secrets.ids[\"" + s.getValue() + "\"]");
        }
        assertThat(fromSm.lines().filter(l -> l.contains("="))).hasSize(secrets.size());

        // Only the bootstrap account reads the admin secret, and only the bootstrap job references it.
        assertSetting(accessors, "\"comply-db-admin-credential\"", "[\"bootstrap\"]");
        assertThat(stack.split(Pattern.quote("comply-db-admin-credential"), -1).length - 1).isEqualTo(2);
        assertThat(block(stack, "module \"api\"")).doesNotContain("comply-db-admin-credential");
        assertSetting(module("iam"), "bootstrap", "[\"roles/logging.logWriter\"]");

        // The job module passes command and args through, empty by default.
        String jobModule = module("cloudrun-job");
        assertSetting(block(jobModule, "variable \"command\""), "default", "[]");
        assertSetting(block(jobModule, "variable \"args\""), "default", "[]");
        assertSetting(jobModule, "command", "var.command");
        assertSetting(jobModule, "args", "var.args");

        // The script reads passwords from the environment only, and stops on the first error.
        String script = Files.readString(TF.resolve("modules/comply-stack/db-bootstrap.sh"));
        assertThat(script).contains("\\getenv", "ON_ERROR_STOP=1", "VERBOSITY=terse", "set -eu")
                .doesNotContainPattern("(?i)PASSWORD\\s+'")
                .doesNotContainPattern("(?i)PGPASSWORD=[^\\\\$]");
        for (String name : List.of("dev", "prod")) {
            assertSetting(block(env(name), "module \"stack\""), "bootstrap_image", "var.bootstrap_image");
        }
    }

    @Test
    @Tag("SEC-01")
    @Tag("DEC-IDP")
    void SEC01_DECIDP_onlyTheApiLetsTenantTokensPastCloudRunIamAndNothingIsPublic() throws IOException {
        String run = module("cloudrun-service");
        String stack = module("comply-stack");

        assertSetting(block(run, "variable \"invoker_iam_disabled\""), "default", "false");
        assertSetting(block(run, "resource \"google_cloud_run_v2_service\" \"this\""), "invoker_iam_disabled",
                "var.invoker_iam_disabled");
        assertSetting(block(stack, "module \"api\""), "invoker_iam_disabled", "true");
        assertThat(block(stack, "module \"scan_worker\"")).doesNotContain("invoker_iam_disabled");
        assertThat(stack.split("invoker_iam_disabled", -1).length - 1).as("set once, on the api").isEqualTo(1);
        assertThat(allTerraform()).doesNotContain("\"allUsers\"", "\"allAuthenticatedUsers\"");
    }

    @Test
    @Tag("SEC-01")
    void SEC01_theOperatorTenantAndThePublisherLoginAreWiredToTheApi() throws IOException {
        String stack = module("comply-stack");
        String api = block(stack, "module \"api\"");
        String jdbc = "\"jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require\"";

        assertSetting(block(stack, "variable \"operator_tenant_id\""), "default", "\"\"");
        assertSetting(block(api, "env = {"), "COMPLY_OPERATOR_TENANT_ID", "var.operator_tenant_id");
        assertSetting(block(api, "env = {"), "COMPLY_PUBLISHER_DB_URL", jdbc);
        assertSetting(block(api, "env = {"), "COMPLY_PUBLISHER_DB_USER", "\"comply_publisher\"");
        assertSetting(block(api, "env_from_sm = {"), "COMPLY_PUBLISHER_DB_PASSWORD",
                "module.secrets.ids[\"comply-db-publisher-credential\"]");
        assertThat(block(api, "env = {")).doesNotContain("COMPLY_PUBLISHER_DB_PASSWORD");
        assertSetting(block(block(stack, "module \"secrets\""), "accessors = {"),
                "\"comply-db-publisher-credential\"", "[\"api\", \"bootstrap\"]");
        assertThat(block(stack, "module \"scan_worker\"")).doesNotContain("PUBLISHER", "OPERATOR_TENANT");

        assertSetting(block(stack, "output \"api_uri\""), "value", "module.api.uri");
        assertSetting(block(stack, "output \"dlq_subscription_id\""), "value", "module.pubsub.dlq_subscription_id");
        assertSetting(block(stack, "output \"bootstrap_job_name\""), "value", "module.bootstrap_job.name");
        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            assertSetting(block(env, "module \"stack\""), "operator_tenant_id", "var.operator_tenant_id");
            assertSetting(block(env, "variable \"operator_tenant_id\""), "default", "\"\"");
            assertSetting(block(env, "output \"api_uri\""), "value", "module.stack.api_uri");
            assertSetting(block(env, "output \"dlq_subscription_id\""), "value", "module.stack.dlq_subscription_id");
            assertSetting(block(env, "output \"bootstrap_job_name\""), "value", "module.stack.bootstrap_job_name");
        }
    }
```

- [ ] **Step 2: Run them and see them fail.**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the DATA14 test and the three new tests fail; every other test passes.

- [ ] **Step 3: `cloudrun-job`.** Add after `variable "env_from_sm"`:

```hcl
variable "command" {
  type        = list(string)
  default     = []
  description = "Container entrypoint override; empty keeps the image's own"
}

variable "args" {
  type        = list(string)
  default     = []
  description = "Container arguments; empty keeps the image's own"
}
```

In `containers`, replace `image = var.image` with:

```hcl
        image   = var.image
        command = var.command
        args    = var.args
```

Append `GCP-08` to the first-line `implements:` comment.

- [ ] **Step 4: `cloudrun-service`.** Add after `variable "custom_audiences"`:

```hcl
variable "invoker_iam_disabled" {
  type        = bool
  default     = false
  description = "Skip Cloud Run's invoker IAM check; only for a service that authenticates every caller itself"
}
```

The resource's first argument group becomes:

```hcl
  project              = var.project_id
  name                 = var.name
  location             = var.region
  ingress              = var.ingress
  custom_audiences     = var.custom_audiences
  invoker_iam_disabled = var.invoker_iam_disabled
```

- [ ] **Step 5: `iam`.** In `locals.roles`, after `deploy    = ["roles/run.developer"]`:

```hcl
    # Runs the comply-db-bootstrap job by hand; its only other grants are secret accessors (modules/comply-stack).
    bootstrap = ["roles/logging.logWriter"]
```

- [ ] **Step 6: `comply-stack`.**

(a) First line: append `, GCP-08` to the `implements:` list.

(b) Add after `variable "ingestion_image"`:

```hcl
variable "bootstrap_image" {
  type        = string
  description = "postgres:16-alpine pinned by digest, for the comply-db-bootstrap job"
}

variable "operator_tenant_id" {
  type        = string
  default     = ""
  description = "The operator's Comply tenant ID; empty until its row exists (P5b deploy step 8)"
}
```

(c) The `secrets` accessors:

```hcl
  accessors = {
    "comply-db-admin-credential"     = ["bootstrap"]
    "comply-db-api-credential"       = ["api", "bootstrap"]
    "comply-db-migrator-credential"  = ["api", "bootstrap"]
    "comply-db-relay-credential"     = ["api", "bootstrap"]
    "comply-db-disposer-credential"  = ["api", "bootstrap"]
    "comply-db-publisher-credential" = ["api", "bootstrap"]
    "comply-db-worker-credential"    = ["scan", "bootstrap"]
    "comply-db-ingestion-credential" = ["ingestion", "bootstrap"]
    "comply-tenant-ref-key"          = ["api", "scan"]
  }
```

(d) Replace the three comment lines above `module "api"` (lines 157–159) with:

```hcl
# Ingress and invoker IAM (P5b, D2): the API uses INGRESS_TRAFFIC_ALL and turns Cloud Run's invoker check off, because tenant
# users hold Identity Platform ID tokens, which Cloud Run's invoker check cannot accept. The API authenticates every
# caller itself (BearerAuthenticationFilter): tenants by Identity Platform, the scheduler by its OIDC audience and
# email. No role is bound to allUsers or allAuthenticatedUsers. The worker keeps its invoker check.
```

(e) In `module "api"`, after `custom_audiences      = [var.scheduler_audience]`:

```hcl
  invoker_iam_disabled  = true
```

At the end of its `env` block, after `COMPLY_IDP_PROJECT_ID = var.project_id`:

```hcl
    # The operator tenant (P5a): set at deployment once its row exists; empty means no caller is the operator.
    COMPLY_OPERATOR_TENANT_ID = var.operator_tenant_id
    # The publisher's own login (docs/runbooks/review-publish.md); its password is a secret reference below.
    COMPLY_PUBLISHER_DB_URL  = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_PUBLISHER_DB_USER = "comply_publisher"
```

Its `env_from_sm` block:

```hcl
  env_from_sm = {
    COMPLY_DB_PASSWORD           = module.secrets.ids["comply-db-api-credential"]
    COMPLY_MIGRATOR_PASSWORD     = module.secrets.ids["comply-db-migrator-credential"]
    COMPLY_TENANT_REF_KEY        = module.secrets.ids["comply-tenant-ref-key"]
    COMPLY_RELAY_DB_PASSWORD     = module.secrets.ids["comply-db-relay-credential"]
    COMPLY_DISPOSER_DB_PASSWORD  = module.secrets.ids["comply-db-disposer-credential"]
    COMPLY_PUBLISHER_DB_PASSWORD = module.secrets.ids["comply-db-publisher-credential"]
  }
```

(f) After `module "ingestion_job"`:

```hcl
# The database bootstrap job (P5b): creates the logins and the tenant rows from inside the VPC, one step per execution
# (gcloud run jobs execute comply-db-bootstrap --args=<step>). It is never scheduled. Passwords reach it only as
# Secret Manager references, and db-bootstrap.sh never prints one.
module "bootstrap_job" {
  source                = "../cloudrun-job"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-db-bootstrap"
  image                 = var.bootstrap_image
  service_account_email = module.iam.emails["bootstrap"]
  subnetwork_id         = module.network.subnetwork_id
  command               = ["/bin/sh", "-c", file("${path.module}/db-bootstrap.sh"), "db-bootstrap"]
  env = {
    COMPLY_DB_HOST = module.cloudsql.private_ip
    PGSSLMODE      = "require"
  }
  env_from_sm = {
    COMPLY_DB_ADMIN_PASSWORD     = module.secrets.ids["comply-db-admin-credential"]
    COMPLY_MIGRATOR_PASSWORD     = module.secrets.ids["comply-db-migrator-credential"]
    COMPLY_API_DB_PASSWORD       = module.secrets.ids["comply-db-api-credential"]
    COMPLY_WORKER_DB_PASSWORD    = module.secrets.ids["comply-db-worker-credential"]
    COMPLY_INGESTION_DB_PASSWORD = module.secrets.ids["comply-db-ingestion-credential"]
    COMPLY_RELAY_DB_PASSWORD     = module.secrets.ids["comply-db-relay-credential"]
    COMPLY_DISPOSER_DB_PASSWORD  = module.secrets.ids["comply-db-disposer-credential"]
    COMPLY_PUBLISHER_DB_PASSWORD = module.secrets.ids["comply-db-publisher-credential"]
  }
}
```

(g) At the end of the file:

```hcl
output "api_uri" {
  value = module.api.uri
}

output "dlq_subscription_id" {
  value = module.pubsub.dlq_subscription_id
}

output "bootstrap_job_name" {
  value = module.bootstrap_job.name
}
```

- [ ] **Step 7: `cloudsql` header.** Replace lines 2–12 (the TRACK note) with:

```hcl
# Deploy-time logins (ADR-003): this module creates no database users and no role memberships, because
# google_sql_user cannot GRANT role membership. The comply-db-bootstrap Cloud Run job (modules/comply-stack,
# db-bootstrap.sh) does it from inside the VPC, with passwords taken from Secret Manager (never from Terraform state):
#   pre-v1  (before Flyway V1): comply_migrator LOGIN CREATEROLE, and CREATE on the database;
#   post-v1 (after V1 created the group roles): comply_api, comply_worker, comply_ingestion, comply_relay,
#           comply_disposer and comply_publisher, each granted its group role by comply_migrator.
# The order is in docs/runbooks/operations.md, "First deployment".
```

Keep line 1 (`# implements: ...`) and line 13 onward unchanged. If line 13 is not the `terraform {` line, keep whatever follows the TRACK note and report the line numbers.

- [ ] **Step 8: `env/dev` and `env/prod`.** In each, add after `variable "ingestion_image"`:

```hcl
variable "bootstrap_image" {
  type = string
}

variable "operator_tenant_id" {
  type    = string
  default = ""
}
```

In `module "stack"`, after `ingestion_image = var.ingestion_image` (aligned with the block's existing `=` column):

```hcl
  bootstrap_image           = var.bootstrap_image
  operator_tenant_id        = var.operator_tenant_id
```

At the end of each file:

```hcl
output "api_uri" {
  value = module.stack.api_uri
}

output "dlq_subscription_id" {
  value = module.stack.dlq_subscription_id
}

output "bootstrap_job_name" {
  value = module.stack.bootstrap_job_name
}
```

- [ ] **Step 9: Run the tests and see them pass.** Same command as Step 2. Expected: all `InfraPolicyTest` tests pass, including `GCP08_SEC20_infrastructureHoldsNoCredentialsAndCiUsesWorkloadIdentityFederation` (no `password =` line in any `.tf` file) and `DATA14_...` with the connection budget still 48 and 21. If `terraform` is installed, run `terraform fmt -check -recursive infra/terraform` and fix the alignment it reports; else say it was judged by reading.

- [ ] **Step 10: Full build.** Run the normal build. Expected: BUILD SUCCESS.

- [ ] **Step 11: Commit.**

```bash
git add infra/terraform/modules/cloudrun-job/main.tf
git add infra/terraform/modules/cloudrun-service/main.tf
git add infra/terraform/modules/iam/main.tf
git add infra/terraform/modules/comply-stack/main.tf
git add infra/terraform/modules/cloudsql/main.tf
git add infra/terraform/env/dev/main.tf
git add infra/terraform/env/prod/main.tf
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
git commit -m "Wire the bootstrap job, operator tenant, publisher login and API invoker setting"
```

---

### Task 5: The `ops/p5b/` scripts

**Files:**
- Create: `ops/p5b/README.md`, `ops/p5b/common.py`, `ops/p5b/token_shape.py`, `ops/p5b/e2e.py`, `ops/p5b/load.py`, `ops/p5b/operator_checks.py`, `ops/p5b/restore_compare.py`, `ops/p5b/uptime_report.py`
- Create: `ops/p5b/test_p5b.py` (offline unit tests for the parsing and statistics, run with `python3 -I -m unittest`)

**Interfaces:**
- Consumes: the API routes and bodies already in the code: `POST /v1/operating-contexts`, `POST /v1/assessment-scopes`, `POST /v1/scans` (header `Idempotency-Key`), `GET /v1/scans/{id}`, `GET /v1/scans/{id}/result`, `POST|GET /v1/scans/{id}/explanation`, `GET /v1/me`, `POST /internal/derived-state/check`, `POST /internal/outbox/drain`, `POST /v1/admin/catalog-drafts/{id}/validate|approve|publish`.
- Consumes: the `counts` output format from Task 3.
- Produces: JSON result files in the results directory named in the config. The evidence quotes them.

**Config file** (written by the human in Task 8, never committed, mode 0600):

```json
{
  "api": "https://comply-api-<hash>-uc.a.run.app",
  "project": "<dev project id>",
  "webApiKey": "<browser API key>",
  "results": "/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p5b-results",
  "users": {
    "operator-reviewer": {"tenantId": "<idp tenant>", "email": "reviewer@example.com", "password": "<pw>"},
    "operator-publisher": {"tenantId": "<idp tenant>", "email": "publisher@example.com", "password": "<pw>"},
    "load-01": {"tenantId": "<idp tenant>", "email": "load-01@example.com", "password": "<pw>"}
  }
}
```

The users are `operator-reviewer` (roles `CATALOG_REVIEWER`, `DERIVED_STATE_CHECK`, `SCAN_OPERATOR`), `operator-publisher` (role `CATALOG_PUBLISHER`), and `load-01` … `load-13` (no roles).

- [ ] **Step 1: Write the offline tests first.** `ops/p5b/test_p5b.py`:

```python
# implements: AC-16, DATA-43, NFR-01 (P5b tooling; offline tests only)
import base64
import json
import os
import stat
import tempfile
import unittest

import common
import load
import restore_compare


def fake_token(header, payload):
    enc = lambda o: base64.urlsafe_b64encode(json.dumps(o).encode()).rstrip(b"=").decode()
    return enc(header) + "." + enc(payload) + ".c2ln"


class P5bTest(unittest.TestCase):
    def test_claim_shape_reports_names_never_values(self):
        token = fake_token({"alg": "RS256", "kid": "k1"},
                           {"iss": "https://securetoken.google.com/p", "sub": "secret-subject",
                            "roles": ["A"], "firebase": {"tenant": "t-1", "sign_in_provider": "password"}})
        shape = common.claim_shape(token)
        self.assertEqual(shape["kid"], "k1")
        self.assertIn("sub", shape["claims"])
        self.assertEqual(shape["firebase"], ["sign_in_provider", "tenant"])
        self.assertTrue(shape["rolesIsStringArray"])
        self.assertEqual(shape["signInProvider"], "password")
        self.assertNotIn("secret-subject", json.dumps(shape))
        self.assertNotIn("t-1", json.dumps(shape))

    def test_config_must_be_private(self):
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
            json.dump({"api": "https://x", "users": {}}, f)
        try:
            os.chmod(f.name, 0o644)
            with self.assertRaises(SystemExit):
                common.load_config(f.name)
            os.chmod(f.name, stat.S_IRUSR | stat.S_IWUSR)
            self.assertEqual(common.load_config(f.name)["api"], "https://x")
        finally:
            os.unlink(f.name)

    def test_percentiles_use_nearest_rank(self):
        values = [float(v) for v in range(1, 26)]
        self.assertEqual(load.median(values), 13.0)
        self.assertEqual(load.nearest_rank(values, 95), 24.0)
        self.assertEqual(load.tenant_plan(13, 25)[:3], [0, 1, 2])
        self.assertEqual(sorted(load.tenant_plan(13, 25)).count(0), 2)
        self.assertEqual(sorted(load.tenant_plan(13, 25)).count(12), 1)

    def test_restore_compare_finds_differences_and_rpo(self):
        source = "count|-|catalog_version|1\ncount|t1|scan|3\nchecksum|t1|scan|aa\nlatest|t1|scan|2026-12-03T10:00:00.000000Z\n"
        clone = "count|-|catalog_version|1\ncount|t1|scan|2\nchecksum|t1|scan|bb\nlatest|t1|scan|2026-12-03T09:58:00.000000Z\n"
        report = restore_compare.compare(restore_compare.parse(source), restore_compare.parse(clone),
                                         "2026-12-03T10:00:30Z")
        self.assertFalse(report["equal"])
        self.assertEqual(sorted(report["differences"]), ["checksum|t1|scan", "count|t1|scan", "latest|t1|scan"])
        self.assertEqual(report["rpoSeconds"], 150.0)
        same = restore_compare.compare(restore_compare.parse(source), restore_compare.parse(source),
                                       "2026-12-03T10:00:30Z")
        self.assertTrue(same["equal"])
        self.assertEqual(same["rpoSeconds"], 30.0)


if __name__ == "__main__":
    unittest.main()
```

Run: `python3 -I -m unittest discover -s ops/p5b -p 'test_*.py'`
Expected: FAIL, modules not found.

`-I` ignores `PYTHONPATH` but keeps the start directory (`-s`) on `sys.path` for `unittest discover`, so the imports resolve. If they do not, run each script as `python3 -I ops/p5b/<name>.py`; each script inserts its own directory into `sys.path` (see `common.py`'s header comment).

- [ ] **Step 2: `common.py`.**

```python
# implements: AC-16, DATA-43, NFR-01 (P5b tooling)
"""Shared helpers for the P5b scripts. Standard library only. Never prints a token, password or key."""
import base64
import json
import os
import stat
import sys
import time
import urllib.error
import urllib.request

SIGN_IN = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key="
X509 = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"


def load_config(path):
    mode = os.stat(path).st_mode
    if mode & (stat.S_IRWXG | stat.S_IRWXO):
        sys.exit("config %s must be mode 0600" % path)
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def http(method, url, body=None, headers=None, timeout=60):
    """Returns (status, parsed JSON or None, elapsed seconds). Never raises for an HTTP status."""
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, method=method)
    for k, v in (headers or {}).items():
        request.add_header(k, v)
    if data is not None:
        request.add_header("Content-Type", "application/json")
    start = time.monotonic()
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            status = response.status
    except urllib.error.HTTPError as e:
        raw = e.read()
        status = e.code
    elapsed = time.monotonic() - start
    try:
        parsed = json.loads(raw) if raw else None
    except ValueError:
        parsed = None
    return status, parsed, elapsed


def sign_in(cfg, user):
    """The user's Identity Platform ID token. Fails without echoing the response, which may hold tokens."""
    u = cfg["users"][user]
    status, body, _ = http("POST", SIGN_IN + cfg["webApiKey"],
                           {"email": u["email"], "password": u["password"], "tenantId": u["tenantId"],
                            "returnSecureToken": True})
    if status != 200 or not body or "idToken" not in body:
        error = (body or {}).get("error", {}).get("message", "no message") if isinstance(body, dict) else "?"
        sys.exit("sign-in failed for %s: HTTP %d %s" % (user, status, error))
    return body["idToken"]


def api(cfg, method, path, token, body=None, headers=None):
    h = {"Authorization": "Bearer " + token}
    h.update(headers or {})
    return http(method, cfg["api"].rstrip("/") + path, body, h)


def _segment(token, index):
    part = token.split(".")[index]
    return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))


def claim_shape(token):
    """Claim names only, plus the facts the spec checks. No claim value is returned except the provider name."""
    header = _segment(token, 0)
    payload = _segment(token, 1)
    firebase = payload.get("firebase") if isinstance(payload.get("firebase"), dict) else {}
    roles = payload.get("roles")
    return {
        "kid": header.get("kid"),
        "alg": header.get("alg"),
        "claims": sorted(payload.keys()),
        "firebase": sorted(firebase.keys()),
        "rolesIsStringArray": isinstance(roles, list) and all(isinstance(r, str) for r in roles),
        "signInProvider": firebase.get("sign_in_provider"),
    }


def write_result(cfg, name, result):
    os.makedirs(cfg["results"], mode=0o700, exist_ok=True)
    path = os.path.join(cfg["results"], "%s-%s.json" % (name, time.strftime("%Y%m%dT%H%M%SZ", time.gmtime())))
    with open(path, "w", encoding="utf-8") as f:
        json.dump(result, f, indent=2, sort_keys=True)
    print("result written to", path)
    return path


def scan_setup(cfg, token):
    """Creates an operating context and an assessment scope (HIPAA, health plan). Returns their version IDs."""
    observed = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() - 3600))

    def assertion(fact, value):
        return {"factId": fact, "factVersion": 1, "subject": "acme-corp", "value": value,
                "source": "ORGANIZATION", "method": "DECLARED", "observedAt": observed,
                "verification": "SELF_ATTESTED"}

    status, body, _ = api(cfg, "POST", "/v1/operating-contexts", token, {"assertions": [
        assertion("hipaa.covered_entity", {"state": "KNOWN", "value": True}),
        assertion("hipaa.entity_type", {"state": "KNOWN", "value": "HEALTH_PLAN"})]})
    if status != 201 and status != 200:
        sys.exit("operating context: HTTP %d" % status)
    context = body["contextVersionId"]
    status, body, _ = api(cfg, "POST", "/v1/assessment-scopes", token,
                          {"contextVersionId": context, "regulations": {"include": ["hipaa"]}, "items": []})
    if status != 201 and status != 200:
        sys.exit("assessment scope: HTTP %d" % status)
    return context, body["scopeVersionId"]
```

At the top of every other script, before importing `common`:

```python
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
```

- [ ] **Step 3: `token_shape.py`** (spec §5.2, token shape).

```python
# implements: DEC-IDP (P5b check: token shape)
"""Usage: python3 -I ops/p5b/token_shape.py <config.json> <user>. Records claim names only."""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def main():
    cfg = common.load_config(sys.argv[1])
    token = common.sign_in(cfg, sys.argv[2])
    shape = common.claim_shape(token)
    status, keys, _ = common.http("GET", common.X509)
    shape["kidInX509Map"] = status == 200 and isinstance(keys, dict) and shape["kid"] in keys
    status, me, _ = common.api(cfg, "GET", "/v1/me", token)
    shape["meStatus"] = status
    shape["pass"] = ("tenant" in shape["firebase"] and "sign_in_provider" in shape["firebase"]
                     and "roles" in shape["claims"] and shape["rolesIsStringArray"] and shape["kidInX509Map"])
    print(json_line(shape))
    common.write_result(cfg, "token-shape", shape)


def json_line(shape):
    return " ".join("%s=%s" % (k, shape[k]) for k in sorted(shape))


if __name__ == "__main__":
    main()
```

The user given here must have at least one role, so that the `roles` claim exists (`operator-reviewer`).

- [ ] **Step 4: `e2e.py`** (spec §5.3 end-to-end; also used by §5.4 and §5.5).

```python
# implements: AC-16 (P5b check: end-to-end)
"""Usage: python3 -I ops/p5b/e2e.py <config.json> <user> [--explain] [--runs N]."""
import os
import sys
import time
import uuid
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402

TERMINAL = {"COMPLETED", "FAILED_PERMANENT", "EXPIRED", "CANCELLED"}


def run_scan(cfg, token, context, scope, explain, timeout=300):
    status, accepted, _ = common.api(cfg, "POST", "/v1/scans", token,
                                     {"contextVersionId": context, "scopeVersionId": scope},
                                     {"Idempotency-Key": str(uuid.uuid4())})
    if status != 202:
        return {"accepted": status}
    scan_id = accepted["scanId"]
    deadline = time.monotonic() + timeout
    state = accepted
    while time.monotonic() < deadline:
        _, state, _ = common.api(cfg, "GET", "/v1/scans/%s" % scan_id, token)
        if state and state.get("status") in TERMINAL:
            break
        time.sleep(1)
    result_status, result, _ = common.api(cfg, "GET", "/v1/scans/%s/result" % scan_id, token)
    out = {"scanId": scan_id, "accepted": status, "status": (state or {}).get("status"),
           "acceptedAt": (state or {}).get("acceptedAt"), "completedAt": (state or {}).get("completedAt"),
           "failureCode": (state or {}).get("failureCode"), "catalogVersion": (state or {}).get("catalogVersion"),
           "resultStatus": result_status, "resultKeys": sorted(result.keys()) if isinstance(result, dict) else None}
    if explain:
        post_status, _, _ = common.api(cfg, "POST", "/v1/scans/%s/explanation" % scan_id, token)
        get_status, explanation, _ = common.api(cfg, "GET", "/v1/scans/%s/explanation" % scan_id, token)
        out["explanation"] = {"post": post_status, "get": get_status,
                              "keys": sorted(explanation.keys()) if isinstance(explanation, dict) else None}
    return out


def main():
    cfg = common.load_config(sys.argv[1])
    user = sys.argv[2]
    explain = "--explain" in sys.argv
    runs = int(sys.argv[sys.argv.index("--runs") + 1]) if "--runs" in sys.argv else 1
    token = common.sign_in(cfg, user)
    _, me, _ = common.api(cfg, "GET", "/v1/me", token)
    context, scope = common.scan_setup(cfg, token)
    results = [run_scan(cfg, token, context, scope, explain) for _ in range(runs)]
    for r in results:
        print(r["scanId"] if "scanId" in r else "-", r["status"] if "status" in r else r["accepted"])
    summary = {"user": user, "runs": runs, "explain": explain, "meStatus": me is not None,
               "results": results, "pass": all(r.get("status") == "COMPLETED" and r.get("resultStatus") == 200
                                               for r in results)}
    common.write_result(cfg, "e2e", summary)


if __name__ == "__main__":
    main()
```

If the explanation `POST` route answers 404 or 409 because the scan has no rule results to explain (spec §10, "the published ruleset is empty"), record that status; it is not a failure of this script.

- [ ] **Step 5: `load.py`** (spec §5.3 load test).

```python
# implements: AC-16 (P5b check: 25 concurrent scans)
"""Usage: python3 -I ops/p5b/load.py <config.json>. 25 scans across load-01..load-13, started together."""
import datetime
import os
import sys
import threading
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402
import e2e  # noqa: E402

SCANS = 25
TENANTS = 13


def tenant_plan(tenants, scans):
    return [i % tenants for i in range(scans)]


def median(values):
    s = sorted(values)
    n = len(s)
    return s[n // 2] if n % 2 else (s[n // 2 - 1] + s[n // 2]) / 2


def nearest_rank(values, percentile):
    s = sorted(values)
    rank = max(1, -(-percentile * len(s) // 100))
    return s[int(rank) - 1]


def seconds(start, end):
    parse = lambda t: datetime.datetime.fromisoformat(t.replace("Z", "+00:00"))
    return (parse(end) - parse(start)).total_seconds()


def main():
    cfg = common.load_config(sys.argv[1])
    users = ["load-%02d" % (i + 1) for i in range(TENANTS)]
    tokens = {u: common.sign_in(cfg, u) for u in users}
    setups = {u: common.scan_setup(cfg, tokens[u]) for u in users}
    plan = tenant_plan(TENANTS, SCANS)
    results = [None] * SCANS
    barrier = threading.Barrier(SCANS)

    def worker(i):
        u = users[plan[i]]
        barrier.wait()
        results[i] = e2e.run_scan(cfg, tokens[u], setups[u][0], setups[u][1], False)
        results[i]["user"] = u

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(SCANS)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    done = [r for r in results if r.get("status") == "COMPLETED" and r.get("acceptedAt") and r.get("completedAt")]
    latencies = [seconds(r["acceptedAt"], r["completedAt"]) for r in done]
    summary = {"scans": SCANS, "tenants": TENANTS, "completed": len(done),
               "statuses": sorted({str(r.get("status", r.get("accepted"))) for r in results}),
               "medianSeconds": median(latencies) if latencies else None,
               "p95Seconds": nearest_rank(latencies, 95) if latencies else None,
               "latencies": latencies, "results": results}
    summary["pass"] = (len(done) == SCANS and summary["medianSeconds"] < 10 and summary["p95Seconds"] < 30)
    print("completed=%d/%d median=%s p95=%s pass=%s" % (len(done), SCANS, summary["medianSeconds"],
                                                         summary["p95Seconds"], summary["pass"]))
    common.write_result(cfg, "load", summary)


if __name__ == "__main__":
    main()
```

- [ ] **Step 6: `operator_checks.py`** (spec §5.1 and amendment 1's publication).

```python
# implements: SEC-01, SEC-04, SCAN-23 (P5b checks: operator tenant, wrong audience, publication)
"""Usage:
  python3 -I ops/p5b/operator_checks.py <config.json> derived-state
  python3 -I ops/p5b/operator_checks.py <config.json> publish <draftId>
  <token on stdin> | python3 -I ops/p5b/operator_checks.py <config.json> wrong-audience
"""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def derived_state(cfg):
    operator = common.sign_in(cfg, "operator-reviewer")
    tenant = common.sign_in(cfg, "load-01")
    op_status, _, _ = common.api(cfg, "POST", "/internal/derived-state/check", operator)
    t_status, t_body, _ = common.api(cfg, "POST", "/internal/derived-state/check", tenant)
    code = (t_body or {}).get("code") if isinstance(t_body, dict) else None
    return {"operatorStatus": op_status, "tenantStatus": t_status, "tenantCode": code,
            "pass": op_status == 200 and t_status == 403 and code == "NOT_OPERATOR"}


def publish(cfg, draft):
    reviewer = common.sign_in(cfg, "operator-reviewer")
    publisher = common.sign_in(cfg, "operator-publisher")
    base = "/v1/admin/catalog-drafts/%s" % draft
    steps = {}
    for name, token in (("validate", reviewer), ("approve", reviewer), ("publish", publisher)):
        status, body, _ = common.api(cfg, "POST", base + "/" + name, token)
        steps[name] = {"status": status,
                       "acknowledgment": body.get("acknowledgment") if isinstance(body, dict) else None,
                       "code": body.get("code") if isinstance(body, dict) else None}
        if status >= 300:
            break
    return {"draftId": draft, "steps": steps,
            "pass": steps.get("publish", {}).get("acknowledgment") == "PUBLISHED_COMMITTED"}


def wrong_audience(cfg):
    token = sys.stdin.readline().strip()
    status, _, _ = common.http("POST", cfg["api"].rstrip("/") + "/internal/outbox/drain",
                               headers={"Authorization": "Bearer " + token})
    return {"status": status, "pass": status == 401}


def main():
    cfg = common.load_config(sys.argv[1])
    command = sys.argv[2]
    if command == "derived-state":
        result = derived_state(cfg)
    elif command == "publish":
        result = publish(cfg, sys.argv[3])
    elif command == "wrong-audience":
        result = wrong_audience(cfg)
    else:
        sys.exit("unknown command")
    print(command, "pass=%s" % result["pass"])
    common.write_result(cfg, "operator-" + command, result)


if __name__ == "__main__":
    main()
```

If the problem body's error field is not named `code`, read `ScanProblems` and `AdminProblems` and use the real field name.

- [ ] **Step 7: `restore_compare.py`** (spec §5.5).

```python
# implements: DATA-43 (P5b check: restore drill comparison)
"""Usage: python3 -I ops/p5b/restore_compare.py <config.json> <source counts file> <clone counts file> <T, ISO UTC>
The two files hold the comply-db-bootstrap `counts` output, copied from Cloud Logging."""
import datetime
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def parse(text):
    rows = {}
    for line in text.splitlines():
        parts = line.strip().split("|")
        if len(parts) == 4 and parts[0] in ("count", "checksum", "latest"):
            rows["|".join(parts[:3])] = parts[3]
    return rows


def _time(value):
    return datetime.datetime.fromisoformat(value.replace("Z", "+00:00"))


def compare(source, clone, target):
    keys = sorted(set(source) | set(clone))
    differences = [k for k in keys if source.get(k) != clone.get(k)]
    latest = [_time(v) for k, v in clone.items() if k.startswith("latest|") and v != "-"]
    rpo = (_time(target) - max(latest)).total_seconds() if latest else None
    return {"rows": len(keys), "equal": not differences, "differences": differences, "rpoSeconds": rpo}


def main():
    cfg = common.load_config(sys.argv[1])
    with open(sys.argv[2], encoding="utf-8") as f:
        source = parse(f.read())
    with open(sys.argv[3], encoding="utf-8") as f:
        clone = parse(f.read())
    report = compare(source, clone, sys.argv[4])
    report["pass"] = report["equal"] and report["rpoSeconds"] is not None and report["rpoSeconds"] <= 300
    print("rows=%d equal=%s rpoSeconds=%s pass=%s" % (report["rows"], report["equal"], report["rpoSeconds"],
                                                     report["pass"]))
    common.write_result(cfg, "restore-compare", report)


if __name__ == "__main__":
    main()
```

- [ ] **Step 8: `uptime_report.py`** (spec §5.6).

```python
# implements: NFR-01 (P5b measurement: 24-hour uptime window)
"""Usage: gcloud auth print-access-token | python3 -I ops/p5b/uptime_report.py <config.json> <check id> <start> <end>
start and end are ISO UTC. The access token is read from stdin and never printed."""
import os
import sys
import urllib.parse
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def main():
    cfg = common.load_config(sys.argv[1])
    check, start, end = sys.argv[2], sys.argv[3], sys.argv[4]
    token = sys.stdin.readline().strip()
    query = {"filter": 'metric.type="monitoring.googleapis.com/uptime_check/check_passed" '
                       'AND metric.labels.check_id="%s"' % check,
             "interval.startTime": start, "interval.endTime": end, "pageSize": "100000"}
    passed = failed = 0
    page = None
    while True:
        if page:
            query["pageToken"] = page
        url = "https://monitoring.googleapis.com/v3/projects/%s/timeSeries?%s" % (
            cfg["project"], urllib.parse.urlencode(query))
        status, body, _ = common.http("GET", url, headers={"Authorization": "Bearer " + token})
        if status != 200:
            sys.exit("monitoring API: HTTP %d" % status)
        for series in (body or {}).get("timeSeries", []):
            for point in series.get("points", []):
                if point["value"].get("boolValue"):
                    passed += 1
                else:
                    failed += 1
        page = (body or {}).get("nextPageToken")
        if not page:
            break
    total = passed + failed
    result = {"checkId": check, "start": start, "end": end, "passed": passed, "failed": failed,
              "ratio": passed / total if total else None}
    print("passed=%d failed=%d ratio=%s" % (passed, failed, result["ratio"]))
    common.write_result(cfg, "uptime", result)


if __name__ == "__main__":
    main()
```

- [ ] **Step 9: `README.md`.**

```markdown
# P5b scripts

Small Python 3 scripts (standard library only) for the P5b checks on dev. They are not part of the Maven build or CI,
and no test runs them. Run each with `python3 -I`. The order, and when each runs, is in
`docs/runbooks/operations.md`, "First deployment".

- The config file holds the API URL, project, web API key and test-user passwords. It lives in the session
  scratchpad, mode 0600, and is never committed.
- No script prints a token, password or key. Output is claim names, status codes, timings and counts.
- Each script writes its raw result as JSON to the config's `results` directory. The evidence quotes those files.

| Script | Spec check |
|---|---|
| `token_shape.py` | §5.2 token shape |
| `e2e.py` | §5.3 end-to-end; also used in §5.4 and §5.5 |
| `load.py` | §5.3 load test (25 scans, 13 tenants) |
| `operator_checks.py` | §5.1 operator tenant and wrong audience; amendment 1 publication |
| `restore_compare.py` | §5.5 restore drill comparison |
| `uptime_report.py` | §5.6 uptime ratio |

Offline tests: `python3 -I -m unittest discover -s ops/p5b -p 'test_*.py'`.
```

- [ ] **Step 10: Run the offline tests and compile every script.**

Run: `python3 -I -m unittest discover -s ops/p5b -p 'test_*.py'`
Expected: 4 tests, OK.
Run: `python3 -I -m py_compile ops/p5b/common.py ops/p5b/token_shape.py ops/p5b/e2e.py ops/p5b/load.py ops/p5b/operator_checks.py ops/p5b/restore_compare.py ops/p5b/uptime_report.py`
Expected: no output. Delete any `ops/p5b/__pycache__` directory it creates; never stage it.

- [ ] **Step 11: Commit.** (No Maven build: nothing in the build changed.)

```bash
git add ops/p5b/README.md ops/p5b/common.py ops/p5b/token_shape.py ops/p5b/e2e.py ops/p5b/load.py
git add ops/p5b/operator_checks.py ops/p5b/restore_compare.py ops/p5b/uptime_report.py ops/p5b/test_p5b.py
git commit -m "Add the P5b check scripts"
```

---

### Task 6: First-deploy runbook

**Files:**
- Modify: `docs/runbooks/operations.md` (a new section, "First deployment", before "What P5b still owes")
- Modify: `docs/runbooks/review-publish.md:16`

**Interfaces:**
- Consumes: the Terraform outputs and job from Task 4, the bootstrap steps from Task 3, the scripts from Task 5.

- [ ] **Step 1: `review-publish.md` line 16.** Replace "in no deployed environment yet" with: "on dev from the P5b deployment: Terraform sets `COMPLY_OPERATOR_TENANT_ID` from `operator_tenant_id`, and the publisher login from the `comply-db-publisher-credential` secret". Keep the rest of the line.

- [ ] **Step 2: Write the "First deployment" section.** Insert before "## What P5b still owes". Use exactly this text, with placeholders in angle brackets. The shell variables are set by the human in their own terminal.

````markdown
## First deployment

This is the order used for the P5b dev deployment (spec `2026-12-02-phase-5b-deployment-design.md`, §6). Run each step
with a second person or the agent watching, and stop on any failure. Every `terraform apply` uses a saved plan that a
human has read and approved. Any deletion needs its own yes.

Set these in your terminal first. None is a secret.

```sh
PROJECT=<dev project id>
REGION=us-central1
REGISTRY=$REGION-docker.pkg.dev/$PROJECT/comply
VARS=<scratchpad>/dev.tfvars            # project_id, github_repository, image digests, bootstrap_image, operator_tenant_id
```

**Secrets never pass through a file, an argument or the terminal.** Each one is generated and piped straight into
Secret Manager. The test-user passwords and the web API key live only in the P5b config file (mode 0600, in the
scratchpad).

1. **State bucket.**
   `gcloud storage buckets create gs://$PROJECT-tfstate --project=$PROJECT --location=$REGION --uniform-bucket-level-access --public-access-prevention`
   then `gcloud storage buckets update gs://$PROJECT-tfstate --versioning`.
2. **Foundation apply.**
   - `terraform -chdir=infra/terraform/env/dev init -backend-config="bucket=$PROJECT-tfstate" -backend-config="prefix=comply/dev"`
   - In `$VARS`, set the three service images to a placeholder digest (`<registry>/x@sha256:` followed by 64 zeros);
     they are not deployed by this targeted apply. Set `bootstrap_image` to `docker.io/library/postgres@sha256:<digest>`,
     from `docker buildx imagetools inspect postgres:16-alpine` (the index digest).
   - `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=foundation.tfplan -target=module.stack.module.services -target=module.stack.module.iam -target=module.stack.module.registry -target=module.stack.module.secrets -target=module.stack.module.network -target=module.stack.module.cloudsql -target=module.stack.module.bootstrap_job`
   - Read the plan. After approval: `terraform -chdir=infra/terraform/env/dev apply foundation.tfplan`.
3. **Secret values.** For each of `comply-db-admin-credential`, `comply-db-migrator-credential`,
   `comply-db-api-credential`, `comply-db-worker-credential`, `comply-db-ingestion-credential`,
   `comply-db-relay-credential`, `comply-db-disposer-credential`, `comply-db-publisher-credential` and
   `comply-tenant-ref-key`:
   `openssl rand -hex 32 | tr -d '\n' | gcloud secrets versions add <secret> --project=$PROJECT --data-file=-`
   Then set the `postgres` user's password from its secret:
   `gcloud secrets versions access latest --secret=comply-db-admin-credential --project=$PROJECT | gcloud sql users set-password postgres --instance=<instance> --project=$PROJECT --prompt-for-password`
   If `--prompt-for-password` does not read a pipe, stop and choose another way with the human; never pass the
   password with `--password`.
4. **Bootstrap `pre-v1`.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=pre-v1 --wait`
5. **Old images** (f215df3, schema 11). From a detached worktree in the scratchpad
   (`git worktree add --detach <scratchpad>/comply-old f215df3`), for each module in `comply-api`,
   `comply-scan-worker`, `comply-ingestion`:
   - `./platform/mvnw -B -f <scratchpad>/comply-old/platform/pom.xml -pl <module> -am -DskipTests install`
   - `./platform/mvnw -B -f <scratchpad>/comply-old/platform/pom.xml -pl <module> -DskipTests spring-boot:build-image -Dspring-boot.build-image.classifier=exec -Dspring-boot.build-image.imageName=$REGISTRY/<module>:f215df3`
   - `docker push $REGISTRY/<module>:f215df3`, then `docker inspect --format='{{index .RepoDigests 0}}' $REGISTRY/<module>:f215df3`
   Once: `gcloud auth configure-docker $REGION-docker.pkg.dev`. Record the three digests.
6. **Full apply (old build).** Put the old digests in `$VARS`, `operator_tenant_id = ""`.
   `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=full.tfplan`, read, approve, apply. The API's
   startup applies V1 to V11. If the API revision fails to start, steps 7 and 8 run, and the plan is rerun.
7. **Bootstrap `post-v1`.** As step 4, with `--args=post-v1`.
8. **Tenants.** Choose the operator tenant UUID and the 13 load tenant UUIDs (lowercase). Then:
   `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=tenants --update-env-vars=COMPLY_BOOTSTRAP_TENANTS="<uuid> <uuid> ..." --wait`
   Set `operator_tenant_id` in `$VARS`, then plan, approve and apply.
9. **Identity Platform.** Follow "Mapping a tenant to Identity Platform", steps 1 to 3, for `p5b-operator` and
   `p5b-load-01` to `p5b-load-13`. Create a browser API key for the project (APIs & Services → Credentials), restricted
   to the Identity Toolkit API, and put it in the P5b config file. Create the users admin-side with `example.com`
   addresses and set roles (step 6). Mapping waits for step 12.
10. **Ingestion.** `gcloud scheduler jobs pause comply-ingestion-schedule --location=$REGION --project=$PROJECT`
    (use the job name `terraform state show` reports), then
    `gcloud run jobs execute comply-ingestion --region=$REGION --project=$PROJECT --wait`. Sources are fetched once.
11. **Upgrade (AC-14).** Build and push the new images the same way from this worktree (tag `<head sha>`), and follow
    spec §5.4: API to the new build at 100% (V12 applies), worker 50/50
    (`gcloud run services update-traffic comply-scan-worker --to-revisions=<old>=50,<new>=50`), the old API revision
    tagged at 0% (`--set-tags=old=<old revision>`) and called through its tag URL, then rollback and forward with
    `update-traffic`. Afterwards, plan and apply with the new digests so Terraform matches.
12. **Mappings and catalog.** Run step 8 again with `<uuid>:<idp-tenant-id>` entries for every test tenant, check
    `GET /v1/me` with `ops/p5b/e2e.py` or `token_shape.py`, then find the draft (as in `review-publish.md`) and run
    `python3 -I ops/p5b/operator_checks.py <config> publish <draftId>`.
13. **Checks.** Run the P5b checks in this order: §5.1 (`operator_checks.py derived-state`; force-run each scheduler
    job with `gcloud scheduler jobs run`; the wrong-audience token from
    `gcloud auth print-identity-token --impersonate-service-account=comply-scheduler@$PROJECT.iam.gserviceaccount.com --audiences=https://wrong.example --include-email | python3 -I ops/p5b/operator_checks.py <config> wrong-audience`),
    §5.2 (`token_shape.py`, the anonymous check on a throwaway unmapped tenant), start the 24-hour uptime check on
    `/readyz`, then §5.3 (`e2e.py --explain`, `load.py`) and §5.5 below.

**Restore drill (DATA-43).** Pause the four scheduler jobs. Run one scan, note T (UTC) a minute after it completes, and
run the bootstrap job's `counts` step with the test tenants (`--update-env-vars=COMPLY_BOOTSTRAP_TENANTS=...`). Then
`gcloud sql instances clone <instance> <instance>-p5b-clone --point-in-time=<T> --project=$PROJECT`, timing it. When the
clone is ready, run `counts` again with `--update-env-vars=COMPLY_DB_HOST=<clone private IP>,COMPLY_BOOTSTRAP_TENANTS=...`.
Copy both outputs from Cloud Logging into two scratchpad files and run `restore_compare.py`. Ask before
`gcloud sql instances delete <instance>-p5b-clone`. Resume the scheduler jobs.

**Dead-letter replay (DATA-43).** With a yes, remove the worker invoker binding for the push identity
(`gcloud run services remove-iam-policy-binding comply-scan-worker --member=serviceAccount:comply-scan@$PROJECT.iam.gserviceaccount.com --role=roles/run.invoker --region=$REGION`),
start one scan, and wait until the dead-letter subscription (`terraform output dlq_subscription_id`) holds its message
(5 failed deliveries). Add the binding back with `add-iam-policy-binding` and the same arguments, then replay as in
"Dead letters" above. Pass: the scan completes once, and `scan_result` has one row for it.

**Residual risk.** If an `ALTER ROLE ... PASSWORD` in the bootstrap fails, the server may log the failing statement.
Check the Cloud SQL logs after each bootstrap run, and rotate any password that appears.
````

Before writing, confirm each name used against the code: the scheduler job names in `comply-stack` (`comply-outbox-drain`, `comply-disposition-run`, `comply-derived-state-check`, and the ingestion schedule's name in `modules/scheduler`), the push identity (`module.iam.emails["scan"]`), and the "Dead letters" heading in this runbook. Use the real names and report any that differ.

- [ ] **Step 3: Full build.** Run the normal build (the doc checks run in `comply-traceability-check`). Expected: BUILD SUCCESS.

- [ ] **Step 4: Commit.**

```bash
git add docs/runbooks/operations.md
git add docs/runbooks/review-publish.md
git commit -m "Document the first dev deployment"
```

---

### Task 7: Evidence skeleton and local gate build

**Files:**
- Create: `docs/superpowers/evidence/P5b-deployment-gate.md`

- [ ] **Step 1: Run the gate build.**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
Expected: BUILD SUCCESS. Record the finish time, the total time and the summed per-module test totals.

- [ ] **Step 2: Write the evidence skeleton.**

```markdown
# P5b — Dev deployment and deployed acceptance: evidence

- Spec: `docs/superpowers/specs/2026-12-02-phase-5b-deployment-design.md` (Gate A at b39b631; amendment 1 at 6721cbf)
- Plan: `docs/superpowers/plans/2026-12-02-phase-5b-deployment.md` (Gate B, recorded at <commit>)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed to GitHub.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| 1 | <sha> | Refuse anonymous Identity Platform sign-ins |
| 2 | <sha> | Prove a tenant token is refused on the scheduler routes |
| 3 | <sha> | Add the database bootstrap script and prove it on PostgreSQL 16 |
| 4 | <sha> | Wire the bootstrap job, operator tenant, publisher login and API invoker setting |
| 5 | <sha> | Add the P5b check scripts |
| 6 | <sha> | Document the first dev deployment |

## 2. PROC-04: changed assertions

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `InfraPolicyTest#DATA14_DECDISPOSERROLE_...` | 135 | accessors `["api"]` | accessors `["api", "bootstrap"]` | D1; still exact |
| `InfraPolicyTest#DATA14_DECDISPOSERROLE_...` | 154 | reference count `2` | reference count `3`, plus an exact assertion on the third reference | D1; still exact |
| `IdentityPlatformVerifierTest#SEC04_aVerifierWithoutAProjectRefusesEverything` | 148–149 | 9 reason codes | 10, with `anonymous` after `tenant` | D3; still exact |

## 3. Local gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
- Commit: <sha>
- Result: <BUILD SUCCESS, time, tests run/failures/errors/skipped>

## 4. Deployment

Filled in during Task 8: image digests (old and new), the `postgres` image digest, each apply's plan summary and time.

## 5. Checks

One row per spec §5 check: command, time (UTC), raw result file, numbers or status, pass or fail.

## 6. Gaps and open items

## 7. PROC-08
```

Fill in the commits, the line numbers as they ended up, and the gate build. Leave sections 4–7 as headings with their one-line description.

- [ ] **Step 3: Commit.**

```bash
git add docs/superpowers/evidence/P5b-deployment-gate.md
git commit -m "Record the P5b deployment's local gate build"
```

Then stop. Task 8 starts only when the human says to deploy.

---

### Task 8: Deploy to dev and run the checks (with the human)

The final review's fixes (approved by the human on 2026-12-02, "Approve all nine") changed the runbook's steps 2/3b, 3, 6, 10, 13 and the restore drill; `docs/runbooks/operations.md` as amended governs where it differs from the steps below.

Not dispatched to a subagent. The controller runs it with the human, step by step, following the runbook's "First deployment" section and spec §5–§7.

- [ ] Run each of steps 1–13. For every `terraform apply`: show the plan summary (adds, changes, destroys), wait for the human's approval, then apply that saved plan. Ask separately before any destroy or deletion.
- [ ] Human-only commands (interactive authentication) are given to the human as `! <command>`.
- [ ] After each check, write its row in the evidence (§4 or §5) with the raw result file, the time and pass or fail. A miss is recorded as a miss; decision 3 applies to the load test.
- [ ] Commit the evidence after each group of checks (explicit path, no attribution lines).
- [ ] At the end: rows that passed move to IMPLEMENTED in the register, with `Phase.ORDER` and the README as the result requires; run the gate build again with `-Dcomply.phase=P5b` if the P5b rows are IMPLEMENTED; ask the human whether dev is kept or torn down; then present PROC-08.
