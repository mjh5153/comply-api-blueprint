package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.application.port.OutboxWriter;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Implements({"REL-02", "DATA-19", "SEC-03", "SEC-08"})
public final class JdbcOutboxWriter implements OutboxWriter {
    private final JdbcClient jdbc;

    public JdbcOutboxWriter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean enqueue(OutboxEvent event) {
        TenantGuard.requireSameTenant(event.tenantId());
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("outbox writes must join the caller's tenant transaction");
        }
        int rows = jdbc.sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
                values (:tenant, :event, :type, :version, cast(:payload as jsonb), :created)
                on conflict (tenant_id, event_id) do nothing""")
                .param("tenant", event.tenantId().value())
                .param("event", event.eventId())
                .param("type", event.eventType())
                .param("version", event.schemaVersion())
                .param("payload", event.payloadJson())
                .param("created", event.createdAt().atOffset(ZoneOffset.UTC))
                .update();
        return rows == 1;
    }
}
