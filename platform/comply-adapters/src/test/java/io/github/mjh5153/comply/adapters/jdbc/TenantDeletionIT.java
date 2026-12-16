package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.lifecycle.application.LegalHolds;
import io.github.mjh5153.comply.lifecycle.application.RetentionRun;
import io.github.mjh5153.comply.lifecycle.application.TenantDeletionService;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DeletionState;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.RunSummary;
import io.github.mjh5153.comply.lifecycle.domain.StepOutcome;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Tenant deletion against a real database, as the data_disposer login. The run visits every tenant of the shared test
 * database, so these tests use a policy set with only a backup retention: the ordinary retention policies stay empty and
 * touch nothing, and only a tenant with a requested deletion changes.
 */
@Implements({"DATA-15", "DATA-26", "DATA-29", "INV-14", "TEST-13"})
class TenantDeletionIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    // Whole microseconds, like production: pgjdbc rounds sub-microsecond nanos to the nearest microsecond, so a
    // nanosecond NOW would make the truncated expectations below fail about half the time on Linux.
    static final Instant NOW = SystemClock.utc().instant();
    static final List<String> PURGED_TABLES = List.of("applicability_result", "scan_result", "scan_explanation",
            "scan_idempotency_key", "outbox_event", "scan", "scope_item", "scope_regulation",
            "assessment_scope_version", "fact_assertion", "operating_context_version", "tenant_model_usage");

    final Login disposer = DB.loginAs("data_disposer");
    final DisposerPool pool = DisposerPool.configured(disposer.url(), disposer.username(), disposer.password(), 1);
    final JdbcDisposalStore store = new JdbcDisposalStore(pool);
    final JdbcClient admin = DB.admin();
    final DispositionPolicies policies = DispositionPolicies.of(Map.of(), "P35D");
    final DerivedCopyRegistry registry = new DerivedCopyRegistry();
    final List<String> purgedCopies = new ArrayList<>();
    final TenantId operator = new TenantId(UUID.randomUUID());
    final TenantDeletionService deletions = new TenantDeletionService(store, Clock.fixed(NOW, ZoneOffset.UTC),
            operator.value().toString());
    final LegalHolds holds = new LegalHolds(store, Clock.fixed(NOW, ZoneOffset.UTC));
    final List<String> failures = new ArrayList<>();
    final DispositionTelemetry telemetry = new DispositionTelemetry() {
        @Override
        public void records(DispositionPolicyId policy, DispositionOutcome outcome, long count) {
        }

        @Override
        public void tenantFailed(TenantId tenant, String failureType) {
            failures.add(failureType);
        }
    };

    TenantDeletionIT() {
        registry.register(new DerivedCopy() {
            @Override
            public String name() {
                return "test_copy";
            }

            @Override
            public void rebuild(String fromVersion) {
            }

            @Override
            public void invalidate(String key) {
            }

            @Override
            public void purge(TenantId tenantId) {
                purgedCopies.add(tenantId.value().toString());
            }
        });
    }

    @AfterEach
    void closePool() {
        pool.close();
    }

    RetentionRun run(DisposalStore over, Instant at) {
        return new RetentionRun(over, policies, telemetry, Clock.fixed(at, ZoneOffset.UTC), registry);
    }

    RunSummary run(Instant at) {
        return run(store, at).run("op-run");
    }

    /** Seeds one of everything the deletion purges, plus one audit event; returns the completed scan's id. */
    UUID seed(TenantId tenant, Published published) {
        DB.seedTenant(tenant, "ACTIVE");
        UUID context = ScanSeeds.context(admin, tenant);
        UUID scope = ScanSeeds.scope(admin, tenant, context);
        UUID scan = ScanSeeds.scan(admin, tenant, context, scope, published);
        ScanSeeds.completedResult(admin, tenant, scan, 1);
        admin.sql("""
                insert into comply.fact_assertion (tenant_id, context_version_id, ordinal, fact_id, fact_version,
                    subject, value_state, value, source, method, observed_at, received_at, verification, late)
                values (:t, :c, 0, 'nist.system_in_scope', 1, 'system:one', 'KNOWN', 'true'::jsonb, 'ORGANIZATION',
                    'DECLARED', now(), now(), 'UNVERIFIED', false)""")
                .param("t", tenant.value()).param("c", context).update();
        admin.sql("insert into comply.scope_regulation (tenant_id, scope_version_id, prefix, included) "
                + "values (:t, :s, 'nist', true)").param("t", tenant.value()).param("s", scope).update();
        admin.sql("""
                insert into comply.scope_item (tenant_id, scope_version_id, ordinal, kind, ref, included, reason)
                values (:t, :s, 0, 'SYSTEM', 'system-one', true, 'seed')""")
                .param("t", tenant.value()).param("s", scope).update();
        admin.sql("insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, "
                + "created_at, published_at) values (:t, :id, 'scan.completed', 1, '{}'::jsonb, now(), null)")
                .param("t", tenant.value()).param("id", UUID.randomUUID()).update();
        admin.sql("insert into comply.scan_idempotency_key (tenant_id, idempotency_key, request_hash, scan_id, "
                + "created_at) values (:t, :k, :h, :s, now())")
                .param("t", tenant.value()).param("k", "key-" + UUID.randomUUID()).param("h", ScanSeeds.randomHash())
                .param("s", scan).update();
        admin.sql("""
                insert into comply.scan_explanation (tenant_id, explanation_id, scan_id, result_hash, evidence_hash,
                    prompt_version, model_id, status, finding_code, created_at, finished_at)
                values (:t, :id, :s, :rh, :eh, 'explanation.v1', 'model-x', 'FAILED', 'MODEL_ERROR', now(), now())""")
                .param("t", tenant.value()).param("id", UUID.randomUUID()).param("s", scan)
                .param("rh", ScanSeeds.randomHash()).param("eh", ScanSeeds.randomHash()).update();
        admin.sql("insert into comply.tenant_model_usage (tenant_id, month, tokens, cost_micros) "
                + "values (:t, :m, 5, 5)").param("t", tenant.value())
                .param("m", LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1)).update();
        DB.seedTenantAudit(tenant);
        return scan;
    }

    Published ruleset() {
        return ScanSeeds.publishedRuleset(DB, List.of("{\"always\":true}"), List.of("nist:ac-1"));
    }

    long count(String table, TenantId tenant) {
        return admin.sql("select count(*) from comply." + table + " where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single();
    }

    String status(TenantId tenant) {
        return admin.sql("select status from comply.tenant where tenant_id = :t").param("t", tenant.value())
                .query(String.class).single();
    }

    List<String> auditActions(TenantId tenant) {
        return admin.sql("select action from comply.tenant_audit_event where tenant_id = :t order by occurred_at, action")
                .param("t", tenant.value()).query(String.class).list();
    }

    @Test
    @Tag("DATA-15")
    @Tag("DATA-26")
    @Tag("TEST-13")
    void DATA15_DATA26_TEST13_deletionPurgesAndReports() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        UUID scan = seed(tenant, ruleset());
        long auditBefore = count("tenant_audit_event", tenant);
        UUID context = admin.sql("select context_version_id from comply.operating_context_version where tenant_id = :t")
                .param("t", tenant.value()).query(UUID.class).single();

        TenantDeletionService.Requested requested = deletions.request(tenant.value().toString(), "op-1");
        assertThat(requested.created()).isTrue();
        assertThat(status(tenant)).isEqualTo("DELETION_REQUESTED");
        assertThat(deletions.request(tenant.value().toString(), "op-2").created()).isFalse();

        RunSummary summary = run(NOW);

        assertThat(summary.deletionsAdvanced()).isGreaterThanOrEqualTo(1);
        for (String table : PURGED_TABLES) {
            assertThat(count(table, tenant)).as(table).isZero();
        }
        TenantDeletion report = deletions.report(tenant.value().toString());
        assertThat(report.state()).isEqualTo(DeletionState.PURGED);
        assertThat(report.requestedBy()).isEqualTo("op-1");
        assertThat(report.backupsExpireAt()).hasValue(NOW.plus(Duration.ofDays(35)).truncatedTo(
                java.time.temporal.ChronoUnit.MICROS));
        assertThat(report.steps().stream().map(s -> s.step()).toList()).containsExactly(DisposalStep.RESULTS,
                DisposalStep.EXPLANATIONS, DisposalStep.SCANS, DisposalStep.CONTEXT_AND_SCOPE, DisposalStep.USAGE,
                DisposalStep.CACHES, DisposalStep.EXPORTS, DisposalStep.SHARED_EVIDENCE, DisposalStep.AUDIT,
                DisposalStep.BACKUPS);
        assertThat(report.step(DisposalStep.RESULTS).orElseThrow().count()).isGreaterThanOrEqualTo(2);
        assertThat(report.step(DisposalStep.SCANS).orElseThrow().count()).isGreaterThanOrEqualTo(3);
        assertThat(report.step(DisposalStep.CACHES).orElseThrow().note()).isEqualTo("test_copy");
        assertThat(report.step(DisposalStep.EXPORTS).orElseThrow().outcome()).isEqualTo(StepOutcome.NOT_APPLICABLE);
        assertThat(report.step(DisposalStep.SHARED_EVIDENCE).orElseThrow().outcome())
                .isEqualTo(StepOutcome.NOT_TENANT_DATA);
        assertThat(report.step(DisposalStep.AUDIT).orElseThrow().outcome()).isEqualTo(StepOutcome.RETAINED);
        assertThat(report.step(DisposalStep.AUDIT).orElseThrow().count()).isGreaterThanOrEqualTo(auditBefore);
        assertThat(report.step(DisposalStep.BACKUPS).orElseThrow().outcome()).isEqualTo(StepOutcome.RETAINED);
        assertThat(purgedCopies).contains(tenant.value().toString());

        // Tombstones hold ids only, one per disposed record, with the deletion as the reason.
        List<Map<String, Object>> tombstones = admin.sql("""
                select data_class, record_ref, reason, policy_id from comply.disposition_tombstone
                where tenant_id = :t order by data_class""").param("t", tenant.value()).query().listOfRows();
        assertThat(tombstones).extracting(r -> r.get("data_class")).containsExactlyInAnyOrder("scan",
                "operating_context_version", "assessment_scope_version");
        assertThat(tombstones).extracting(r -> r.get("reason")).containsOnly("TENANT_DELETION");
        assertThat(tombstones).extracting(r -> String.valueOf(r.get("record_ref"))).contains(scan.toString(),
                context.toString());

        // Audit events survive the purge, and the request and the purge are among them.
        assertThat(count("tenant_audit_event", tenant)).isGreaterThan(auditBefore);
        assertThat(auditActions(tenant)).contains("tenant.deletion_requested", "tenant.purged");

        // Before the backups expire a later run changes nothing; after, the deletion completes.
        run(NOW.plus(Duration.ofDays(1)));
        assertThat(deletions.report(tenant.value().toString()).state()).isEqualTo(DeletionState.PURGED);
        run(NOW.plus(Duration.ofDays(36)));
        TenantDeletion done = deletions.report(tenant.value().toString());
        assertThat(done.state()).isEqualTo(DeletionState.COMPLETE);
        assertThat(done.completedAt()).isPresent();
        assertThat(auditActions(tenant)).contains("tenant.deletion_completed");
        assertThat(status(tenant)).isEqualTo("DELETION_REQUESTED");
    }

    /** md5 of every row of every tenant table for one tenant, and of every table that has no tenant column. */
    Map<String, String> fingerprint(TenantId tenant) {
        Map<String, String> out = new TreeMap<>();
        List<String> tenantTables = admin.sql("""
                select c.table_name from information_schema.columns c
                join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name
                where c.table_schema = 'comply' and c.column_name = 'tenant_id' and t.table_type = 'BASE TABLE'
                order by c.table_name""").query(String.class).list();
        for (String table : tenantTables) {
            out.put(table, admin.sql("select coalesce(md5(string_agg(x::text, ',' order by x::text)), '') from comply."
                    + table + " x where tenant_id = :t").param("t", tenant.value()).query(String.class).single());
        }
        List<String> shared = admin.sql("""
                select table_name from information_schema.tables
                where table_schema = 'comply' and table_type = 'BASE TABLE' and table_name not in (
                    select table_name from information_schema.columns
                    where table_schema = 'comply' and column_name = 'tenant_id')
                order by table_name""").query(String.class).list();
        for (String table : shared) {
            out.put("shared." + table, admin.sql("select coalesce(md5(string_agg(x::text, ',' order by x::text)), '')"
                    + " from comply." + table + " x").query(String.class).single());
        }
        return out;
    }

    @Test
    @Tag("DATA-29")
    void DATA29_otherTenantsAndSharedTablesUnchanged() {
        Published published = ruleset();
        TenantId gone = new TenantId(UUID.randomUUID());
        TenantId kept = new TenantId(UUID.randomUUID());
        seed(gone, published);
        seed(kept, published);
        Map<String, String> before = fingerprint(kept);
        Map<String, String> sharedBefore = new TreeMap<>(before);
        sharedBefore.keySet().removeIf(k -> !k.startsWith("shared."));

        deletions.request(gone.value().toString(), "op-1");
        run(NOW);

        assertThat(count("scan", gone)).isZero();
        assertThat(fingerprint(kept)).isEqualTo(before);
        Map<String, String> sharedAfter = new TreeMap<>(fingerprint(gone));
        sharedAfter.keySet().removeIf(k -> !k.startsWith("shared."));
        assertThat(sharedAfter).isEqualTo(sharedBefore);
        assertThat(status(kept)).isEqualTo("ACTIVE");
    }

    @Test
    @Tag("DATA-15")
    void DATA15_deletionOfTheOperatorTenantIsRefused() {
        DB.seedTenant(operator, "ACTIVE");
        long auditBefore = count("tenant_audit_event", operator);

        assertThatThrownBy(() -> deletions.request(operator.value().toString(), "op-1"))
                .isInstanceOf(LifecycleException.class)
                .extracting(e -> ((LifecycleException) e).error())
                .isEqualTo(LifecycleError.OPERATOR_TENANT_NOT_DELETABLE);

        assertThat(status(operator)).isEqualTo("ACTIVE");
        assertThat(count("tenant_deletion", operator)).isZero();
        assertThat(count("tenant_audit_event", operator)).isEqualTo(auditBefore);
    }

    @Test
    @Tag("INV-14")
    void INV14_holdBlocksDeletionUntilReleased() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        seed(tenant, ruleset());
        String id = tenant.value().toString();

        LegalHold hold = holds.place(id, "LITIGATION_2026", "op-1");
        assertThatThrownBy(() -> deletions.request(id, "op-1")).isInstanceOf(LifecycleException.class)
                .extracting(e -> ((LifecycleException) e).error()).isEqualTo(LifecycleError.LEGAL_HOLD);
        assertThat(status(tenant)).isEqualTo("ACTIVE");
        holds.release(id, hold.holdId().toString(), "op-1");
        deletions.request(id, "op-1");

        // A hold placed after the request still stops the purge: the run reports the tenant blocked.
        LegalHold second = holds.place(id, "REGULATOR_INQUIRY", "op-1");
        RunSummary blocked = run(NOW);
        assertThat(count("scan", tenant)).isEqualTo(1);
        assertThat(deletions.report(id).steps()).isEmpty();
        assertThat(blocked.records().get(DispositionPolicyId.POL_TENANT_RESULT).get(DispositionOutcome.BLOCKED_BY_HOLD))
                .isGreaterThanOrEqualTo(1);

        holds.release(id, second.holdId().toString(), "op-1");
        assertThat(holds.release(id, second.holdId().toString(), "op-9").releasedBy()).hasValue("op-1");
        run(NOW);
        assertThat(count("scan", tenant)).isZero();
        assertThat(deletions.report(id).state()).isEqualTo(DeletionState.PURGED);
        assertThat(auditActions(tenant)).contains("legal_hold.placed", "legal_hold.released");
    }

    @Test
    @Tag("DATA-15")
    void DATA15_deletionWaitsForActiveScans() {
        Published published = ruleset();
        TenantId tenant = new TenantId(UUID.randomUUID());
        seed(tenant, published);
        UUID context = ScanSeeds.context(admin, tenant);
        UUID scope = ScanSeeds.scope(admin, tenant, context);
        UUID running = ScanSeeds.scan(admin, tenant, context, scope, published);
        deletions.request(tenant.value().toString(), "op-1");

        RunSummary waiting = run(NOW);
        assertThat(count("scan", tenant)).isEqualTo(2);
        assertThat(deletions.report(tenant.value().toString()).steps()).isEmpty();
        assertThat(waiting.records().get(DispositionPolicyId.POL_TENANT_RESULT)
                .get(DispositionOutcome.WAITING_FOR_ACTIVE_SCANS)).isGreaterThanOrEqualTo(1);

        ScanSeeds.completedResult(admin, tenant, running, 1);
        run(NOW);
        assertThat(count("scan", tenant)).isZero();
        assertThat(deletions.report(tenant.value().toString()).state()).isEqualTo(DeletionState.PURGED);
    }

    /** A store whose tenant work does the real purge of one step and then fails, once: the step must roll back. */
    DisposalStore failingOnce(DisposalStep step, AtomicBoolean armed) {
        return new DisposalStore() {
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
                return store.withTenantLock(tenantId, real -> work.apply((TenantDisposal) Proxy.newProxyInstance(
                        TenantDisposal.class.getClassLoader(), new Class<?>[] {TenantDisposal.class},
                        (proxy, method, args) -> {
                            try {
                                Object result = method.invoke(real, args);
                                if (method.getName().equals("purge") && args[0] == step && armed.getAndSet(false)) {
                                    throw new IllegalStateException("injected failure");
                                }
                                return result;
                            } catch (InvocationTargetException e) {
                                throw e.getTargetException();
                            }
                        })));
            }

            @Override
            public long deleteAgentRecordsEndedBefore(Instant cutoff) {
                return store.deleteAgentRecordsEndedBefore(cutoff);
            }
        };
    }

    @Test
    @Tag("DATA-15")
    void DATA15_failedStepResumes() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        seed(tenant, ruleset());
        String id = tenant.value().toString();
        deletions.request(id, "op-1");
        AtomicBoolean armed = new AtomicBoolean(true);

        assertThatThrownBy(() -> run(failingOnce(DisposalStep.CONTEXT_AND_SCOPE, armed), NOW).run("op-run"))
                .isInstanceOf(LifecycleException.class)
                .extracting(e -> ((LifecycleException) e).error()).isEqualTo(LifecycleError.RETENTION_FAILED);

        // The earlier steps are committed; the failed one rolled back whole, tombstones included.
        TenantDeletion partial = deletions.report(id);
        assertThat(partial.state()).isEqualTo(DeletionState.REQUESTED);
        assertThat(partial.step(DisposalStep.SCANS)).isPresent();
        assertThat(partial.step(DisposalStep.CONTEXT_AND_SCOPE)).isEmpty();
        assertThat(count("scan", tenant)).isZero();
        assertThat(count("operating_context_version", tenant)).isEqualTo(1);
        assertThat(admin.sql("select count(*) from comply.disposition_tombstone where tenant_id = :t "
                + "and data_class = 'operating_context_version'").param("t", tenant.value()).query(Long.class).single())
                .isZero();
        assertThat(failures).containsExactly("IllegalStateException");

        run(NOW);
        assertThat(deletions.report(id).state()).isEqualTo(DeletionState.PURGED);
        assertThat(count("operating_context_version", tenant)).isZero();
    }
}
