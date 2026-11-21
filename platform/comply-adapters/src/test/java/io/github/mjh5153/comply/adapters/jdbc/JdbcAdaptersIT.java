package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class JdbcAdaptersIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    TenantId a;
    TenantId b;
    AuthenticatedPrincipal alice;
    AuthenticatedPrincipal bob;
    JdbcClient jdbc;
    DataSourceTransactionManager transactionManager;
    TenantScopedJdbc scoped;

    @BeforeEach
    void apiRoleWiring() {
        a = new TenantId(UUID.randomUUID());
        b = new TenantId(UUID.randomUUID());
        DB.seedTenant(a, "ACTIVE");
        DB.seedTenant(b, "SUSPENDED");
        alice = new AuthenticatedPrincipal(a, "sub-ref-a", Set.of());
        bob = new AuthenticatedPrincipal(b, "sub-ref-b", Set.of());
        DataSource ds = DB.loginAs("api_rw").dataSource();
        jdbc = JdbcClient.create(ds);
        transactionManager = new DataSourceTransactionManager(ds);
        scoped = new TenantScopedJdbc(jdbc, transactionManager);
    }

    OutboxEvent event(TenantId tenant, UUID id) {
        return new OutboxEvent(tenant, id, "scan.requested", 1, "{\"scan_id\":\"" + UUID.randomUUID() + "\"}",
                Instant.parse("2026-11-07T10:00:00Z"));
    }

    AuditEvent audit(Scope scope) {
        return new AuditEvent(UUID.randomUUID(), scope, "sub-ref-a", "scan.accept", "scan",
                UUID.randomUUID().toString(), "1", AuditOutcome.SUCCEEDED, Instant.parse("2026-11-07T10:00:00Z"),
                "0af7651916cd43dd8448eb211c80319c");
    }

    long outboxCount(TenantId tenant) {
        return DB.admin().sql("select count(*) from comply.outbox_event where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single();
    }

    long tenantAuditCount(UUID auditId) {
        return DB.admin().sql("select count(*) from comply.tenant_audit_event where audit_id = :id")
                .param("id", auditId).query(Long.class).single();
    }

    @Test
    @Tag("REL-02")
    void REL02_enqueueIsIdempotentOnTheStableEventId() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);
        UUID id = UUID.randomUUID();

        boolean first = TenantContext.callAs(alice, () -> scoped.inCurrentTenant(() -> writer.enqueue(event(a, id))));
        boolean second = TenantContext.callAs(alice, () -> scoped.inCurrentTenant(() -> writer.enqueue(event(a, id))));

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(outboxCount(a)).isEqualTo(1);
    }

    @Test
    @Tag("DATA-19")
    void DATA19_databaseBoundsOutboxPayloadsForTheAppRole() {
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> jdbc.sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
                values (:t, gen_random_uuid(), 'scan.requested', 1, jsonb_build_object('blob', repeat('a', 2100)), now())""")
                .param("t", a.value()).update())))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("outbox_event_payload_check");
        assertThat(outboxCount(a)).isZero();
    }

    @Test
    @Tag("SEC-03")
    @Tag("SEC-08")
    void SEC03_SEC08_writersRejectAnotherTenantsRecordsBeforeTheDatabase() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);
        JdbcAuditLog auditLog = new JdbcAuditLog(jdbc);

        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> scoped.inCurrentTenant(
                () -> writer.enqueue(event(b, UUID.randomUUID()))))).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            auditLog.append(audit(Scope.tenant(b)));
            return null;
        }))).isInstanceOf(CrossTenantAccessException.class);
        assertThat(outboxCount(b)).isZero();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_scopedJdbcAndWriterFailClosedWithoutTenantContextOrTransaction() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);

        assertThatThrownBy(() -> scoped.inCurrentTenant(() -> 1)).isInstanceOf(TenantContextMissingException.class);
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> writer.enqueue(event(a, UUID.randomUUID()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
    }

    @Test
    @Tag("SEC-04")
    @Tag("SEC-03")
    void SEC04_SEC03_writerFailsClosedInsideAPlainTransactionThatInCurrentTenantDidNotOpen() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);
        TransactionTemplate plain = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> plain.execute(
                status -> writer.enqueue(event(a, UUID.randomUUID())))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
        assertThat(outboxCount(a)).isZero();
    }

    @Test
    @Tag("SEC-04")
    @Tag("SEC-03")
    void SEC04_SEC03_tenantAuditFailsClosedInsideAPlainTransactionThatInCurrentTenantDidNotOpen() {
        JdbcAuditLog auditLog = new JdbcAuditLog(jdbc);
        TransactionTemplate plain = new TransactionTemplate(transactionManager);
        AuditEvent event = audit(Scope.tenant(a));

        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> plain.execute(status -> {
            auditLog.append(event);
            return null;
        }))).isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
        assertThat(tenantAuditCount(event.auditId())).isZero();
    }

    @Test
    @Tag("SEC-04")
    @Tag("SEC-03")
    void SEC04_SEC03_inCurrentTenantRejectsJoiningAnOuterTransactionItDidNotOpenForAliceThenBob() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        // The outer transaction has no tenant context. Without the binding check, alice's set_config would be
        // overwritten by bob's inside the same transaction and both writes would commit together.
        assertThatThrownBy(() -> outer.execute(status -> {
            TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> writer.enqueue(event(a, UUID.randomUUID()))));
            TenantContext.runAs(bob, () -> scoped.inCurrentTenant(() -> writer.enqueue(event(b, UUID.randomUUID()))));
            return null;
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
        assertThat(outboxCount(a)).isZero();
        assertThat(outboxCount(b)).isZero();
    }

    @Test
    @Tag("SEC-04")
    @Tag("SEC-03")
    void SEC04_SEC03_inCurrentTenantRejectsAnUnopenedOuterTransactionBeforeRunningTheWork() {
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        boolean[] workRan = {false};

        assertThatThrownBy(() -> outer.execute(status -> TenantContext.callAs(alice, () -> scoped.inCurrentTenant(() -> {
            workRan[0] = true;
            return null;
        })))).isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
        assertThat(workRan[0]).isFalse();
    }

    @Test
    @Tag("SEC-04")
    @Tag("SEC-03")
    void SEC04_SEC03_requireBoundToRejectsATransactionBoundToADifferentTenant() {
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(b);
            return null;
        }))).isInstanceOf(CrossTenantAccessException.class);
    }

    @Test
    @Tag("SEC-04")
    void SEC04_nestedInCurrentTenantForTheSameTenantJoinsTheOpenTransaction() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);

        TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            writer.enqueue(event(a, UUID.randomUUID()));
            scoped.inCurrentTenant(() -> writer.enqueue(event(a, UUID.randomUUID())));
            return null;
        }));

        assertThat(outboxCount(a)).isEqualTo(2);
    }

    @Test
    @Tag("SEC-04")
    void SEC04_tenantBindingDoesNotSurviveCommitOnAReusedConnection() {
        PostgresTestDatabase.Login login = DB.loginAs("api_rw");
        SingleConnectionDataSource single =
                new SingleConnectionDataSource(login.url(), login.username(), login.password(), true);
        try {
            JdbcClient reused = JdbcClient.create(single);
            TenantScopedJdbc reusedScoped = new TenantScopedJdbc(reused, new DataSourceTransactionManager(single));

            String during = TenantContext.callAs(alice, () -> reusedScoped.inCurrentTenant(() -> reused
                    .sql("select comply.current_tenant_id()::text").query(String.class).single()));
            Map<String, Object> after = reused.sql("select comply.current_tenant_id()::text as t").query().singleRow();

            assertThat(during).isEqualTo(a.value().toString());
            assertThat(after).containsEntry("t", null);
        } finally {
            single.destroy();
        }
    }

    @Test
    @Tag("OBS-25")
    @Tag("DATA-20")
    void OBS25_DATA20_tenantAuditEventIsAppendedOnceWithReferenceColumnsOnly() {
        JdbcAuditLog auditLog = new JdbcAuditLog(jdbc);
        AuditEvent event = audit(Scope.tenant(a));

        TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            auditLog.append(event);
            auditLog.append(event);
            return null;
        }));

        assertThat(tenantAuditCount(event.auditId())).isEqualTo(1);
        Map<String, Object> row = DB.admin().sql("""
                select tenant_id, actor_ref, action, target_type, target_ref, target_version, outcome, occurred_at,
                       trace_ref
                from comply.tenant_audit_event where audit_id = :id""")
                .param("id", event.auditId()).query().singleRow();
        assertThat(row.get("tenant_id")).isEqualTo(a.value());
        assertThat(row).containsEntry("actor_ref", event.actorRef())
                .containsEntry("action", event.action())
                .containsEntry("target_type", event.targetType())
                .containsEntry("target_ref", event.targetRef())
                .containsEntry("target_version", event.targetVersion())
                .containsEntry("outcome", "SUCCEEDED")
                .containsEntry("trace_ref", event.traceRef());
        assertThat(((java.sql.Timestamp) row.get("occurred_at")).toInstant()).isEqualTo(event.occurredAt());
    }

    @Test
    @Tag("INV-06")
    @Tag("SEC-07")
    @Tag("OBS-25")
    void INV06_SEC07_OBS25_sharedCatalogEventsAreWrittenByCatalogRolesOnly() {
        JdbcAuditLog ingestionLog = new JdbcAuditLog(JdbcClient.create(DB.loginAs("ingestion_rw").dataSource()));
        JdbcAuditLog apiLog = new JdbcAuditLog(jdbc);
        AuditEvent shared = audit(Scope.sharedCatalog());

        ingestionLog.append(shared);

        assertThat(DB.admin().sql("select count(*) from comply.catalog_audit_event where audit_id = :id")
                .param("id", shared.auditId()).query(Long.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> apiLog.append(audit(Scope.sharedCatalog())))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
    }

    @Test
    @Tag("SEC-08")
    @Tag("SEC-03")
    void SEC08_SEC03_tenantDirectoryReturnsOnlyTheCallersTenant() {
        JdbcTenantDirectory directory = new JdbcTenantDirectory(scoped, jdbc);

        assertThat(TenantContext.callAs(alice, () -> directory.statusOf(a))).contains(TenantStatus.ACTIVE);
        assertThat(TenantContext.callAs(bob, () -> directory.statusOf(b))).contains(TenantStatus.SUSPENDED);
        assertThatThrownBy(() -> TenantContext.callAs(alice, () -> directory.statusOf(b)))
                .isInstanceOf(CrossTenantAccessException.class);
    }
}
