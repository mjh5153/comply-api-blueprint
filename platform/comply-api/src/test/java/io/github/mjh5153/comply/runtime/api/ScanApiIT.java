package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The scan endpoints end to end: acceptance, pinning, deduplication, idempotency, reads, cancel and tenant isolation.
 * Every test starts from no active scans and its own tenants, so the global limit never interferes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"FR-09", "FR-10", "INV-02", "INV-04", "NFR-05", "ARCH-19", "AC-07", "AC-08", "ING-22", "SCAN-01",
        "SCAN-02", "SCAN-03", "SCAN-04", "SCAN-05", "SCAN-06", "SCAN-08", "SCAN-09", "SCAN-10", "SCAN-12", "SCAN-13"})
class ScanApiIT {
    static final String SCANS = "/v1/scans";
    static final String TOPIC = "comply-scan-commands";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    RecordingCommandPublisher publisher;

    JdbcClient admin = ApiTestDatabase.DB.admin();
    ScanSeeds.Published published;

    @BeforeEach
    void seed() {
        ScanSeeds.retireActiveScans(admin);
        publisher.reset();
        published = ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}")),
                List.of("nist:ac-1", "nist:ac-2", "nist:ac-3"));
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(ApiTestDatabase.DB.admin());
    }

    /** A fresh tenant with one context and one scope created through the API. */
    final class Tenant {
        final TenantId id = TenantId.of(UUID.randomUUID().toString());
        final String token;
        final String observedAt = ContextScopeApiIT.observed();
        String contextId;
        String scopeId;

        Tenant() {
            ApiTestDatabase.DB.seedTenant(id, "ACTIVE");
            token = TestTenantAuthenticator.tokenFor(id, "alice");
            contextId = createContext(true);
            scopeId = createScope(contextId, "hipaa");
        }

        String createContext(boolean coveredEntity) {
            String json = "{\"assertions\":["
                    + ContextScopeApiIT.assertion("hipaa.covered_entity",
                            "{\"state\":\"KNOWN\",\"value\":" + coveredEntity + "}", observedAt)
                    + "," + ContextScopeApiIT.assertion("hipaa.entity_type",
                            "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", observedAt) + "]}";
            return created(ContextScopeApiIT.CONTEXTS, json, "contextVersionId");
        }

        String createScope(String contextVersionId, String regulation) {
            String json = "{\"contextVersionId\":\"" + contextVersionId + "\",\"regulations\":{\"include\":[\""
                    + regulation + "\"]},\"items\":[]}";
            return created(ContextScopeApiIT.SCOPES, json, "scopeVersionId");
        }

        private String created(String path, String json, String member) {
            ResponseEntity<String> response = exchange(HttpMethod.POST, path, token, json, null);
            assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
            try {
                return ContextScopeApiIT.id(response, member);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        String body() {
            return body(contextId, scopeId);
        }

        String body(String context, String scope) {
            return "{\"contextVersionId\":\"" + context + "\",\"scopeVersionId\":\"" + scope + "\"}";
        }

        ResponseEntity<String> scan(String key) {
            return scan(key, body());
        }

        ResponseEntity<String> scan(String key, String json) {
            return exchange(HttpMethod.POST, SCANS, token, json, key);
        }

        ResponseEntity<String> get(String path) {
            return exchange(HttpMethod.GET, path, token, null, null);
        }

        ResponseEntity<String> cancel(String scanId) {
            return exchange(HttpMethod.POST, SCANS + "/" + scanId + "/cancel", token, null, null);
        }
    }

    ResponseEntity<String> exchange(HttpMethod method, String path, String token, String json, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (json != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return http.exchange(path, method, new HttpEntity<>(json, headers), String.class);
    }

    static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    static JsonNode tree(ResponseEntity<String> response) throws IOException {
        return ContextScopeApiIT.tree(response);
    }

    static String scanId(ResponseEntity<String> response) throws IOException {
        return tree(response).path("scanId").asText();
    }

    static void problem(ResponseEntity<String> response, int status, String code) throws IOException {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(status);
        assertThat(tree(response).path("code").asText()).isEqualTo(code);
        assertThat(tree(response).path("type").asText()).isEqualTo("urn:comply:problem:" + code.toLowerCase().replace('_', '-'));
        ContextScopeApiIT.assertValid("Problem", response);
    }

    Map<String, Object> scanRow(String scanId) {
        return admin.sql("select * from comply.scan where scan_id = :id").param("id", UUID.fromString(scanId))
                .query().singleRow();
    }

    int count(String table, TenantId tenant) {
        return admin.sql("select count(*) from comply." + table + " where tenant_id = :t")
                .param("t", tenant.value()).query(Integer.class).single();
    }

    @Test
    @Tag("FR-09")
    @Tag("SCAN-02")
    @Tag("SCAN-03")
    @Tag("AC-07")
    void FR09_SCAN02_SCAN03_AC07_aScanIsAcceptedAsynchronouslyWithADurableId() throws IOException {
        Tenant a = new Tenant();
        ResponseEntity<String> accepted = a.scan(newKey());

        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
        String id = scanId(accepted);
        assertThat(accepted.getHeaders().getLocation().toString()).isEqualTo(SCANS + "/" + id);
        assertThat(UUID.fromString(id)).isNotNull();
        JsonNode body = tree(accepted);
        List<String> members = new ArrayList<>();
        body.fieldNames().forEachRemaining(members::add);
        assertThat(new TreeSet<>(members)).containsExactly("acknowledgment", "catalogVersion",
                "estimatedCompletionSeconds", "rulesetVersion", "scanId", "status");
        assertThat(body.path("acknowledgment").asText()).isEqualTo("DURABLY_ACCEPTED");
        ContextScopeApiIT.assertValid("ScanAccepted", accepted);

        // The row was written before the response returned, and the fast path moved it on to QUEUED.
        assertThat(scanRow(id).get("status")).isEqualTo("QUEUED");
        assertThat(publisher.published()).hasSize(1);
        RecordingCommandPublisher.Published sent = publisher.published().get(0);
        assertThat(sent.topic()).isEqualTo(TOPIC);
        assertThat(sent.attributes()).containsEntry("eventType", "scan.requested").containsEntry("schemaVersion", "1");
        assertThat(JsonNodeOf(sent.messageJson()).path("scanId").asText()).isEqualTo(id);

        ResponseEntity<String> status = a.get(SCANS + "/" + id);
        assertThat(status.getStatusCode().value()).isEqualTo(200);
        assertThat(tree(status).path("status").asText()).isEqualTo("QUEUED");
        assertThat(tree(status).path("acknowledgment").asText()).isEqualTo("DURABLY_ACCEPTED");
        ContextScopeApiIT.assertValid("ScanStatusResponse", status);
    }

    @Test
    @Tag("FR-10")
    @Tag("INV-04")
    void FR10_INV04_aScanPinsEveryVersion() throws IOException {
        Tenant a = new Tenant();
        ResponseEntity<String> accepted = a.scan(newKey());
        String id = scanId(accepted);

        Map<String, Object> pointer = admin.sql(
                "select catalog_version_id, ruleset_version_id from comply.current_published").query().singleRow();
        Map<String, Object> row = scanRow(id);
        assertThat(row.get("catalog_version_id")).isEqualTo(pointer.get("catalog_version_id"))
                .isEqualTo(published.catalogVersionId());
        assertThat(row.get("ruleset_version_id")).isEqualTo(pointer.get("ruleset_version_id"))
                .isEqualTo(published.rulesetVersionId());
        assertThat(row.get("engine_version")).isEqualTo("engine/1");
        assertThat(row.get("classifier_version")).isNull();
        assertThat(row.get("prompt_version")).isNull();
        assertThat(row.get("model_version")).isNull();
        JsonNode before = tree(a.get(SCANS + "/" + id));
        assertThat(before.path("catalogVersion").asText()).isEqualTo(published.catalogVersionId());

        ScanSeeds.Published later = ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}")),
                List.of("nist:ac-1"));

        assertThat(admin.sql("select catalog_version_id from comply.current_published").query(String.class).single())
                .isEqualTo(later.catalogVersionId()).isNotEqualTo(published.catalogVersionId());
        assertThat(scanRow(id).get("catalog_version_id")).isEqualTo(published.catalogVersionId());
        assertThat(scanRow(id).get("ruleset_version_id")).isEqualTo(published.rulesetVersionId());
        assertThat(tree(a.get(SCANS + "/" + id))).isEqualTo(before);
    }

    @Test
    @Tag("NFR-05")
    @Tag("ARCH-19")
    void NFR05_ARCH19_aFailingPublisherStillLeavesTheScanAndOutboxRowCommitted() throws IOException {
        Tenant a = new Tenant();
        publisher.failNext(1);

        ResponseEntity<String> accepted = a.scan(newKey());

        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
        String id = scanId(accepted);
        assertThat(scanRow(id).get("status")).isEqualTo("ACCEPTED");
        List<Map<String, Object>> events = admin.sql("""
                select event_type, published_at from comply.outbox_event
                where tenant_id = :t and payload ->> 'scanId' = :id""")
                .param("t", a.id.value()).param("id", id).query().listOfRows();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("event_type")).isEqualTo("scan.requested");
        assertThat(events.get(0).get("published_at")).isNull();
        assertThat(publisher.published()).isEmpty();
    }

    @Test
    @Tag("INV-02")
    @Tag("SCAN-10")
    void INV02_SCAN10_aScanPinsTheCurrentPublishedVersionsOrIsRefused() throws IOException {
        Tenant a = new Tenant();
        Map<String, Object> pointer = admin.sql(
                "select catalog_version_id, ruleset_version_id from comply.current_published").query().singleRow();
        // The pointer only advances, so it is cleared by one more version and put back by another.
        admin.sql("""
                update comply.current_published set catalog_version_id = null, ruleset_version_id = null,
                    version = version + 1""").update();
        try {
            ResponseEntity<String> refused = a.scan(newKey());

            problem(refused, 409, "NO_PUBLISHED_RULESET");
            assertThat(count("scan", a.id)).isZero();
            assertThat(count("scan_idempotency_key", a.id)).isZero();
            assertThat(count("outbox_event", a.id)).isZero();
        } finally {
            admin.sql("""
                    update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                        version = version + 1""")
                    .param("c", pointer.get("catalog_version_id")).param("r", pointer.get("ruleset_version_id"))
                    .update();
        }
    }

    @Test
    @Tag("AC-08")
    @Tag("ING-22")
    void AC08_ING22_aMatchingRequestIsDeduplicatedAndAnyChangedInputIsNot() throws IOException {
        Tenant a = new Tenant();
        ResponseEntity<String> first = a.scan(newKey());
        String id = scanId(first);

        ResponseEntity<String> same = a.scan(newKey());
        assertThat(same.getStatusCode().value()).as(same.getBody()).isEqualTo(200);
        assertThat(scanId(same)).isEqualTo(id);
        assertThat(tree(same).path("deduplicated").asBoolean()).isTrue();
        ContextScopeApiIT.assertValid("ScanAccepted", same);

        // The same assertions resubmitted are a new version with the same content hash.
        String sameContext = a.createContext(true);
        assertThat(sameContext).isNotEqualTo(a.contextId);
        String sameScope = a.createScope(sameContext, "hipaa");
        ResponseEntity<String> resubmitted = a.scan(newKey(), a.body(sameContext, sameScope));
        assertThat(resubmitted.getStatusCode().value()).as(resubmitted.getBody()).isEqualTo(200);
        assertThat(scanId(resubmitted)).isEqualTo(id);

        String changedContext = a.createContext(false);
        String changedScope = a.createScope(changedContext, "hipaa");
        ResponseEntity<String> changed = a.scan(newKey(), a.body(changedContext, changedScope));
        assertThat(changed.getStatusCode().value()).as(changed.getBody()).isEqualTo(202);
        assertThat(scanId(changed)).isNotEqualTo(id);
        assertThat(count("scan", a.id)).isEqualTo(2);
    }

    @Test
    @Tag("AC-08")
    @Tag("ING-22")
    void AC08_ING22_aCancelRequestedScanIsNotDeduplicatedAgainstAResubmission() throws IOException {
        Tenant a = new Tenant();
        String id = scanId(a.scan(newKey()));
        ResponseEntity<String> cancelled = a.cancel(id);
        assertThat(tree(cancelled).path("status").asText()).isEqualTo("CANCEL_REQUESTED");

        // The same inputs under a new key start a new scan: a scan being cancelled is not one to reuse.
        ResponseEntity<String> again = a.scan(newKey());
        assertThat(again.getStatusCode().value()).as(again.getBody()).isEqualTo(202);
        assertThat(scanId(again)).isNotEqualTo(id);
        assertThat(tree(again).path("deduplicated").asBoolean()).isFalse();
        ContextScopeApiIT.assertValid("ScanAccepted", again);
        assertThat(count("scan", a.id)).isEqualTo(2);
    }

    @Test
    @Tag("SCAN-01")
    @Tag("SCAN-12")
    void SCAN01_SCAN12_idempotencyKeyIsRequiredAndReplaysOrRefuses() throws IOException {
        Tenant a = new Tenant();

        problem(a.scan(null), 400, "IDEMPOTENCY_KEY_REQUIRED");
        problem(a.scan("abcdefg"), 400, "IDEMPOTENCY_KEY_REQUIRED");
        assertThat(count("scan", a.id)).isZero();

        String key = newKey();
        ResponseEntity<String> first = a.scan(key);
        assertThat(first.getStatusCode().value()).isEqualTo(202);
        ResponseEntity<String> replay = a.scan(key);
        assertThat(replay.getStatusCode().value()).as(replay.getBody()).isEqualTo(200);
        assertThat(scanId(replay)).isEqualTo(scanId(first));
        assertThat(count("scan", a.id)).isEqualTo(1);

        String otherScope = a.createScope(a.contextId, "nist");
        problem(a.scan(key, a.body(a.contextId, otherScope)), 422, "IDEMPOTENCY_KEY_REUSED");
        assertThat(count("scan", a.id)).isEqualTo(1);
    }

    @Test
    @Tag("SCAN-04")
    @Tag("SCAN-05")
    void SCAN04_SCAN05_statusAndResultReadsFollowTheAcknowledgmentContract() throws IOException {
        Tenant a = new Tenant();
        String id = scanId(a.scan(newKey()));

        ResponseEntity<String> queued = a.get(SCANS + "/" + id);
        assertThat(tree(queued).path("status").asText()).isEqualTo("QUEUED");
        assertThat(tree(queued).path("acknowledgment").asText()).isEqualTo("DURABLY_ACCEPTED");
        problem(a.get(SCANS + "/" + id + "/result"), 409, "RESULT_NOT_READY");

        ScanSeeds.completedResult(admin, a.id, UUID.fromString(id), 2);

        ResponseEntity<String> done = a.get(SCANS + "/" + id);
        assertThat(done.getStatusCode().value()).isEqualTo(200);
        assertThat(tree(done).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(tree(done).path("acknowledgment").asText()).isEqualTo("RESULT_PERSISTED");
        assertThat(tree(done).path("completedAt").asText()).isNotEmpty();
        ContextScopeApiIT.assertValid("ScanStatusResponse", done);

        ResponseEntity<String> result = a.get(SCANS + "/" + id + "/result");
        assertThat(result.getStatusCode().value()).as(result.getBody()).isEqualTo(200);
        JsonNode body = tree(result);
        assertThat(body.path("counts").path("applicable").asInt()).isEqualTo(2);
        assertThat(body.path("counts").path("notApplicable").asInt()).isZero();
        assertThat(body.path("results")).hasSize(2);
        assertThat(body.path("results").get(0).path("result").asText()).isEqualTo("APPLICABLE");
        ContextScopeApiIT.assertValid("ScanResultResponse", result);

        problem(a.get(SCANS + "/" + UUID.randomUUID()), 404, "SCAN_NOT_FOUND");
        problem(a.get(SCANS + "/" + UUID.randomUUID() + "/result"), 404, "SCAN_NOT_FOUND");
        // Another tenant cannot see the scan at all.
        Tenant b = new Tenant();
        problem(b.get(SCANS + "/" + id), 404, "SCAN_NOT_FOUND");
    }

    @Test
    @Tag("SCAN-06")
    void SCAN06_cancelMovesANonTerminalScanToCancelRequested() throws IOException {
        Tenant a = new Tenant();
        String id = scanId(a.scan(newKey()));

        ResponseEntity<String> cancelled = a.cancel(id);
        assertThat(cancelled.getStatusCode().value()).as(cancelled.getBody()).isEqualTo(202);
        assertThat(tree(cancelled).path("status").asText()).isEqualTo("CANCEL_REQUESTED");
        ContextScopeApiIT.assertValid("ScanStatusResponse", cancelled);
        long version = (Long) scanRow(id).get("version");

        ResponseEntity<String> again = a.cancel(id);
        assertThat(again.getStatusCode().value()).isEqualTo(202);
        assertThat(tree(again).path("status").asText()).isEqualTo("CANCEL_REQUESTED");
        assertThat((Long) scanRow(id).get("version")).isEqualTo(version);

        String changedContext = a.createContext(false);
        String changedScope = a.createScope(changedContext, "hipaa");
        String second = scanId(a.scan(newKey(), a.body(changedContext, changedScope)));
        ScanSeeds.completedResult(admin, a.id, UUID.fromString(second), 1);
        ResponseEntity<String> completed = a.cancel(second);
        assertThat(completed.getStatusCode().value()).isEqualTo(202);
        assertThat(tree(completed).path("status").asText()).isEqualTo("COMPLETED");
        problem(a.cancel(UUID.randomUUID().toString()), 404, "SCAN_NOT_FOUND");
    }

    @Test
    @Tag("SCAN-08")
    void SCAN08_aTenantIdInTheBodyIsRefusedAndTheTenantComesFromThePrincipal() throws IOException {
        Tenant a = new Tenant();
        Tenant b = new Tenant();
        String withTenant = "{\"tenantId\":\"" + b.id.value() + "\",\"contextVersionId\":\"" + a.contextId
                + "\",\"scopeVersionId\":\"" + a.scopeId + "\"}";

        // The shared body guard answers before the controller, with its own problem type and the same code.
        ResponseEntity<String> refused = a.scan(newKey(), withTenant);
        assertThat(refused.getStatusCode().value()).as(refused.getBody()).isEqualTo(400);
        assertThat(tree(refused).path("code").asText()).isEqualTo("TENANT_ID_NOT_ALLOWED");
        assertThat(tree(refused).path("type").asText()).isEqualTo("urn:comply:problem:tenant-in-body");
        ContextScopeApiIT.assertValid("Problem", refused);
        assertThat(count("scan", a.id)).isZero();
        assertThat(count("scan", b.id)).isZero();

        String id = scanId(a.scan(newKey()));
        assertThat(scanRow(id).get("tenant_id")).isEqualTo(a.id.value());
        assertThat(count("scan", b.id)).isZero();
    }

    @Test
    @Tag("SCAN-09")
    void SCAN09_contextAndScopeMustBelongToTheTenantAndToEachOther() throws IOException {
        Tenant a = new Tenant();
        Tenant b = new Tenant();

        problem(a.scan(newKey(), a.body(b.contextId, a.scopeId)), 404, "CONTEXT_NOT_FOUND");
        problem(a.scan(newKey(), a.body(a.contextId, b.scopeId)), 404, "SCOPE_NOT_FOUND");
        String otherContext = a.createContext(false);
        problem(a.scan(newKey(), a.body(otherContext, a.scopeId)), 422, "SCOPE_CONTEXT_MISMATCH");
        assertThat(count("scan", a.id)).isZero();
        assertThat(count("outbox_event", a.id)).isZero();
    }

    @Test
    @Tag("SCAN-13")
    void SCAN13_theScanAndItsOutboxEventAreInsertedInOneTransaction() throws IOException {
        Tenant a = new Tenant();
        String id = scanId(a.scan(newKey()));
        List<Map<String, Object>> events = admin.sql("""
                select event_type, payload::text as payload from comply.outbox_event where tenant_id = :t""")
                .param("t", a.id.value()).query().listOfRows();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("event_type")).isEqualTo("scan.requested");
        assertThat((String) events.get(0).get("payload")).contains(id);

        String function = "comply.fail_outbox_for_" + a.id.value().toString().replace('-', '_');
        admin.sql("create function " + function + "() returns trigger language plpgsql as $$ begin "
                + "if new.tenant_id = '" + a.id.value() + "' then raise exception 'outbox insert refused'; end if; "
                + "return new; end $$").update();
        admin.sql("create trigger fail_outbox_test before insert on comply.outbox_event for each row execute function "
                + function + "()").update();
        try {
            String changedContext = a.createContext(false);
            String changedScope = a.createScope(changedContext, "hipaa");

            ResponseEntity<String> failed = a.scan(newKey(), a.body(changedContext, changedScope));

            assertThat(failed.getStatusCode().value()).isEqualTo(500);
            assertThat(count("scan", a.id)).isEqualTo(1);
            assertThat(count("scan_idempotency_key", a.id)).isEqualTo(1);
            assertThat(count("outbox_event", a.id)).isEqualTo(1);
        } finally {
            admin.sql("drop trigger if exists fail_outbox_test on comply.outbox_event").update();
            admin.sql("drop function if exists " + function + "()").update();
        }
    }

    private static JsonNode JsonNodeOf(String json) throws IOException {
        return ContextScopeApiIT.JSON.readTree(json);
    }
}
