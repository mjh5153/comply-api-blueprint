package io.github.mjh5153.comply.adapters.identity.testing;

import com.google.api.client.json.webtoken.JsonWebToken;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdentityPlatformVerifier;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
