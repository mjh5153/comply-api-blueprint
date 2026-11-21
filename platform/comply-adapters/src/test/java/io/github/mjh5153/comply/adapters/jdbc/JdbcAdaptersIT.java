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
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class JdbcAdaptersIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    TenantId a;
    TenantId b;
    AuthenticatedPrincipal alice;
    JdbcClient jdbc;
    TenantScopedJdbc scoped;

    @BeforeEach
    void apiRoleWiring() {
        a = new TenantId(UUID.randomUUID());
        b = new TenantId(UUID.randomUUID());
        DB.seedTenant(a, "ACTIVE");
        DB.seedTenant(b, "SUSPENDED");
        alice = new AuthenticatedPrincipal(a, "sub-ref-a", Set.of());
        DataSource ds = DB.loginAs("api_rw").dataSource();
        jdbc = JdbcClient.create(ds);
        scoped = new TenantScopedJdbc(jdbc, new DataSourceTransactionManager(ds));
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

    @Test
    @Tag("REL-02")
    @Tag("DATA-19")
    void REL02_DATA19_enqueueIsIdempotentOnTheStableEventId() {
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
    void DATA19_databaseAlsoBoundsOutboxPayloads() {
        assertThatThrownBy(() -> DB.admin().sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
                values (:t, gen_random_uuid(), 'scan.requested', 1, jsonb_build_object('blob', repeat('a', 2100)), now())""")
                .param("t", a.value()).update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("outbox_event_payload_check");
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
    void SEC04_adaptersFailClosedWithoutTenantContextOrTenantTransaction() {
        JdbcOutboxWriter writer = new JdbcOutboxWriter(jdbc);

        assertThatThrownBy(() -> scoped.inCurrentTenant(() -> 1)).isInstanceOf(TenantContextMissingException.class);
        assertThatThrownBy(() -> TenantContext.runAs(alice, () -> writer.enqueue(event(a, UUID.randomUUID()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant transaction");
    }

    @Test
    @Tag("OBS-25")
    @Tag("DATA-20")
    void OBS25_DATA20_tenantAuditEventsAreAppendedOnceAndRoutedByScope() {
        JdbcAuditLog auditLog = new JdbcAuditLog(jdbc);
        AuditEvent event = audit(Scope.tenant(a));

        TenantContext.runAs(alice, () -> scoped.inCurrentTenant(() -> {
            auditLog.append(event);
            auditLog.append(event);
            return null;
        }));

        assertThat(DB.admin().sql("select count(*) from comply.tenant_audit_event where audit_id = :id")
                .param("id", event.auditId()).query(Long.class).single()).isEqualTo(1);
        assertThat(DB.admin().sql("select count(*) from comply.catalog_audit_event where audit_id = :id")
                .param("id", event.auditId()).query(Long.class).single()).isZero();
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
        AuthenticatedPrincipal bob = new AuthenticatedPrincipal(b, "sub-ref-b", Set.of());

        assertThat(TenantContext.callAs(alice, () -> directory.statusOf(a))).contains(TenantStatus.ACTIVE);
        assertThat(TenantContext.callAs(bob, () -> directory.statusOf(b))).contains(TenantStatus.SUSPENDED);
        assertThatThrownBy(() -> TenantContext.callAs(alice, () -> directory.statusOf(b)))
                .isInstanceOf(CrossTenantAccessException.class);
    }
}
