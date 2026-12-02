package io.github.mjh5153.comply.runtime.worker.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
