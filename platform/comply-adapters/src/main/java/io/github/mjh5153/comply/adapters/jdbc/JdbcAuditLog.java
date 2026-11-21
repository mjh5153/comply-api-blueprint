package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.application.port.AuditLog;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Routes by explicit Scope: tenant events need the tenant transaction; catalog events need a catalog role.
 * The catalog branch deliberately has no transaction-binding check: catalog tables carry no tenant column or RLS
 * policy, so a tenant binding is irrelevant to them, and access is governed by table grants (INV-06, SEC-07).
 */
@Implements({"OBS-25", "DATA-20", "INV-06", "SEC-07", "SEC-08"})
public final class JdbcAuditLog implements AuditLog {
    private static final String COLUMNS =
            "audit_id, actor_ref, action, target_type, target_ref, target_version, outcome, occurred_at, trace_ref";
    private static final String VALUES =
            ":audit, :actor, :action, :targetType, :targetRef, :targetVersion, :outcome, :occurred, :trace";

    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public JdbcAuditLog(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public void append(AuditEvent event) {
        JdbcClient.StatementSpec statement;
        if (event.scope() instanceof Scope.Tenant tenant) {
            TenantGuard.requireSameTenant(tenant.tenantId());
            TenantScopedJdbc.requireBoundTo(dataSource, tenant.tenantId());
            statement = jdbc.sql("insert into comply.tenant_audit_event (tenant_id, " + COLUMNS + ") values (:tenant, "
                            + VALUES + ") on conflict (tenant_id, audit_id) do nothing")
                    .param("tenant", tenant.tenantId().value());
        } else {
            statement = jdbc.sql("insert into comply.catalog_audit_event (" + COLUMNS + ") values (" + VALUES
                    + ") on conflict (audit_id) do nothing");
        }
        statement.param("audit", event.auditId())
                .param("actor", event.actorRef())
                .param("action", event.action())
                .param("targetType", event.targetType())
                .param("targetRef", event.targetRef())
                .param("targetVersion", event.targetVersion())
                .param("outcome", event.outcome().name())
                .param("occurred", event.occurredAt().atOffset(ZoneOffset.UTC))
                .param("trace", event.traceRef())
                .update();
    }
}
