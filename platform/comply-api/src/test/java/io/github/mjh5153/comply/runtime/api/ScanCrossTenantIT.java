package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tenant B can neither read nor change anything tenant A owns on the scan path, through the endpoints or through the
 * database login the API uses: every scan table is empty for B, and A's rows are untouched by B's attempts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"AC-15", "SEC-08"})
class ScanCrossTenantIT {
    static final List<String> SCAN_TABLES = List.of("operating_context_version", "fact_assertion",
            "assessment_scope_version", "scope_regulation", "scope_item", "scan", "scan_idempotency_key",
            "scan_result", "applicability_result");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    RecordingCommandPublisher publisher;

    final JdbcClient admin = ApiTestDatabase.DB.admin();

    @BeforeEach
    void seed() {
        ScanSeeds.retireActiveScans(admin);
        publisher.reset();
        ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}")),
                List.of("nist:ac-1", "nist:ac-2"));
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(ApiTestDatabase.DB.admin());
    }

    ResponseEntity<String> call(String token, HttpMethod method, String path, String json, String key) {
        return ScanIntake.send(http, method, path, token, json, key);
    }

    String create(String token, String path, String json, String member) throws Exception {
        ResponseEntity<String> response = call(token, HttpMethod.POST, path, json, null);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
        return ContextScopeApiIT.id(response, member);
    }

    /** Every row of the nine tables that belongs to the tenant, as JSON text, read with the owner's privileges. */
    Map<String, List<String>> snapshot(TenantId tenant) {
        Map<String, List<String>> rows = new LinkedHashMap<>();
        for (String table : SCAN_TABLES) {
            rows.put(table, admin.sql("select to_jsonb(t)::text from comply." + table
                    + " t where tenant_id = :t order by 1").param("t", tenant.value()).query(String.class).list());
        }
        return rows;
    }

    /** One count per table, taken as the API's own database login with the tenant bound as the API binds it. */
    Map<String, Long> countsAs(TenantId tenant) {
        DataSource ds = ApiTestDatabase.DB.loginAs("api_rw").dataSource();
        JdbcClient jdbc = JdbcClient.create(ds);
        return new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :t, true)").param("t", tenant.value().toString())
                    .query(String.class).single();
            Map<String, Long> counts = new LinkedHashMap<>();
            for (String table : SCAN_TABLES) {
                counts.put(table, jdbc.sql("select count(*) from comply." + table).query(Long.class).single());
            }
            return counts;
        });
    }

    @Test
    @Tag("AC-15")
    @Tag("SEC-08")
    void AC15_SEC08_everyScanTableAndEndpointIsTenantIsolated() throws Exception {
        TenantId a = TenantId.of(UUID.randomUUID().toString());
        TenantId b = TenantId.of(UUID.randomUUID().toString());
        ApiTestDatabase.DB.seedTenant(a, "ACTIVE");
        ApiTestDatabase.DB.seedTenant(b, "ACTIVE");
        String tokenA = TestTenantAuthenticator.tokenFor(a, "alice");
        String tokenB = TestTenantAuthenticator.tokenFor(b, "bob");

        // Tenant A builds a context, a scope and a scan, and completes it.
        String observedAt = ContextScopeApiIT.observed();
        String contextId = create(tokenA, ContextScopeApiIT.CONTEXTS, "{\"assertions\":["
                + ContextScopeApiIT.assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", observedAt)
                + "," + ContextScopeApiIT.assertion("hipaa.entity_type",
                        "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", observedAt) + "]}", "contextVersionId");
        String scopeId = create(tokenA, ContextScopeApiIT.SCOPES, "{\"contextVersionId\":\"" + contextId
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[]}", "scopeVersionId");
        ResponseEntity<String> accepted = call(tokenA, HttpMethod.POST, "/v1/scans",
                "{\"contextVersionId\":\"" + contextId + "\",\"scopeVersionId\":\"" + scopeId + "\"}",
                "key-" + UUID.randomUUID());
        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
        String scanId = ContextScopeApiIT.tree(accepted).path("scanId").asText();
        ScanSeeds.completedResult(admin, a, UUID.fromString(scanId), 2);

        // Positive control: A reads all of it, so the 404s below are isolation and not a missing row.
        assertThat(call(tokenA, HttpMethod.GET, ContextScopeApiIT.CONTEXTS + "/" + contextId, null, null)
                .getStatusCode().value()).isEqualTo(200);
        assertThat(call(tokenA, HttpMethod.GET, ContextScopeApiIT.SCOPES + "/" + scopeId, null, null)
                .getStatusCode().value()).isEqualTo(200);
        assertThat(call(tokenA, HttpMethod.GET, "/v1/scans/" + scanId, null, null).getStatusCode().value())
                .isEqualTo(200);
        assertThat(call(tokenA, HttpMethod.GET, "/v1/scans/" + scanId + "/result", null, null).getStatusCode()
                .value()).isEqualTo(200);
        Map<String, Long> aCounts = countsAs(a);
        // The scope has no items, so scope_item is the one table A legitimately leaves empty.
        assertThat(aCounts).as("A sees its own rows in every other table").allSatisfy((table, count) -> {
            if (!table.equals("scope_item")) {
                assertThat(count).as(table).isPositive();
            }
        });
        Map<String, List<String>> before = snapshot(a);

        // Tenant B gets 404 with the matching code on every endpoint that names A's rows.
        ScanApiIT.problem(call(tokenB, HttpMethod.GET, ContextScopeApiIT.CONTEXTS + "/" + contextId, null, null),
                404, "CONTEXT_NOT_FOUND");
        ScanApiIT.problem(call(tokenB, HttpMethod.GET, ContextScopeApiIT.SCOPES + "/" + scopeId, null, null),
                404, "SCOPE_NOT_FOUND");
        ScanApiIT.problem(call(tokenB, HttpMethod.GET, "/v1/scans/" + scanId, null, null), 404, "SCAN_NOT_FOUND");
        ScanApiIT.problem(call(tokenB, HttpMethod.GET, "/v1/scans/" + scanId + "/result", null, null), 404,
                "SCAN_NOT_FOUND");
        ScanApiIT.problem(call(tokenB, HttpMethod.POST, "/v1/scans/" + scanId + "/cancel", null, null), 404,
                "SCAN_NOT_FOUND");
        ScanApiIT.problem(call(tokenB, HttpMethod.POST, "/v1/scans",
                "{\"contextVersionId\":\"" + contextId + "\",\"scopeVersionId\":\"" + scopeId + "\"}",
                "key-" + UUID.randomUUID()), 404, "CONTEXT_NOT_FOUND");

        // Through the API's own login bound to B, every table is empty.
        assertThat(countsAs(b)).as("B sees nothing of A in any scan table")
                .containsExactlyInAnyOrderEntriesOf(zeros());

        // B's attempts changed none of A's rows.
        assertThat(snapshot(a)).isEqualTo(before);
        assertThat(call(tokenA, HttpMethod.GET, "/v1/scans/" + scanId, null, null).getBody())
                .contains("\"status\":\"COMPLETED\"");
    }

    private static Map<String, Long> zeros() {
        Map<String, Long> zero = new LinkedHashMap<>();
        SCAN_TABLES.forEach(table -> zero.put(table, 0L));
        return zero;
    }
}
