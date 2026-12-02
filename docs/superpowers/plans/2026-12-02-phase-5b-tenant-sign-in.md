# Phase 5b prerequisite — Tenant Sign-in (Identity Platform) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- The deployed API can sign in a tenant user from a verified Identity Platform ID token, with the tenant taken only from the token's `firebase.tenant` field and mapped to a Comply `TenantId` by a table.
- Every unset, malformed, unverifiable or unmapped input fails closed with the existing 401.
- Everything is proven on one machine. Nothing is planned, applied, pushed or deployed. The deployment is the separate P5b deployment spec.

**Architecture:**
- `comply-adapters`:
  - `adapters.identity.IdentityPlatformVerifier` wraps `TokenVerifier` (`google-auth-library-oauth2-http` 1.58.0). It returns the IdP tenant, subject and roles, or a refusal reason.
  - `adapters.identity.IdpTenantDirectory` (port) and `adapters.jdbc.JdbcIdpTenantDirectory` map an IdP tenant ID to a `TenantId`.
  - `V12__idp_tenant.sql` and its rollback `R12__idp_tenant.sql`.
  - Test helper `adapters.identity.testing.IdpTestTokens` (test-jar) builds Identity Platform-shaped claims; `OidcTestTokens` signs them.
- `comply-api`: `runtime.api.security.IdentityPlatformTenantAuthenticator` (a `TenantAuthenticator`). `RuntimeConfiguration` makes it the one `TenantAuthenticator` bean when `comply.identity.project-id` is set, else keeps `DenyAllTenantAuthenticator`.
- Terraform: `COMPLY_IDP_PROJECT_ID = var.project_id` on the API, and `identitytoolkit.googleapis.com` enabled. Checked as text by `InfraPolicyTest`, never planned or applied.
- Docs: a note in ADR-004, a runbook section on mapping a tenant, and the evidence record.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, `google-auth-library-oauth2-http` 1.58.0 (`TokenVerifier`) with `google-http-client-gson` (already compile scope in `comply-adapters`), Spring `JdbcClient`, Flyway, JUnit 5, AssertJ, Testcontainers PostgreSQL 16, ArchUnit 1.4.1, Terraform text checked by `InfraPolicyTest`.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-02-phase-5b-tenant-sign-in-design.md`. Gate A was approved on 2026-12-02 and recorded in fa5bad9.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs (§10.1, TB1, DEC-IDP).
- The Gate B decisions below amend the tenant sign-in spec once approved.

**Status:** Approved at Gate B (human, 2026-12-02, "Approved", on d8ed783), with D1–D3 as written.

## Decisions for Gate B

These came out of reading the code while planning. D1 and D2 change what the approved spec says, so they need a human answer.

1. **D1: name the mapping column `comply_tenant_id` and declare `idp_tenant` a shared table.**
   - Spec §4.2 names the column `tenant_id`. `SchemaIT` treats **every** table with a `tenant_id` column as tenant-scoped, which brings two rules:
     - forced row-level security with the `tenant_isolation` policy (`SchemaIT.java:155`);
     - `tenant_id` in every key (`SchemaIT.java:126-128`).
   - The mapping table cannot meet the second rule: its primary key is the IdP tenant ID, and putting `tenant_id` into that key would let one IdP tenant map to two Comply tenants.
   - Proposal:
     - The column is `comply_tenant_id uuid NOT NULL UNIQUE REFERENCES comply.tenant (tenant_id)`. Everything else in §4.2 stays: no RLS, and `SELECT` only for `api_rw`.
     - `SchemaIT.SHARED_TABLES` (line 28) gains `"idp_tenant"`.
   - PROC-04 consequence: this adds one entry to an exemption list. It is listed in the evidence. No assertion is removed, and every existing check still runs on every other table.
   - Alternative considered: keep `tenant_id`, force RLS, add an `api_rw` `SELECT ... USING (true)` policy, and exempt the primary key from the key rule. Rejected. It needs two test exemptions instead of one, and the result is the same as having no RLS.
2. **D2: the schema version pins move from 11 to 12, and V12 gets a rollback script.**
   - Four existing assertions pin the latest migration. Each stays an exact match with the new value:
     - `SchemaIT.java:83`: the version list gains `"12"`;
     - `MigrationRollbackIT.java:33`: `LATEST = 11` becomes `12`, so the AC-17 rehearsal also covers V12;
     - `ApiInfoIT.java:54`: `schemaVersion` `"11"` becomes `"12"`;
     - `ApiRuntimeIT.java:119`: `schemaVersion` `"11"` becomes `"12"`.
   - New `db/rollback/R12__idp_tenant.sql` drops the table and its history row, like `R11`.
   - All four are listed in the evidence.
3. **D3 (confirmation, no change): `KNOWN_ROLES` is exactly these six names.**
   - `SCAN_OPERATOR`, `OUTBOX_RELAY`, `DERIVED_STATE_CHECK` and `DATA_DISPOSER` are the `ROLE` constants in `runtime.api.web`.
   - `CATALOG_REVIEWER` and `CATALOG_PUBLISHER` are `review.domain.ReviewRole`.
   - No other role name is checked anywhere in main code. The test pins the exact set.
4. **Note (no decision needed): placement and wiring.**
   - The `IdpTenantDirectory` port lives in `comply-adapters` (`adapters.identity`), as spec §3 says. `comply-core` is not touched.
   - `RuntimeConfiguration` chooses the authenticator in a package-private static method, `tenantAuthenticatorFor(projectId, dataSource)`. The wiring test calls it directly, with no Spring context and no network.

## Global Constraints

### Code rules

- **Java 17 language level.** No pattern-matching `switch` and no record patterns; `instanceof` patterns are fine.
- **Requirement IDs in tests.**
  - A test method's name starts with the ID(s) without hyphens (`SEC01_...`) and carries one `@Tag("SEC-01")` per ID.
  - The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An unknown tag is an error (rule 5).
  - An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
  - IDs used here: `SEC-01`, `SEC-04`, `INV-07`, `DEC-IDP` (name prefix `DECIDP`). No new register rows. The register, `Phase.ORDER` and the README do not change.
- **Implements markers.** Every new class, including test classes, carries `@Implements({...})`. SQL and Terraform files carry a first-line `implements:` comment. Add IDs to an existing marker; never remove any.
- **Verification kinds.** Never use JUnit assumptions on a tagged test, and never tag a test that the normal build does not run.
- **Test keys** are `declaringClass#method`. No tagged `@Test` methods in an abstract base class.

### Architecture rules

- **`comply-core`** is not touched.
- **Principal construction.** Only classes assignable to `TenantAuthenticator` in `runtime.api.security` or `adapters.identity` may call `new AuthenticatedPrincipal(...)`. API code outside `runtime.api.security` never calls `TenantId.of` and never takes a `TenantId` or `AuthenticatedPrincipal` parameter (`ArchitectureTest.SEC01_INV07_*`).
- **One `TenantAuthenticator` bean in the API** outside the test profile. The test profile keeps its `TestTenantAuthenticator`. `ProdSafetyConfiguration` and `BearerAuthenticationFilter` do not change.
- **Adapters never depend on runtimes.** `comply-adapters` code does not import `runtime..` classes.
- **No Spring Security, no Firebase Admin SDK, no new library.**
- **No `@Transactional`.**

### Safety

- **Network.** No test contacts Google, GCP or any host other than `localhost`.
  - Tests sign tokens with RSA keys they generate and pass the public key through `TokenVerifier.Builder.setPublicKey`.
  - A verifier built with `IdentityPlatformVerifier.identityPlatform(...)` is exercised in tests only when it is unconfigured, or with a token that is refused before any key fetch (malformed or wrong issuer).
- **Cloud.** The P5b deploy approval does not cover this plan. No `terraform init`, `validate`, `plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning. `terraform fmt -check` (local text only) is allowed if `terraform` is installed.
- **Credentials.** Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. New gitleaks allowlist entries need a human decision. The runbook uses placeholders only.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. The root `Readme.md` is not edited. `.github/workflows/ci.yml` is not touched.
- **Git.**
  - Per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json` or `.superpowers/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own (the command guard refuses compound git commands).
- **Never weaken a test (PROC-04).** The only planned changes to existing assertions are those in D1 and D2. Any other change to an existing test is reported by the task and listed in the evidence (Task 5).
- **What telemetry may carry.** A refusal logs `event=tenant_token_refused` and `reason=<code>` only: never the token, a claim value, a subject, an IdP tenant ID or a `TenantId`. A failed mapping lookup logs `event=idp_tenant_lookup_failed` only.
- **Code blocks** show the body of each file. Add the obvious imports and the package line that matches the path.

### Build commands

Run from the worktree root; never `cd`. Check `pgrep -fl java | grep plexus-classworlds` first and never run two Maven builds at once.

- Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a`
- Gate (Task 5 only): the same with `-Dcomply.gate=true`. It uses `P5a` because no P5b row is `IMPLEMENTED` yet (spec §7).
- Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=IdentityPlatformVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
- Integration test: replace `test -Dtest=` with `verify -Dit.test=`, and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`.
- Run the full build once at the end of each task, not after every edit.

### Fixed values

- Issuer: `https://securetoken.google.com/<projectId>` (exact; prefix constant `ISSUER_PREFIX = "https://securetoken.google.com/"`).
- Audience: exactly `<projectId>`, as a single string (a list is refused).
- Keys (production): `https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com`, set with `TokenVerifier.Builder.setCertificatesLocation`.
- Algorithm: `RS256` only. `exp` is required, with no clock skew (refused when `exp <= now` in seconds).
- Tenant: `firebase.tenant`, a non-blank string. Subject: `sub`, non-blank. Roles: the `roles` claim when it is a JSON array of strings, otherwise empty.
- Refusal reasons (log value = lowercase enum name): `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `subject`, `tenant`, `unconfigured`. The authenticator adds `unmapped`.
- Log events: `tenant_token_refused` (WARN, keys `event` and `reason` only) and `idp_tenant_lookup_failed` (WARN, key `event` only).
- API setting: `comply.identity.project-id: ${COMPLY_IDP_PROJECT_ID:}`.
- `KNOWN_ROLES`: exactly `CATALOG_REVIEWER`, `CATALOG_PUBLISHER`, `SCAN_OPERATOR`, `OUTBOX_RELAY`, `DATA_DISPOSER`, `DERIVED_STATE_CHECK`.
- Table: `comply.idp_tenant(idp_tenant_id text PRIMARY KEY CHECK (length BETWEEN 1 AND 128), comply_tenant_id uuid NOT NULL UNIQUE REFERENCES comply.tenant (tenant_id))`, no RLS, `GRANT SELECT ... TO api_rw` only (D1).
- Test project ID: `comply-test-project`.
- Errors: no new codes. A refused token gets the existing 401 `unauthenticated` with `WWW-Authenticate: Bearer`.

---

### Task 1: `IdentityPlatformVerifier` and the test claims helper

**Files:**
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifier.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/testing/IdpTestTokens.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifierTest.java`

**Interfaces:**
- Consumes: `OidcTestTokens` (existing, same `testing` package): `generate()`, `publicKey()`, `sign(JsonWebToken.Payload)`, static `unsigned(JsonWebToken.Payload)`.
- Produces:
  - `IdentityPlatformVerifier.identityPlatform(String projectId)` and `IdentityPlatformVerifier.withKey(String projectId, PublicKey key, Clock clock)`;
  - `Optional<IdentityPlatformVerifier.Identity> verify(String token)` (logs refusals) and `IdentityPlatformVerifier.Outcome check(String token)` (no logging);
  - `record Identity(String idpTenant, String subject, Set<String> roles)`;
  - `enum Reason { MISSING, MALFORMED, SIGNATURE, ISSUER, AUDIENCE, EXPIRED, SUBJECT, TENANT, UNCONFIGURED }` with `code()`;
  - `IdpTestTokens.PROJECT = "comply-test-project"` and `IdpTestTokens.claims(String projectId, String idpTenant, String subject, String... roles)`.

- [ ] **Step 1: Write the test claims helper**

`IdpTestTokens.java`:

```java
/** Claims shaped like an Identity Platform multi-tenant ID token; sign them with {@link OidcTestTokens#sign}. */
@Implements({"SEC-01", "DEC-IDP"})
public final class IdpTestTokens {
    public static final String PROJECT = "comply-test-project";

    private IdpTestTokens() {
    }

    /** Issuer and audience for the project, ten minutes of life, the tenant under "firebase", optional roles. */
    public static JsonWebToken.Payload claims(String projectId, String idpTenant, String subject, String... roles) {
        long now = Instant.now().getEpochSecond();
        JsonWebToken.Payload payload = new JsonWebToken.Payload()
                .setIssuer(IdentityPlatformVerifier.ISSUER_PREFIX + projectId)
                .setAudience(projectId)
                .setSubject(subject)
                .setIssuedAtTimeSeconds(now)
                .setExpirationTimeSeconds(now + 600);
        Map<String, Object> firebase = new LinkedHashMap<>();
        firebase.put("tenant", idpTenant);
        firebase.put("sign_in_provider", "password");
        payload.set("firebase", firebase);
        if (roles.length > 0) {
            payload.set("roles", List.of(roles));
        }
        return payload;
    }
}
```

- [ ] **Step 2: Write the failing verifier test**

`IdentityPlatformVerifierTest.java`:

```java
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
class IdentityPlatformVerifierTest {
    static final String PROJECT = IdpTestTokens.PROJECT;
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    final IdentityPlatformVerifier verifier = IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(),
            Clock.systemUTC());

    static JsonWebToken.Payload claims() {
        return IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1", "SCAN_OPERATOR", "CATALOG_REVIEWER");
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    @Tag("DEC-IDP")
    void SEC01_INV07_DECIDP_aTokenForTheProjectGivesItsTenantSubjectAndRoles() {
        String token = TOKENS.sign(claims());

        IdentityPlatformVerifier.Outcome outcome = verifier.check(token);

        assertThat(outcome.isAccepted()).isTrue();
        assertThat(outcome.reason()).isNull();
        assertThat(outcome.identity().idpTenant()).isEqualTo("tenant-a1b2");
        assertThat(outcome.identity().subject()).isEqualTo("user-1");
        assertThat(outcome.identity().roles()).containsExactlyInAnyOrder("SCAN_OPERATOR", "CATALOG_REVIEWER");
        assertThat(verifier.verify("  " + token + " ")).as("surrounding blanks are stripped")
                .hasValueSatisfying(i -> assertThat(i.idpTenant()).isEqualTo("tenant-a1b2"));
        assertThat(outcome.identity().toString()).doesNotContain("tenant-a1b2").doesNotContain("user-1");
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_everyUnverifiableTokenIsRefusedWithItsReason() {
        String good = TOKENS.sign(claims());
        String[] parts = good.split("\\.");
        String otherPayload = TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-other", "user-2")).split("\\.")[1];
        long now = Instant.now().getEpochSecond();

        Map<String, Object[]> cases = new LinkedHashMap<>();
        cases.put("null", new Object[] {null, Reason.MISSING});
        cases.put("empty", new Object[] {"", Reason.MISSING});
        cases.put("blank", new Object[] {"   ", Reason.MISSING});
        cases.put("no dots", new Object[] {"not-a-jwt", Reason.MALFORMED});
        cases.put("payload not JSON", new Object[] {"e30.bm90LWpzb24.c2ln", Reason.MALFORMED});
        cases.put("alg none", new Object[] {OidcTestTokens.unsigned(claims()), Reason.SIGNATURE});
        cases.put("another key", new Object[] {OidcTestTokens.generate().sign(claims()), Reason.SIGNATURE});
        cases.put("payload swapped under the signature", new Object[] {
                parts[0] + "." + otherPayload + "." + parts[2], Reason.SIGNATURE});
        cases.put("another project", new Object[] {
                TOKENS.sign(IdpTestTokens.claims("other-project", "tenant-a1b2", "user-1")), Reason.ISSUER});
        cases.put("google accounts issuer", new Object[] {
                TOKENS.sign(claims().setIssuer("https://accounts.google.com")), Reason.ISSUER});
        cases.put("issuer without scheme", new Object[] {
                TOKENS.sign(claims().setIssuer("securetoken.google.com/" + PROJECT)), Reason.ISSUER});
        cases.put("wrong audience", new Object[] {TOKENS.sign(claims().setAudience("other-project")),
                Reason.AUDIENCE});
        cases.put("audience list", new Object[] {TOKENS.sign(claims().setAudience(List.of(PROJECT, "other"))),
                Reason.AUDIENCE});
        cases.put("expired", new Object[] {TOKENS.sign(claims().setExpirationTimeSeconds(now - 1)), Reason.EXPIRED});
        cases.put("no exp", new Object[] {TOKENS.sign(claims().setExpirationTimeSeconds(null)), Reason.EXPIRED});
        cases.put("no sub", new Object[] {TOKENS.sign(claims().setSubject(null)), Reason.SUBJECT});
        cases.put("blank sub", new Object[] {TOKENS.sign(claims().setSubject("  ")), Reason.SUBJECT});
        JsonWebToken.Payload noFirebase = claims();
        noFirebase.remove("firebase");
        cases.put("no firebase", new Object[] {TOKENS.sign(noFirebase), Reason.TENANT});
        cases.put("firebase without tenant", new Object[] {
                TOKENS.sign(claims().set("firebase", Map.of("sign_in_provider", "password"))), Reason.TENANT});
        cases.put("blank tenant", new Object[] {
                TOKENS.sign(claims().set("firebase", Map.of("tenant", " "))), Reason.TENANT});
        cases.put("tenant not a string", new Object[] {
                TOKENS.sign(claims().set("firebase", Map.of("tenant", 42))), Reason.TENANT});
        cases.put("firebase not an object", new Object[] {
                TOKENS.sign(claims().set("firebase", "tenant-a1b2")), Reason.TENANT});

        for (Map.Entry<String, Object[]> c : cases.entrySet()) {
            String token = (String) c.getValue()[0];
            IdentityPlatformVerifier.Outcome outcome = verifier.check(token);
            assertThat(outcome.isAccepted()).as(c.getKey()).isFalse();
            assertThat(outcome.identity()).as(c.getKey()).isNull();
            assertThat(outcome.reason()).as(c.getKey()).isEqualTo(c.getValue()[1]);
            assertThat(verifier.verify(token)).as(c.getKey()).isEmpty();
        }
    }

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_rolesCountOnlyAsAnArrayOfStrings() {
        Map<String, Object> roleClaims = new LinkedHashMap<>();
        roleClaims.put("a string", "SCAN_OPERATOR");
        roleClaims.put("an object", Map.of("role", "SCAN_OPERATOR"));
        roleClaims.put("an array with a number", List.of("SCAN_OPERATOR", 7));
        roleClaims.put("an array with an object", List.of("SCAN_OPERATOR", Map.of("x", "y")));
        roleClaims.put("a number", 7);

        for (Map.Entry<String, Object> c : roleClaims.entrySet()) {
            JsonWebToken.Payload payload = IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1");
            payload.set("roles", c.getValue());
            IdentityPlatformVerifier.Outcome outcome = verifier.check(TOKENS.sign(payload));
            assertThat(outcome.isAccepted()).as(c.getKey()).isTrue();
            assertThat(outcome.identity().roles()).as(c.getKey()).isEmpty();
        }
        assertThat(verifier.check(TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1")))
                .identity().roles()).as("no roles claim").isEmpty();
        assertThat(verifier.check(TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1", "ANY_NAME")))
                .identity().roles()).as("names are not filtered here").containsExactly("ANY_NAME");
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aVerifierWithoutAProjectRefusesEverything() {
        String good = TOKENS.sign(claims());
        Map<String, IdentityPlatformVerifier> unconfigured = new LinkedHashMap<>();
        unconfigured.put("blank project", IdentityPlatformVerifier.withKey(" ", TOKENS.publicKey(), Clock.systemUTC()));
        unconfigured.put("null project", IdentityPlatformVerifier.withKey(null, TOKENS.publicKey(), Clock.systemUTC()));
        unconfigured.put("identity platform, blank project", IdentityPlatformVerifier.identityPlatform(""));
        unconfigured.put("identity platform, null project", IdentityPlatformVerifier.identityPlatform(null));

        for (Map.Entry<String, IdentityPlatformVerifier> c : unconfigured.entrySet()) {
            assertThat(c.getValue().check(good).reason()).as(c.getKey()).isEqualTo(Reason.UNCONFIGURED);
            assertThat(c.getValue().verify(good)).as(c.getKey()).isEmpty();
        }
        // Configured for production but refused before any key fetch: no network.
        IdentityPlatformVerifier production = IdentityPlatformVerifier.identityPlatform(PROJECT);
        assertThat(production.check("not-a-jwt").reason()).isEqualTo(Reason.MALFORMED);
        assertThat(production.check(TOKENS.sign(claims().setIssuer("https://evil.example"))).reason())
                .isEqualTo(Reason.ISSUER);
        assertThat(Arrays.stream(Reason.values()).map(Reason::code)).containsExactly("missing", "malformed",
                "signature", "issuer", "audience", "expired", "subject", "tenant", "unconfigured");
    }

    @Test
    @Tag("SEC-04")
    void SEC04_expiryUsesTheInjectedClockWithNoSkew() {
        JsonWebToken.Payload payload = claims();
        long exp = payload.getExpirationTimeSeconds();
        String token = TOKENS.sign(payload);
        IdentityPlatformVerifier justBefore = IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(),
                Clock.fixed(Instant.ofEpochSecond(exp - 1), ZoneOffset.UTC));
        IdentityPlatformVerifier atExpiry = IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(),
                Clock.fixed(Instant.ofEpochSecond(exp), ZoneOffset.UTC));

        assertThat(justBefore.check(token).isAccepted()).isTrue();
        assertThat(atExpiry.check(token).reason()).isEqualTo(Reason.EXPIRED);
    }
}
```

Imports: `com.google.api.client.json.webtoken.JsonWebToken`, `io.github.mjh5153.comply.Implements`, `io.github.mjh5153.comply.adapters.identity.IdentityPlatformVerifier.Reason`, `io.github.mjh5153.comply.adapters.identity.testing.IdpTestTokens`, `io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens`, `java.time.*`, `java.util.*`, JUnit `Tag`/`Test`, static AssertJ `assertThat`.

- [ ] **Step 3: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=IdentityPlatformVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `IdentityPlatformVerifier` not found.

- [ ] **Step 4: Write the verifier**

`IdentityPlatformVerifier.java`:

```java
/**
 * Verifies an Identity Platform ID token for one GCP project: RS256 signature, issuer
 * https://securetoken.google.com/<projectId>, audience exactly the project ID, a present and unexpired exp (no skew),
 * a non-blank sub and a non-blank firebase.tenant. Every other input fails closed. A refusal is logged as
 * tenant_token_refused with a reason code only; the token and its claims are never logged (SEC-01, SEC-04, INV-07).
 */
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
public final class IdentityPlatformVerifier {
    public static final String ISSUER_PREFIX = "https://securetoken.google.com/";
    public static final String CERTIFICATES_URL =
            "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";
    private static final Logger LOG = LoggerFactory.getLogger(IdentityPlatformVerifier.class);
    private static final JsonFactory JSON = GsonFactory.getDefaultInstance();

    /** Why a token was refused. The log value is {@link #code()}. */
    public enum Reason {
        MISSING, MALFORMED, SIGNATURE, ISSUER, AUDIENCE, EXPIRED, SUBJECT, TENANT, UNCONFIGURED;

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** What a verified token says. toString is redacted: none of these values may reach a log. */
    public record Identity(String idpTenant, String subject, Set<String> roles) {
        public Identity {
            Objects.requireNonNull(idpTenant, "idpTenant");
            Objects.requireNonNull(subject, "subject");
            roles = Set.copyOf(roles);
        }

        @Override
        public String toString() {
            return "Identity[idpTenant=<redacted>, subject=<redacted>, roles=<redacted>]";
        }
    }

    /** The verified identity, or the reason the token was refused; exactly one is non-null. */
    public record Outcome(Identity identity, Reason reason) {
        public Outcome {
            if ((identity == null) == (reason == null)) {
                throw new IllegalArgumentException("exactly one of identity and reason");
            }
        }

        public boolean isAccepted() {
            return identity != null;
        }
    }

    private final String projectId;
    private final String issuer;
    private final Clock clock;
    private final TokenVerifier tokenVerifier;

    private IdentityPlatformVerifier(String projectId, PublicKey key, Clock clock) {
        this.projectId = projectId == null ? "" : projectId.strip();
        this.issuer = ISSUER_PREFIX + this.projectId;
        this.clock = Objects.requireNonNull(clock, "clock");
        if (this.projectId.isEmpty()) {
            this.tokenVerifier = null;
        } else {
            TokenVerifier.Builder builder = TokenVerifier.newBuilder().setAudience(this.projectId).setIssuer(issuer)
                    .setClock(clock::millis);
            if (key != null) {
                builder.setPublicKey(key);
            } else {
                builder.setCertificatesLocation(CERTIFICATES_URL);
            }
            this.tokenVerifier = builder.build();
        }
    }

    /** Production: Identity Platform's published certificates, fetched and cached by the library. */
    public static IdentityPlatformVerifier identityPlatform(String projectId) {
        return new IdentityPlatformVerifier(projectId, null, Clock.systemUTC());
    }

    /** Tests: a fixed public key, so verification never touches the network. */
    public static IdentityPlatformVerifier withKey(String projectId, PublicKey key, Clock clock) {
        return new IdentityPlatformVerifier(projectId, Objects.requireNonNull(key, "key"), clock);
    }

    /** The verified identity, or empty after logging the refusal reason. */
    public Optional<Identity> verify(String token) {
        Outcome outcome = check(token);
        if (!outcome.isAccepted()) {
            LOG.warn("tenant token refused", kv("event", "tenant_token_refused"),
                    kv("reason", outcome.reason().code()));
            return Optional.empty();
        }
        return Optional.of(outcome.identity());
    }

    /** The decision without logging. */
    public Outcome check(String token) {
        if (tokenVerifier == null) {
            return refused(Reason.UNCONFIGURED);
        }
        if (token == null || token.isBlank()) {
            return refused(Reason.MISSING);
        }
        String raw = token.strip();
        JsonWebSignature jws;
        try {
            jws = JsonWebSignature.parse(JSON, raw);
        } catch (IOException | RuntimeException e) {
            return refused(Reason.MALFORMED);
        }
        if (jws.getHeader() == null || jws.getPayload() == null) {
            return refused(Reason.MALFORMED);
        }
        byte[] signature = jws.getSignatureBytes();
        if (!"RS256".equals(jws.getHeader().getAlgorithm()) || signature == null || signature.length == 0) {
            return refused(Reason.SIGNATURE);
        }
        JsonWebToken.Payload claims = jws.getPayload();
        if (!issuer.equals(claims.getIssuer())) {
            return refused(Reason.ISSUER);
        }
        if (!projectId.equals(claims.getAudience())) {
            return refused(Reason.AUDIENCE);
        }
        Long expiresAt = claims.getExpirationTimeSeconds();
        if (expiresAt == null || expiresAt <= clock.millis() / 1000) {
            return refused(Reason.EXPIRED);
        }
        try {
            tokenVerifier.verify(raw);
        } catch (TokenVerifier.VerificationException | RuntimeException e) {
            // The claims above already passed, so this is the signature or the key (fetch failure included).
            return refused(Reason.SIGNATURE);
        }
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            return refused(Reason.SUBJECT);
        }
        Object firebase = claims.get("firebase");
        Object tenant = firebase instanceof Map<?, ?> fields ? fields.get("tenant") : null;
        if (!(tenant instanceof String idpTenant) || idpTenant.isBlank()) {
            return refused(Reason.TENANT);
        }
        return new Outcome(new Identity(idpTenant, subject, roles(claims.get("roles"))), null);
    }

    /** The roles claim when it is an array of strings; anything else gives no roles. */
    static Set<String> roles(Object claim) {
        if (!(claim instanceof List<?> values)) {
            return Set.of();
        }
        Set<String> roles = new HashSet<>();
        for (Object value : values) {
            if (!(value instanceof String role)) {
                return Set.of();
            }
            roles.add(role);
        }
        return Set.copyOf(roles);
    }

    private static Outcome refused(Reason reason) {
        return new Outcome(null, reason);
    }
}
```

Imports: as `GoogleOidcVerifier` (static `kv`, `JsonFactory`, `GsonFactory`, `JsonWebSignature`, `JsonWebToken`, `TokenVerifier`, `Implements`, `IOException`, `PublicKey`, `Clock`, `Locale`, `Objects`, `Optional`, `Set`, SLF4J), plus `java.util.HashSet`, `java.util.List`, `java.util.Map`.

- [ ] **Step 5: Run the test to see it pass**

Run the Step 3 command. Expected: `Tests run: 5, Failures: 0, Errors: 0`.

- [ ] **Step 6: Full build**

Run the Normal build command. Expected: BUILD SUCCESS.

- [ ] **Step 7: Commit**

```bash
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifier.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/testing/IdpTestTokens.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/IdentityPlatformVerifierTest.java
git commit -m "Verify Identity Platform ID tokens for one project"
```

---

### Task 2: The mapping table and its directory

**Files:**
- Create: `platform/comply-adapters/src/main/resources/db/migration/V12__idp_tenant.sql`
- Create: `platform/comply-adapters/src/main/resources/db/rollback/R12__idp_tenant.sql`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdpTenantDirectory.java`
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcIdpTenantDirectory.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcIdpTenantDirectoryIT.java`
- Modify (D1): `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java:28` (`SHARED_TABLES` gains `"idp_tenant"`)
- Modify (D2): `SchemaIT.java:83`, `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java:33` (and its class Javadoc "V11" → "V12"), `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java:54`, `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java:119`

**Interfaces:**
- Consumes: `TenantId` (`io.github.mjh5153.comply.shared.domain.TenantId`, record with `new TenantId(UUID)` and `value()`); `PostgresTestDatabase` (`get()`, `loginAs(String)`, `admin()`, `seedTenant(TenantId, String)`), `Login.dataSource()`.
- Produces: `interface IdpTenantDirectory { Optional<TenantId> tenantFor(String idpTenantId); }` and `JdbcIdpTenantDirectory(DataSource dataSource)`.

- [ ] **Step 1: Write the failing adapter IT**

`JdbcIdpTenantDirectoryIT.java`:

```java
/** DEC-IDP: the API maps an Identity Platform tenant to a Comply tenant through a table it can only read. */
@Implements({"DEC-IDP", "SEC-04"})
class JdbcIdpTenantDirectoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final List<String> RUNTIME_ROLES =
            List.of("api_rw", "worker_rw", "ingestion_rw", "publisher", "outbox_relay", "data_disposer");

    final Login api = DB.loginAs("api_rw");

    static String idpTenant() {
        return "tenant-" + UUID.randomUUID().toString().substring(0, 8);
    }

    static TenantId mapped(String idpTenant) {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        DB.admin().sql("insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant).param("t", tenant.value()).update();
        return tenant;
    }

    @Test
    @Tag("DEC-IDP")
    void DECIDP_aMappedIdentityPlatformTenantGivesItsComplyTenantAndNothingElseDoes() {
        String idp = idpTenant();
        TenantId tenant = mapped(idp);
        TenantId other = mapped(idpTenant());
        IdpTenantDirectory directory = new JdbcIdpTenantDirectory(api.dataSource());

        assertThat(directory.tenantFor(idp)).contains(tenant);
        assertThat(directory.tenantFor(idp)).doesNotContain(other);
        assertThat(directory.tenantFor(idp + "x")).as("exact match only").isEmpty();
        assertThat(directory.tenantFor(idp.toUpperCase(Locale.ROOT))).as("case-sensitive").isEmpty();
        assertThat(directory.tenantFor(" " + idp)).as("no trimming").isEmpty();
        assertThat(directory.tenantFor(null)).isEmpty();
        assertThat(directory.tenantFor("")).isEmpty();
        assertThat(directory.tenantFor("   ")).isEmpty();
    }

    @Test
    @Tag("DEC-IDP")
    @Tag("SEC-04")
    void DECIDP_SEC04_theApiMayOnlyReadTheMappingAndAFailedLookupGivesNoTenant() {
        String idp = idpTenant();
        TenantId tenant = mapped(idp);
        List<String> grants = DB.admin().sql("""
                select grantee || ': ' || privilege_type from information_schema.role_table_grants
                where table_schema = 'comply' and table_name = 'idp_tenant' and grantee in (:roles)""")
                .param("roles", RUNTIME_ROLES).query(String.class).list();

        assertThat(grants).containsExactly("api_rw: SELECT");
        assertThatThrownBy(() -> JdbcClient.create(api.dataSource())
                .sql("insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant()).param("t", tenant.value()).update())
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
        // worker_rw has no grant: the lookup fails in the database and the directory answers empty.
        assertThat(new JdbcIdpTenantDirectory(DB.loginAs("worker_rw").dataSource()).tenantFor(idp)).isEmpty();
    }

    @Test
    @Tag("DEC-IDP")
    void DECIDP_oneIdentityPlatformTenantMapsToExactlyOneExistingComplyTenant() {
        String idp = idpTenant();
        TenantId tenant = mapped(idp);
        JdbcClient admin = DB.admin();

        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idp).param("t", UUID.randomUUID()).update()).as("same IdP tenant twice")
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant()).param("t", tenant.value()).update()).as("same Comply tenant twice")
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant()).param("t", UUID.randomUUID()).update()).as("unknown Comply tenant")
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values ('', :t)")
                .param("t", UUID.randomUUID()).update()).as("empty IdP tenant")
                .isInstanceOf(DataAccessException.class);
    }
}
```

Imports: `io.github.mjh5153.comply.Implements`, `io.github.mjh5153.comply.adapters.identity.IdpTenantDirectory`, `io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase` and its `Login`, `io.github.mjh5153.comply.shared.domain.TenantId`, `java.sql.SQLException`, `java.util.List`, `java.util.Locale`, `java.util.UUID`, `org.springframework.dao.DataAccessException`, `org.springframework.jdbc.core.simple.JdbcClient`, JUnit, static AssertJ `assertThat`/`assertThatThrownBy`.

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=JdbcIdpTenantDirectoryIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: compilation failure, `IdpTenantDirectory` not found.

- [ ] **Step 3: Write the migration and its rollback**

`V12__idp_tenant.sql`:

```sql
-- implements: DEC-IDP, SEC-01, INV-07
-- P5b prerequisite: maps an Identity Platform tenant ID (a string) to Comply's tenant (a UUID). The API reads it
-- before any tenant is known, so it is a shared table without row-level security; it holds only the mapping. The
-- migrator writes it (docs/runbooks/operations.md). Rolled back by db/rollback/R12__idp_tenant.sql.
CREATE TABLE comply.idp_tenant (
    idp_tenant_id    text PRIMARY KEY CHECK (length(idp_tenant_id) BETWEEN 1 AND 128),
    comply_tenant_id uuid NOT NULL UNIQUE REFERENCES comply.tenant (tenant_id)
);
GRANT SELECT ON comply.idp_tenant TO api_rw;
```

`R12__idp_tenant.sql`:

```sql
-- implements: AC-17
-- Rolls back V12; rehearsed by MigrationRollbackIT. Not a Flyway migration.
DROP TABLE IF EXISTS comply.idp_tenant;
DELETE FROM comply.flyway_schema_history WHERE version = '12';
```

- [ ] **Step 4: Write the port and the adapter**

`IdpTenantDirectory.java` (in `adapters.identity`):

```java
/** Maps an Identity Platform tenant ID to the Comply tenant; empty when there is no mapping or it cannot be read. */
@Implements({"DEC-IDP", "SEC-04"})
public interface IdpTenantDirectory {
    Optional<TenantId> tenantFor(String idpTenantId);
}
```

`JdbcIdpTenantDirectory.java` (in `adapters.jdbc`):

```java
/**
 * Reads comply.idp_tenant (shared, no RLS: the tenant is not known yet). Exact match, no trimming. A missing row, a
 * blank ID or any database error gives empty, so the caller refuses the token (SEC-04).
 */
@Implements({"DEC-IDP", "SEC-04"})
public final class JdbcIdpTenantDirectory implements IdpTenantDirectory {
    private static final Logger LOG = LoggerFactory.getLogger(JdbcIdpTenantDirectory.class);
    private final JdbcClient jdbc;

    public JdbcIdpTenantDirectory(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public Optional<TenantId> tenantFor(String idpTenantId) {
        if (idpTenantId == null || idpTenantId.isBlank()) {
            return Optional.empty();
        }
        try {
            return jdbc.sql("select comply_tenant_id from comply.idp_tenant where idp_tenant_id = :id")
                    .param("id", idpTenantId)
                    .query(UUID.class)
                    .optional()
                    .map(TenantId::new);
        } catch (DataAccessException e) {
            LOG.warn("idp tenant lookup failed", kv("event", "idp_tenant_lookup_failed"));
            return Optional.empty();
        }
    }
}
```

Imports: static `net.logstash.logback.argument.StructuredArguments.kv`, `io.github.mjh5153.comply.Implements`, `io.github.mjh5153.comply.adapters.identity.IdpTenantDirectory`, `io.github.mjh5153.comply.shared.domain.TenantId`, `java.util.Optional`, `java.util.UUID`, `javax.sql.DataSource`, `org.springframework.dao.DataAccessException`, `org.springframework.jdbc.core.simple.JdbcClient`, SLF4J.

- [ ] **Step 5: Apply D1 and D2 to the existing tests**

These are the only edits to existing tests in this task. Each one stays an exact match.
- `SchemaIT.java:28`: add `"idp_tenant"` to `SHARED_TABLES` (D1). Put a comment above the constant: `// idp_tenant (P5b, D1): the pre-sign-in tenant mapping; no tenant data and no RLS by design.`
- `SchemaIT.java:83`: `containsExactly("1", ..., "11")` becomes `containsExactly("1", ..., "11", "12")`.
- `MigrationRollbackIT.java:33`: `LATEST = 11` becomes `LATEST = 12`. In the class Javadoc, "from V11" becomes "from V12" and "a fresh V11" becomes "a fresh V12".
- `ApiInfoIT.java:54` and `ApiRuntimeIT.java:119`: `containsEntry("schemaVersion", "11")` becomes `containsEntry("schemaVersion", "12")`.

Write the before and after of each line into the task report; Task 5 copies them into the evidence.

- [ ] **Step 6: Run the IT and the schema tests**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test='JdbcIdpTenantDirectoryIT,SchemaIT,MigrationRollbackIT,DisposerRoleIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: all pass. If any other existing test fails because of V12, stop and report it; do not edit it without a decision.

- [ ] **Step 7: Full build**

Run the Normal build command. Expected: BUILD SUCCESS. `ApiInfoIT` and `ApiRuntimeIT` pass with `"12"`.

- [ ] **Step 8: Commit**

```bash
git add platform/comply-adapters/src/main/resources/db/migration/V12__idp_tenant.sql
git add platform/comply-adapters/src/main/resources/db/rollback/R12__idp_tenant.sql
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/IdpTenantDirectory.java
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/jdbc/JdbcIdpTenantDirectory.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/JdbcIdpTenantDirectoryIT.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/SchemaIT.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/MigrationRollbackIT.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiInfoIT.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ApiRuntimeIT.java
git commit -m "Map Identity Platform tenants to Comply tenants"
```

---

### Task 3: The tenant authenticator and its wiring

**Files:**
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/security/IdentityPlatformTenantAuthenticator.java`
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/RuntimeConfiguration.java:26-31` (the deny-all bean)
- Modify: `platform/comply-api/src/main/resources/application.yaml` (line 1 marker; new `comply.identity` block after `scheduler-auth`)
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/security/IdentityPlatformTenantAuthenticatorTest.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/config/TenantAuthenticatorWiringTest.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/TenantSignInIT.java`

**Interfaces:**
- Consumes:
  - From Task 1: `IdentityPlatformVerifier` (`identityPlatform`, `withKey`, `verify`, `Identity`), `IdpTestTokens.PROJECT`, `IdpTestTokens.claims(...)`.
  - From Task 2: `IdpTenantDirectory`, `JdbcIdpTenantDirectory(DataSource)`, the `comply.idp_tenant(idp_tenant_id, comply_tenant_id)` table.
  - Existing: `OidcTestTokens`, `LogCapture` (`runtime.api.testing`: `start()`, `events(String)`, `stop()`), `ApiTestDatabase` (`DB`, `register(...)`), `DenyAllTenantAuthenticator`.
- Produces: `IdentityPlatformTenantAuthenticator(IdentityPlatformVerifier, IdpTenantDirectory)`, `IdentityPlatformTenantAuthenticator.KNOWN_ROLES`, and `RuntimeConfiguration.tenantAuthenticatorFor(String, DataSource)` (package-private static).

- [ ] **Step 1: Write the failing authenticator unit test**

`IdentityPlatformTenantAuthenticatorTest.java`:

```java
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
class IdentityPlatformTenantAuthenticatorTest {
    static final String PROJECT = IdpTestTokens.PROJECT;
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    static final IdentityPlatformVerifier VERIFIER = IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(),
            Clock.systemUTC());
    static final TenantId TENANT = new TenantId(UUID.fromString("3f1c2b4a-5d6e-4f70-8a9b-0c1d2e3f4a5b"));

    final List<String> lookedUp = new ArrayList<>();

    IdpTenantDirectory directory(Map<String, TenantId> rows) {
        return idp -> {
            lookedUp.add(idp);
            return Optional.ofNullable(rows.get(idp));
        };
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    @Tag("DEC-IDP")
    void SEC01_INV07_DECIDP_aMappedTenantGivesExactlyThatPrincipalWithKnownRolesOnly() {
        IdentityPlatformTenantAuthenticator authenticator = new IdentityPlatformTenantAuthenticator(VERIFIER,
                directory(Map.of("tenant-a1b2", TENANT)));
        String token = TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1",
                "SCAN_OPERATOR", "CATALOG_REVIEWER", "ROOT", "scan_operator"));

        Optional<AuthenticatedPrincipal> principal = authenticator.authenticate(token);

        assertThat(principal).contains(
                new AuthenticatedPrincipal(TENANT, "user-1", Set.of("SCAN_OPERATOR", "CATALOG_REVIEWER")));
        assertThat(lookedUp).containsExactly("tenant-a1b2");
        assertThat(IdentityPlatformTenantAuthenticator.KNOWN_ROLES).containsExactlyInAnyOrder("CATALOG_REVIEWER",
                "CATALOG_PUBLISHER", "SCAN_OPERATOR", "OUTBOX_RELAY", "DATA_DISPOSER", "DERIVED_STATE_CHECK");
    }

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anUnmappedOrUnverifiedTokenGivesNoPrincipal() {
        IdentityPlatformTenantAuthenticator authenticator = new IdentityPlatformTenantAuthenticator(VERIFIER,
                directory(Map.of("tenant-a1b2", TENANT)));

        assertThat(authenticator.authenticate(TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-zzzz", "user-1"))))
                .as("unmapped").isEmpty();
        assertThat(lookedUp).containsExactly("tenant-zzzz");
        lookedUp.clear();
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("another project",
                TOKENS.sign(IdpTestTokens.claims("other-project", "tenant-a1b2", "user-1")));
        refused.put("another key",
                OidcTestTokens.generate().sign(IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1")));
        refused.put("test authenticator format", "test:" + TENANT.value() + ":user-1:SCAN_OPERATOR");
        refused.put("scheduler token", TOKENS.token("comply-api-scheduler", OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("blank", " ");
        for (Map.Entry<String, String> c : refused.entrySet()) {
            assertThat(authenticator.authenticate(c.getValue())).as(c.getKey()).isEmpty();
        }
        assertThat(authenticator.authenticate(null)).isEmpty();
        assertThat(lookedUp).as("the directory is never asked for an unverified token").isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aRefusalIsLoggedByReasonOnlyNeverByValue() {
        IdentityPlatformTenantAuthenticator authenticator = new IdentityPlatformTenantAuthenticator(VERIFIER,
                directory(Map.of()));
        String unmapped = TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-zzzz", "user-9"));
        String otherProject = TOKENS.sign(IdpTestTokens.claims("other-project", "tenant-a1b2", "user-1"));
        LogCapture logs = LogCapture.start();
        try {
            authenticator.authenticate(unmapped);
            authenticator.authenticate(otherProject);
            assertThat(logs.events("tenant_token_refused")).extracting(e -> e.get("reason"))
                    .containsExactly("unmapped", "issuer");
            assertThat(logs.events("tenant_token_refused")).allSatisfy(e -> {
                assertThat(e.keySet()).doesNotContain("tenant", "subject", "token");
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("tenant-zzzz"));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("user-9"));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains(unmapped));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("other-project"));
            });
        } finally {
            logs.stop();
        }
    }
}
```

Before relying on `LogCapture.events(...)`, read `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/testing/LogCapture.java` to confirm the map's keys (it is used the same way in `SchedulerCallerAuthenticatorTest.SEC04_aRefusedTokenIsLoggedByReasonOnlyNeverByValue`). If the map also carries standard keys such as `message` or `level`, keep the `doesNotContain` line as written; it names only keys that must be absent.

- [ ] **Step 2: Write the failing wiring test**

`TenantAuthenticatorWiringTest.java` (package `runtime.api.config`, so it can call the package-private method):

```java
@Implements({"SEC-04", "DEC-IDP"})
class TenantAuthenticatorWiringTest {

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_identityPlatformSignInOnlyWhenTheProjectIsSetElseDenyAll() throws Exception {
        DataSource dataSource = new DriverManagerDataSource();
        Map<String, String> unset = new LinkedHashMap<>();
        unset.put("null", null);
        unset.put("empty", "");
        unset.put("blank", "   ");
        for (Map.Entry<String, String> c : unset.entrySet()) {
            TenantAuthenticator chosen = RuntimeConfiguration.tenantAuthenticatorFor(c.getValue(), dataSource);
            assertThat(chosen).as(c.getKey()).isInstanceOf(DenyAllTenantAuthenticator.class);
        }

        TenantAuthenticator configured = RuntimeConfiguration.tenantAuthenticatorFor(" comply-dev-x ", dataSource);
        assertThat(configured).isInstanceOf(IdentityPlatformTenantAuthenticator.class);
        // Refused before any key fetch or database call: no network, no connection.
        assertThat(configured.authenticate("not-a-jwt")).isEmpty();

        Method bean = RuntimeConfiguration.class.getDeclaredMethod("tenantAuthenticator", String.class,
                DataSource.class);
        assertThat(bean.getAnnotation(Bean.class)).isNotNull();
        assertThat(bean.getAnnotation(Profile.class).value()).containsExactly("!test");
        assertThat(Arrays.stream(RuntimeConfiguration.class.getDeclaredMethods())
                .filter(m -> m.getAnnotation(Bean.class) != null)
                .filter(m -> TenantAuthenticator.class.isAssignableFrom(m.getReturnType())))
                .as("exactly one TenantAuthenticator bean method").hasSize(1);
    }
}
```

Imports include `org.springframework.jdbc.datasource.DriverManagerDataSource`, `org.springframework.context.annotation.Bean`, `org.springframework.context.annotation.Profile`, `java.lang.reflect.Method`, `io.github.mjh5153.comply.runtime.api.security.DenyAllTenantAuthenticator`, `io.github.mjh5153.comply.runtime.api.security.IdentityPlatformTenantAuthenticator`, `io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator`.

- [ ] **Step 3: Write the failing API IT**

`TenantSignInIT.java` (package `runtime.api`, next to `ApiTestDatabase`):

```java
/** An Identity Platform ID token through the real filter chain, with a test signing key (no network). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TenantSignInIT.SignedTenantTokens.class)
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
class TenantSignInIT {
    static final String PROJECT = IdpTestTokens.PROJECT;
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();

    /** Replaces the test-profile authenticator with the production one, keyed to the test signing key. */
    @TestConfiguration(proxyBeanMethods = false)
    static class SignedTenantTokens {
        @Bean
        @Primary
        TenantAuthenticator identityPlatformTenantAuthenticator(DataSource dataSource) {
            return new IdentityPlatformTenantAuthenticator(
                    IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(), Clock.systemUTC()),
                    new JdbcIdpTenantDirectory(dataSource));
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static String idpTenant() {
        return "tenant-" + UUID.randomUUID().toString().substring(0, 8);
    }

    static TenantId mapped(String idpTenant) {
        TenantId tenant = new TenantId(UUID.randomUUID());
        ApiTestDatabase.DB.seedTenant(tenant, "ACTIVE");
        ApiTestDatabase.DB.admin()
                .sql("insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant).param("t", tenant.value()).update();
        return tenant;
    }

    static String token(String idpTenant) {
        return TOKENS.sign(IdpTestTokens.claims(PROJECT, idpTenant, "user-" + idpTenant));
    }

    <T> ResponseEntity<T> call(HttpMethod method, String token, String json, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/me", method, new HttpEntity<>(json, headers), type);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    @Tag("DEC-IDP")
    void SEC01_INV07_DECIDP_aMappedTenantTokenSeesOnlyItsOwnTenant() {
        String idpA = idpTenant();
        String idpB = idpTenant();
        TenantId a = mapped(idpA);
        TenantId b = mapped(idpB);

        ResponseEntity<Map> asA = call(HttpMethod.GET, token(idpA), null, Map.class);
        ResponseEntity<Map> asB = call(HttpMethod.GET, token(idpB), null, Map.class);

        assertThat(asA.getStatusCode().value()).isEqualTo(200);
        assertThat(asA.getBody()).containsEntry("tenantId", a.value().toString())
                .containsEntry("tenantStatus", "ACTIVE");
        assertThat(asA.getBody().toString()).doesNotContain(b.value().toString());
        assertThat(asB.getStatusCode().value()).isEqualTo(200);
        assertThat(asB.getBody()).containsEntry("tenantId", b.value().toString());
        assertThat(asB.getBody().toString()).doesNotContain(a.value().toString());
    }

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anUnmappedOrUnverifiableTenantTokenIsUnauthorized() {
        String idp = idpTenant();
        mapped(idp);
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("unmapped tenant", token(idpTenant()));
        refused.put("another project", TOKENS.sign(IdpTestTokens.claims("other-project", idp, "user-1")));
        refused.put("another key", OidcTestTokens.generate().sign(IdpTestTokens.claims(PROJECT, idp, "user-1")));
        refused.put("expired", TOKENS.sign(IdpTestTokens.claims(PROJECT, idp, "user-1")
                .setExpirationTimeSeconds(Instant.now().getEpochSecond() - 1)));
        refused.put("scheduler token", TOKENS.token("comply-api-scheduler", OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("test authenticator format", "test:" + UUID.randomUUID() + ":user-1");
        for (Map.Entry<String, String> c : refused.entrySet()) {
            ResponseEntity<String> response = call(HttpMethod.GET, c.getValue(), null, String.class);
            assertThat(response.getStatusCode().value()).as(c.getKey()).isEqualTo(401);
            assertThat(response.getHeaders().getFirst("WWW-Authenticate")).as(c.getKey()).isEqualTo("Bearer");
        }
        assertThat(call(HttpMethod.GET, null, null, String.class).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_aBodyTenantIdIsStillRejectedWith400() {
        String idp = idpTenant();
        mapped(idp);

        ResponseEntity<String> response = call(HttpMethod.POST, token(idp),
                "{\"tenantId\":\"" + UUID.randomUUID() + "\"}", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).contains("tenant-in-body");
    }
}
```

Imports: Spring Boot test (`SpringBootTest`, `TestConfiguration`, `TestRestTemplate`), `org.springframework.context.annotation.{Bean, Import, Primary}`, `org.springframework.http.*`, `org.springframework.test.context.{ActiveProfiles, DynamicPropertyRegistry, DynamicPropertySource}`, `IdentityPlatformVerifier`, `IdpTestTokens`, `OidcTestTokens`, `JdbcIdpTenantDirectory`, `IdentityPlatformTenantAuthenticator`, `TenantAuthenticator`, `TenantId`, `javax.sql.DataSource`, `java.time.*`, `java.util.*`.

- [ ] **Step 4: Run the three tests to see them fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am test -Dtest='IdentityPlatformTenantAuthenticatorTest,TenantAuthenticatorWiringTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `IdentityPlatformTenantAuthenticator` not found.

- [ ] **Step 5: Write the authenticator**

`IdentityPlatformTenantAuthenticator.java`:

```java
/**
 * Tenant sign-in (DEC-IDP): a verified Identity Platform ID token, its firebase.tenant mapped to a Comply tenant.
 * The tenant comes only from the verified token (INV-07). Unknown role names are dropped. An unverified or unmapped
 * token gives no principal (SEC-04); an unmapped one is logged as tenant_token_refused, reason unmapped.
 */
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
public final class IdentityPlatformTenantAuthenticator implements TenantAuthenticator {
    /** Every role name the code checks: the four controller ROLE constants and ReviewRole (Gate B D3). */
    static final Set<String> KNOWN_ROLES = Set.of("CATALOG_REVIEWER", "CATALOG_PUBLISHER", "SCAN_OPERATOR",
            "OUTBOX_RELAY", "DATA_DISPOSER", "DERIVED_STATE_CHECK");
    private static final Logger LOG = LoggerFactory.getLogger(IdentityPlatformTenantAuthenticator.class);

    private final IdentityPlatformVerifier verifier;
    private final IdpTenantDirectory directory;

    public IdentityPlatformTenantAuthenticator(IdentityPlatformVerifier verifier, IdpTenantDirectory directory) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        Optional<IdentityPlatformVerifier.Identity> identity = verifier.verify(bearerToken);
        if (identity.isEmpty()) {
            return Optional.empty();
        }
        Optional<TenantId> tenant = directory.tenantFor(identity.get().idpTenant());
        if (tenant.isEmpty()) {
            LOG.warn("tenant token refused", kv("event", "tenant_token_refused"), kv("reason", "unmapped"));
            return Optional.empty();
        }
        Set<String> roles = identity.get().roles().stream().filter(KNOWN_ROLES::contains)
                .collect(Collectors.toUnmodifiableSet());
        return Optional.of(new AuthenticatedPrincipal(tenant.get(), identity.get().subject(), roles));
    }
}
```

- [ ] **Step 6: Wire it**

In `RuntimeConfiguration`, replace the `denyAllTenantAuthenticator()` bean (lines 26-31, including its Javadoc) with:

```java
    /** Identity Platform tenant sign-in when the project is set; otherwise the fail-closed deny-all (DEC-IDP). */
    @Bean
    @Profile("!test")
    TenantAuthenticator tenantAuthenticator(@Value("${comply.identity.project-id:}") String projectId,
            DataSource dataSource) {
        return tenantAuthenticatorFor(projectId, dataSource);
    }

    static TenantAuthenticator tenantAuthenticatorFor(String projectId, DataSource dataSource) {
        if (projectId == null || projectId.isBlank()) {
            return new DenyAllTenantAuthenticator();
        }
        return new IdentityPlatformTenantAuthenticator(IdentityPlatformVerifier.identityPlatform(projectId.strip()),
                new JdbcIdpTenantDirectory(dataSource));
    }
```

Add `"SEC-04"` and `"DEC-IDP"` to the class's `@Implements`, and import `javax.sql.DataSource`, `IdentityPlatformVerifier`, `JdbcIdpTenantDirectory` and `IdentityPlatformTenantAuthenticator`. Nothing else in the class changes.

In `application.yaml`, append `, DEC-IDP` to the line-1 `implements:` list, and add this block directly after the `scheduler-auth` block (same indentation as `scheduler-auth`):

```yaml
  # Tenant sign-in (DEC-IDP): the GCP project whose Identity Platform issues tenant ID tokens. Unset means every
  # tenant call is refused.
  identity:
    project-id: ${COMPLY_IDP_PROJECT_ID:}
```

- [ ] **Step 7: Run the unit tests, then the IT**

Run the Step 4 command. Expected: both test classes pass (4 tests).
Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test='TenantSignInIT,ApiSecurityIT,SchedulerAuthIT' -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: all pass. `ApiSecurityIT` and `SchedulerAuthIT` are unchanged and still pass.

- [ ] **Step 8: Full build**

Run the Normal build command. Expected: BUILD SUCCESS, including `ArchitectureTest` (principal construction stays in `runtime.api.security`).

- [ ] **Step 9: Commit**

```bash
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/security/IdentityPlatformTenantAuthenticator.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/RuntimeConfiguration.java
git add platform/comply-api/src/main/resources/application.yaml
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/security/IdentityPlatformTenantAuthenticatorTest.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/config/TenantAuthenticatorWiringTest.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/TenantSignInIT.java
git commit -m "Sign in tenants with Identity Platform when the project is set"
```

---

### Task 4: Terraform, the infra test and the docs

**Files:**
- Modify: `infra/terraform/modules/comply-stack/main.tf` (API `env` block, after `COMPLY_SCHEDULER_EMAIL`, line 188)
- Modify: `infra/terraform/modules/project-services/main.tf:19` (services list)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java` (one new test after `SEC01_REL06_SCAN23_eachServiceKnowsItsCallersFixedAudienceAndIdentity`)
- Modify: `docs/adr/ADR-004-gcp-identity-platform.md` (append a note)
- Modify: `docs/runbooks/operations.md` (new section before `## What P5b still owes`)

**Interfaces:**
- Consumes: `InfraPolicyTest` helpers `module(String)`, `block(String, String)` and `assertSetting(String, String, String)`; the setting name `COMPLY_IDP_PROJECT_ID` from Task 3.
- Produces: nothing used by code.

- [ ] **Step 1: Write the failing infra test**

Add to `InfraPolicyTest`:

```java
    @Test
    @Tag("DEC-IDP")
    @Tag("SEC-01")
    void DECIDP_SEC01_theApiVerifiesTenantTokensForItsOwnProject() throws IOException {
        String stack = module("comply-stack");
        String api = block(stack, "module \"api\"");
        assertSetting(block(api, "env = {"), "COMPLY_IDP_PROJECT_ID", "var.project_id");
        // Only the API signs in tenants.
        assertThat(block(stack, "module \"scan_worker\"")).doesNotContain("COMPLY_IDP_PROJECT_ID");
        assertThat(module("project-services")).contains("\"identitytoolkit.googleapis.com\"");
    }
```

- [ ] **Step 2: Run it to see it fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: the new test fails on `COMPLY_IDP_PROJECT_ID`; every other `InfraPolicyTest` test passes.

- [ ] **Step 3: Change the Terraform text**

In `comply-stack/main.tf`, API `env` block, directly after the `COMPLY_SCHEDULER_EMAIL` line:

```hcl
    # Tenant sign-in (DEC-IDP): Identity Platform ID tokens issued for this project.
    COMPLY_IDP_PROJECT_ID = var.project_id
```

In `project-services/main.tf`, insert in alphabetical order after `"iamcredentials.googleapis.com",`:

```hcl
    "identitytoolkit.googleapis.com",
```

Add `DEC-IDP` to the first-line `# implements:` comment of both files (keep every existing ID).

If `terraform` is installed, run `terraform fmt -check -recursive infra/terraform` (local text only). Expected: exit 0. If it is not installed, check by eye that the new `env` line stands alone after its comment, so no alignment group changes.

- [ ] **Step 4: Run the infra test to see it pass**

Run the Step 2 command. Expected: all `InfraPolicyTest` tests pass.

- [ ] **Step 5: Add the ADR-004 note**

Append to `docs/adr/ADR-004-gcp-identity-platform.md`:

```markdown
## Note (2026-12-02): how the adapter was built

The adapter arrived before the P5b deployment (spec `docs/superpowers/specs/2026-12-02-phase-5b-tenant-sign-in-design.md`). Two details differ from the Decision text above. They narrow it and do not reverse it.
- **No Admin SDK.** `IdentityPlatformVerifier` (`comply-adapters`, `adapters.identity`) uses `TokenVerifier` from `google-auth-library-oauth2-http` 1.58.0, which the module already depends on. It checks the RS256 signature against the `securetoken@system.gserviceaccount.com` X.509 certificates, the issuer `https://securetoken.google.com/<projectId>`, the audience `<projectId>`, a present unexpired `exp` with no skew, a non-blank `sub` and a non-blank `firebase.tenant`.
- **A mapping table.** Identity Platform tenant IDs are strings and `TenantId` is a UUID, so `comply.idp_tenant` maps one to the other. The tenant still comes only from the verified `firebase.tenant` field (DEC-IDP, SEC-01, INV-07).

`RuntimeConfiguration` uses `IdentityPlatformTenantAuthenticator` when `COMPLY_IDP_PROJECT_ID` is set, and `DenyAllTenantAuthenticator` otherwise. The token shape is confirmed against a real tenant on the P5b dev deployment.
```

- [ ] **Step 6: Add the runbook section**

Insert before `## What P5b still owes` in `docs/runbooks/operations.md`:

````markdown
## Mapping a tenant to Identity Platform

The API signs in a tenant user only when all three of these hold:
1. `COMPLY_IDP_PROJECT_ID` is set. Terraform sets it to the project.
2. The user's ID token comes from an Identity Platform tenant in that project.
3. That tenant has a row in `comply.idp_tenant`.

Otherwise the call gets 401, and the API logs `tenant_token_refused` with a `reason`: `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `subject`, `tenant`, `unconfigured` or `unmapped`. A failed mapping read logs `idp_tenant_lookup_failed`.

**Provisional:** the Identity Platform steps below follow Google's documentation. The P5b dev deployment confirms them.

1. **Create the Identity Platform tenant** (once per tenant). In the console, go to Identity Platform → Tenants → Add tenant. Or use the REST API: `POST https://identitytoolkit.googleapis.com/v2/projects/<project>/tenants` with `{"displayName": "<name>", "allowPasswordSignup": true}`. The response `name` ends in `/tenants/<idp-tenant-id>`.
2. **Check that the Comply tenant exists.** It must already have a row in `comply.tenant`.
3. **Add the mapping** as the migrator login (the table owner; the API can only read it):
   ```sql
   INSERT INTO comply.idp_tenant (idp_tenant_id, comply_tenant_id) VALUES ('<idp-tenant-id>', '<comply-tenant-uuid>');
   ```
   One IdP tenant maps to one Comply tenant, and the reverse.
4. **Give a user roles** (optional). Set the user's custom attributes to `{"roles": ["SCAN_OPERATOR"]}` (REST: `POST https://identitytoolkit.googleapis.com/v1/projects/<project>/accounts:update` with `localId`, `tenantId` and `customAttributes`). Only these names count: `CATALOG_REVIEWER`, `CATALOG_PUBLISHER`, `SCAN_OPERATOR`, `OUTBOX_RELAY`, `DATA_DISPOSER`, `DERIVED_STATE_CHECK`. Others are dropped. The operator roles also need the operator tenant.
5. **Check it.** Call `GET /v1/me` with the user's ID token. Expect 200 with the Comply tenant ID.

**To remove a mapping**, run `DELETE FROM comply.idp_tenant WHERE idp_tenant_id = '<idp-tenant-id>';` as the migrator. The mapping is not cached, so that tenant's tokens get 401 from the next request.

Never paste a password, an ID token or an API key into a ticket, a log or a commit. Use placeholders.
````

- [ ] **Step 7: Full build**

Run the Normal build command. Expected: BUILD SUCCESS. The traceability check still finds ADR-004 citing DEC-IDP.

- [ ] **Step 8: Commit**

```bash
git add infra/terraform/modules/comply-stack/main.tf
git add infra/terraform/modules/project-services/main.tf
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
git add docs/adr/ADR-004-gcp-identity-platform.md
git add docs/runbooks/operations.md
git commit -m "Give the API its Identity Platform project and document tenant mapping"
```

---

### Task 5: Evidence and the gate build

**Files:**
- Create: `docs/superpowers/evidence/P5b-tenant-sign-in.md`

**Interfaces:**
- Consumes: the commits of Tasks 1–4 and the final-review fix commit, if there is one; each task report's list of changed existing assertions.
- Produces: the evidence record for PROC-08.

- [ ] **Step 1: Run the gate build**

Check that no other Maven build is running, then run:
`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
Expected: BUILD SUCCESS. Record the commit, the finish time, the total time, and the summed test counts (unit and integration, across all modules).

- [ ] **Step 2: Write the evidence**

Use the same sections as `docs/superpowers/evidence/P5a-service-identity.md`:
1. **Commits:** a table of task, commit and subject.
2. **What is now verified locally:** a table of caller, route and proof, naming each new test (`Class#method`).
3. **Gaps closed:** the deployed API can now authenticate a tenant, so AC-16 and the DATA-43 replay are no longer blocked by sign-in.
4. **Gate B decisions applied:** D1–D3, with the human's approval words.
5. **PROC-04: changed assertions:** one row per change, with the test, the line, before, after and why. Expected rows: `SchemaIT:28` (D1), `SchemaIT:83`, `MigrationRollbackIT:33`, `ApiInfoIT:54` and `ApiRuntimeIT:119` (D2). Any other changed assertion found in the task reports is listed too.
6. **Gate build:** the command, commit, result, finish time, total time and test counts.
7. **Still open and provisional:**
   - The token shape and the X.509 key URL are confirmed on the P5b dev deployment.
   - The runbook's Identity Platform REST steps are confirmed on dev.
   - Creating tenants and users through the API is out of scope.
8. **PROC-08:** left as "Pending human approval."

- [ ] **Step 3: Commit**

```bash
git add docs/superpowers/evidence/P5b-tenant-sign-in.md
git commit -m "Record the tenant sign-in evidence"
```

Then stop for PROC-08. Silence is not approval.
