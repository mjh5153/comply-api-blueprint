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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Verifies an Identity Platform ID token for one GCP project: RS256 signature, issuer
 * https://securetoken.google.com/<projectId>, audience exactly the project ID, a present and unexpired exp (no skew),
 * a non-blank sub and a non-blank firebase.tenant, and a firebase.sign_in_provider other than anonymous. Every other input fails closed. A refusal is logged as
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
        MISSING, MALFORMED, SIGNATURE, ISSUER, AUDIENCE, EXPIRED, SUBJECT, TENANT, ANONYMOUS, UNCONFIGURED;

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
        return new IdentityPlatformVerifier(projectId, null, SystemClock.utc());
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
