package io.github.mjh5153.comply.adapters.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.client.json.webtoken.JsonWebToken;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdentityPlatformVerifier.Reason;
import io.github.mjh5153.comply.adapters.identity.testing.IdpTestTokens;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
class IdentityPlatformVerifierTest {
    static final String PROJECT = IdpTestTokens.PROJECT;
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    final IdentityPlatformVerifier verifier = IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(),
            SystemClock.utc());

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
                "signature", "issuer", "audience", "expired", "subject", "tenant", "anonymous", "unconfigured");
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
}
