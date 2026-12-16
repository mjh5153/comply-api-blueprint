package io.github.mjh5153.comply.adapters.identity;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.google.api.client.json.JsonFactory;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.json.webtoken.JsonWebSignature;
import com.google.api.client.json.webtoken.JsonWebToken;
import com.google.auth.oauth2.TokenVerifier;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import java.io.IOException;
import java.security.PublicKey;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
        return new GoogleOidcVerifier(audience, allowedEmails, null, SystemClock.utc());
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
