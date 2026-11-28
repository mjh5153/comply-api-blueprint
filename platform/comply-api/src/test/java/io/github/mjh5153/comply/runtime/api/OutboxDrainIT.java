package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcOutboxRelayRepository;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * The scheduled drain on the relay pool. The test database is shared with every other IT class, which may leave
 * unpublished outbox rows behind. Each test therefore first marks every leftover unpublished row published (a legal
 * NULL to value move for the trigger), and then asserts about the rows of its own scans: by event id and by scan id in
 * the payloads the publisher saw, never by a count of everything the drain handled.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"DEC-RELAY", "DEC-RELAY-ROLE", "DATA-37", "NFR-04", "INV-16", "TEST-07"})
class OutboxDrainIT {
    static final String DRAIN = "/internal/outbox/drain";
    static final ObjectMapper JSON = new ObjectMapper();
    static Login relayLogin;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
        relayLogin = ApiTestDatabase.DB.loginAs("outbox_relay");
        registry.add("COMPLY_RELAY_DB_URL", relayLogin::url);
        registry.add("COMPLY_RELAY_DB_USERNAME", relayLogin::username);
        registry.add("COMPLY_RELAY_DB_PASSWORD", relayLogin::password);
        registry.add("comply.relay.drain-age", () -> "PT0.001S");
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    RecordingCommandPublisher publisher;

    @Autowired
    JdbcOutboxRelayRepository outbox;

    JdbcClient admin = ApiTestDatabase.DB.admin();
    final String operator = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", "OUTBOX_RELAY");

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

    ResponseEntity<String> drain(String bearer) {
        return ScanIntake.send(http, HttpMethod.POST, DRAIN, bearer, null, null);
    }

    UUID eventOf(ScanIntake tenant, String scanId) {
        return admin.sql("select event_id from comply.outbox_event where tenant_id = :t and payload ->> 'scanId' = :s")
                .param("t", tenant.id.value()).param("s", scanId).query(UUID.class).single();
    }

    boolean isPublished(UUID eventId) {
        return admin.sql("select published_at is not null from comply.outbox_event where event_id = :e")
                .param("e", eventId).query(Boolean.class).single();
    }

    /** The stored stamp as text; only for a row that is published. */
    String stamp(UUID eventId) {
        return admin.sql("select published_at::text from comply.outbox_event where event_id = :e")
                .param("e", eventId).query(String.class).single();
    }

    /** How many times the publisher saw a command for this scan. */
    long seen(String scanId) {
        return publisher.published().stream().filter(p -> scanIdOf(p).equals(scanId)).count();
    }

    static String scanIdOf(RecordingCommandPublisher.Published published) {
        try {
            return JSON.readTree(published.messageJson()).path("scanId").asText();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    JsonNode body(ResponseEntity<String> response) throws java.io.IOException {
        return ContextScopeApiIT.tree(response);
    }

    @Test
    @Tag("DEC-RELAY")
    @Tag("DEC-RELAY-ROLE")
    @Tag("DATA-37")
    void DECRELAY_DECRELAYROLE_DATA37_drainPublishesAgedRowsOnTheRelayPoolOnly() throws Exception {
        publisher.failNext(2);
        ScanIntake a = new ScanIntake(http);
        ScanIntake b = new ScanIntake(http);
        String scanA = a.accept();
        String scanB = b.accept();
        UUID eventA = eventOf(a, scanA);
        UUID eventB = eventOf(b, scanB);
        assertThat(publisher.published()).as("both fast paths failed").isEmpty();
        assertThat(isPublished(eventA)).isFalse();
        assertThat(isPublished(eventB)).isFalse();

        // Only the operator tenant's principal with the relay role may drain.
        ResponseEntity<String> tenantCaller = drain(a.token);
        assertThat(tenantCaller.getStatusCode().value()).as(tenantCaller.getBody()).isEqualTo(403);
        assertThat(body(tenantCaller).path("code").asText()).isEqualTo("NOT_OPERATOR");
        ContextScopeApiIT.assertValid("Problem", tenantCaller);
        ResponseEntity<String> wrongRole = drain(TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT,
                "ops", "SCAN_OPERATOR"));
        assertThat(wrongRole.getStatusCode().value()).isEqualTo(403);
        assertThat(publisher.published()).isEmpty();

        // Hold the publish open: the row lock is a transaction on the relay login and on no other login.
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        publisher.beforeEachPublish(() -> {
            entered.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ResponseEntity<String>> running = pool.submit(() -> drain(operator));
            assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
            List<Map<String, Object>> idle = admin.sql("""
                    select usename, state from pg_stat_activity
                    where datname = current_database() and state = 'idle in transaction'""")
                    .query().listOfRows();
            assertThat(idle).extracting(row -> String.valueOf(row.get("usename")))
                    .contains(relayLogin.username())
                    .noneMatch(name -> name.startsWith("api_rw"));
            release.countDown();
            ResponseEntity<String> drained = running.get(30, TimeUnit.SECONDS);
            assertThat(drained.getStatusCode().value()).as(drained.getBody()).isEqualTo(200);
            ContextScopeApiIT.assertValid("DrainResponse", drained);
            assertThat(body(drained).path("published").asInt()).isGreaterThanOrEqualTo(2);
            assertThat(body(drained).path("failed").asInt()).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThat(seen(scanA)).isEqualTo(1);
        assertThat(seen(scanB)).isEqualTo(1);
        assertThat(isPublished(eventA)).isTrue();
        assertThat(isPublished(eventB)).isTrue();
    }

    @Test
    @Tag("NFR-04")
    @Tag("INV-16")
    void NFR04_INV16_aRowPublishedTwiceIsHarmless() throws Exception {
        ScanIntake a = new ScanIntake(http);
        String scanId = a.accept();
        UUID event = eventOf(a, scanId);
        assertThat(seen(scanId)).as("the fast path published it").isEqualTo(1);
        assertThat(isPublished(event)).isTrue();
        Map<String, Object> scanBefore = scanRow(a, scanId);

        markUnpublished(event);
        ResponseEntity<String> drained = drain(operator);
        assertThat(drained.getStatusCode().value()).as(drained.getBody()).isEqualTo(200);

        List<JsonNode> sent = new ArrayList<>();
        for (RecordingCommandPublisher.Published p : publisher.published()) {
            if (scanIdOf(p).equals(scanId)) {
                sent.add(JSON.readTree(p.messageJson()));
            }
        }
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1)).as("the same message twice").isEqualTo(sent.get(0));
        assertThat(scanRow(a, scanId)).as("a second publish changes nothing about the scan").isEqualTo(scanBefore);

        // marking an already published row is a no-op, not an error
        String stamp = stamp(event);
        TenantContext.callAs(new AuthenticatedPrincipal(a.id, "alice", Set.of()), () -> {
            outbox.markPublished(event, Instant.now().plusSeconds(60));
            return null;
        });
        assertThat(stamp(event)).isEqualTo(stamp);
    }

    @Test
    @Tag("TEST-07")
    void TEST07_repeatedDrainsPublishEachRowOnce() throws Exception {
        publisher.failNext(5);
        List<ScanIntake> tenants = new ArrayList<>();
        List<String> scans = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ScanIntake tenant = new ScanIntake(http);
            tenants.add(tenant);
            scans.add(tenant.accept());
        }
        assertThat(publisher.published()).isEmpty();

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ResponseEntity<String>>> concurrent = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                concurrent.add(pool.submit(() -> {
                    go.await();
                    return drain(operator);
                }));
            }
            go.countDown();
            for (Future<ResponseEntity<String>> call : concurrent) {
                assertThat(call.get(60, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(drain(operator).getStatusCode().value()).isEqualTo(200);
        ResponseEntity<String> fifth = drain(operator);
        assertThat(body(fifth).path("published").asInt()).as(fifth.getBody()).isZero();
        for (String scan : scans) {
            assertThat(seen(scan)).as("scan %s", scan).isEqualTo(1);
        }

        // A failing publish stops the drain at that row, leaves it unmarked and the next drain sends everything.
        publisher.failNext(3);
        List<String> next = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            next.add(new ScanIntake(http).accept());
        }
        publisher.failNext(1);
        ResponseEntity<String> failing = drain(operator);
        assertThat(failing.getStatusCode().value()).as(failing.getBody()).isEqualTo(200);
        assertThat(body(failing).path("published").asInt()).isZero();
        assertThat(body(failing).path("failed").asInt()).isEqualTo(1);
        for (String scan : next) {
            assertThat(seen(scan)).isZero();
        }
        ResponseEntity<String> recovered = drain(operator);
        assertThat(body(recovered).path("published").asInt()).isGreaterThanOrEqualTo(3);
        assertThat(body(recovered).path("failed").asInt()).isZero();
        for (String scan : next) {
            assertThat(seen(scan)).as("scan %s", scan).isEqualTo(1);
        }
    }

    private Map<String, Object> scanRow(ScanIntake tenant, String scanId) {
        return admin.sql("select status, version, status_changed_at from comply.scan where tenant_id = :t and scan_id = :s")
                .param("t", tenant.id.value()).param("s", UUID.fromString(scanId)).query().singleRow();
    }

    /** Puts a published row back to unpublished: the publish-once trigger is off for that statement only. */
    private void markUnpublished(UUID event) throws SQLException {
        try (Connection connection = ApiTestDatabase.DB.superuser().dataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("alter table comply.outbox_event disable trigger outbox_event_publish_once");
                int updated = statement.executeUpdate("update comply.outbox_event set published_at = null"
                        + " where event_id = '" + event + "'");
                assertThat(updated).isEqualTo(1);
                statement.execute("alter table comply.outbox_event enable trigger outbox_event_publish_once");
                connection.commit();
            } catch (SQLException | RuntimeException | Error failure) {
                connection.rollback();
                throw failure;
            }
        }
    }
}
