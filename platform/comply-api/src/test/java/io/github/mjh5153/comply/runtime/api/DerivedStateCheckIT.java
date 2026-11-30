package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The derived-state check through the API: role gate, pointer agreement and drift, catalog age, and the gauge. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"DATA-42"})
class DerivedStateCheckIT {
    static final String CHECK = "/internal/derived-state/check";
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final String PREDICATE = "{\"schemaVersion\":\"predicate/1\",\"root\":"
            + "{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}}";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    MeterRegistry registry;

    ResponseEntity<String> check(String role) {
        return ScanIntake.send(http, HttpMethod.POST, CHECK,
                TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", role), null, null);
    }

    @Test
    @Tag("DATA-42")
    void DATA42_onlyTheDerivedStateRoleMayCheck() throws Exception {
        ResponseEntity<String> wrongRole = check("DATA_DISPOSER");
        assertThat(wrongRole.getStatusCode().value()).as(wrongRole.getBody()).isEqualTo(403);
        assertThat(ContextScopeApiIT.tree(wrongRole).path("code").asText()).isEqualTo("NOT_OPERATOR");
    }

    @Test
    @Tag("DATA-42")
    void DATA42_aCallWithoutATokenIsUnauthorized() {
        ResponseEntity<String> response = http.postForEntity(CHECK, null, String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @Tag("DATA-42")
    void DATA42_agreementDriftAndCatalogAgeAreReportedAndTheGaugeFollows() throws Exception {
        String source = "p5a-fresh-" + Long.toHexString(System.nanoTime()).substring(0, 6);
        insertSourceCheck(source, "p5a-ok", "CHANGED_STORED", Instant.now().minusSeconds(7200));
        insertSourceCheck(source, "p5a-fail", "FAILED", Instant.now().minusSeconds(60));
        Published older = publishAndAudit();
        Published newer = publishAndAudit();

        ResponseEntity<String> agree = check("DERIVED_STATE_CHECK");
        assertThat(agree.getStatusCode().value()).as(agree.getBody()).isEqualTo(200);
        TenantLifecycleApiIT.assertValid("DerivedStateReport", agree);
        JsonNode body = ContextScopeApiIT.tree(agree);
        assertThat(body.path("pointer").path("status").asText()).isEqualTo("AGREE");
        assertThat(body.path("pointer").has("reason")).isTrue();
        assertThat(body.path("pointer").path("reason").isNull()).isTrue();
        assertThat(body.path("catalogAgeSeconds").path(source).asLong()).isBetween(7190L, 7300L);
        assertThat(body.path("checkedAt").asText()).isNotBlank();
        assertThat(gauge()).isEqualTo(0.0);

        pointAt(older);
        try {
            ResponseEntity<String> driftResponse = check("DERIVED_STATE_CHECK");
            TenantLifecycleApiIT.assertValid("DerivedStateReport", driftResponse);
            JsonNode drifted = ContextScopeApiIT.tree(driftResponse);
            assertThat(drifted.path("pointer").path("status").asText()).isEqualTo("DRIFT");
            assertThat(drifted.path("pointer").path("reason").asText())
                    .isEqualTo("pointer differs from the latest PUBLISHED status");
            assertThat(gauge()).isEqualTo(1.0);
        } finally {
            pointAt(newer);
        }
        assertThat(ContextScopeApiIT.tree(check("DERIVED_STATE_CHECK")).path("pointer").path("status").asText())
                .isEqualTo("AGREE");
        assertThat(gauge()).isEqualTo(0.0);
    }

    @Test
    @Tag("DATA-42")
    void DATA42_aSourceThatNeverSucceededIsReportedWithANullAge() throws Exception {
        String source = "p5a-never-" + Long.toHexString(System.nanoTime()).substring(0, 6);
        insertSourceCheck(source, "p5a-fail", "FAILED", Instant.now().minusSeconds(30));
        publishAndAudit();

        ResponseEntity<String> response = check("DERIVED_STATE_CHECK");
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        TenantLifecycleApiIT.assertValid("DerivedStateReport", response);
        JsonNode ages = ContextScopeApiIT.tree(response).path("catalogAgeSeconds");
        assertThat(ages.has(source)).isTrue();
        assertThat(ages.path(source).isNull()).isTrue();
    }

    double gauge() {
        return registry.get("comply.derived_state.drift").tag("copy", "published_pointer").gauge().value();
    }

    static void insertSourceCheck(String source, String requestKey, String outcome, Instant finishedAt) {
        boolean failed = outcome.equals("FAILED");
        DB.admin().sql("""
                insert into comply.source_check (id, source_id, request_key, scheduled_date, request_uri, outcome,
                    failure_class, failure_detail, sha256, bytes, attempts, registry_hash, retrieved_at, started_at,
                    finished_at)
                values (:id, :source, :key, :day, 'https://example.invalid/p5a', :outcome, :failureClass,
                    :failureDetail, :sha, :bytes, 1, :hash, :finished, :finished, :finished)""")
                .param("id", UUID.randomUUID()).param("source", source).param("key", requestKey)
                .param("day", java.sql.Date.valueOf(LocalDate.now(ZoneOffset.UTC)))
                .param("outcome", outcome)
                .param("failureClass", failed ? "TRANSIENT" : null)
                .param("failureDetail", failed ? "p5a" : null)
                .param("sha", failed ? null : "sha256:" + "a".repeat(64))
                .param("bytes", failed ? null : 10L)
                .param("hash", "sha256:" + "b".repeat(64))
                .param("finished", Timestamp.from(finishedAt))
                .update();
    }

    static Published publishAndAudit() {
        Published published = ScanSeeds.publishedRuleset(DB, List.of(PREDICATE), List.of("nist:ac-1"));
        DB.admin().sql("""
                insert into comply.catalog_audit_event (audit_id, actor_ref, action, target_type, target_ref,
                    target_version, outcome, occurred_at)
                values (:id, 'derived-state-it', 'catalog.publish', 'catalog_version', :c, :r, 'SUCCEEDED',
                    clock_timestamp())""")
                .param("id", UUID.randomUUID()).param("c", published.catalogVersionId())
                .param("r", published.rulesetVersionId()).update();
        return published;
    }

    static void pointAt(Published published) {
        DB.admin().sql("""
                update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                    version = version + 1""")
                .param("c", published.catalogVersionId()).param("r", published.rulesetVersionId()).update();
    }
}
