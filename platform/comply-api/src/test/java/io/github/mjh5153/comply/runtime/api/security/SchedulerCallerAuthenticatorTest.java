package io.github.mjh5153.comply.runtime.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
