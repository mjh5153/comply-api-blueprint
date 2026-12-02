package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import io.github.mjh5153.comply.runtime.worker.security.GoogleOidcPushAuthenticator;
import io.github.mjh5153.comply.runtime.worker.security.PushAuthenticator;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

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
