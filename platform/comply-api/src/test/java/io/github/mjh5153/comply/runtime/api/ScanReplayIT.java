package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import java.util.List;
import java.util.Map;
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
 * Operator replay of a scan. This context sets no relay database, so it also shows the drain endpoint refusing with
 * RELAY_NOT_CONFIGURED. Assertions are about this test's own scans and events only (the test database is shared).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"REL-06", "SCAN-23", "DEC-RELAY-ROLE", "DATA-15"})
class ScanReplayIT {
    static final ObjectMapper JSON = new ObjectMapper();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    RecordingCommandPublisher publisher;

    JdbcClient admin = ApiTestDatabase.DB.admin();
    final String operator = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops-7", "SCAN_OPERATOR");

    @BeforeEach
    void baseline() {
        ScanSeeds.retireActiveScans(admin);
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
    }

    ResponseEntity<String> replay(String bearer, String scanId, String tenant) {
        return ScanIntake.send(http, HttpMethod.POST, "/v1/admin/scans/" + scanId + "/replay?tenant=" + tenant, bearer,
                null, null);
    }

    JsonNode body(ResponseEntity<String> response) throws java.io.IOException {
        return ContextScopeApiIT.tree(response);
    }

    long seen(String scanId) {
        return publisher.published().stream().filter(p -> {
            try {
                return JSON.readTree(p.messageJson()).path("scanId").asText().equals(scanId);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).count();
    }

    List<Map<String, Object>> events(ScanIntake tenant, String scanId) {
        return admin.sql("""
                select event_id, payload::text as payload, published_at from comply.outbox_event
                where tenant_id = :t and payload ->> 'scanId' = :s order by created_at, event_id""")
                .param("t", tenant.id.value()).param("s", scanId).query().listOfRows();
    }

    List<Map<String, Object>> audits(ScanIntake tenant, String scanId) {
        return admin.sql("""
                select actor_ref, action, target_type, outcome from comply.tenant_audit_event
                where tenant_id = :t and target_ref = :s and action = 'scan.replay' order by occurred_at, audit_id""")
                .param("t", tenant.id.value()).param("s", scanId).query().listOfRows();
    }

    @Test
    @Tag("DATA-15")
    @Tag("SCAN-23")
    void DATA15_SCAN23_replayForATenantWithDeletionRequestedIs403AndCreatesNothing() throws Exception {
        ScanIntake a = new ScanIntake(http);
        String scanId = a.accept();
        assertThat(events(a, scanId)).hasSize(1);
        long publishedBefore = seen(scanId);
        long scansBefore = admin.sql("select count(*) from comply.scan where tenant_id = :t")
                .param("t", a.id.value()).query(Long.class).single();
        admin.sql("update comply.tenant set status = 'DELETION_REQUESTED' where tenant_id = :t")
                .param("t", a.id.value()).update();

        ResponseEntity<String> replayed = replay(operator, scanId, a.id.value().toString());

        assertThat(replayed.getStatusCode().value()).as(replayed.getBody()).isEqualTo(403);
        assertThat(body(replayed).path("code").asText()).isEqualTo("TENANT_NOT_ACTIVE");
        assertThat(events(a, scanId)).as("no outbox row was written").hasSize(1);
        assertThat(audits(a, scanId)).as("no replay was audited").isEmpty();
        assertThat(seen(scanId)).as("nothing was published").isEqualTo(publishedBefore);
        assertThat(admin.sql("select count(*) from comply.scan where tenant_id = :t")
                .param("t", a.id.value()).query(Long.class).single()).isEqualTo(scansBefore);
    }

    @Test
    @Tag("REL-06")
    @Tag("SCAN-23")
    void REL06_SCAN23_replayWritesAFreshOutboxRowForANonTerminalScanAndIsAudited() throws Exception {
        ScanIntake a = new ScanIntake(http);
        String scanId = a.accept();
        assertThat(seen(scanId)).as("the fast path published the scan once").isEqualTo(1);
        assertThat(events(a, scanId)).hasSize(1);
        Map<String, Object> before = admin.sql("select status, version from comply.scan where scan_id = :s")
                .param("s", UUID.fromString(scanId)).query().singleRow();

        ResponseEntity<String> replayed = replay(operator, scanId, a.id.value().toString());

        assertThat(replayed.getStatusCode().value()).as(replayed.getBody()).isEqualTo(202);
        ContextScopeApiIT.assertValid("ReplayResponse", replayed);
        assertThat(body(replayed).path("scanId").asText()).isEqualTo(scanId);
        String eventId = body(replayed).path("eventId").asText();
        List<Map<String, Object>> rows = events(a, scanId);
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(row -> row.get("event_id").toString()).contains(eventId);
        assertThat(rows.get(0).get("event_id").toString()).isNotEqualTo(rows.get(1).get("event_id").toString());
        JsonNode first = JSON.readTree(rows.get(0).get("payload").toString());
        JsonNode second = JSON.readTree(rows.get(1).get("payload").toString());
        assertThat(second.path("scanId")).isEqualTo(first.path("scanId"));
        assertThat(second.path("fingerprint")).isEqualTo(first.path("fingerprint"));
        assertThat(first.path("schemaVersion").asInt()).as("the payload carries its schema version").isEqualTo(1);
        assertThat(first.path("tenantRef").asText()).as("the payload carries the tenant")
                .isEqualTo(a.id.value().toString());
        assertThat(second.path("schemaVersion")).isEqualTo(first.path("schemaVersion"));
        assertThat(second.path("tenantRef")).isEqualTo(first.path("tenantRef"));
        assertThat(second).as("the replayed payload is the same decoded ScanRequested").isEqualTo(first);
        assertThat(seen(scanId)).as("the publisher saw the replay").isEqualTo(2);
        assertThat(rows.get(1).get("published_at")).as("the fast path marked the replayed row").isNotNull();
        assertThat(admin.sql("select status, version from comply.scan where scan_id = :s")
                .param("s", UUID.fromString(scanId)).query().singleRow()).isEqualTo(before);
        assertThat(audits(a, scanId)).hasSize(1);
        assertThat(audits(a, scanId).get(0)).containsEntry("actor_ref", "ops-7").containsEntry("target_type", "scan")
                .containsEntry("outcome", "SUCCEEDED");

        // a finished scan is refused and the refusal is audited
        ScanIntake b = new ScanIntake(http);
        String finished = b.accept();
        ScanSeeds.completedResult(admin, b.id, UUID.fromString(finished), 1);
        int eventsBefore = events(b, finished).size();
        ResponseEntity<String> terminal = replay(operator, finished, b.id.value().toString());
        assertThat(terminal.getStatusCode().value()).as(terminal.getBody()).isEqualTo(409);
        assertThat(body(terminal).path("code").asText()).isEqualTo("SCAN_TERMINAL");
        assertThat(body(terminal).path("type").asText()).isEqualTo("urn:comply:problem:scan-terminal");
        ContextScopeApiIT.assertValid("Problem", terminal);
        assertThat(events(b, finished)).hasSize(eventsBefore);
        assertThat(audits(b, finished)).extracting(row -> row.get("outcome")).containsExactly("REJECTED");

        // an unknown scan, and a scan of another tenant, are not found
        ResponseEntity<String> unknown = replay(operator, UUID.randomUUID().toString(), a.id.value().toString());
        assertThat(unknown.getStatusCode().value()).isEqualTo(404);
        assertThat(body(unknown).path("code").asText()).isEqualTo("SCAN_NOT_FOUND");
        ResponseEntity<String> foreign = replay(operator, scanId, b.id.value().toString());
        assertThat(foreign.getStatusCode().value()).isEqualTo(404);
        assertThat(events(a, scanId)).as("nothing was written for the wrong tenant").hasSize(2);

        // only the operator tenant with the replay role may replay
        ResponseEntity<String> relayRole = replay(TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT,
                "ops-7", "OUTBOX_RELAY"), scanId, a.id.value().toString());
        assertThat(relayRole.getStatusCode().value()).isEqualTo(403);
        assertThat(body(relayRole).path("code").asText()).isEqualTo("NOT_OPERATOR");
        ResponseEntity<String> tenantCaller = replay(TestTenantAuthenticator.tokenFor(a.id, "alice", "SCAN_OPERATOR"),
                scanId, a.id.value().toString());
        assertThat(tenantCaller.getStatusCode().value()).as("a tenant is not the operator").isEqualTo(403);
        ResponseEntity<String> malformed = replay(operator, scanId, "not-a-uuid");
        assertThat(malformed.getStatusCode().value()).isEqualTo(400);
        assertThat(body(malformed).path("code").asText()).isEqualTo("INVALID_REQUEST");
        assertThat(events(a, scanId)).hasSize(2);
    }

    @Test
    @Tag("DEC-RELAY-ROLE")
    void DECRELAYROLE_anUnconfiguredRelayRefusesTheDrainWithoutTouchingTheDatabase() throws Exception {
        ResponseEntity<String> drain = ScanIntake.send(http, HttpMethod.POST, "/internal/outbox/drain",
                TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", "OUTBOX_RELAY"), null, null);

        assertThat(drain.getStatusCode().value()).as(drain.getBody()).isEqualTo(503);
        assertThat(body(drain).path("code").asText()).isEqualTo("RELAY_NOT_CONFIGURED");
        assertThat(body(drain).path("type").asText()).isEqualTo("urn:comply:problem:relay-not-configured");
        ContextScopeApiIT.assertValid("Problem", drain);
    }
}
