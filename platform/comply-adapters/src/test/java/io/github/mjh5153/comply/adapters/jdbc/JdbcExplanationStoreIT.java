package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonExplanationCodec;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.explanation.domain.ExplanationKey;
import io.github.mjh5153.comply.explanation.domain.ExplanationStatus;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.MonthUsage;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/** The explanation store on the API pool: the usage lock, the live key, lapsed leases and the column-level grants. */
@Implements({"SCAN-22", "SEC-06", "INV-13", "DATA-25"})
class JdbcExplanationStoreIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final Instant NOW = Instant.now();
    static final YearMonth MONTH = YearMonth.from(NOW.atZone(ZoneOffset.UTC));
    static final String BODY = "{\"items\":[{\"ruleId\":\"R-1\",\"summary\":\"R-1 applies.\","
            + "\"citedLocators\":[\"L-1\"]}]}";

    final DataSource api = DB.loginAs("api_rw").dataSource();
    final JdbcExplanationStore store = new JdbcExplanationStore(
            new TenantScopedJdbc(api, new DataSourceTransactionManager(api)), api, new JacksonExplanationCodec());

    static AuthenticatedPrincipal principal(TenantId tenant) {
        return new AuthenticatedPrincipal(tenant, "sub-ref", Set.of());
    }

    static TenantId tenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static UUID scanOf(TenantId tenant) {
        Published published = ScanSeeds.publishedRuleset(DB, List.of("{\"always\":true}"), List.of("nist:ac-1"));
        UUID context = ScanSeeds.context(DB.admin(), tenant);
        UUID scope = ScanSeeds.scope(DB.admin(), tenant, context);
        return ScanSeeds.scan(DB.admin(), tenant, context, scope, published);
    }

    static ContentHash hash(String seed) {
        return ContentHash.of(seed.getBytes(StandardCharsets.UTF_8));
    }

    static ExplanationKey key(UUID scan, String evidence) {
        return new ExplanationKey(scan, hash("result"), hash(evidence), "explanation.v1", "model-x");
    }

    long usageTokens(TenantId tenant) {
        return DB.admin().sql("select tokens from comply.tenant_model_usage where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single();
    }

    @Test
    @Tag("SEC-06")
    void SEC06_usageLockSerializesReservations() throws Exception {
        TenantId tenant = tenant();
        UUID scan = scanOf(tenant);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (String evidence : List.of("first", "second")) {
                Callable<String> request = () -> {
                    start.await();
                    return TenantContext.callAs(principal(tenant), () -> store.withUsageLock(MONTH, NOW,
                            Duration.ofMinutes(1), 0, 0, window -> {
                                MonthUsage usage = window.usage(NOW);
                                if (usage.inFlight() >= 1) {
                                    return "refused:" + usage.inFlight();
                                }
                                Optional<UUID> id = window.reserve(key(scan, evidence), NOW);
                                sleep(400);
                                return id.isPresent() ? "reserved" : "taken";
                            }));
                };
                results.add(pool.submit(request));
            }
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) {
                outcomes.add(result.get(30, TimeUnit.SECONDS));
            }
            assertThat(outcomes).containsExactlyInAnyOrder("reserved", "refused:1");
        } finally {
            pool.shutdownNow();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_duplicateReserveReturnsEmpty() {
        TenantId tenant = tenant();
        UUID scan = scanOf(tenant);
        ExplanationKey key = key(scan, "evidence");
        Instant finished = NOW.plusSeconds(1);

        TenantContext.runAs(principal(tenant), () -> {
            UUID id = store.withUsageLock(MONTH, NOW, Duration.ofMinutes(1), 0, 0, window -> {
                Optional<UUID> first = window.reserve(key, NOW);
                assertThat(first).isPresent();
                assertThat(window.reserve(key, NOW)).isEmpty();
                return first.get();
            });
            assertThat(store.live(key)).map(StoredExplanation::status).contains(ExplanationStatus.IN_PROGRESS);

            assertThat(store.finish(id, ExplanationStatus.SUCCEEDED, Optional.empty(), Optional.of(BODY),
                    new ModelResponse(BODY, 100, 50, 25), 123, 40, finished)).isTrue();
            assertThat(store.finish(id, ExplanationStatus.FAILED, Optional.empty(), Optional.empty(),
                    new ModelResponse("", 1, 1, 0), 1, 1, finished)).isFalse();
            store.addUsage(MONTH, 175, 123);

            StoredExplanation stored = store.live(key).orElseThrow();
            assertThat(stored.status()).isEqualTo(ExplanationStatus.SUCCEEDED);
            assertThat(stored.body().orElseThrow().items()).hasSize(1);
            assertThat(store.latestSucceeded(scan, "explanation.v1", "model-x")).map(StoredExplanation::explanationId)
                    .contains(id);
            assertThat(store.latestSucceeded(scan, "explanation.v2", "model-x")).isEmpty();
            // A succeeded row still holds the key.
            store.withUsageLock(MONTH, NOW, Duration.ofMinutes(1), 0, 0,
                    window -> assertThat(window.reserve(key, NOW)).isEmpty());
        });
        assertThat(DB.admin().sql("select input_tokens + output_tokens + thinking_tokens from comply.scan_explanation"
                + " where tenant_id = :t").param("t", tenant.value()).query(Long.class).single()).isEqualTo(175);
        assertThat(usageTokens(tenant)).isEqualTo(175);
    }

    @Test
    @Tag("SEC-06")
    void SEC06_lapsedLeaseChargedOnce() {
        TenantId tenant = tenant();
        UUID scan = scanOf(tenant);
        ExplanationKey key = key(scan, "evidence");
        Instant created = NOW.minusSeconds(120);

        TenantContext.runAs(principal(tenant), () -> {
            store.withUsageLock(MONTH, created, Duration.ofMinutes(1), 0, 0, window -> window.reserve(key, created));

            MonthUsage first = store.withUsageLock(MONTH, NOW, Duration.ofMinutes(1), 7, 9, window -> window.usage(NOW));
            assertThat(first.inFlight()).isZero();
            assertThat(first.tokens()).isEqualTo(7);
            assertThat(first.costMicros()).isEqualTo(9);

            MonthUsage again = store.withUsageLock(MONTH, NOW, Duration.ofMinutes(1), 7, 9, window -> window.usage(NOW));
            assertThat(again.tokens()).isEqualTo(7);
            assertThat(store.live(key)).isEmpty();
        });
        assertThat(DB.admin().sql("select status || ':' || finding_code from comply.scan_explanation"
                + " where tenant_id = :t").param("t", tenant.value()).query(String.class).single())
                .isEqualTo("FAILED:" + GateFinding.LEASE_LAPSED.name());
    }
}
