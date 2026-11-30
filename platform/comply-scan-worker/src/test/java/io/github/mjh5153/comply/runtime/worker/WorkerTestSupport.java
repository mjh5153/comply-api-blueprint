package io.github.mjh5153.comply.runtime.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * What the worker ITs share: the worker's database login, a published ruleset with its units, a fresh tenant with a
 * QUEUED scan, and the Pub/Sub push envelope. The worker connects as worker_rw, never as the API or the superuser, so
 * row-level security applies to everything it does.
 */
final class WorkerTestSupport {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ObjectMapper JSON = new ObjectMapper();
    static final String PATH = "/internal/pubsub/scan-commands";
    static final List<String> LOCATORS = List.of("nist:ac-1", "nist:ac-2");

    /** A fresh tenant with a context, a scope and one scan in QUEUED. */
    record Seeded(TenantId tenant, UUID scanId, String fingerprint, Published published) {
        ScanRequested message() {
            return new ScanRequested(ScanRequested.SCHEMA_VERSION, scanId, tenant, ContentHash.parse(fingerprint));
        }
    }

    private WorkerTestSupport() {
    }

    static void workerDatabase(DynamicPropertyRegistry registry) {
        Login worker = DB.loginAs("worker_rw");
        registry.add("COMPLY_DB_URL", worker::url);
        registry.add("COMPLY_DB_USER", worker::username);
        registry.add("COMPLY_DB_PASSWORD", worker::password);
        registry.add("COMPLY_TENANT_REF_KEY", () -> "test-tenant-ref-key-0123456789abcdef0123456789");
    }

    /** A published ruleset of two rules whose units exist in a member run, so a bundle can be built from it. */
    static Published publishRuleset() {
        Published published = ScanSeeds.publishedRuleset(DB,
                List.of(predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        predicate("{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}")),
                LOCATORS);
        ScanSeeds.withUnits(DB, published, LOCATORS);
        return published;
    }

    static String predicate(String root) {
        return "{\"schemaVersion\":\"predicate/1\",\"root\":" + root + "}";
    }

    /** A scan in ACCEPTED, the state the fast path has not yet moved. */
    static Seeded acceptedScan(Published published) {
        TenantId tenant = TenantId.of(UUID.randomUUID().toString());
        DB.seedTenant(tenant, "ACTIVE");
        JdbcClient admin = DB.admin();
        UUID context = ScanSeeds.readableContext(admin, tenant);
        UUID scope = ScanSeeds.readableScope(admin, tenant, context);
        UUID scan = ScanSeeds.scan(admin, tenant, context, scope, published);
        String fingerprint = admin.sql("select fingerprint::text from comply.scan where scan_id = :s")
                .param("s", scan).query(String.class).single();
        return new Seeded(tenant, scan, fingerprint, published);
    }

    /** A scan in QUEUED at version 1, as the fast path leaves it. */
    static Seeded queuedScan(Published published) {
        Seeded seeded = acceptedScan(published);
        DB.admin().sql("update comply.scan set status = 'QUEUED', version = version + 1, status_changed_at = now() "
                + "where scan_id = :s").param("s", seeded.scanId()).update();
        return seeded;
    }

    static String envelope(ScanRequested message) {
        return envelope(base64(payload(message)), Map.of("eventType", "scan.requested", "schemaVersion", "1"));
    }

    static String payload(ScanRequested message) {
        ObjectNode node = JSON.createObjectNode();
        node.put("schemaVersion", message.schemaVersion());
        node.put("scanId", message.scanId().toString());
        node.put("tenantRef", message.tenant().value().toString());
        node.put("fingerprint", message.fingerprint().value());
        return node.toString();
    }

    static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** The Pub/Sub push body around an already base64 data member. */
    static String envelope(String data, Map<String, String> attributes) {
        ObjectNode message = JSON.createObjectNode();
        message.put("data", data);
        ObjectNode attrs = message.putObject("attributes");
        attributes.forEach(attrs::put);
        message.put("messageId", UUID.randomUUID().toString());
        message.put("publishTime", "2026-11-28T10:00:00Z");
        ObjectNode root = JSON.createObjectNode();
        root.set("message", message);
        root.put("subscription", "projects/p/subscriptions/scan-commands");
        try {
            return JSON.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static int push(TestRestTemplate http, ScanRequested message) {
        return post(http, envelope(message), TestPushAuthenticator.HEADER);
    }

    /** Posts a body with the given Authorization header (null for none) and returns the status. */
    static int post(TestRestTemplate http, String body, String authorization) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return http.postForEntity(PATH, new HttpEntity<>(body, headers), String.class).getStatusCode().value();
    }

    static Map<String, Object> scanRow(UUID scanId) {
        return DB.admin().sql("select status, version, resume_status, failure_code from comply.scan "
                + "where scan_id = :s").param("s", scanId).query().singleRow();
    }

    static long version(UUID scanId) {
        return (Long) scanRow(scanId).get("version");
    }

    static long count(String table, UUID scanId) {
        return DB.admin().sql("select count(*) from comply." + table + " where scan_id = :s")
                .param("s", scanId).query(Long.class).single();
    }
}
