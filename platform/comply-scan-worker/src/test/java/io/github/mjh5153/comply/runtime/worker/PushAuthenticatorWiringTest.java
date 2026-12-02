package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.runtime.worker.security.DenyAllPushAuthenticator;
import io.github.mjh5153.comply.runtime.worker.security.GoogleOidcPushAuthenticator;
import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
