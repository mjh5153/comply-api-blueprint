package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * Admission control: two active scans per tenant, twenty-five across the service, expiry of stale scans and a race for
 * the last slots. The database keeps one global counter, so every test first drives all leftover scans of the shared
 * test database to a terminal state; the numbers asserted here then match the limits exactly.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"REL-11", "SCAN-12"})
class ScanAdmissionIT {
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
    void baseline() {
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

    int globalActive() {
        return admin.sql("select active_count from comply.scan_admission").query(Integer.class).single();
    }

    /** A fresh tenant that can submit any number of distinct scan inputs through the API. */
    final class Tenant {
        final TenantId id = TenantId.of(UUID.randomUUID().toString());
        final String token;

        Tenant() {
            ApiTestDatabase.DB.seedTenant(id, "ACTIVE");
            token = TestTenantAuthenticator.tokenFor(id, "alice");
        }

        /** A context and scope whose content is unique to {@code variant}, so each one is a new fingerprint. */
        String[] inputs(int variant) throws IOException {
            String observedAt = ContextScopeApiIT.observed();
            String context = "{\"assertions\":["
                    + ContextScopeApiIT.assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", observedAt)
                    + "," + ContextScopeApiIT.assertion("hipaa.workforce_size",
                            "{\"state\":\"KNOWN\",\"value\":" + (100 + variant) + "}", observedAt) + "]}";
            ResponseEntity<String> ctx = send(HttpMethod.POST, ContextScopeApiIT.CONTEXTS, context, null);
            assertThat(ctx.getStatusCode().value()).as(ctx.getBody()).isEqualTo(201);
            String contextId = ContextScopeApiIT.id(ctx, "contextVersionId");
            ResponseEntity<String> scope = send(HttpMethod.POST, ContextScopeApiIT.SCOPES,
                    "{\"contextVersionId\":\"" + contextId + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[]}",
                    null);
            assertThat(scope.getStatusCode().value()).as(scope.getBody()).isEqualTo(201);
            return new String[] {contextId, ContextScopeApiIT.id(scope, "scopeVersionId")};
        }

        ResponseEntity<String> scan(int variant) throws IOException {
            String[] in = inputs(variant);
            return send(HttpMethod.POST, "/v1/scans",
                    "{\"contextVersionId\":\"" + in[0] + "\",\"scopeVersionId\":\"" + in[1] + "\"}",
                    "key-" + UUID.randomUUID());
        }

        ResponseEntity<String> send(HttpMethod method, String path, String json, String key) {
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
    }

    static String scanId(ResponseEntity<String> response) throws IOException {
        return ContextScopeApiIT.tree(response).path("scanId").asText();
    }

    static void assertRefused(ResponseEntity<String> response) throws IOException {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(429);
        JsonNode body = ContextScopeApiIT.tree(response);
        assertThat(body.path("code").asText()).isEqualTo("ADMISSION_LIMIT");
        assertThat(body.path("type").asText()).isEqualTo("urn:comply:problem:admission-limit");
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("30");
        ContextScopeApiIT.assertValid("Problem", response);
    }

    private void execute(String sql, TenantId tenant, String scanId) {
        admin.sql(sql).param("t", tenant.value()).param("s", UUID.fromString(scanId)).update();
    }

    /**
     * Moves a scan's acceptance back two hours. The transition trigger protects that column, so it is disabled, the
     * row is updated and the trigger is enabled again in one transaction: DDL is transactional in Postgres, so no other
     * session ever sees the trigger off.
     */
    private void backdate(TenantId tenant, String scanId) throws SQLException {
        try (Connection connection = ApiTestDatabase.DB.superuser().dataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("alter table comply.scan disable trigger scan_transition");
                int updated = statement.executeUpdate("update comply.scan set accepted_at = now() - interval '2 hours'"
                        + " where tenant_id = '" + tenant.value() + "' and scan_id = '" + scanId + "'");
                assertThat(updated).isEqualTo(1);
                statement.execute("alter table comply.scan enable trigger scan_transition");
                connection.commit();
            } catch (SQLException | RuntimeException | Error failure) {
                connection.rollback();
                throw failure;
            }
        }
    }

    @Test
    @Tag("REL-11")
    @Tag("SCAN-12")
    void REL11_SCAN12_admissionStopsAtTwoPerTenantAndTwentyFiveGlobally() throws Exception {
        assertThat(globalActive()).isZero();

        // Two per tenant; the third is refused with a retry hint and leaves nothing behind.
        Tenant a = new Tenant();
        ResponseEntity<String> first = a.scan(1);
        ResponseEntity<String> second = a.scan(2);
        assertThat(first.getStatusCode().value()).as(first.getBody()).isEqualTo(202);
        assertThat(second.getStatusCode().value()).as(second.getBody()).isEqualTo(202);
        assertThat(globalActive()).isEqualTo(2);
        assertRefused(a.scan(3));
        assertThat(admin.sql("select count(*) from comply.scan where tenant_id = :t").param("t", a.id.value())
                .query(Integer.class).single()).isEqualTo(2);
        assertThat(globalActive()).isEqualTo(2);

        // A completed scan frees a slot.
        ScanSeeds.completedResult(admin, a.id, UUID.fromString(scanId(first)), 1);
        assertThat(globalActive()).isEqualTo(1);
        ResponseEntity<String> third = a.scan(3);
        assertThat(third.getStatusCode().value()).as(third.getBody()).isEqualTo(202);
        assertRefused(a.scan(4));

        // So does a cancelled one: the request only asks, the worker finishes the cancellation.
        String secondId = scanId(second);
        ResponseEntity<String> cancel = a.send(HttpMethod.POST, "/v1/scans/" + secondId + "/cancel", null, null);
        assertThat(cancel.getStatusCode().value()).isEqualTo(202);
        assertRefused(a.scan(4));
        execute("""
                update comply.scan set status = 'CANCELLED', version = version + 1, status_changed_at = now()
                where tenant_id = :t and scan_id = :s""", a.id, secondId);
        assertThat(a.scan(4).getStatusCode().value()).isEqualTo(202);

        // Expiry: a scan older than the limit is expired by the next accept and stops counting.
        ScanSeeds.retireActiveScans(admin);
        Tenant e = new Tenant();
        String stale = scanId(e.scan(1));
        String fresh = scanId(e.scan(2));
        assertRefused(e.scan(3));
        backdate(e.id, stale);
        ResponseEntity<String> afterExpiry = e.scan(3);
        assertThat(afterExpiry.getStatusCode().value()).as(afterExpiry.getBody()).isEqualTo(202);
        assertThat(admin.sql("select status from comply.scan where tenant_id = :t and scan_id = :s")
                .param("t", e.id.value()).param("s", UUID.fromString(stale)).query(String.class).single())
                .isEqualTo("EXPIRED");
        assertThat(admin.sql("select status from comply.scan where tenant_id = :t and scan_id = :s")
                .param("t", e.id.value()).param("s", UUID.fromString(fresh)).query(String.class).single())
                .isNotEqualTo("EXPIRED");
        assertThat(globalActive()).isEqualTo(2);

        // Twenty-five active scans over thirteen tenants: the next tenant's first scan is refused.
        ScanSeeds.retireActiveScans(admin);
        assertThat(globalActive()).isZero();
        Tenant late = new Tenant();
        String[] lateInputs = late.inputs(1);
        for (int i = 0; i < 13; i++) {
            TenantId seeded = TenantId.of(UUID.randomUUID().toString());
            ApiTestDatabase.DB.seedTenant(seeded, "ACTIVE");
            UUID context = ScanSeeds.context(admin, seeded);
            UUID scope = ScanSeeds.scope(admin, seeded, context);
            ScanSeeds.scan(admin, seeded, context, scope, published);
            if (i < 12) {
                ScanSeeds.scan(admin, seeded, context, scope, published);
            }
        }
        assertThat(globalActive()).isEqualTo(25);
        assertRefused(late.send(HttpMethod.POST, "/v1/scans",
                "{\"contextVersionId\":\"" + lateInputs[0] + "\",\"scopeVersionId\":\"" + lateInputs[1] + "\"}",
                "key-" + UUID.randomUUID()));
        assertThat(globalActive()).isEqualTo(25);

        // Ten tenants race for the five slots left when twenty are taken.
        ScanSeeds.retireActiveScans(admin);
        for (int i = 0; i < 10; i++) {
            TenantId seeded = TenantId.of(UUID.randomUUID().toString());
            ApiTestDatabase.DB.seedTenant(seeded, "ACTIVE");
            UUID context = ScanSeeds.context(admin, seeded);
            UUID scope = ScanSeeds.scope(admin, seeded, context);
            ScanSeeds.scan(admin, seeded, context, scope, published);
            ScanSeeds.scan(admin, seeded, context, scope, published);
        }
        assertThat(globalActive()).isEqualTo(20);
        List<Tenant> racers = new ArrayList<>();
        List<String[]> racerInputs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Tenant racer = new Tenant();
            racers.add(racer);
            racerInputs.add(racer.inputs(1));
        }
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                Tenant racer = racers.get(i);
                String[] in = racerInputs.get(i);
                Callable<Integer> call = () -> {
                    go.await();
                    return racer.send(HttpMethod.POST, "/v1/scans",
                            "{\"contextVersionId\":\"" + in[0] + "\",\"scopeVersionId\":\"" + in[1] + "\"}",
                            "key-" + UUID.randomUUID()).getStatusCode().value();
                };
                results.add(pool.submit(call));
            }
            go.countDown();
            int accepted = 0;
            int refused = 0;
            for (Future<Integer> result : results) {
                int status = result.get();
                if (status == 202) {
                    accepted++;
                } else if (status == 429) {
                    refused++;
                }
            }
            assertThat(accepted).isEqualTo(5);
            assertThat(refused).isEqualTo(5);
        } finally {
            pool.shutdownNow();
        }
        assertThat(globalActive()).isEqualTo(25);
    }

    /**
     * Sets a scan's status and moves its clocks back, with the transition trigger off for the one transaction (as
     * {@link #backdate} does). A null interval leaves that column alone.
     */
    private void setClocks(TenantId tenant, String scanId, String status, String acceptedAgo, String changedAgo)
            throws SQLException {
        try (Connection connection = ApiTestDatabase.DB.superuser().dataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("alter table comply.scan disable trigger scan_transition");
                int updated = statement.executeUpdate("update comply.scan set status = '" + status + "'"
                        + (acceptedAgo == null ? "" : ", accepted_at = now() - interval '" + acceptedAgo + "'")
                        + (changedAgo == null ? "" : ", status_changed_at = now() - interval '" + changedAgo + "'")
                        + " where tenant_id = '" + tenant.value() + "' and scan_id = '" + scanId + "'");
                assertThat(updated).isEqualTo(1);
                statement.execute("alter table comply.scan enable trigger scan_transition");
                connection.commit();
            } catch (SQLException | RuntimeException | Error failure) {
                connection.rollback();
                throw failure;
            }
        }
    }

    private String statusOf(TenantId tenant, String scanId) {
        return admin.sql("select status from comply.scan where tenant_id = :t and scan_id = :s")
                .param("t", tenant.value()).param("s", UUID.fromString(scanId)).query(String.class).single();
    }

    @Test
    @Tag("REL-11")
    @Tag("SCAN-12")
    void REL11_SCAN12_aWorkingScanPastBothTheExpiryAndTheLeaseFreesItsSlotOnTheNextAccept() throws Exception {
        Tenant e = new Tenant();
        String stuck = scanId(e.scan(1));
        String other = scanId(e.scan(2));
        assertRefused(e.scan(3));

        // Past the expiry but inside the stage lease: a worker may still hold it, so the slot stays taken.
        setClocks(e.id, stuck, "EVALUATING", "2 hours", "1 minute");
        assertRefused(e.scan(3));
        assertThat(statusOf(e.id, stuck)).isEqualTo("EVALUATING");

        // Past both: the accept expires it through FAILED_RETRYABLE in the same transaction and takes the slot.
        setClocks(e.id, stuck, "EVALUATING", "2 hours", "10 minutes");
        ResponseEntity<String> accepted = e.scan(3);
        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
        assertThat(statusOf(e.id, stuck)).isEqualTo("EXPIRED");
        assertThat(statusOf(e.id, other)).isNotEqualTo("EXPIRED");
        assertThat(admin.sql("select resume_status is null from comply.scan where tenant_id = :t and scan_id = :s")
                .param("t", e.id.value()).param("s", UUID.fromString(stuck)).query(Boolean.class).single())
                .isTrue();
        assertThat(globalActive()).isEqualTo(2);
    }

    @Test
    @Tag("REL-11")
    @Tag("SCAN-12")
    void REL11_SCAN12_aCancelRequestNobodyFinishedIsCancelledByTheNextAcceptAfterTheLease() throws Exception {
        Tenant e = new Tenant();
        String asked = scanId(e.scan(1));
        e.scan(2);
        ResponseEntity<String> cancel = e.send(HttpMethod.POST, "/v1/scans/" + asked + "/cancel", null, null);
        assertThat(cancel.getStatusCode().value()).isEqualTo(202);

        // A fresh request keeps its slot: the worker may still finish it.
        assertRefused(e.scan(3));
        assertThat(statusOf(e.id, asked)).isEqualTo("CANCEL_REQUESTED");

        // Past the stage lease the next accept finishes the cancellation and frees the slot.
        setClocks(e.id, asked, "CANCEL_REQUESTED", null, "10 minutes");
        ResponseEntity<String> accepted = e.scan(3);
        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
        assertThat(statusOf(e.id, asked)).isEqualTo("CANCELLED");
        assertThat(globalActive()).isEqualTo(2);
    }
}
