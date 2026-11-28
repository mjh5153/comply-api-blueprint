package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.OutboxRelayRepository;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Marks the current tenant's outbox row published. A row already marked is left alone (DEC-RELAY, SCAN-14). */
@Implements({"DEC-RELAY", "SCAN-14", "DATA-37"})
public final class JdbcOutboxRelayRepository implements OutboxRelayRepository {
    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public JdbcOutboxRelayRepository(TenantScopedJdbc scoped, DataSource dataSource) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public void markPublished(UUID eventId, Instant at) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            jdbc.sql("""
                    update comply.outbox_event set published_at = :at
                     where tenant_id = :tenant and event_id = :event and published_at is null""")
                    .param("at", at.atOffset(ZoneOffset.UTC))
                    .param("tenant", tenant.value())
                    .param("event", eventId)
                    .update();
            return null;
        });
    }
}
