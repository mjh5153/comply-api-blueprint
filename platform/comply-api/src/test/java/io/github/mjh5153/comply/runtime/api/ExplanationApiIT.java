package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.ENABLED;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.IN_FLIGHT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MAX_INPUT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MAX_OUTPUT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MODEL;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MONTHLY_COST;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MONTHLY_TOKENS;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.PER_MINUTE;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The explanation endpoints with generous limits: on demand, result untouched, gate rejections, tenant scoping. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {ENABLED, MODEL, AiTestConfiguration.LOCATION,
        AiTestConfiguration.INPUT_RATE, AiTestConfiguration.OUTPUT_RATE,
        IN_FLIGHT + "5", PER_MINUTE + "100", MAX_INPUT + "100000", MAX_OUTPUT + "1000",
        MONTHLY_TOKENS + "100000000", MONTHLY_COST + "100000000000"})
@ActiveProfiles("test")
@Import({io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher.Config.class,
        ExplanationItSupport.Config.class})
@Implements({"DEC-EXPLAIN-ONDEMAND", "AGT-19", "SCAN-22", "INV-10", "AC-10", "SEC-01"})
class ExplanationApiIT extends ExplanationItSupport {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        database(registry);
    }

    @Test
    @Tag("DEC-EXPLAIN-ONDEMAND")
    @Tag("AGT-19")
    void DECEXPLAINONDEMAND_AGT19_explanationIsOnDemandAndNeverAScanStage() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String scanId = completedScan(tenant);
        assertThat(seedEvidenceBundle(scanId)).isPositive();

        // The scan state machine still names EXPLAINING, but explaining a result never moves the scan: the status and
        // version read back identical after every explain call below.
        String scanBefore = admin.sql("select status || ':' || version from comply.scan where scan_id = :s")
                .param("s", UUID.fromString(scanId)).query(String.class).single();
        assertThat(explanationRows(scanId)).isZero();
        assertThat(model.requests).isEmpty();
        assertThat(admin.sql("select status from comply.scan where scan_id = :s").param("s", UUID.fromString(scanId))
                .query(String.class).single()).isEqualTo("COMPLETED");

        ResponseEntity<String> created = explain(tenant, scanId);
        assertThat(created.getStatusCode().value()).as(created.getBody()).isEqualTo(201);
        ContextScopeApiIT.assertValid("ExplanationResponse", created);
        JsonNode body = ContextScopeApiIT.tree(created);
        assertThat(body.path("scanId").asText()).isEqualTo(scanId);
        assertThat(body.path("items")).hasSize(2);
        assertThat(body.path("modelId").asText()).isEqualTo("test-model");

        ResponseEntity<String> again = explain(tenant, scanId);
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(ContextScopeApiIT.tree(again).path("createdAt")).isEqualTo(body.path("createdAt"));
        assertThat(model.requests).hasSize(1);

        ResponseEntity<String> read = read(tenant, scanId);
        assertThat(read.getStatusCode().value()).isEqualTo(200);
        assertThat(ContextScopeApiIT.tree(read)).isEqualTo(body);

        String input = model.requests.get(0).inputJson();
        assertThat(input).doesNotContain(tenant.id.value().toString());
        String contextVersionId = admin.sql("select context_version_id::text from comply.scan where scan_id = :s")
                .param("s", UUID.fromString(scanId)).query(String.class).single();
        assertThat(input).doesNotContain(contextVersionId);
        assertThat(admin.sql("select status || ':' || version from comply.scan where scan_id = :s")
                .param("s", UUID.fromString(scanId)).query(String.class).single()).isEqualTo(scanBefore)
                .startsWith("COMPLETED:");
    }

    private Map<String, List<String>> snapshot(String scanId) {
        UUID id = UUID.fromString(scanId);
        return Map.of(
                "scan_result", admin.sql("select to_jsonb(t)::text from comply.scan_result t where scan_id = :s")
                        .param("s", id).query(String.class).list(),
                "applicability_result", admin.sql(
                        "select to_jsonb(t)::text from comply.applicability_result t where scan_id = :s order by 1")
                        .param("s", id).query(String.class).list(),
                "scan", admin.sql("select status || ':' || version from comply.scan where scan_id = :s")
                        .param("s", id).query(String.class).list());
    }

    @Test
    @Tag("INV-10")
    @Tag("AC-10")
    void INV10_AC10_resultRowsAndHashUnchangedByExplanation() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String scanId = completedScan(tenant);
        Map<String, List<String>> before = snapshot(scanId);
        String hash = admin.sql("select content_hash from comply.scan_result where scan_id = :s")
                .param("s", UUID.fromString(scanId)).query(String.class).single();

        model.summary = "This is legal advice.";
        ResponseEntity<String> rejected = explain(tenant, scanId);
        assertThat(rejected.getStatusCode().value()).isEqualTo(422);
        assertThat(snapshot(scanId)).isEqualTo(before);

        model.summary = "This rule applies to the organization.";
        ResponseEntity<String> ok = explain(tenant, scanId);
        assertThat(ok.getStatusCode().value()).as(ok.getBody()).isEqualTo(201);
        assertThat(ContextScopeApiIT.tree(ok).path("resultHash").asText()).isEqualTo(hash);
        assertThat(snapshot(scanId)).isEqualTo(before);
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_rejectedOutputIsStoredWithoutBodyAnd422() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String scanId = completedScan(tenant);
        model.summary = "this is legal advice";

        ResponseEntity<String> rejected = explain(tenant, scanId);
        problem(rejected, 422, "EXPLANATION_REJECTED");
        assertThat(ContextScopeApiIT.tree(rejected).path("finding").asText()).isEqualTo("AUTHORITY");
        assertThat(rejected.getBody()).doesNotContain("legal advice");
        assertThat(explanationRows(scanId, "REJECTED")).isEqualTo(1);
        assertThat(admin.sql("select count(*) from comply.scan_explanation where scan_id = :s and status = 'REJECTED'"
                + " and body is null and finding_code = 'AUTHORITY'").param("s", UUID.fromString(scanId))
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(read(tenant, scanId).getStatusCode().value()).isEqualTo(404);

        model.summary = "This rule applies to the organization.";
        ResponseEntity<String> retried = explain(tenant, scanId);
        assertThat(retried.getStatusCode().value()).as(retried.getBody()).isEqualTo(201);
        assertThat(explanationRows(scanId, "REJECTED")).isEqualTo(1);
        assertThat(explanationRows(scanId, "SUCCEEDED")).isEqualTo(1);
    }

    @Test
    @Tag("SEC-01")
    void SEC01_explanationIsTenantScoped() throws Exception {
        ScanIntake owner = new ScanIntake(http);
        ScanIntake other = new ScanIntake(http);
        String scanId = completedScan(owner);
        assertThat(explain(owner, scanId).getStatusCode().value()).isEqualTo(201);
        int rows = explanationRows(scanId, "SUCCEEDED");
        int calls = model.requests.size();

        problem(explain(other, scanId), 404, "SCAN_NOT_FOUND");
        problem(read(other, scanId), 404, "SCAN_NOT_FOUND");
        assertThat(explanationRows(scanId, "SUCCEEDED")).isEqualTo(rows);
        assertThat(model.requests).hasSize(calls);
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_unknownMalformedAndUnfinishedScansAreRefusedBeforeTheModel() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        problem(explain(tenant, UUID.randomUUID().toString()), 404, "SCAN_NOT_FOUND");
        problem(explain(tenant, "not-a-uuid"), 400, "INVALID_REQUEST");
        String accepted = tenant.accept();
        problem(explain(tenant, accepted), 409, "SCAN_NOT_COMPLETED");
        problem(read(tenant, accepted), 404, "EXPLANATION_NOT_FOUND");
        assertThat(model.requests).isEmpty();
    }
}
