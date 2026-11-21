package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Service guard + repository predicate + RLS: three layers (SEC-03, SEC-08). */
@Implements({"SEC-03", "SEC-08"})
public final class JdbcTenantDirectory implements TenantDirectory {
    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public JdbcTenantDirectory(TenantScopedJdbc scoped, DataSource dataSource) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public Optional<TenantStatus> statusOf(TenantId tenantId) {
        TenantGuard.requireSameTenant(tenantId);
        // The "where tenant_id" predicate is defence in depth only: under RLS the same rows are returned without
        // it, so it cannot be observed by a test.
        return scoped.inCurrentTenant(() -> {
            // Without the binding on this DataSource's connection RLS would silently return no row.
            TenantScopedJdbc.requireBoundTo(dataSource, tenantId);
            return jdbc.sql("select status from comply.tenant where tenant_id = :tenant")
                    .param("tenant", tenantId.value())
                    .query(String.class)
                    .optional()
                    .map(TenantStatus::valueOf);
        });
    }
}
