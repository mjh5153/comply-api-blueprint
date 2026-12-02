package io.github.mjh5153.comply.adapters.identity.testing;

import com.google.api.client.json.JsonFactory;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.json.webtoken.JsonWebSignature;
import com.google.api.client.json.webtoken.JsonWebToken;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;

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
