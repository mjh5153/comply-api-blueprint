package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.PendingEvent;
import io.github.mjh5153.comply.scan.application.port.OutboxRelayRepository;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The fast path marks the current tenant's row on the API pool. The drain works across tenants on the relay pool only
 * (the outbox_relay role: select, and update of published_at): it locks one row with skip locked, publishes it and
 * marks it in one transaction, so a row is marked only when its publish returned (DEC-RELAY, DEC-RELAY-ROLE, SCAN-14).
 */
@Implements({"DEC-RELAY", "DEC-RELAY-ROLE", "SCAN-14", "DATA-37", "GCP-12"})
public final class JdbcOutboxRelayRepository implements OutboxRelayRepository {
    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final Optional<Relay> relay;

    /** The relay pool's client and transaction boundary, built once. */
    private record Relay(JdbcClient jdbc, TransactionTemplate transactions) {
    }

    public JdbcOutboxRelayRepository(TenantScopedJdbc scoped, DataSource dataSource, Optional<DataSource> relayPool) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
        this.relay = Objects.requireNonNull(relayPool, "relayPool").map(pool -> new Relay(JdbcClient.create(pool),
                new TransactionTemplate(new JdbcTransactionManager(pool))));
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

    @Override
    public Optional<PendingEvent> publishOldest(Duration minAge, Instant now, Consumer<PendingEvent> publish) {
        Relay pool = requireRelay();
        return pool.transactions().execute(status -> {
            Optional<PendingEvent> row = pool.jdbc().sql("""
                    select tenant_id, event_id, event_type, schema_version, payload::text as payload,
                           traceparent
                      from comply.outbox_event
                     where published_at is null and created_at < :cutoff
                     order by created_at, event_id limit 1 for update skip locked""")
                    .param("cutoff", now.minus(minAge).atOffset(ZoneOffset.UTC))
                    .query((rs, n) -> new PendingEvent(TenantId.of(rs.getObject("tenant_id", UUID.class).toString()),
                            rs.getObject("event_id", UUID.class), rs.getString("event_type"),
                            rs.getInt("schema_version"), rs.getString("payload"),
                            rs.getString("traceparent")))
                    .optional();
            if (row.isEmpty()) {
                return Optional.<PendingEvent>empty();
            }
            PendingEvent event = row.get();
            publish.accept(event);
            pool.jdbc().sql("""
                    update comply.outbox_event set published_at = :now
                     where tenant_id = :tenant and event_id = :event""")
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .param("tenant", event.tenantId().value())
                    .param("event", event.eventId())
                    .update();
            return row;
        });
    }

    @Override
    public Optional<Duration> oldestUnpublishedAge(Instant now) {
        Relay pool = requireRelay();
        return pool.jdbc().sql("select min(created_at) from comply.outbox_event where published_at is null")
                .query((rs, n) -> rs.getObject(1, OffsetDateTime.class)).optional()
                .map(oldest -> {
                    Duration age = Duration.between(oldest.toInstant(), now);
                    return age.isNegative() ? Duration.ZERO : age;
                });
    }

    private Relay requireRelay() {
        return relay.orElseThrow(() -> new IllegalStateException("relay pool not configured"));
    }
}
