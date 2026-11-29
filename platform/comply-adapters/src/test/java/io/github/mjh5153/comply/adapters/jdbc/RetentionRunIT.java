package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds.Staged;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.lifecycle.application.RetentionRun;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.lifecycle.domain.RunSummary;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention run against a real database, as the data_disposer login: two tenants, each with one expired and one
 * fresh record of every kind the run disposes. The run visits every tenant of the shared test database, so each test
 * back-dates only its own records and uses policies of thirty days, which leaves other tests' fresh data alone.
 */
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "DATA-28", "INV-14", "TEST-13"})
class RetentionRunIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final OffsetDateTime OLD = OffsetDateTime.now(ZoneOffset.UTC).minus(Duration.ofDays(400));
    static final DispositionTelemetry QUIET = new DispositionTelemetry() {
        @Override
        public void records(DispositionPolicyId policy, DispositionOutcome outcome, long count) {
        }

        @Override
        public void tenantFailed(TenantId tenant, String failureType) {
        }
    };

    final Login disposer = DB.loginAs("data_disposer");
    final DisposerPool pool = DisposerPool.configured(disposer.url(), disposer.username(), disposer.password(), 1);
    final JdbcDisposalStore store = new JdbcDisposalStore(pool);
    final DispositionPolicies policies = DispositionPolicies.of(Map.of(DispositionPolicyId.POL_OUTBOX, "P30D",
            DispositionPolicyId.POL_OPS_ATTEMPT, "P30D", DispositionPolicyId.POL_TENANT_RESULT, "P30D"));
    final JdbcClient admin = DB.admin();

    @AfterEach
    void closePool() {
        pool.close();
    }

    RetentionRun runOver(DisposalStore over) {
        return new RetentionRun(over, policies, QUIET, Clock.systemUTC());
    }

    /** Ids of what one tenant holds; the "old" ones are back-dated past the thirty days. */
    record Seeded(TenantId tenant, UUID expiredScan, UUID freshScan, UUID oldScope, UUID currentScope,
            UUID oldContext, UUID currentContext, UUID freshScope, UUID freshContext, UUID oldOutbox, UUID freshOutbox,
            UUID unpublishedOutbox, String oldKey, String freshKey, UUID oldExplanation, UUID freshExplanation,
            UUID runningScan, String expiredScanKey, UUID expiredScanExplanation) {
    }

    static TenantId tenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    UUID contextSuperseding(TenantId tenant, UUID prior) {
        UUID id = UUID.randomUUID();
        admin.sql("insert into comply.operating_context_version (tenant_id, context_version_id, supersedes, "
                + "content_hash, created_at) values (:t, :id, :p, :h, now())")
                .param("t", tenant.value()).param("id", id).param("p", prior).param("h", ScanSeeds.randomHash())
                .update();
        return id;
    }

    UUID scopeSuperseding(TenantId tenant, UUID context, UUID prior) {
        UUID id = UUID.randomUUID();
        admin.sql("insert into comply.assessment_scope_version (tenant_id, scope_version_id, context_version_id, "
                + "supersedes, content_hash, created_at) values (:t, :id, :c, :p, :h, now())")
                .param("t", tenant.value()).param("id", id).param("c", context).param("p", prior)
                .param("h", ScanSeeds.randomHash()).update();
        return id;
    }

    UUID outbox(TenantId tenant, OffsetDateTime created, OffsetDateTime published) {
        UUID id = UUID.randomUUID();
        admin.sql("insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, "
                + "created_at, published_at) values (:t, :id, 'scan.completed', 1, '{}'::jsonb, :c, :p)")
                .param("t", tenant.value()).param("id", id).param("c", created).param("p", published).update();
        return id;
    }

    String key(TenantId tenant, UUID scan, OffsetDateTime created) {
        String key = "key-" + UUID.randomUUID();
        admin.sql("insert into comply.scan_idempotency_key (tenant_id, idempotency_key, request_hash, scan_id, "
                + "created_at) values (:t, :k, :h, :s, :c)")
                .param("t", tenant.value()).param("k", key).param("h", ScanSeeds.randomHash()).param("s", scan)
                .param("c", created).update();
        return key;
    }

    UUID explanation(TenantId tenant, UUID scan, String model, OffsetDateTime created) {
        UUID id = UUID.randomUUID();
        admin.sql("""
                insert into comply.scan_explanation (tenant_id, explanation_id, scan_id, result_hash, evidence_hash,
                    prompt_version, model_id, status, finding_code, created_at, finished_at)
                values (:t, :id, :s, :rh, :eh, 'explanation.v1', :m, 'FAILED', 'MODEL_ERROR', :c, :c)""")
                .param("t", tenant.value()).param("id", id).param("s", scan).param("rh", ScanSeeds.randomHash())
                .param("eh", ScanSeeds.randomHash()).param("m", model).param("c", created).update();
        return id;
    }

    void usage(TenantId tenant, LocalDate month) {
        admin.sql("insert into comply.tenant_model_usage (tenant_id, month, tokens, cost_micros) "
                + "values (:t, :m, 5, 5)").param("t", tenant.value()).param("m", month).update();
    }

    Seeded seed(Published published) {
        TenantId tenant = tenant();
        UUID c1 = ScanSeeds.context(admin, tenant);
        UUID s1 = ScanSeeds.scope(admin, tenant, c1);
        UUID c2 = contextSuperseding(tenant, c1);
        UUID s2 = scopeSuperseding(tenant, c2, s1);
        UUID expired = ScanSeeds.scan(admin, tenant, c2, s2, published);
        ScanSeeds.completedResult(admin, tenant, expired, 1);
        UUID c3 = ScanSeeds.context(admin, tenant);
        UUID s3 = ScanSeeds.scope(admin, tenant, c3);
        UUID fresh = ScanSeeds.scan(admin, tenant, c3, s3, published);
        ScanSeeds.completedResult(admin, tenant, fresh, 1);
        // A scan still in flight, back-dated past the cutoff below: only a terminal scan may ever be disposed.
        UUID running = ScanSeeds.scan(admin, tenant, c3, s3, published);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Seeded seeded = new Seeded(tenant, expired, fresh, s1, s2, c1, c2, s3, c3,
                outbox(tenant, OLD, OLD), outbox(tenant, now, now), outbox(tenant, OLD, null),
                key(tenant, fresh, OLD), key(tenant, fresh, now),
                explanation(tenant, fresh, "model-old", OLD), explanation(tenant, fresh, "model-new", now),
                running, key(tenant, expired, now), explanation(tenant, expired, "model-expired-scan", now));
        usage(tenant, LocalDate.now(ZoneOffset.UTC).minusYears(2).withDayOfMonth(1));
        usage(tenant, LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1));

        // The transition trigger refuses to touch a terminal scan and the immutability triggers refuse the versions;
        // none of them fires under the replica role, which only a superuser may set.
        DataSource ds = DB.superuser().dataSource();
        JdbcClient jdbc = JdbcClient.create(ds);
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(status -> {
            jdbc.sql("set local session_replication_role = replica").update();
            jdbc.sql("update comply.scan set accepted_at = :o, status_changed_at = :o, completed_at = :o "
                    + "where tenant_id = :t and scan_id = :s").param("o", OLD).param("t", tenant.value())
                    .param("s", expired).update();
            jdbc.sql("update comply.scan set accepted_at = :o, status_changed_at = :o "
                    + "where tenant_id = :t and scan_id = :s").param("o", OLD).param("t", tenant.value())
                    .param("s", running).update();
            jdbc.sql("update comply.operating_context_version set created_at = :o "
                    + "where tenant_id = :t and context_version_id in (:a, :b)").param("o", OLD)
                    .param("t", tenant.value()).param("a", c1).param("b", c2).update();
            jdbc.sql("update comply.assessment_scope_version set created_at = :o "
                    + "where tenant_id = :t and scope_version_id in (:a, :b)").param("o", OLD)
                    .param("t", tenant.value()).param("a", s1).param("b", s2).update();
        });
        return seeded;
    }

    Published ruleset() {
        return ScanSeeds.publishedRuleset(DB, List.of("{\"always\":true}"), List.of("nist:ac-1"));
    }

    long count(String table, String column, Object id) {
        return admin.sql("select count(*) from comply." + table + " where " + column + " = :id")
                .param("id", id).query(Long.class).single();
    }

    boolean present(String table, String column, Object id) {
        return count(table, column, id) == 1;
    }

    void assertExpiredGoneAndFreshKept(Seeded s) {
        assertThat(present("outbox_event", "event_id", s.oldOutbox())).as("old published outbox").isFalse();
        assertThat(present("outbox_event", "event_id", s.freshOutbox())).as("fresh outbox").isTrue();
        assertThat(present("outbox_event", "event_id", s.unpublishedOutbox())).as("unpublished outbox").isTrue();
        assertThat(present("scan_idempotency_key", "idempotency_key", s.oldKey())).as("old key").isFalse();
        assertThat(present("scan_idempotency_key", "idempotency_key", s.freshKey())).as("fresh key").isTrue();
        assertThat(present("scan_explanation", "explanation_id", s.oldExplanation())).as("old explanation").isFalse();
        assertThat(present("scan_explanation", "explanation_id", s.freshExplanation())).as("fresh explanation")
                .isTrue();
        assertThat(count("tenant_model_usage", "tenant_id", s.tenant().value())).as("usage months").isEqualTo(1);
        assertThat(present("scan", "scan_id", s.expiredScan())).as("expired scan").isFalse();
        assertThat(count("scan_result", "scan_id", s.expiredScan())).as("expired scan result").isZero();
        assertThat(count("applicability_result", "scan_id", s.expiredScan())).as("expired rule results").isZero();
        assertThat(present("scan_idempotency_key", "idempotency_key", s.expiredScanKey())).as("key of expired scan")
                .isFalse();
        assertThat(present("scan_explanation", "explanation_id", s.expiredScanExplanation()))
                .as("explanation of expired scan").isFalse();
        assertThat(present("scan", "scan_id", s.runningScan())).as("old but still running scan").isTrue();
        assertThat(present("scan", "scan_id", s.freshScan())).as("fresh scan").isTrue();
        assertThat(count("scan_result", "scan_id", s.freshScan())).as("fresh scan result").isEqualTo(1);
        assertThat(present("assessment_scope_version", "scope_version_id", s.oldScope())).as("old scope").isFalse();
        assertThat(present("assessment_scope_version", "scope_version_id", s.currentScope())).as("current scope")
                .isTrue();
        assertThat(present("assessment_scope_version", "scope_version_id", s.freshScope())).as("fresh scope").isTrue();
        assertThat(present("operating_context_version", "context_version_id", s.oldContext())).as("old context")
                .isFalse();
        assertThat(present("operating_context_version", "context_version_id", s.currentContext()))
                .as("current context").isTrue();
        assertThat(present("operating_context_version", "context_version_id", s.freshContext())).as("fresh context")
                .isTrue();
    }

    void assertNothingDisposed(Seeded s) {
        assertThat(present("outbox_event", "event_id", s.oldOutbox())).isTrue();
        assertThat(present("scan_idempotency_key", "idempotency_key", s.oldKey())).isTrue();
        assertThat(present("scan_explanation", "explanation_id", s.oldExplanation())).isTrue();
        assertThat(count("tenant_model_usage", "tenant_id", s.tenant().value())).isEqualTo(2);
        assertThat(present("scan", "scan_id", s.expiredScan())).isTrue();
        assertThat(present("assessment_scope_version", "scope_version_id", s.oldScope())).isTrue();
        assertThat(present("operating_context_version", "context_version_id", s.oldContext())).isTrue();
        assertThat(count("disposition_tombstone", "tenant_id", s.tenant().value())).isZero();
    }

    void placeHold(TenantId tenant) {
        admin.sql("insert into comply.legal_hold (tenant_id, hold_id, reason_code, placed_at, placed_by) "
                + "values (:t, :h, 'LITIGATION', now(), 'it')").param("t", tenant.value()).param("h", UUID.randomUUID())
                .update();
    }

    static long disposed(RunSummary summary, DispositionPolicyId policy) {
        return summary.records().getOrDefault(policy, Map.of()).getOrDefault(DispositionOutcome.DISPOSED, 0L);
    }

    @Test
    @Tag("DATA-14")
    @Tag("TEST-13")
    void DATA14_TEST13_eachPolicyDisposesOnlyExpiredRecords() {
        Published published = ruleset();
        Seeded a = seed(published);
        Seeded b = seed(published);
        Staged oldAgent = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        Staged freshAgent = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        DataSource ds = DB.superuser().dataSource();
        JdbcClient jdbc = JdbcClient.create(ds);
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(status -> {
            jdbc.sql("set local session_replication_role = replica").update();
            jdbc.sql("update comply.agent_run set ended_at = :o where agent_run_id = :r").param("o", OLD)
                    .param("r", oldAgent.runId()).update();
        });

        RunSummary summary = runOver(store).run("op-it");

        assertExpiredGoneAndFreshKept(a);
        assertExpiredGoneAndFreshKept(b);
        assertThat(count("inference_run", "agent_run_id", oldAgent.runId())).as("old inference").isZero();
        assertThat(count("agent_tool_invocation", "agent_run_id", oldAgent.runId())).as("old tool use").isZero();
        assertThat(count("agent_run", "agent_run_id", oldAgent.runId())).as("agent run is kept").isEqualTo(1);
        assertThat(count("inference_run", "agent_run_id", freshAgent.runId())).as("fresh inference").isEqualTo(1);
        assertThat(disposed(summary, DispositionPolicyId.POL_OUTBOX)).isGreaterThanOrEqualTo(2);
        assertThat(disposed(summary, DispositionPolicyId.POL_TENANT_RESULT)).isGreaterThanOrEqualTo(8);
        assertThat(summary.tenantsVisited()).isGreaterThanOrEqualTo(2);
    }

    @Test
    @Tag("DATA-28")
    void DATA28_tombstonesHoldIdsOnly() {
        Seeded s = seed(ruleset());

        runOver(store).run("op-it");

        Map<String, UUID> expected = Map.of("scan", s.expiredScan(), "assessment_scope_version", s.oldScope(),
                "operating_context_version", s.oldContext());
        List<Map<String, Object>> rows = admin.sql("select data_class, record_ref, policy_id, reason, actor_ref "
                + "from comply.disposition_tombstone where tenant_id = :t").param("t", s.tenant().value())
                .query().listOfRows();
        assertThat(rows).hasSize(3);
        for (Map<String, Object> row : rows) {
            assertThat(row.get("record_ref")).isEqualTo(expected.get((String) row.get("data_class")));
            assertThat(row.get("policy_id")).isEqualTo("POL-TENANT-RESULT");
            assertThat(row.get("actor_ref")).isEqualTo("op-it");
            assertThat(row.get("reason")).isEqualTo(row.get("data_class").equals("scan") ? "RETENTION" : "SUPERSEDED");
        }
        Set<String> columns = new TreeSet<>(admin.sql("select column_name from information_schema.columns "
                + "where table_schema = 'comply' and table_name = 'disposition_tombstone'").query(String.class).list());
        assertThat(columns).containsExactlyInAnyOrder("tenant_id", "tombstone_id", "data_class", "record_ref",
                "policy_id", "reason", "disposed_at", "actor_ref");
    }

    @Test
    @Tag("INV-14")
    void INV14_holdBlocksEveryDisposal() {
        Published published = ruleset();
        Seeded held = seed(published);
        Seeded free = seed(published);
        placeHold(held.tenant());

        RunSummary summary = runOver(store).run("op-it");

        assertNothingDisposed(held);
        assertExpiredGoneAndFreshKept(free);
        assertThat(summary.tenantsHeld()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @Tag("INV-14")
    void INV14_holdPlacedWhileTheRunHoldsTheTenantWaitsForTheRun() throws Exception {
        Seeded s = seed(ruleset());
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        DisposalStore decorated = new DisposalStore() {
            @Override
            public List<UUID> tenantIds() {
                return store.tenantIds();
            }

            @Override
            public List<UUID> tenantIdsWithDeletionRequested() {
                return store.tenantIdsWithDeletionRequested();
            }

            @Override
            public <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work) {
                return store.withTenantLock(tenantId, tenant -> {
                    T result = work.apply(tenant);
                    if (tenantId.equals(s.tenant().value())) {
                        locked.countDown();
                        try {
                            release.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return result;
                });
            }

            @Override
            public long deleteAgentRecordsEndedBefore(Instant cutoff) {
                return store.deleteAgentRecordsEndedBefore(cutoff);
            }
        };
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<RunSummary> running = threads.submit(() -> runOver(decorated).run("op-it"));
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
            Future<Instant> placing = threads.submit(() -> placeHoldAsPlacer(s.tenant()));

            Thread.sleep(1000);
            assertThat(placing.isDone()).as("the hold waits for the run's tenant lock").isFalse();
            release.countDown();
            running.get(60, TimeUnit.SECONDS);
            placing.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            threads.shutdownNow();
        }

        // The run saw no hold and disposed; the hold then landed, and a later run leaves new expired records alone.
        assertThat(present("scan", "scan_id", s.expiredScan())).isFalse();
        assertThat(count("legal_hold", "tenant_id", s.tenant().value())).isEqualTo(1);
        UUID later = outbox(s.tenant(), OLD, OLD);
        RunSummary second = runOver(store).run("op-it");
        assertThat(present("outbox_event", "event_id", later)).as("held after the hold").isTrue();
        assertThat(second.tenantsHeld()).isGreaterThanOrEqualTo(1);
    }

    /** Places a hold the way the API will: take the tenant row lock first, then insert. Returns when it committed. */
    Instant placeHoldAsPlacer(TenantId tenant) {
        DataSource ds = disposer.dataSource();
        JdbcClient jdbc = JdbcClient.create(ds);
        return new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :t, true)").param("t", tenant.value().toString())
                    .query(String.class).single();
            jdbc.sql("select status from comply.tenant where tenant_id = :t for no key update")
                    .param("t", tenant.value()).query(String.class).single();
            jdbc.sql("insert into comply.legal_hold (tenant_id, hold_id, reason_code, placed_at, placed_by) "
                    + "values (:t, :h, 'LITIGATION', now(), 'it')").param("t", tenant.value())
                    .param("h", UUID.randomUUID()).update();
            return Instant.now();
        });
    }

    @Test
    @Tag("DATA-14")
    void DATA14_secondRunIsANoOp() {
        Seeded s = seed(ruleset());
        runOver(store).run("op-it");
        assertExpiredGoneAndFreshKept(s);
        long tombstones = count("disposition_tombstone", "tenant_id", s.tenant().value());

        RunSummary second = runOver(store).run("op-it");

        assertExpiredGoneAndFreshKept(s);
        assertThat(count("disposition_tombstone", "tenant_id", s.tenant().value())).isEqualTo(tombstones);
        for (DispositionPolicyId policy : List.of(DispositionPolicyId.POL_OUTBOX, DispositionPolicyId.POL_OPS_ATTEMPT,
                DispositionPolicyId.POL_TENANT_RESULT)) {
            assertThat(disposed(second, policy)).as(policy.id()).isZero();
        }
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_runRequiresTheDisposerRole() {
        Login api = DB.loginAs("api_rw");
        DisposerPool wrong = DisposerPool.configured(api.url(), api.username(), api.password(), 1);
        try {
            assertThatThrownBy(() -> new JdbcDisposalStore(wrong).deleteAgentRecordsEndedBefore(Instant.now()))
                    .rootCause().isInstanceOf(SQLException.class)
                    .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
        } finally {
            wrong.close();
        }
        DisposerPool none = DisposerPool.configured("", "", "", 1);
        assertThat(none.dataSource()).isEmpty();
        assertThatThrownBy(() -> new JdbcDisposalStore(none).tenantIds()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_auditEventIsWrittenInsideTheTenantTransaction() {
        TenantId tenant = tenant();

        store.withTenantLock(tenant.value(), t -> {
            t.audit("retention.disposed", "op-it", Instant.now(),
                    Map.of("targetType", "tenant", "targetRef", "ref-1", "targetVersion", "v1"));
            return null;
        });

        Map<String, Object> row = admin.sql("select action, actor_ref, target_type, target_ref, target_version, "
                + "outcome from comply.tenant_audit_event where tenant_id = :t").param("t", tenant.value())
                .query().singleRow();
        assertThat(row).containsEntry("action", "retention.disposed").containsEntry("actor_ref", "op-it")
                .containsEntry("target_type", "tenant").containsEntry("target_ref", "ref-1")
                .containsEntry("target_version", "v1").containsEntry("outcome", "SUCCEEDED");
    }
}
