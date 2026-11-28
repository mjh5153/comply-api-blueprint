package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.scan.application.port.ScanAudit;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;

/** Audit events about a scan, appended to the current tenant's audit trail in a tenant transaction of their own. */
@Implements({"DATA-20", "OBS-25", "SCAN-23", "SEC-03"})
public final class JdbcScanAudit implements ScanAudit {
    private final TenantScopedJdbc scoped;
    private final JdbcAuditLog log;

    public JdbcScanAudit(TenantScopedJdbc scoped, DataSource dataSource) {
        this.scoped = scoped;
        this.log = new JdbcAuditLog(dataSource);
    }

    @Override
    public void record(String action, UUID scanId, String actorRef, AuditOutcome outcome, Instant at) {
        var tenant = TenantContext.requireCurrent().tenantId();
        scoped.inCurrentTenant(() -> {
            log.append(new AuditEvent(UUID.randomUUID(), Scope.tenant(tenant), actorRef, action, "scan",
                    scanId.toString(), null, outcome, at, null));
            return null;
        });
    }
}
