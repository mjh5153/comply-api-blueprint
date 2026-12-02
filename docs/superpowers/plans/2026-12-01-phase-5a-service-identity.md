# Phase 5a carry-over — Service Identity for the Scheduler and Pub/Sub Push Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- The three Cloud Scheduler jobs can call their internal API routes with a verified Google OIDC token, as an operator-tenant principal with exactly the three internal roles, and nowhere else.
- The scan worker accepts a Pub/Sub push only with a verified Google OIDC token of the `scan` service account.
- Everything is proven on one machine. Nothing is planned, applied, pushed or deployed.

**Architecture:**
- `comply-adapters`: `adapters.identity.GoogleOidcVerifier` wraps `TokenVerifier` from `google-auth-library-oauth2-http` 1.58.0 and returns the verified email or a refusal reason. Test helper `adapters.identity.testing.OidcTestTokens` (test-jar) signs tokens with a key pair it generates.
- `comply-api`: `runtime.api.security.SchedulerCallerAuthenticator` (a `TenantAuthenticator`, so the ArchUnit rule on principal construction holds). `BearerAuthenticationFilter` consults it first on the three exact POST routes, then falls back to the `TenantAuthenticator` bean. `RuntimeConfiguration` builds the verifier from two settings.
- `comply-scan-worker`: `runtime.worker.security.GoogleOidcPushAuthenticator`. `WorkerConfiguration` picks it when both push settings are set, else keeps `DenyAllPushAuthenticator`.
- Terraform: fixed custom audiences for both services (decision D1), the scheduler and push identity settings in each service's env, and an explicit push audience. Checked as text by `InfraPolicyTest`, never planned or applied.
- Docs: the addendum `docs/superpowers/evidence/P5a-service-identity.md`.

**Tech Stack:** Java 17 (built on JDK 26), Spring Boot 3.5.6, `google-auth-library-oauth2-http` 1.58.0 (`TokenVerifier`) with `google-http-client` 2.2.0 and `google-http-client-gson` (both already transitive, compile scope), JUnit 5, AssertJ, Testcontainers PostgreSQL 16, ArchUnit 1.4.1, Terraform text checked by `InfraPolicyTest`.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-01-phase-5a-service-identity-design.md`. Gate A was approved on 2026-12-01 and recorded in 1f7dd58.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs (trust boundaries TB5 and TB6).
- The Gate B decisions below (D1–D3, approved) amend the service-identity spec.

**Status:** Approved at Gate B (human, 2026-12-01, "Approved", on e4784d8), including decisions D1, D2 and D3.

## Decisions for Gate B

These came out of reading the code and the library while planning. Each one changes something the approved spec says, so each needs a human answer.

1. **D1 — Terraform cycle: use fixed custom audiences for both services.**
   - Spec §6.4 sets `COMPLY_SCHEDULER_AUDIENCE = module.api.uri` inside `module "api"` and the worker's audience to its own URL. A module's env cannot reference that same module's `uri` output: the service resource would depend on itself. This is a cycle for **both** services, not only the worker that §6.4 foresaw.
   - Proposal: two `comply-stack` variables with fixed defaults, `scheduler_audience = "comply-api-scheduler"` and `push_audience = "comply-scan-worker-push"`. The `cloudrun-service` module gains a `custom_audiences` list (Cloud Run accepts an invoker token whose `aud` is a listed custom audience; provider `~> 6.0` supports the attribute). The API registers `[var.scheduler_audience]` and the worker registers `[var.push_audience]`.
   - All three scheduler jobs send `audience = var.scheduler_audience` instead of `module.api.uri`. The push subscription sends `audience = var.push_audience`.
   - PROC-04 consequence: two existing `InfraPolicyTest` assertions change their expected value from `module.api.uri` to `var.scheduler_audience` (lines 148 and 504). They stay exact matches; nothing is loosened. They are listed in the addendum.
   - Alternative considered: Cloud Run's deterministic URL built from a `data "google_project"` number. Rejected: it adds a data read and relies on Cloud Run accepting both URL forms as audiences, which is harder to prove offline.
2. **D2 — Expiry is required and has no skew.** Spec §6.1 says "not expired (the library's default clock skew)". `TokenVerifier` 1.58.0 applies no skew and accepts a token with no `exp` at all (checked with `javap -c`). The verifier therefore requires `exp` and refuses when `exp <= now` (seconds), with reason `expired`.
3. **D3 — Algorithm and key failures map to `signature`.** A token whose header `alg` is not `RS256`, a signature that does not verify, and a failure to fetch or find Google's key all give reason `signature`. No new reason codes.
4. **Note (no decision needed):** the scheduler principal needs `COMPLY_OPERATOR_TENANT_ID`. Terraform does not set it today; `docs/runbooks/review-publish.md:16` lists it as a deploy-time secret. Until P5b sets it, the scheduler gets no principal (fail closed). The addendum records this.

## Global Constraints

### Code rules

- **Java 17 language level.** No pattern-matching `switch` and no record patterns; `instanceof` patterns are fine.
- **Requirement IDs in tests.**
  - A test method's name starts with the ID(s) without hyphens (`SEC01_...`) and carries one `@Tag("SEC-01")` per ID.
  - The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4). An unknown tag is an error (rule 5).
  - An untagged `@Test` is forbidden. Do not use `@ParameterizedTest` for tagged tests; loop inside one `@Test`.
  - IDs used here: `SEC-01`, `SEC-04`, `REL-06`, `SCAN-23`. No new register rows. The register, `Phase.ORDER` and the README do not change.
- **Implements markers.** Every new class, including test classes, carries `@Implements({...})`. Terraform files carry a first-line `# implements:` comment; add IDs to it, never remove any.
- **Verification kinds.** Never use JUnit assumptions on a tagged test, and never tag a test that the normal build does not run.
- **Test keys** are `declaringClass#method`. No tagged `@Test` methods in an abstract base class.

### Architecture rules

- **`comply-core`** is not touched.
- **Principal construction.** Only classes assignable to `TenantAuthenticator` in `runtime.api.security` or `adapters.identity` may call `new AuthenticatedPrincipal(...)`. API code outside `runtime.api.security` never calls `TenantId.of` and never takes a `TenantId` or `AuthenticatedPrincipal` parameter (`ArchitectureTest.SEC01_INV07_*`).
- **One `TenantAuthenticator` bean in the API.** `SchedulerCallerAuthenticator` is constructed inside the filter registration method and is **not** a Spring bean; otherwise injection of `TenantAuthenticator` becomes ambiguous.
- **No Spring Security, no new library.**
- **No `@Transactional`.**

### Safety

- **Network.** No test contacts Google, GCP or any host other than `localhost`. Tests sign tokens with RSA keys they generate and pass the public key through `TokenVerifier.Builder.setPublicKey`. A verifier built with `GoogleOidcVerifier.google(...)` is only ever exercised in tests when unconfigured (it then refuses before any fetch).
- **Cloud.** No `terraform init`, `validate`, `plan` or `apply`, no `gcloud`, no GCP authentication, no cloud provisioning.
- **Credentials.** Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. New gitleaks allowlist entries need a human decision. Test emails are fixed fake addresses under `test-project.iam.gserviceaccount.com`.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. The root `Readme.md` is not edited. `.github/workflows/ci.yml` is not touched.
- **Git.**
  - Per-task local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json` or `.superpowers/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own (the command guard refuses compound git commands).
- **Never weaken a test (PROC-04).** The only planned changes to existing assertions are the two in D1. Any other change to an existing test is reported by the task and listed in the addendum (Task 5).
- **What telemetry may carry.** A refusal logs `event=service_token_refused` and `reason=<code>` only: never the token, a claim value, an email or an audience. Both keys are already in the purpose register's `logAttributes`.
- **Code blocks** show the body of each file. Add the obvious imports and the package line that matches the path.

### Build commands

Run from the worktree root; never `cd`. Check `pgrep -fl java | grep plexus-classworlds` first and never run two Maven builds at once.

- Normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a`
- Gate (Task 5 only): the same with `-Dcomply.gate=true`.
- Single module and test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=GoogleOidcVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
- Integration test: replace `test -Dtest=` with `verify -Dit.test=`, and add `-DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`.
- Run the full build once at the end of each task, not after every edit.

### Fixed values

- Issuer: `https://accounts.google.com` (exact).
- Algorithm: `RS256` only.
- Refusal reasons (log value = lowercase enum name): `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `email`, `unconfigured`.
- Log event: `service_token_refused`, level WARN, keys `event` and `reason` only.
- API settings: `comply.scheduler-auth.audience: ${COMPLY_SCHEDULER_AUDIENCE:}`, `comply.scheduler-auth.email: ${COMPLY_SCHEDULER_EMAIL:}`.
- Worker settings: `comply.push-auth.audience: ${COMPLY_PUSH_AUDIENCE:}`, `comply.push-auth.email: ${COMPLY_PUSH_EMAIL:}`.
- Scheduler routes: exactly `POST /internal/outbox/drain`, `POST /internal/disposition/run`, `POST /internal/derived-state/check`, matched on `request.getMethod()` and `request.getRequestURI()` with exact string equality.
- Scheduler principal: tenant `comply.operator-tenant-id`; subject `scheduler`; roles exactly `OUTBOX_RELAY`, `DATA_DISPOSER`, `DERIVED_STATE_CHECK`.
- Terraform audiences (D1): `scheduler_audience` default `"comply-api-scheduler"`; `push_audience` default `"comply-scan-worker-push"`.
- Test identities: `comply-scheduler@test-project.iam.gserviceaccount.com`, `comply-scan@test-project.iam.gserviceaccount.com`.
- Errors: no new codes. API refusal is the existing 401 `unauthenticated`; worker refusal is the existing 403.

---

### Task 1: `GoogleOidcVerifier` and the test token helper

**Files:**
- Create: `platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifier.java`
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/testing/OidcTestTokens.java`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifierTest.java`

**Interfaces:**
- Consumes: `TokenVerifier` (`newBuilder()`, `setAudience`, `setIssuer`, `setPublicKey`, `setClock(com.google.api.client.util.Clock)`, `build()`, `verify(String)` throwing `TokenVerifier.VerificationException`); `JsonWebSignature.parse(JsonFactory, String)`, `JsonWebSignature.signUsingRsaSha256(PrivateKey, JsonFactory, Header, Payload)`; `GsonFactory.getDefaultInstance()`.
- Produces:
  - `GoogleOidcVerifier.google(String audience, Set<String> allowedEmails)` — production key source (Google's certificates).
  - `GoogleOidcVerifier.withKey(String audience, Set<String> allowedEmails, PublicKey key, java.time.Clock clock)` — tests.
  - `Optional<String> verify(String token)` — the verified email, or empty after logging the refusal.
  - `Outcome check(String token)` — no logging; `Outcome(String email, Reason reason)`, exactly one non-null; `boolean isAccepted()`.
  - `enum Reason { MISSING, MALFORMED, SIGNATURE, ISSUER, AUDIENCE, EXPIRED, EMAIL, UNCONFIGURED }` with `String code()`.
  - `GoogleOidcVerifier.ISSUER = "https://accounts.google.com"`.
  - Test-jar: `OidcTestTokens.generate()`, `publicKey()`, `token(String audience, String email)`, `claims(String audience, String email)` (a fresh `JsonWebToken.Payload`), `sign(Payload)`, static `unsigned(Payload)`, constants `SCHEDULER_EMAIL`, `SCAN_EMAIL`.

- [ ] **Step 1: Write the test helper**

`OidcTestTokens.java` (package `io.github.mjh5153.comply.adapters.identity.testing`):

```java
/** Signs Google-shaped OIDC tokens with a key pair generated for the test run; nothing touches the network. */
@Implements({"SEC-01"})
public final class OidcTestTokens {
    public static final String SCHEDULER_EMAIL = "comply-scheduler@test-project.iam.gserviceaccount.com";
    public static final String SCAN_EMAIL = "comply-scan@test-project.iam.gserviceaccount.com";
    private static final JsonFactory JSON = GsonFactory.getDefaultInstance();
    private final KeyPair keys;

    private OidcTestTokens(KeyPair keys) {
        this.keys = keys;
    }

    public static OidcTestTokens generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return new OidcTestTokens(generator.generateKeyPair());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public PublicKey publicKey() {
        return keys.getPublic();
    }

    /** Claims as Cloud Scheduler and Pub/Sub send them: Google issuer, audience, ten minutes of life, verified email. */
    public static JsonWebToken.Payload claims(String audience, String email) {
        long now = Instant.now().getEpochSecond();
        JsonWebToken.Payload payload = new JsonWebToken.Payload()
                .setIssuer(GoogleOidcVerifier.ISSUER)
                .setAudience(audience)
                .setIssuedAtTimeSeconds(now)
                .setExpirationTimeSeconds(now + 600);
        payload.set("email", email);
        payload.set("email_verified", Boolean.TRUE);
        return payload;
    }

    public String token(String audience, String email) {
        return sign(claims(audience, email));
    }

    public String sign(JsonWebToken.Payload payload) {
        JsonWebSignature.Header header = new JsonWebSignature.Header().setAlgorithm("RS256").setType("JWT")
                .setKeyId("test-key");
        try {
            return JsonWebSignature.signUsingRsaSha256(keys.getPrivate(), JSON, header, payload);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An {@code alg: none} token with an empty signature segment. */
    public static String unsigned(JsonWebToken.Payload payload) {
        Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
        try {
            String header = url.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String body = url.encodeToString(JSON.toByteArray(payload));
            return header + "." + body + ".";
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
```

`claims` is static on purpose: a test can build claims, change one, and sign them with any `OidcTestTokens`.

- [ ] **Step 2: Write the failing test**

`GoogleOidcVerifierTest.java` (package `io.github.mjh5153.comply.adapters.identity`):

```java
@Implements({"SEC-01", "SEC-04"})
class GoogleOidcVerifierTest {
    static final String AUDIENCE = "comply-api-scheduler";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    final GoogleOidcVerifier verifier = GoogleOidcVerifier.withKey(AUDIENCE,
            Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(), Clock.systemUTC());

    @Test
    @Tag("SEC-01")
    void SEC01_aGoogleSignedTokenForTheAudienceAndAnAllowedVerifiedEmailIsAccepted() {
        String token = TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);

        GoogleOidcVerifier.Outcome outcome = verifier.check(token);

        assertThat(outcome.isAccepted()).isTrue();
        assertThat(outcome.email()).isEqualTo(OidcTestTokens.SCHEDULER_EMAIL);
        assertThat(outcome.reason()).isNull();
        assertThat(verifier.verify(token)).contains(OidcTestTokens.SCHEDULER_EMAIL);
        assertThat(verifier.verify("  " + token + " ")).as("surrounding blanks are stripped")
                .contains(OidcTestTokens.SCHEDULER_EMAIL);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_everyUnverifiableTokenIsRefusedWithItsReason() {
        String good = TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        String[] parts = good.split("\\.");
        String otherPayload = TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL).split("\\.")[1];
        long now = Instant.now().getEpochSecond();

        Map<String, Object[]> cases = new LinkedHashMap<>();
        cases.put("null", new Object[] {null, Reason.MISSING});
        cases.put("empty", new Object[] {"", Reason.MISSING});
        cases.put("blank", new Object[] {"   ", Reason.MISSING});
        cases.put("no dots", new Object[] {"not-a-jwt", Reason.MALFORMED});
        cases.put("payload not JSON", new Object[] {"e30.bm90LWpzb24.c2ln", Reason.MALFORMED});
        cases.put("alg none", new Object[] {
                OidcTestTokens.unsigned(OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL)),
                Reason.SIGNATURE});
        cases.put("another key", new Object[] {
                OidcTestTokens.generate().token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL), Reason.SIGNATURE});
        cases.put("payload swapped under the signature", new Object[] {
                parts[0] + "." + otherPayload + "." + parts[2], Reason.SIGNATURE});
        cases.put("other issuer", new Object[] {TOKENS.sign(
                OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL).setIssuer("https://evil.example")),
                Reason.ISSUER});
        cases.put("issuer without scheme", new Object[] {TOKENS.sign(
                OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL).setIssuer("accounts.google.com")),
                Reason.ISSUER});
        cases.put("wrong audience", new Object[] {
                TOKENS.token("https://comply-api.example", OidcTestTokens.SCHEDULER_EMAIL), Reason.AUDIENCE});
        cases.put("audience list", new Object[] {TOKENS.sign(OidcTestTokens.claims(AUDIENCE,
                OidcTestTokens.SCHEDULER_EMAIL).setAudience(List.of(AUDIENCE, "other"))), Reason.AUDIENCE});
        cases.put("expired", new Object[] {TOKENS.sign(OidcTestTokens.claims(AUDIENCE,
                OidcTestTokens.SCHEDULER_EMAIL).setExpirationTimeSeconds(now - 1)), Reason.EXPIRED});
        cases.put("no exp", new Object[] {TOKENS.sign(OidcTestTokens.claims(AUDIENCE,
                OidcTestTokens.SCHEDULER_EMAIL).setExpirationTimeSeconds(null)), Reason.EXPIRED});
        cases.put("email not allowed", new Object[] {
                TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL), Reason.EMAIL});
        JsonWebToken.Payload unverified = OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        unverified.set("email_verified", Boolean.FALSE);
        cases.put("email_verified false", new Object[] {TOKENS.sign(unverified), Reason.EMAIL});
        JsonWebToken.Payload verifiedAsText = OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        verifiedAsText.set("email_verified", "true");
        cases.put("email_verified as text", new Object[] {TOKENS.sign(verifiedAsText), Reason.EMAIL});
        JsonWebToken.Payload noVerifiedFlag = OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        noVerifiedFlag.remove("email_verified");
        cases.put("no email_verified", new Object[] {TOKENS.sign(noVerifiedFlag), Reason.EMAIL});
        JsonWebToken.Payload noEmail = OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        noEmail.remove("email");
        cases.put("no email", new Object[] {TOKENS.sign(noEmail), Reason.EMAIL});

        for (Map.Entry<String, Object[]> c : cases.entrySet()) {
            String token = (String) c.getValue()[0];
            GoogleOidcVerifier.Outcome outcome = verifier.check(token);
            assertThat(outcome.isAccepted()).as(c.getKey()).isFalse();
            assertThat(outcome.email()).as(c.getKey()).isNull();
            assertThat(outcome.reason()).as(c.getKey()).isEqualTo(c.getValue()[1]);
            assertThat(verifier.verify(token)).as(c.getKey()).isEmpty();
        }
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aVerifierWithoutAudienceOrAllowedEmailsRefusesEverything() {
        String good = TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        Map<String, GoogleOidcVerifier> unconfigured = new LinkedHashMap<>();
        unconfigured.put("blank audience", GoogleOidcVerifier.withKey(" ",
                Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(), Clock.systemUTC()));
        unconfigured.put("null audience", GoogleOidcVerifier.withKey(null,
                Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(), Clock.systemUTC()));
        unconfigured.put("no emails", GoogleOidcVerifier.withKey(AUDIENCE, Set.of(), TOKENS.publicKey(),
                Clock.systemUTC()));
        unconfigured.put("only a blank email", GoogleOidcVerifier.withKey(AUDIENCE, Set.of(" "),
                TOKENS.publicKey(), Clock.systemUTC()));
        unconfigured.put("google, blank audience", GoogleOidcVerifier.google("",
                Set.of(OidcTestTokens.SCHEDULER_EMAIL)));
        unconfigured.put("google, no emails", GoogleOidcVerifier.google(AUDIENCE, Set.of()));

        for (Map.Entry<String, GoogleOidcVerifier> c : unconfigured.entrySet()) {
            assertThat(c.getValue().check(good).reason()).as(c.getKey()).isEqualTo(Reason.UNCONFIGURED);
            assertThat(c.getValue().verify(good)).as(c.getKey()).isEmpty();
        }
        assertThat(Arrays.stream(Reason.values()).map(Reason::code)).containsExactly("missing", "malformed",
                "signature", "issuer", "audience", "expired", "email", "unconfigured");
    }

    @Test
    @Tag("SEC-04")
    void SEC04_expiryUsesTheInjectedClockWithNoSkew() {
        JsonWebToken.Payload claims = OidcTestTokens.claims(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        long exp = claims.getExpirationTimeSeconds();
        String token = TOKENS.sign(claims);
        GoogleOidcVerifier justBefore = GoogleOidcVerifier.withKey(AUDIENCE, Set.of(OidcTestTokens.SCHEDULER_EMAIL),
                TOKENS.publicKey(), Clock.fixed(Instant.ofEpochSecond(exp - 1), ZoneOffset.UTC));
        GoogleOidcVerifier atExpiry = GoogleOidcVerifier.withKey(AUDIENCE, Set.of(OidcTestTokens.SCHEDULER_EMAIL),
                TOKENS.publicKey(), Clock.fixed(Instant.ofEpochSecond(exp), ZoneOffset.UTC));

        assertThat(justBefore.check(token).isAccepted()).isTrue();
        assertThat(atExpiry.check(token).reason()).isEqualTo(Reason.EXPIRED);
    }
}
```

Import `io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier.Reason`. The expiry test reads `exp` back from the claims it signs, so the clock boundaries are exact.

- [ ] **Step 3: Run the test to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=GoogleOidcVerifierTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class GoogleOidcVerifier`.

- [ ] **Step 4: Write the implementation**

`GoogleOidcVerifier.java`:

```java
/**
 * Verifies a Google-signed OIDC token from a service account (Cloud Scheduler, Pub/Sub push): RS256 signature,
 * issuer, exact audience, a present and unexpired exp (no skew), email_verified true, and an allowed email. Every
 * other input fails closed. A refusal is logged as service_token_refused with a reason code only; the token and its
 * claims are never logged (SEC-01, SEC-04).
 */
@Implements({"SEC-01", "SEC-04"})
public final class GoogleOidcVerifier {
    public static final String ISSUER = "https://accounts.google.com";
    private static final Logger LOG = LoggerFactory.getLogger(GoogleOidcVerifier.class);
    private static final JsonFactory JSON = GsonFactory.getDefaultInstance();

    /** Why a token was refused. The log value is {@link #code()}. */
    public enum Reason {
        MISSING, MALFORMED, SIGNATURE, ISSUER, AUDIENCE, EXPIRED, EMAIL, UNCONFIGURED;

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The verified email, or the reason the token was refused; exactly one is non-null. */
    public record Outcome(String email, Reason reason) {
        public Outcome {
            if ((email == null) == (reason == null)) {
                throw new IllegalArgumentException("exactly one of email and reason");
            }
        }

        public boolean isAccepted() {
            return email != null;
        }
    }

    private final String audience;
    private final Set<String> allowedEmails;
    private final Clock clock;
    private final TokenVerifier tokenVerifier;

    private GoogleOidcVerifier(String audience, Set<String> allowedEmails, PublicKey key, Clock clock) {
        this.audience = audience == null ? "" : audience.strip();
        this.allowedEmails = allowedEmails == null ? Set.of() : allowedEmails.stream()
                .filter(e -> e != null && !e.isBlank()).map(String::strip).collect(Collectors.toUnmodifiableSet());
        this.clock = Objects.requireNonNull(clock, "clock");
        if (this.audience.isEmpty() || this.allowedEmails.isEmpty()) {
            this.tokenVerifier = null;
        } else {
            TokenVerifier.Builder builder = TokenVerifier.newBuilder().setAudience(this.audience).setIssuer(ISSUER)
                    .setClock(clock::millis);
            if (key != null) {
                builder.setPublicKey(key);
            }
            this.tokenVerifier = builder.build();
        }
    }

    /** Production: Google's published certificates, fetched and cached by the library. */
    public static GoogleOidcVerifier google(String audience, Set<String> allowedEmails) {
        return new GoogleOidcVerifier(audience, allowedEmails, null, Clock.systemUTC());
    }

    /** Tests: a fixed public key, so verification never touches the network. */
    public static GoogleOidcVerifier withKey(String audience, Set<String> allowedEmails, PublicKey key, Clock clock) {
        return new GoogleOidcVerifier(audience, allowedEmails, Objects.requireNonNull(key, "key"), clock);
    }

    /** The verified email, or empty after logging the refusal reason. */
    public Optional<String> verify(String token) {
        Outcome outcome = check(token);
        if (!outcome.isAccepted()) {
            LOG.warn("service token refused", kv("event", "service_token_refused"),
                    kv("reason", outcome.reason().code()));
            return Optional.empty();
        }
        return Optional.of(outcome.email());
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
        if (!ISSUER.equals(claims.getIssuer())) {
            return refused(Reason.ISSUER);
        }
        if (!audience.equals(claims.getAudience())) {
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
        if (!Boolean.TRUE.equals(claims.get("email_verified"))) {
            return refused(Reason.EMAIL);
        }
        Object email = claims.get("email");
        if (!(email instanceof String address) || !allowedEmails.contains(address)) {
            return refused(Reason.EMAIL);
        }
        return new Outcome(address, null);
    }

    private static Outcome refused(Reason reason) {
        return new Outcome(null, reason);
    }
}
```

Imports: `com.google.api.client.json.JsonFactory`, `com.google.api.client.json.gson.GsonFactory`, `com.google.api.client.json.webtoken.JsonWebSignature`, `com.google.api.client.json.webtoken.JsonWebToken`, `com.google.auth.oauth2.TokenVerifier`, `static net.logstash.logback.argument.StructuredArguments.kv`, `org.slf4j.Logger`, `org.slf4j.LoggerFactory`, `java.time.Clock`, `java.security.PublicKey`, `java.io.IOException`, `java.util.*`, `java.util.stream.Collectors`.

- [ ] **Step 5: Run the test to verify it passes**

Run the Step 3 command. Expected: `Tests run: 4, Failures: 0, Errors: 0`. If the `alg none` case reports `MALFORMED` instead of `SIGNATURE`, the empty third segment failed to parse; stop and report it rather than changing the expected reason.

- [ ] **Step 6: Run the full build and commit**

Run the normal full build. Expected: `BUILD SUCCESS`.

```bash
git add platform/comply-adapters/src/main/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifier.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/testing/OidcTestTokens.java
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/identity/GoogleOidcVerifierTest.java
git commit -m "Verify Google OIDC tokens from service accounts"
```

---

### Task 2: API — the scheduler principal on the three internal routes

**Files:**
- Create: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/security/SchedulerCallerAuthenticator.java`
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/security/BearerAuthenticationFilter.java` (constructor and the token lookup in `doFilterInternal`)
- Modify: `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/RuntimeConfiguration.java` (new verifier bean; `bearerAuthenticationFilter` method)
- Modify: `platform/comply-api/src/main/resources/application.yaml` (under `comply:`, after `operator-tenant-id`)
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/security/SchedulerCallerAuthenticatorTest.java`
- Test: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/SchedulerAuthIT.java`

**Interfaces:**
- Consumes (Task 1): `GoogleOidcVerifier.google(String, Set<String>)`, `GoogleOidcVerifier.withKey(String, Set<String>, PublicKey, Clock)`, `Optional<String> verify(String)`; test-jar `OidcTestTokens`.
- Consumes (existing): `TenantAuthenticator.authenticate(String) -> Optional<AuthenticatedPrincipal>`; `new AuthenticatedPrincipal(TenantId, String, Set<String>)`; `TenantId.of(String)` (throws `IllegalArgumentException` when not a UUID); `ScanIntake.send(TestRestTemplate, HttpMethod, String path, String bearer, String json, String key)` (sets `Authorization: Bearer <bearer>`); `ApiTestDatabase.OPERATOR_TENANT` (a `TenantId`; `ApiTestDatabase.register` sets `COMPLY_OPERATOR_TENANT_ID` to it); `DerivedStateCheckIT.publishAndAudit()`; `LogCapture.start()`, `events(String)`, `stop()`.
- Produces: `SchedulerCallerAuthenticator(GoogleOidcVerifier verifier, String operatorTenantId)`, `static boolean appliesTo(String method, String path)`, constants `SUBJECT = "scheduler"`, `ROLES`; `BearerAuthenticationFilter(TenantAuthenticator, SchedulerCallerAuthenticator, ObjectMapper)`; bean `GoogleOidcVerifier schedulerTokenVerifier`.

- [ ] **Step 1: Write the failing unit test**

`SchedulerCallerAuthenticatorTest.java` (package `io.github.mjh5153.comply.runtime.api.security`):

```java
@Implements({"SEC-01", "SEC-04", "SCAN-23"})
class SchedulerCallerAuthenticatorTest {
    static final String AUDIENCE = "comply-api-scheduler";
    static final String OPERATOR = "0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    static final GoogleOidcVerifier VERIFIER = GoogleOidcVerifier.withKey(AUDIENCE,
            Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(), Clock.systemUTC());

    @Test
    @Tag("SEC-01")
    @Tag("SCAN-23")
    void SEC01_SCAN23_aVerifiedSchedulerTokenIsTheOperatorTenantWithExactlyTheThreeInternalRoles() {
        SchedulerCallerAuthenticator scheduler = new SchedulerCallerAuthenticator(VERIFIER, OPERATOR);

        AuthenticatedPrincipal principal = scheduler
                .authenticate(TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL)).orElseThrow();

        assertThat(principal.tenantId()).isEqualTo(TenantId.of(OPERATOR));
        assertThat(principal.subjectRef()).isEqualTo("scheduler");
        assertThat(principal.roles()).containsExactlyInAnyOrder("OUTBOX_RELAY", "DATA_DISPOSER",
                "DERIVED_STATE_CHECK");
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_onlyTheThreeInternalPostRoutesConsultTheScheduler() {
        assertThat(SchedulerCallerAuthenticator.appliesTo("POST", "/internal/outbox/drain")).isTrue();
        assertThat(SchedulerCallerAuthenticator.appliesTo("POST", "/internal/disposition/run")).isTrue();
        assertThat(SchedulerCallerAuthenticator.appliesTo("POST", "/internal/derived-state/check")).isTrue();

        Map<String, String[]> others = new LinkedHashMap<>();
        others.put("GET on a scheduler route", new String[] {"GET", "/internal/outbox/drain"});
        others.put("lowercase method", new String[] {"post", "/internal/outbox/drain"});
        others.put("trailing slash", new String[] {"POST", "/internal/outbox/drain/"});
        others.put("path parameter", new String[] {"POST", "/internal/outbox/drain;x=1"});
        others.put("double slash", new String[] {"POST", "/internal//outbox/drain"});
        others.put("prefix only", new String[] {"POST", "/internal/outbox"});
        others.put("tenant deletion", new String[] {"POST", "/v1/admin/tenants/" + OPERATOR + "/deletion"});
        others.put("legal hold", new String[] {"POST", "/v1/admin/tenants/" + OPERATOR + "/holds"});
        others.put("replay", new String[] {"POST", "/v1/admin/scans/" + OPERATOR + "/replay"});
        others.put("null method", new String[] {null, "/internal/outbox/drain"});
        others.put("null path", new String[] {"POST", null});
        for (Map.Entry<String, String[]> c : others.entrySet()) {
            assertThat(SchedulerCallerAuthenticator.appliesTo(c.getValue()[0], c.getValue()[1]))
                    .as(c.getKey()).isFalse();
        }
    }

    @Test
    @Tag("SEC-04")
    void SEC04_noPrincipalWithoutAValidOperatorTenantOrAVerifiedToken() {
        String good = TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        for (String tenant : new String[] {null, "", "  ", "not-a-uuid"}) {
            assertThat(new SchedulerCallerAuthenticator(VERIFIER, tenant).authenticate(good)).as(tenant).isEmpty();
        }
        SchedulerCallerAuthenticator scheduler = new SchedulerCallerAuthenticator(VERIFIER, OPERATOR);
        assertThat(scheduler.authenticate(TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL))).isEmpty();
        assertThat(scheduler.authenticate(TOKENS.token("https://other.example", OidcTestTokens.SCHEDULER_EMAIL)))
                .isEmpty();
        assertThat(scheduler.authenticate("test:" + OPERATOR + ":ops:DATA_DISPOSER")).isEmpty();
        assertThat(new SchedulerCallerAuthenticator(GoogleOidcVerifier.google("", Set.of()), OPERATOR)
                .authenticate(good)).isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aRefusedTokenIsLoggedByReasonOnlyNeverByValue() {
        String wrongAudience = TOKENS.token("https://other.example", OidcTestTokens.SCHEDULER_EMAIL);
        LogCapture logs = LogCapture.start();
        try {
            new SchedulerCallerAuthenticator(VERIFIER, OPERATOR).authenticate(wrongAudience);
            assertThat(logs.events("service_token_refused")).singleElement().satisfies(e -> {
                assertThat(e).containsEntry("reason", "audience");
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains(wrongAudience));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains(OidcTestTokens.SCHEDULER_EMAIL));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("other.example"));
            });
        } finally {
            logs.stop();
        }
    }
}
```

`LogCapture` is `io.github.mjh5153.comply.runtime.api.testing.LogCapture`.

- [ ] **Step 2: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am test -Dtest=SchedulerCallerAuthenticatorTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class SchedulerCallerAuthenticator`.

- [ ] **Step 3: Write `SchedulerCallerAuthenticator`**

```java
/**
 * Turns a verified Cloud Scheduler OIDC token into the operator-tenant principal that runs the three internal jobs
 * (SEC-01, SCAN-23, TB6). It is consulted only on the exact routes {@link #appliesTo} names: DATA_DISPOSER also
 * authorizes legal holds and tenant deletion, so the scheduler identity must never reach those. An unset or malformed
 * operator tenant, or any token the verifier refuses, gives no principal (SEC-04). Not a Spring bean: the API's one
 * TenantAuthenticator bean stays the tenant sign-in authenticator.
 */
@Implements({"SEC-01", "SEC-04", "SCAN-23"})
public final class SchedulerCallerAuthenticator implements TenantAuthenticator {
    public static final String SUBJECT = "scheduler";
    public static final Set<String> ROLES = Set.of("OUTBOX_RELAY", "DATA_DISPOSER", "DERIVED_STATE_CHECK");
    static final Set<String> ROUTES = Set.of("/internal/outbox/drain", "/internal/disposition/run",
            "/internal/derived-state/check");

    private final GoogleOidcVerifier verifier;
    private final TenantId operatorTenant;

    public SchedulerCallerAuthenticator(GoogleOidcVerifier verifier, String operatorTenantId) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.operatorTenant = parse(operatorTenantId);
    }

    /** True only for POST on one of the three scheduler routes, compared as exact strings. */
    public static boolean appliesTo(String method, String path) {
        return "POST".equals(method) && path != null && ROUTES.contains(path);
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        if (operatorTenant == null) {
            return Optional.empty();
        }
        return verifier.verify(bearerToken).map(email -> new AuthenticatedPrincipal(operatorTenant, SUBJECT, ROLES));
    }

    private static TenantId parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return TenantId.of(value.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
```

- [ ] **Step 4: Change `BearerAuthenticationFilter`**

Add the field and constructor parameter, and replace the principal lookup. The rest of the class is unchanged.

```java
    private final TenantAuthenticator authenticator;
    private final SchedulerCallerAuthenticator scheduler;
    private final ObjectMapper mapper;

    public BearerAuthenticationFilter(TenantAuthenticator authenticator, SchedulerCallerAuthenticator scheduler,
            ObjectMapper mapper) {
        this.authenticator = authenticator;
        this.scheduler = scheduler;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        String token = header != null && header.startsWith("Bearer ") ? header.substring(7).strip() : null;
        Optional<AuthenticatedPrincipal> principal = Optional.empty();
        if (token != null && SchedulerCallerAuthenticator.appliesTo(request.getMethod(), request.getRequestURI())) {
            // TB6: on the scheduler's own routes a verified scheduler token is tried first; otherwise the tenant
            // sign-in authenticator decides, as on every other route.
            principal = scheduler.authenticate(token);
        }
        if (principal.isEmpty() && token != null) {
            principal = authenticator.authenticate(token);
        }
        if (principal.isEmpty()) {
            // ... unchanged from here: WWW-Authenticate, 401 unauthenticated, return
```

Update the class Javadoc to: `/** Binds TenantContext from the validated identity for the duration of the request (SEC-01, SEC-04, INV-07). On the three scheduler routes a verified scheduler token is tried before the tenant authenticator (TB6). */` and add `SCAN-23` to its `@Implements`.

- [ ] **Step 5: Wire it in `RuntimeConfiguration`**

Add the verifier bean and change the filter registration method:

```java
    /** The scheduler's Google OIDC token check; unset settings give a verifier that refuses everything (SEC-04). */
    @Bean
    GoogleOidcVerifier schedulerTokenVerifier(@Value("${comply.scheduler-auth.audience:}") String audience,
            @Value("${comply.scheduler-auth.email:}") String email) {
        return GoogleOidcVerifier.google(audience, email.isBlank() ? Set.of() : Set.of(email.strip()));
    }

    @Bean
    FilterRegistrationBean<BearerAuthenticationFilter> bearerAuthenticationFilter(
            TenantAuthenticator authenticator, GoogleOidcVerifier schedulerTokenVerifier,
            @Value("${comply.operator-tenant-id:}") String operatorTenantId, ObjectMapper objectMapper) {
        SchedulerCallerAuthenticator scheduler = new SchedulerCallerAuthenticator(schedulerTokenVerifier,
                operatorTenantId);
        FilterRegistrationBean<BearerAuthenticationFilter> registration = new FilterRegistrationBean<>(
                new BearerAuthenticationFilter(authenticator, scheduler, objectMapper));
        registration.addUrlPatterns("/v1/*", "/internal/outbox/*", "/internal/disposition/*",
                "/internal/derived-state/*");
        registration.setOrder(AUTHENTICATION_ORDER);
        return registration;
    }
```

Add `SEC-01` and `SCAN-23` to `RuntimeConfiguration`'s `@Implements` if they are not already there.

`application.yaml`, under `comply:` directly after `operator-tenant-id`:

```yaml
  # The Cloud Scheduler caller (TB6): the audience its OIDC token carries and its service account email. Either unset
  # means no scheduler call is accepted.
  scheduler-auth:
    audience: ${COMPLY_SCHEDULER_AUDIENCE:}
    email: ${COMPLY_SCHEDULER_EMAIL:}
```

If the file's first-line `# implements:` comment exists, add `SEC-01` to it.

- [ ] **Step 6: Run the unit test to verify it passes**

Run the Step 2 command. Expected: `Tests run: 4, Failures: 0, Errors: 0`.

- [ ] **Step 7: Write the integration test**

`SchedulerAuthIT.java` (package `io.github.mjh5153.comply.runtime.api`):

```java
/** The scheduler's Google OIDC token through the real filter chain, with a test signing key (no network). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(SchedulerAuthIT.SignedSchedulerTokens.class)
@Implements({"SEC-01", "SEC-04", "SCAN-23"})
class SchedulerAuthIT {
    static final String AUDIENCE = "comply-api-scheduler";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();

    @TestConfiguration(proxyBeanMethods = false)
    static class SignedSchedulerTokens {
        @Bean
        @Primary
        GoogleOidcVerifier testSchedulerTokenVerifier() {
            return GoogleOidcVerifier.withKey(AUDIENCE, Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(),
                    Clock.systemUTC());
        }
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
    @Tag("SCAN-23")
    void SEC01_SCAN23_aVerifiedSchedulerTokenRunsTheDerivedStateCheck() {
        DerivedStateCheckIT.publishAndAudit();

        ResponseEntity<String> response = post("/internal/derived-state/check",
                TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL));

        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_theSchedulerTokenIsUnauthorizedOffItsOwnRoutes() {
        String token = TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        String tenant = ApiTestDatabase.OPERATOR_TENANT.value().toString();

        ResponseEntity<String> deletion = post("/v1/admin/tenants/" + tenant + "/deletion", token);
        assertThat(deletion.getStatusCode().value()).as(deletion.getBody()).isEqualTo(401);
        ResponseEntity<String> hold = post("/v1/admin/tenants/" + tenant + "/holds", token);
        assertThat(hold.getStatusCode().value()).as(hold.getBody()).isEqualTo(401);
        ResponseEntity<String> wrongMethod = ScanIntake.send(http, HttpMethod.GET, "/internal/derived-state/check",
                token, null, null);
        assertThat(wrongMethod.getStatusCode().value()).as(wrongMethod.getBody()).isEqualTo(401);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_aTokenForAnotherAudienceIdentityOrKeyIsUnauthorizedOnTheDrain() {
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("wrong audience", TOKENS.token("https://comply-api.example", OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("scan identity", TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL));
        refused.put("another key", OidcTestTokens.generate().token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL));
        for (Map.Entry<String, String> c : refused.entrySet()) {
            ResponseEntity<String> response = post("/internal/outbox/drain", c.getValue());
            assertThat(response.getStatusCode().value()).as(c.getKey()).isEqualTo(401);
            assertThat(response.getHeaders().getFirst("WWW-Authenticate")).as(c.getKey()).isEqualTo("Bearer");
        }
    }
}
```

The existing internal-route ITs (`OutboxDrainIT`, `DispositionApiIT`, `DerivedStateCheckIT`, `DispositionUnconfiguredApiIT`, `OutboxDrainAgeIT`) are not edited: their test tenant tokens fail the scheduler check and then pass the `TenantAuthenticator` fallback.

- [ ] **Step 8: Run the integration test**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=SchedulerAuthIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: `Tests run: 3, Failures: 0, Errors: 0`.

- [ ] **Step 9: Run the full build and commit**

Run the normal full build. Expected: `BUILD SUCCESS`, including the unchanged internal-route ITs and `ArchitectureTest`.

```bash
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/security/SchedulerCallerAuthenticator.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/security/BearerAuthenticationFilter.java
git add platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/config/RuntimeConfiguration.java
git add platform/comply-api/src/main/resources/application.yaml
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/security/SchedulerCallerAuthenticatorTest.java
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/SchedulerAuthIT.java
git commit -m "Accept the scheduler's Google token on the three internal routes"
```

---

### Task 3: Worker — accept pushes from the `scan` identity

**Files:**
- Create: `platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/security/GoogleOidcPushAuthenticator.java`
- Modify: `platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/WorkerConfiguration.java:88-92`
- Modify: `platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/security/PushAuthenticator.java` and `DenyAllPushAuthenticator.java` (Javadoc only)
- Modify: `platform/comply-scan-worker/src/main/resources/application.yaml` (under `comply:`, after `tenant-ref-key`)
- Test: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/security/GoogleOidcPushAuthenticatorTest.java`
- Test: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/PushAuthenticatorWiringTest.java`
- Test: `platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/SignedPushIT.java`

**Interfaces:**
- Consumes (Task 1): `GoogleOidcVerifier.google`, `GoogleOidcVerifier.withKey`, `verify(String)`; test-jar `OidcTestTokens`.
- Consumes (existing): `PushAuthenticator.accept(String authorizationHeader)`; `WorkerTestSupport.workerDatabase(registry)`, `publishRuleset()`, `queuedScan(Published)` returning `Seeded` (`scanId()`, `message()`), `envelope(ScanRequested)`, `post(TestRestTemplate, String body, String authorization)` returning the status, `scanRow(UUID)`; `ScanSeeds.retireActiveScans(DB.admin())`.
- Produces: `GoogleOidcPushAuthenticator(GoogleOidcVerifier)`; package-private `static PushAuthenticator WorkerConfiguration.pushAuthenticatorFor(String audience, String email)`.

- [ ] **Step 1: Write the failing unit tests**

`GoogleOidcPushAuthenticatorTest.java` (package `io.github.mjh5153.comply.runtime.worker.security`):

```java
@Implements({"REL-06", "SEC-01"})
class GoogleOidcPushAuthenticatorTest {
    static final String AUDIENCE = "comply-scan-worker-push";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();

    @Test
    @Tag("REL-06")
    @Tag("SEC-01")
    void REL06_SEC01_onlyABearerTokenOfTheScanIdentityForTheWorkerAudienceIsAccepted() {
        PushAuthenticator push = new GoogleOidcPushAuthenticator(GoogleOidcVerifier.withKey(AUDIENCE,
                Set.of(OidcTestTokens.SCAN_EMAIL), TOKENS.publicKey(), Clock.systemUTC()));
        String scan = TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL);

        assertThat(push.accept("Bearer " + scan)).isTrue();

        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("null", null);
        refused.put("empty", "");
        refused.put("no scheme", scan);
        refused.put("lowercase scheme", "bearer " + scan);
        refused.put("scheme only", "Bearer ");
        refused.put("scheduler identity", "Bearer " + TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("wrong audience", "Bearer " + TOKENS.token("https://comply-scan-worker.example",
                OidcTestTokens.SCAN_EMAIL));
        refused.put("another key", "Bearer " + OidcTestTokens.generate().token(AUDIENCE, OidcTestTokens.SCAN_EMAIL));
        refused.put("old test header", "Bearer test-push");
        for (Map.Entry<String, String> c : refused.entrySet()) {
            assertThat(push.accept(c.getValue())).as(c.getKey()).isFalse();
        }
    }
}
```

`PushAuthenticatorWiringTest.java` (package `io.github.mjh5153.comply.runtime.worker`):

```java
@Implements({"REL-06", "SEC-04"})
class PushAuthenticatorWiringTest {
    @Test
    @Tag("REL-06")
    @Tag("SEC-04")
    void REL06_SEC04_theWorkerRefusesEveryPushUnlessBothPushSettingsAreSet() {
        String[][] unset = {{"", ""}, {"comply-scan-worker-push", ""}, {"", OidcTestTokens.SCAN_EMAIL},
                {" ", OidcTestTokens.SCAN_EMAIL}, {"comply-scan-worker-push", "  "}, {null, null}};
        for (String[] settings : unset) {
            assertThat(WorkerConfiguration.pushAuthenticatorFor(settings[0], settings[1]))
                    .as(Arrays.toString(settings)).isInstanceOf(DenyAllPushAuthenticator.class);
        }
        assertThat(WorkerConfiguration.pushAuthenticatorFor("comply-scan-worker-push", OidcTestTokens.SCAN_EMAIL))
                .isInstanceOf(GoogleOidcPushAuthenticator.class);
    }
}
```

No network: `GoogleOidcVerifier.google(...)` fetches nothing until a token arrives, and this test sends none.

- [ ] **Step 2: Run them to verify they fail**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am test '-Dtest=GoogleOidcPushAuthenticatorTest,PushAuthenticatorWiringTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: compilation failure, `cannot find symbol: class GoogleOidcPushAuthenticator`.

- [ ] **Step 3: Write the implementation**

`GoogleOidcPushAuthenticator.java`:

```java
/**
 * Accepts a push only when its Authorization header is {@code Bearer <token>} and the token is a Google OIDC token
 * of the Pub/Sub push identity (the scan service account) for the worker's audience (REL-06, TB5). Everything else
 * is refused (SEC-04).
 */
@Implements({"REL-06", "SEC-01", "SEC-04"})
public final class GoogleOidcPushAuthenticator implements PushAuthenticator {
    private final GoogleOidcVerifier verifier;

    public GoogleOidcPushAuthenticator(GoogleOidcVerifier verifier) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
    }

    @Override
    public boolean accept(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return false;
        }
        return verifier.verify(authorizationHeader.substring(7)).isPresent();
    }
}
```

`WorkerConfiguration.java` — replace the bean at lines 88-92:

```java
    @Bean
    @ConditionalOnMissingBean(PushAuthenticator.class)
    PushAuthenticator pushAuthenticator(@Value("${comply.push-auth.audience:}") String audience,
            @Value("${comply.push-auth.email:}") String email) {
        return pushAuthenticatorFor(audience, email);
    }

    /** Both settings set: verify the push identity's Google token. Either unset: refuse every push (SEC-04). */
    static PushAuthenticator pushAuthenticatorFor(String audience, String email) {
        if (audience == null || audience.isBlank() || email == null || email.isBlank()) {
            return new DenyAllPushAuthenticator();
        }
        return new GoogleOidcPushAuthenticator(GoogleOidcVerifier.google(audience.strip(), Set.of(email.strip())));
    }
```

Add `REL-06` and `SEC-01` to `WorkerConfiguration`'s `@Implements`.

Javadoc updates (wording only, no code change):
- `PushAuthenticator`: replace "The verifier of the Pub/Sub OIDC token is written with the deployment; until then {@link DenyAllPushAuthenticator} refuses everything." with "{@link GoogleOidcPushAuthenticator} verifies the Pub/Sub OIDC token when the push settings are set; otherwise {@link DenyAllPushAuthenticator} refuses everything."
- `DenyAllPushAuthenticator`: replace "The default until the Pub/Sub token verifier exists" with "The default when the push audience or email is unset".

`application.yaml`, under `comply:` directly after `tenant-ref-key`:

```yaml
  # The Pub/Sub push caller (TB5): the audience its OIDC token carries and the push service account email. Either
  # unset means every push is refused.
  push-auth:
    audience: ${COMPLY_PUSH_AUDIENCE:}
    email: ${COMPLY_PUSH_EMAIL:}
```

Add `REL-06` and `SEC-01` to the file's first-line `# implements:` comment.

- [ ] **Step 4: Run the unit tests to verify they pass**

Run the Step 2 command. Expected: `Tests run: 2, Failures: 0, Errors: 0`.

- [ ] **Step 5: Write the integration test**

`SignedPushIT.java` (package `io.github.mjh5153.comply.runtime.worker`):

```java
/** A Pub/Sub push signed as the scan identity runs the scan; the scheduler's token is refused (no network). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SignedPushIT.SignedPush.class)
@Implements({"REL-06", "SEC-01"})
class SignedPushIT {
    static final String AUDIENCE = "comply-scan-worker-push";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    static Published published;

    @TestConfiguration(proxyBeanMethods = false)
    static class SignedPush {
        @Bean
        @Primary
        PushAuthenticator signedPushAuthenticator() {
            return new GoogleOidcPushAuthenticator(GoogleOidcVerifier.withKey(AUDIENCE,
                    Set.of(OidcTestTokens.SCAN_EMAIL), TOKENS.publicKey(), Clock.systemUTC()));
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @BeforeAll
    static void publish() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
        published = WorkerTestSupport.publishRuleset();
    }

    @AfterEach
    void leaveNothingActive() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @Tag("REL-06")
    @Tag("SEC-01")
    void REL06_SEC01_aPushSignedAsTheScanIdentityRunsAndOtherTokensAreRefused() {
        Seeded seeded = WorkerTestSupport.queuedScan(published);
        String body = WorkerTestSupport.envelope(seeded.message());

        assertThat(WorkerTestSupport.post(http, body,
                "Bearer " + TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL))).as("scheduler").isEqualTo(403);
        assertThat(WorkerTestSupport.post(http, body,
                "Bearer " + TOKENS.token("https://comply-scan-worker.example", OidcTestTokens.SCAN_EMAIL)))
                .as("wrong audience").isEqualTo(403);
        assertThat(WorkerTestSupport.post(http, body, TestPushAuthenticator.HEADER)).as("old test header")
                .isEqualTo(403);
        assertThat(WorkerTestSupport.scanRow(seeded.scanId()).get("status")).isEqualTo("QUEUED");

        assertThat(WorkerTestSupport.post(http, body, "Bearer " + TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL)))
                .isEqualTo(204);
        assertThat(WorkerTestSupport.scanRow(seeded.scanId()).get("status")).isEqualTo("COMPLETED");
    }
}
```

The test bean is `@Primary` because `@ConditionalOnMissingBean` on a regular configuration class is order-sensitive; the existing `TestPushAuthenticator` does the same. Existing worker ITs are not edited.

- [ ] **Step 6: Run the integration test**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-scan-worker -am verify -Dit.test=SignedPushIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: `Tests run: 1, Failures: 0, Errors: 0`.

- [ ] **Step 7: Run the full build and commit**

Run the normal full build. Expected: `BUILD SUCCESS`.

```bash
git add platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/security/GoogleOidcPushAuthenticator.java
git add platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/security/PushAuthenticator.java
git add platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/security/DenyAllPushAuthenticator.java
git add platform/comply-scan-worker/src/main/java/io/github/mjh5153/comply/runtime/worker/WorkerConfiguration.java
git add platform/comply-scan-worker/src/main/resources/application.yaml
git add platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/security/GoogleOidcPushAuthenticatorTest.java
git add platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/PushAuthenticatorWiringTest.java
git add platform/comply-scan-worker/src/test/java/io/github/mjh5153/comply/runtime/worker/SignedPushIT.java
git commit -m "Accept Pub/Sub pushes signed as the scan identity"
```

---

### Task 4: Terraform — audiences and caller identities

**Files:**
- Modify: `infra/terraform/modules/cloudrun-service/main.tf` (new variable after `env_from_sm`; one attribute in `google_cloud_run_v2_service.this`; first-line marker)
- Modify: `infra/terraform/modules/comply-stack/main.tf` (two variables after `outbox_age_alert_seconds`; `module "api"`, `module "scan_worker"`, `module "pubsub"`; the `audience` line of the three scheduler jobs at ~283, ~309, ~336; first-line marker)
- Modify: `infra/terraform/modules/pubsub/variables.tf` (new variable) and `infra/terraform/modules/pubsub/main.tf` (`oidc_token` block, ~49)
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java` (one new test; the two D1 assertion changes at lines 148 and 504)

**Interfaces:**
- Consumes: `InfraPolicyTest.module(String)`, `block(String text, String header)` (asserts the header occurs once), `assertSetting(String text, String key, String value)`; `TF` path constant.
- Produces: Terraform variables `scheduler_audience`, `push_audience` (comply-stack), `push_audience` (pubsub), `custom_audiences` (cloudrun-service).

- [ ] **Step 1: Write the failing test and change the two D1 assertions**

In `InfraPolicyTest`, change exactly these two lines (D1; listed in the addendum):
- line 148 (disposition job): `assertSetting(job, "audience", "module.api.uri");` → `assertSetting(job, "audience", "var.scheduler_audience");`
- line 504 (derived-state job): the same change.

Add this test after `DATA42_theDerivedStateCheckRunsDailyWithoutRetries`:

```java
    @Test
    @Tag("SEC-01")
    @Tag("REL-06")
    @Tag("SCAN-23")
    void SEC01_REL06_SCAN23_eachServiceKnowsItsCallersFixedAudienceAndIdentity() throws IOException {
        String stack = module("comply-stack");
        assertSetting(block(stack, "variable \"scheduler_audience\""), "default", "\"comply-api-scheduler\"");
        assertSetting(block(stack, "variable \"push_audience\""), "default", "\"comply-scan-worker-push\"");

        // The API accepts the scheduler's fixed audience and knows the scheduler identity.
        String api = block(stack, "module \"api\"");
        assertSetting(api, "custom_audiences", "[var.scheduler_audience]");
        assertSetting(block(api, "env = {"), "COMPLY_SCHEDULER_AUDIENCE", "var.scheduler_audience");
        assertSetting(block(api, "env = {"), "COMPLY_SCHEDULER_EMAIL", "module.iam.emails[\"scheduler\"]");
        for (String job : List.of("outbox_drain", "disposition_run", "derived_state_check")) {
            String oidc = block(block(stack, "resource \"google_cloud_scheduler_job\" \"" + job + "\""),
                    "oidc_token {");
            assertSetting(oidc, "audience", "var.scheduler_audience");
            assertSetting(oidc, "service_account_email", "module.iam.emails[\"scheduler\"]");
        }

        // The worker accepts the push audience and knows the push identity.
        String worker = block(stack, "module \"scan_worker\"");
        assertSetting(worker, "custom_audiences", "[var.push_audience]");
        assertSetting(block(worker, "env = {"), "COMPLY_PUSH_AUDIENCE", "var.push_audience");
        assertSetting(block(worker, "env = {"), "COMPLY_PUSH_EMAIL", "module.iam.emails[\"scan\"]");
        assertSetting(block(stack, "module \"pubsub\""), "push_audience", "var.push_audience");
        assertSetting(block(stack, "module \"pubsub\""), "push_service_account_email", "module.iam.emails[\"scan\"]");
        String push = block(module("pubsub"), "oidc_token {");
        assertSetting(push, "audience", "var.push_audience");
        assertSetting(push, "service_account_email", "var.push_service_account_email");
        assertThat(Files.readString(TF.resolve("modules").resolve("pubsub").resolve("variables.tf")))
                .contains("variable \"push_audience\"");

        // The shared service module passes the list through.
        String run = module("cloudrun-service");
        assertThat(run).contains("variable \"custom_audiences\"");
        assertSetting(block(run, "resource \"google_cloud_run_v2_service\" \"this\""), "custom_audiences",
                "var.custom_audiences");

        // A service's own URL inside its own env would be a Terraform cycle (D1).
        assertThat(api).doesNotContain("module.api.uri");
        assertThat(worker).doesNotContain("module.scan_worker.uri");
    }
```

Add `import java.util.List;` if it is not already imported.

- [ ] **Step 2: Run it to verify it fails**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL in the new test (`block variable "scheduler_audience"`) and in the two changed DATA-14/DATA-42 tests (`audience`).

- [ ] **Step 3: Change the Terraform**

`cloudrun-service/main.tf`:
- First line becomes `# implements: GCP-01, GCP-09, TF-08, REL-09, SEC-01`.
- After `variable "env_from_sm"`:

```hcl
variable "custom_audiences" {
  type        = list(string)
  default     = []
  description = "Extra audiences Cloud Run accepts in an invoker's OIDC token, besides the service URL"
}
```

- In `resource "google_cloud_run_v2_service" "this"`, after `ingress  = var.ingress`:

```hcl
  custom_audiences = var.custom_audiences
```

`comply-stack/main.tf`:
- First line: append `, SEC-01, SCAN-23`.
- After `variable "outbox_age_alert_seconds"`:

```hcl
# Fixed audiences (D1): a service's own URL cannot appear in its own env without a Terraform cycle, so each caller
# signs for a fixed audience that the service lists in custom_audiences and checks in the application.
variable "scheduler_audience" {
  type        = string
  default     = "comply-api-scheduler"
  description = "Audience of the Cloud Scheduler OIDC token that the API verifies (TB6)"
}

variable "push_audience" {
  type        = string
  default     = "comply-scan-worker-push"
  description = "Audience of the Pub/Sub push OIDC token that the worker verifies (TB5)"
}
```

- `module "api"`: add `custom_audiences = [var.scheduler_audience]` after `max_concurrency`, and add to its `env` map:

```hcl
    # The scheduler's OIDC token (TB6): its audience and identity, checked by the API on the three internal routes.
    COMPLY_SCHEDULER_AUDIENCE = var.scheduler_audience
    COMPLY_SCHEDULER_EMAIL    = module.iam.emails["scheduler"]
```

- `module "scan_worker"`: add `custom_audiences = [var.push_audience]` after `ingress`, and add to its `env` map:

```hcl
    # The Pub/Sub push token (TB5): its audience and the push identity.
    COMPLY_PUSH_AUDIENCE = var.push_audience
    COMPLY_PUSH_EMAIL    = module.iam.emails["scan"]
```

- `module "pubsub"`: add `push_audience = var.push_audience`.
- The three scheduler jobs: in each `oidc_token` block, `audience = module.api.uri` becomes `audience = var.scheduler_audience`. The `uri` lines keep `${module.api.uri}`.

`pubsub/variables.tf`, after `push_service_account_email`:

```hcl
variable "push_audience" {
  type        = string
  description = "Audience of the push OIDC token; the worker lists it in custom_audiences and verifies it"
}
```

`pubsub/main.tf`, the `oidc_token` block:

```hcl
    oidc_token {
      service_account_email = var.push_service_account_email
      audience              = var.push_audience
    }
```

Align `=` signs the way `terraform fmt` would (one space after the longest key in each consecutive group). Do not run `terraform`. `assertSetting` tolerates any alignment.

Also update the comment above `module "scan_worker"` to: `# Worker: INGRESS_TRAFFIC_INTERNAL_ONLY. The only invoker grant is the scan identity's, which Pub/Sub's push subscription presents as an OIDC token for var.push_audience (module.pubsub below); the worker verifies it too.`

- [ ] **Step 4: Run the test to verify it passes**

Run the Step 2 command. Expected: `InfraPolicyTest` passes in full.

- [ ] **Step 5: Run the full build and commit**

Run the normal full build. Expected: `BUILD SUCCESS`.

```bash
git add infra/terraform/modules/cloudrun-service/main.tf
git add infra/terraform/modules/comply-stack/main.tf
git add infra/terraform/modules/pubsub/main.tf
git add infra/terraform/modules/pubsub/variables.tf
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
git commit -m "Give the API and worker fixed caller audiences and identities"
```

Never stage `infra/terraform/env/*/.terraform.lock.hcl`.

---

### Task 5: Evidence addendum and gate build

**Files:**
- Create: `docs/superpowers/evidence/P5a-service-identity.md`

**Interfaces:**
- Consumes: the commits of Tasks 1–4 (from `git log`), each task's report (PROC-04 notes), and the gate build output.
- Produces: the addendum the human reviews at PROC-08.

- [ ] **Step 1: Run the gate build**

Check no build is running, then run:
`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true 2>&1 | tee /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/service-identity-gate.log`
Expected: `BUILD SUCCESS`. Record the commit, test totals (surefire + failsafe), failures and duration from the log.

- [ ] **Step 2: Write the addendum**

`docs/superpowers/evidence/P5a-service-identity.md`, with these sections and the real values filled in from Step 1 and `git log`:

```markdown
# P5a carry-over — Service identity: evidence

- Spec: `docs/superpowers/specs/2026-12-01-phase-5a-service-identity-design.md` (Gate A, 1f7dd58)
- Plan: `docs/superpowers/plans/2026-12-01-phase-5a-service-identity.md` (Gate B, <commit>)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
(one row per Task 1–4 commit and any fix commit)

## 2. What is now verified locally

| Caller | Route | Proof |
|---|---|---|
| Cloud Scheduler (TB6) | `POST /internal/derived-state/check` → 200 | `SchedulerAuthIT#SEC01_SCAN23_aVerifiedSchedulerTokenRunsTheDerivedStateCheck` |
| Cloud Scheduler | tenant deletion, legal hold, GET on its route → 401 | `SchedulerAuthIT#SEC01_SEC04_theSchedulerTokenIsUnauthorizedOffItsOwnRoutes` |
| Wrong audience, identity or key | drain → 401 | `SchedulerAuthIT#SEC01_SEC04_aTokenForAnotherAudienceIdentityOrKeyIsUnauthorizedOnTheDrain` |
| Pub/Sub push (TB5) | scan token → 204, scan COMPLETED; scheduler token, wrong audience → 403 | `SignedPushIT#REL06_SEC01_aPushSignedAsTheScanIdentityRunsAndOtherTokensAreRefused` |
| Verifier | every refusal and its reason | `GoogleOidcVerifierTest` (4 tests) |
| Terraform text | audiences, identities, no self-reference | `InfraPolicyTest#SEC01_REL06_SCAN23_eachServiceKnowsItsCallersFixedAudienceAndIdentity` |

## 3. Gaps closed

- P4a gap 1, scheduler part: the three scheduler jobs authenticate (locally proven; deployed proof is P5b).
- P4a gap 2: the worker accepts pushes from the scan identity.
- P5a gate §6.1, scheduler line.

## 4. Gate B decisions applied

D1 (fixed custom audiences), D2 (exp required, no skew), D3 (algorithm and key failures are `signature`), with the
human's Gate B wording.

## 5. PROC-04: changed assertions

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `InfraPolicyTest` (disposition job) | 148 | `audience` = `module.api.uri` | `var.scheduler_audience` | D1; still an exact match |
| `InfraPolicyTest` (derived-state job) | 504 | `audience` = `module.api.uri` | `var.scheduler_audience` | D1; still an exact match |
(plus any change a task report lists; "none" if none)

## 6. Gate build

Command, commit, BUILD SUCCESS, tests run / failures / errors / skipped, duration.

## 7. Still open and provisional

- Cloud Run forwards the signed `Authorization` header (provisional; P5b confirms on the deployed stack).
- Cloud Scheduler and Pub/Sub tokens carry `email` and `email_verified: true`, and Cloud Run accepts a custom audience
  (provisional; P5b confirms).
- `COMPLY_OPERATOR_TENANT_ID` is not set by Terraform (`docs/runbooks/review-publish.md:16`); until it is set at
  deployment, the scheduler gets no principal (fail closed).
- Operator replay needs tenant sign-in (Identity Platform, DEC-IDP). The relay and worker database logins are still
  created by hand (P4a gaps 3 and 4).

## 8. PROC-08

Awaiting human approval.
```

- [ ] **Step 3: Commit**

```bash
git add docs/superpowers/evidence/P5a-service-identity.md
git commit -m "Record the service identity evidence"
```

- [ ] **Step 4: Stop for PROC-08**

Report the gate result and the addendum path to the human. Do not record approval until the human gives it.
