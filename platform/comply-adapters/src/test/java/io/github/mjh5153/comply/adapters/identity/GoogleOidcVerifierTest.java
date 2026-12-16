package io.github.mjh5153.comply.adapters.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.client.json.webtoken.JsonWebToken;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier.Reason;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-01", "SEC-04"})
class GoogleOidcVerifierTest {
    static final String AUDIENCE = "comply-api-scheduler";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    final GoogleOidcVerifier verifier = GoogleOidcVerifier.withKey(AUDIENCE,
            Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(), SystemClock.utc());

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
