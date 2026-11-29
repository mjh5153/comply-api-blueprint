package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Shared seeding, a scripted explanation model and HTTP helpers for the explanation ITs. No network (TEST-04). */
@Implements({"TEST-04", "SCAN-22"})
abstract class ExplanationItSupport {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String ENABLED = "comply.ai.explanations.enabled=true";
    static final String MODEL = "comply.ai.vertex.model-id=test-model";
    static final String IN_FLIGHT = "comply.ai.explanations.limits.max-in-flight=";
    static final String PER_MINUTE = "comply.ai.explanations.limits.per-minute=";
    static final String MAX_INPUT = "comply.ai.explanations.limits.max-input-tokens=";
    static final String MAX_OUTPUT = "comply.ai.explanations.limits.max-output-tokens=";
    static final String MONTHLY_TOKENS = "comply.ai.explanations.limits.monthly-tokens=";
    static final String MONTHLY_COST = "comply.ai.explanations.limits.monthly-cost-micros=";

    /** Replaces the model. It answers faithfully for the rules in the input unless a test changes the summary. */
    static final class Gateway implements ModelGateway {
        final List<ModelRequest> requests = new CopyOnWriteArrayList<>();
        volatile String summary = "This rule applies to the organization.";
        volatile CountDownLatch entered;
        volatile CountDownLatch release;

        void reset() {
            requests.clear();
            summary = "This rule applies to the organization.";
            entered = null;
            release = null;
        }

        @Override
        public ModelResponse invoke(ModelRequest request) {
            requests.add(request);
            CountDownLatch hold = release;
            if (hold != null) {
                entered.countDown();
                try {
                    hold.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new ModelResponse(answer(request.inputJson()), 100, 50);
        }

        private String answer(String inputJson) {
            try {
                JsonNode input = JSON.readTree(inputJson);
                ObjectNode out = JSON.createObjectNode();
                ArrayNode items = out.putArray("items");
                for (JsonNode rule : input.get("rules")) {
                    ObjectNode item = items.addObject();
                    item.put("ruleId", rule.get("ruleId").asText());
                    item.put("summary", summary);
                    item.set("citedLocators", rule.get("locators"));
                }
                return JSON.writeValueAsString(out);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean
        @Primary
        Gateway explanationGateway() {
            return new Gateway();
        }
    }

    @Autowired
    TestRestTemplate http;
    @Autowired
    RecordingCommandPublisher publisher;
    @Autowired
    Gateway model;

    final JdbcClient admin = ApiTestDatabase.DB.admin();

    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @BeforeEach
    void seed() {
        ScanSeeds.retireActiveScans(admin);
        publisher.reset();
        model.reset();
        ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}")),
                List.of("nist:ac-1", "nist:ac-2"));
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(ApiTestDatabase.DB.admin());
    }

    /** Accepts a scan for the tenant and drives it to COMPLETED with two stored outcomes. */
    String completedScan(ScanIntake tenant) {
        String scanId = tenant.accept();
        ScanSeeds.completedResult(admin, tenant.id, UUID.fromString(scanId), 2);
        return scanId;
    }

    /** A second completed scan for the same tenant, distinct from {@link #completedScan}'s. */
    String anotherCompletedScan(ScanIntake tenant) {
        String scanId = tenant.acceptAnother();
        ScanSeeds.completedResult(admin, tenant.id, UUID.fromString(scanId), 2);
        return scanId;
    }

    ResponseEntity<String> explain(ScanIntake tenant, String scanId) {
        return ScanIntake.send(http, HttpMethod.POST, "/v1/scans/" + scanId + "/explanation", tenant.token, null,
                null);
    }

    ResponseEntity<String> read(ScanIntake tenant, String scanId) {
        return ScanIntake.send(http, HttpMethod.GET, "/v1/scans/" + scanId + "/explanation", tenant.token, null,
                null);
    }

    int explanationRows(String scanId, String status) {
        return admin.sql("select count(*) from comply.scan_explanation where scan_id = :s and status = :st")
                .param("s", UUID.fromString(scanId)).param("st", status).query(Integer.class).single();
    }

    static void problem(ResponseEntity<String> response, int status, String code) throws IOException {
        ScanApiIT.problem(response, status, code);
    }

    static void assertRetryAfter(ResponseEntity<String> response, String seconds) {
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo(seconds);
    }
}
