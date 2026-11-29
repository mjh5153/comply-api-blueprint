package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.ScanCommandAuthenticator;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.rules.domain.ApplicabilityMapper;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.runtime.api.ComplyApiApplication;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.net.URL;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * One scan from the tenant API to a stored result across both applications in one JVM and one PostgreSQL container.
 * The API runs as api_rw with its own application.yaml and a recording publisher instead of Pub/Sub; the worker runs
 * as worker_rw behind the test push authenticator. A bridge in the test turns each recorded publish into a Pub/Sub
 * push envelope and posts it to the worker's push endpoint, so the only thing replaced is the network between them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPushAuthenticator.class)
@Implements({"TEST-09", "AC-11", "NFR-06"})
class ScanEndToEndIT {
    private static final PostgresTestDatabase DB = WorkerTestSupport.DB;
    private static final String OPERATOR_TENANT = "0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a";
    private static final List<String> LOCATORS = List.of("nist:ac-1", "nist:ac-2", "nist:ac-3");

    static ConfigurableApplicationContext api;
    static RecordingCommandPublisher publisher;
    static TestRestTemplate apiHttp;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @BeforeAll
    static void startApi() throws Exception {
        DB.seedTenant(TenantId.of(OPERATOR_TENANT), "ACTIVE");
        Login apiLogin = DB.loginAs("api_rw");
        Login migrator = DB.migrator();
        Login relay = DB.loginAs("outbox_relay");
        Login publisherLogin = DB.loginAs("publisher");
        // The worker's classpath also holds the worker's own application.yaml first, so the API's file is named by the
        // location of the comply-api classes, whether the reactor gives a jar or a classes directory.
        String location = ComplyApiApplication.class.getProtectionDomain().getCodeSource().getLocation().toString();
        String yaml = location.endsWith("/") ? location + "application.yaml" : "jar:" + location + "!/application.yaml";
        api = new SpringApplicationBuilder(ComplyApiApplication.class, RecordingCommandPublisher.Config.class)
                .profiles("test")
                .run("--spring.config.location=" + yaml,
                        "--server.port=0",
                        "--COMPLY_MANAGEMENT_PORT=0",
                        "--COMPLY_DB_URL=" + apiLogin.url(),
                        "--COMPLY_DB_USER=" + apiLogin.username(),
                        "--COMPLY_DB_PASSWORD=" + apiLogin.password(),
                        "--COMPLY_MIGRATOR_USER=" + migrator.username(),
                        "--COMPLY_MIGRATOR_PASSWORD=" + migrator.password(),
                        "--COMPLY_TENANT_REF_KEY=test-tenant-ref-key-0123456789abcdef0123456789",
                        "--COMPLY_OPERATOR_TENANT_ID=" + OPERATOR_TENANT,
                        "--COMPLY_PUBLISHER_DB_URL=" + publisherLogin.url(),
                        "--COMPLY_PUBLISHER_DB_USER=" + publisherLogin.username(),
                        "--COMPLY_PUBLISHER_DB_PASSWORD=" + publisherLogin.password(),
                        "--COMPLY_RELAY_DB_URL=" + relay.url(),
                        "--COMPLY_RELAY_DB_USERNAME=" + relay.username(),
                        "--COMPLY_RELAY_DB_PASSWORD=" + relay.password());
        publisher = api.getBean(RecordingCommandPublisher.class);
        String port = api.getEnvironment().getProperty("local.server.port");
        apiHttp = new TestRestTemplate(new RestTemplateBuilder().rootUri("http://localhost:" + port));
    }

    @AfterAll
    static void stopApi() {
        ScanSeeds.retireActiveScans(DB.admin());
        if (api != null) {
            api.close();
        }
    }

    @Autowired
    TestRestTemplate workerHttp;

    @Autowired
    ContextRepository contexts;

    @Autowired
    ScopeRepository scopes;

    @Autowired
    PublishedRulesetReader reader;

    private final JdbcClient admin = DB.admin();
    private Bridge bridge;

    @BeforeEach
    void startBridge() {
        ScanSeeds.retireActiveScans(admin);
        publisher.reset();
        bridge = new Bridge();
        bridge.start();
    }

    @AfterEach
    void stopBridge() {
        bridge.stop();
    }

    /**
     * Forwards each message the API's publisher records to the worker's push endpoint as a Pub/Sub envelope, exactly
     * once, from a background thread, as the subscription would. {@link #forward} pushes one message on demand.
     */
    final class Bridge {
        final List<Integer> answers = new CopyOnWriteArrayList<>();
        private volatile boolean running = true;
        private int forwarded;
        private Thread thread;

        void start() {
            thread = new Thread(() -> {
                while (running) {
                    List<RecordingCommandPublisher.Published> seen = publisher.published();
                    while (forwarded < seen.size()) {
                        answers.add(forward(seen.get(forwarded++)));
                    }
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "scan-bridge");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() {
            running = false;
            thread.interrupt();
        }

        int forward(RecordingCommandPublisher.Published message) {
            return WorkerTestSupport.post(workerHttp,
                    WorkerTestSupport.envelope(WorkerTestSupport.base64(message.messageJson()), message.attributes()),
                    TestPushAuthenticator.HEADER);
        }
    }

    /** A fresh ACTIVE tenant with its bearer token. */
    private record Tenant(TenantId id, String token) {
        static Tenant create() {
            TenantId id = TenantId.of(UUID.randomUUID().toString());
            DB.seedTenant(id, "ACTIVE");
            return new Tenant(id, TestTenantAuthenticator.tokenFor(id, "alice"));
        }
    }

    private ResponseEntity<String> call(Tenant tenant, HttpMethod method, String path, String json, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(tenant.token());
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        if (json != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return apiHttp.exchange(path, method, new HttpEntity<>(json, headers), String.class);
    }

    private JsonNode body(ResponseEntity<String> response) throws Exception {
        return WorkerTestSupport.JSON.readTree(response.getBody());
    }

    private static String assertion(String factId, String value, String observedAt) {
        return "{\"factId\":\"" + factId + "\",\"factVersion\":1,\"subject\":\"acme-corp\",\"value\":" + value
                + ",\"source\":\"ORGANIZATION\",\"method\":\"DECLARED\",\"observedAt\":\"" + observedAt
                + "\",\"verification\":\"SELF_ATTESTED\"}";
    }

    private Published publish() {
        Published published = ScanSeeds.publishedRuleset(DB,
                List.of(WorkerTestSupport.predicate(
                                "{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        WorkerTestSupport.predicate(
                                "{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}"),
                        WorkerTestSupport.predicate(
                                "{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}")),
                LOCATORS);
        ScanSeeds.withUnits(DB, published, LOCATORS);
        return published;
    }

    /** The content hash of the pinned context and scope evaluated under {@code ruleset}. */
    private String recompute(AuthenticatedPrincipal principal, RulesetVersionId ruleset, String contextId,
                             String scopeId) {
        return TenantContext.callAs(principal, () -> {
            OperatingContextVersion pinnedContext = contexts.find(UUID.fromString(contextId)).orElseThrow();
            AssessmentScopeVersion pinnedScope = scopes.find(UUID.fromString(scopeId)).orElseThrow();
            Instant now = Instant.now();
            List<RuleOutcome> outcomes = reader.rules(ruleset).stream()
                    .map(rule -> ApplicabilityMapper.map(rule, pinnedContext.facts(), pinnedScope.selection(),
                            reader.provisionalFacts(), now))
                    .toList();
            return ScanResult.contentHashOf(outcomes).value();
        });
    }

    private void awaitCompleted(Tenant tenant, String scanId) {
        await().atMost(30, TimeUnit.SECONDS).pollInterval(100, TimeUnit.MILLISECONDS).untilAsserted(() -> {
            JsonNode status = body(call(tenant, HttpMethod.GET, "/v1/scans/" + scanId, null, null));
            assertThat(status.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(status.path("acknowledgment").asText()).isEqualTo("RESULT_PERSISTED");
        });
    }

    @Test
    @Tag("TEST-09")
    @Tag("AC-11")
    @Tag("NFR-06")
    void TEST09_AC11_NFR06_aPublishedRulesetIsScannedDeduplicatedAndReproduced() throws Exception {
        Published published = publish();
        Tenant tenant = Tenant.create();
        String observedAt = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS).toString();

        ResponseEntity<String> context = call(tenant, HttpMethod.POST, "/v1/operating-contexts",
                "{\"assertions\":[" + assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}",
                        observedAt) + "," + assertion("hipaa.entity_type",
                        "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", observedAt) + "]}", null);
        assertThat(context.getStatusCode().value()).as(context.getBody()).isEqualTo(201);
        String contextId = body(context).path("contextVersionId").asText();
        ResponseEntity<String> scope = call(tenant, HttpMethod.POST, "/v1/assessment-scopes",
                "{\"contextVersionId\":\"" + contextId + "\",\"regulations\":{\"include\":[\"nist\"]},\"items\":[]}",
                null);
        assertThat(scope.getStatusCode().value()).as(scope.getBody()).isEqualTo(201);
        String scopeId = body(scope).path("scopeVersionId").asText();
        String scanBody = "{\"contextVersionId\":\"" + contextId + "\",\"scopeVersionId\":\"" + scopeId + "\"}";

        // Accepted: durably recorded and published, 202.
        ResponseEntity<String> accepted = call(tenant, HttpMethod.POST, "/v1/scans", scanBody, "e2e-key-0001");
        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
        String scanId = body(accepted).path("scanId").asText();
        assertThat(body(accepted).path("rulesetVersion").asText()).isEqualTo(published.rulesetVersionId());
        assertThat(body(accepted).path("acknowledgment").asText()).isEqualTo("DURABLY_ACCEPTED");

        // The bridge delivers it to the worker; the scan completes and the result is persisted.
        awaitCompleted(tenant, scanId);
        assertThat(publisher.published()).hasSize(1);
        JsonNode result = body(call(tenant, HttpMethod.GET, "/v1/scans/" + scanId + "/result", null, null));
        assertThat(result.path("results")).hasSize(3);
        List<String> ruleIds = new ArrayList<>();
        for (JsonNode rule : result.path("results")) {
            ruleIds.add(rule.path("ruleId").asText());
            assertThat(rule.path("trace").path("path").asText()).as("every result keeps its trace").isEqualTo("$");
            assertThat(rule.path("trace").path("op").asText()).isNotBlank();
            assertThat(rule.path("locators")).as("every result keeps its locators").isNotEmpty();
        }
        assertThat(ruleIds).containsExactlyInAnyOrderElementsOf(
                published.ruleIds().stream().map(UUID::toString).toList());
        JsonNode counts = result.path("counts");
        int total = 0;
        for (String name : List.of("applicable", "notApplicable", "exempt", "outOfScope", "requiresMoreInformation",
                "potentiallyApplicable")) {
            total += counts.path(name).asInt();
        }
        assertThat(total).isEqualTo(3);
        List<String> bundleHashes = admin.sql("select bundle_hash::text from comply.evidence_bundle "
                + "where catalog_version_id = :c").param("c", published.catalogVersionId()).query(String.class).list();
        assertThat(bundleHashes).hasSize(1);
        assertThat(result.path("evidenceBundleHash").asText()).isEqualTo(bundleHashes.get(0));
        String storedContentHash = result.path("contentHash").asText();

        // The same inputs under a new key are deduplicated: 200, the same scan, and nothing new is published.
        ResponseEntity<String> repeat = call(tenant, HttpMethod.POST, "/v1/scans", scanBody, "e2e-key-0002");
        assertThat(repeat.getStatusCode().value()).as(repeat.getBody()).isEqualTo(200);
        assertThat(body(repeat).path("deduplicated").asBoolean()).isTrue();
        assertThat(body(repeat).path("scanId").asText()).isEqualTo(scanId);
        assertThat(publisher.published()).hasSize(1);

        // Reproduce: a newer ruleset is published; the old scan's pinned versions still give the stored hash.
        Published newer = publish();
        assertThat(newer.rulesetVersionId()).isNotEqualTo(published.rulesetVersionId());
        RulesetVersionId pinned = RulesetVersionId.of(
                body(call(tenant, HttpMethod.GET, "/v1/scans/" + scanId, null, null)).path("rulesetVersion").asText());
        assertThat(pinned.value()).isEqualTo(published.rulesetVersionId());
        AuthenticatedPrincipal principal = new ScanCommandAuthenticator()
                .authenticate(ScanCommandAuthenticator.PREFIX + tenant.id().value()).orElseThrow();
        String recomputed = recompute(principal, pinned, contextId, scopeId);
        assertThat(recomputed).isEqualTo(storedContentHash);
        // The newer ruleset has other rules, so the same inputs hash differently under it: the match above is the
        // pin at work, not a hash that ignores the ruleset.
        String fromNewer = recompute(principal, RulesetVersionId.of(newer.rulesetVersionId()), contextId, scopeId);
        assertThat(fromNewer).isNotEqualTo(storedContentHash);

        // A new scan pins the newer ruleset and is a different scan.
        ResponseEntity<String> second = call(tenant, HttpMethod.POST, "/v1/scans", scanBody, "e2e-key-0003");
        assertThat(second.getStatusCode().value()).as(second.getBody()).isEqualTo(202);
        assertThat(body(second).path("scanId").asText()).isNotEqualTo(scanId);
        assertThat(body(second).path("rulesetVersion").asText()).isEqualTo(newer.rulesetVersionId());
        awaitCompleted(tenant, body(second).path("scanId").asText());
        assertThat(bridge.answers).as("every delivery was acknowledged").containsOnly(204);

        // The same message again changes nothing.
        Map<String, Object> scanBefore = WorkerTestSupport.scanRow(UUID.fromString(scanId));
        long resultsBefore = WorkerTestSupport.count("scan_result", UUID.fromString(scanId));
        long outcomesBefore = WorkerTestSupport.count("applicability_result", UUID.fromString(scanId));
        assertThat(bridge.forward(publisher.published().get(0))).isEqualTo(204);
        assertThat(WorkerTestSupport.scanRow(UUID.fromString(scanId))).isEqualTo(scanBefore);
        assertThat(scanBefore).containsEntry("status", "COMPLETED");
        assertThat(WorkerTestSupport.count("scan_result", UUID.fromString(scanId))).isEqualTo(resultsBefore)
                .isEqualTo(1);
        assertThat(WorkerTestSupport.count("applicability_result", UUID.fromString(scanId)))
                .isEqualTo(outcomesBefore).isEqualTo(3);
        JsonNode again = body(call(tenant, HttpMethod.GET, "/v1/scans/" + scanId + "/result", null, null));
        assertThat(again.path("contentHash").asText()).isEqualTo(storedContentHash);
    }
}
