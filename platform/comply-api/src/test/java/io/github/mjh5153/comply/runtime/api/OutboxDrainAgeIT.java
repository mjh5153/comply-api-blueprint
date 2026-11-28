package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The drain leaves a row alone until it is older than comply.relay.drain-age, so it never races the fast path that is
 * still publishing it (DEC-RELAY). Runs with the production default of thirty seconds.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"DEC-RELAY", "DEC-RELAY-ROLE"})
class OutboxDrainAgeIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
        Login relay = ApiTestDatabase.DB.loginAs("outbox_relay");
        registry.add("COMPLY_RELAY_DB_URL", relay::url);
        registry.add("COMPLY_RELAY_DB_USERNAME", relay::username);
        registry.add("COMPLY_RELAY_DB_PASSWORD", relay::password);
        registry.add("comply.relay.drain-age", () -> "PT30S");
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    RecordingCommandPublisher publisher;

    JdbcClient admin = ApiTestDatabase.DB.admin();

    @BeforeEach
    void baseline() {
        ScanSeeds.retireActiveScans(admin);
        admin.sql("update comply.outbox_event set published_at = now() where published_at is null").update();
        publisher.reset();
        ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}")),
                List.of("nist:ac-1", "nist:ac-2", "nist:ac-3"));
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(ApiTestDatabase.DB.admin());
        ApiTestDatabase.DB.admin().sql("update comply.outbox_event set published_at = now() where published_at is null")
                .update();
    }

    @Test
    @Tag("DEC-RELAY")
    @Tag("DEC-RELAY-ROLE")
    void DECRELAY_DECRELAYROLE_aFreshRowIsLeftToTheFastPathUntilItIsOlderThanTheDrainAge() throws Exception {
        publisher.failNext(1);
        ScanIntake a = new ScanIntake(http);
        String scanId = a.accept();
        UUID event = admin.sql("select event_id from comply.outbox_event where tenant_id = :t and payload ->> 'scanId' = :s")
                .param("t", a.id.value()).param("s", scanId).query(UUID.class).single();

        ResponseEntity<String> fresh = ScanIntake.send(http, HttpMethod.POST, "/internal/outbox/drain",
                TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", "OUTBOX_RELAY"), null, null);

        assertThat(fresh.getStatusCode().value()).as(fresh.getBody()).isEqualTo(200);
        assertThat(ContextScopeApiIT.tree(fresh).path("published").asInt()).isZero();
        assertThat(publisher.published()).isEmpty();
        assertThat(admin.sql("select published_at is not null from comply.outbox_event where event_id = :e")
                .param("e", event).query(Boolean.class).single()).isFalse();
    }
}
