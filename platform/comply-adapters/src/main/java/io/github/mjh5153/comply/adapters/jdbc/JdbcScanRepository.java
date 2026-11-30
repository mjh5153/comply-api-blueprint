package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.AcceptCommand;
import io.github.mjh5153.comply.scan.application.AcceptOutcome;
import io.github.mjh5153.comply.scan.application.AcceptOutcome.Kind;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.application.port.TraceparentSource;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Scans under the tenant's RLS. accept is one transaction that serializes admission through a global advisory lock
 * (decision 8), so the tenant and global limits hold under concurrency (REL-11, SCAN-12). The scan, its idempotency
 * key and its outbox row commit together or not at all (SCAN-13, ARCH-19).
 */
@Implements({"SCAN-12", "SCAN-13", "SCAN-15", "REL-11", "ING-22", "SEC-03", "SEC-08", "GCP-12"})
public final class JdbcScanRepository implements ScanRepository {
    /** Serializes every admission decision across tenants; the counter itself is kept by a trigger. */
    private static final long ADMISSION_LOCK = 7400401L;
    private static final int TENANT_LIMIT = 2;
    private static final int GLOBAL_LIMIT = 25;

    private static final String COLUMNS = """
            tenant_id, scan_id, status, version, resume_status, context_version_id, scope_version_id,
            catalog_version_id, ruleset_version_id, engine_version, classifier_version, prompt_version,
            model_version, fingerprint, options_hash, accepted_at, status_changed_at, completed_at, failure_code""";

    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;

    private final TraceparentSource traceparents;

    public JdbcScanRepository(TenantScopedJdbc scoped, DataSource dataSource) {
        this(scoped, dataSource, TraceparentSource.none());
    }

    public JdbcScanRepository(TenantScopedJdbc scoped, DataSource dataSource, TraceparentSource traceparents) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
        this.traceparents = Objects.requireNonNull(traceparents, "traceparents");
    }

    @Override
    public AcceptOutcome accept(AcceptCommand command) {
        Scan scan = command.scan();
        TenantId tenant = scan.tenantId();
        TenantGuard.requireSameTenant(tenant);
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            jdbc.sql("select pg_advisory_xact_lock(:lock)").param("lock", ADMISSION_LOCK)
                    .query((rs, row) -> 1).list();
            Instant now = command.now();
            // A cancel request nobody finished within the stage lease is finished here (its message may be gone).
            jdbc.sql("""
                    update comply.scan set status = 'CANCELLED', version = version + 1, status_changed_at = :now
                     where tenant_id = :tenant and status = 'CANCEL_REQUESTED' and status_changed_at <= :leaseCutoff""")
                    .param("now", offset(now))
                    .param("tenant", tenant.value())
                    .param("leaseCutoff", offset(now.minus(command.stageLease())))
                    .update();
            // A working scan past the expiry and the stage lease has lost its worker: the first step of its expiry,
            // finished by the update below in the same transaction. resume_status takes the status it leaves.
            jdbc.sql("""
                    update comply.scan set status = 'FAILED_RETRYABLE', version = version + 1, resume_status = status,
                           status_changed_at = :now
                     where tenant_id = :tenant
                       and status in ('EVALUATING', 'RETRIEVING_EVIDENCE', 'EXPLAINING', 'PERSISTING')
                       and accepted_at <= :cutoff and status_changed_at <= :leaseCutoff""")
                    .param("now", offset(now))
                    .param("tenant", tenant.value())
                    .param("cutoff", offset(now.minus(command.expiry())))
                    .param("leaseCutoff", offset(now.minus(command.stageLease())))
                    .update();
            jdbc.sql("""
                    update comply.scan set status = 'EXPIRED', version = version + 1, resume_status = null,
                           status_changed_at = :now
                     where tenant_id = :tenant and status in ('ACCEPTED', 'QUEUED', 'FAILED_RETRYABLE')
                       and accepted_at <= :cutoff""")
                    .param("now", offset(now))
                    .param("tenant", tenant.value())
                    .param("cutoff", offset(now.minus(command.expiry())))
                    .update();

            Optional<StoredKey> existing = jdbc.sql("""
                    select request_hash, scan_id from comply.scan_idempotency_key
                     where tenant_id = :tenant and idempotency_key = :key""")
                    .param("tenant", tenant.value())
                    .param("key", command.idempotencyKey())
                    .query((rs, row) -> new StoredKey(rs.getString("request_hash"), rs.getObject("scan_id", UUID.class)))
                    .optional();
            if (existing.isPresent()) {
                if (!existing.get().requestHash().equals(command.requestHash().value())) {
                    return new AcceptOutcome(Kind.KEY_REUSED, null, 0, 0);
                }
                return new AcceptOutcome(Kind.REPLAYED, load(tenant, existing.get().scanId()).orElseThrow(), 0, 0);
            }

            Optional<Scan> duplicate = jdbc.sql("select " + COLUMNS + """
                      from comply.scan
                     where tenant_id = :tenant and fingerprint = :fingerprint
                       and status not in ('CANCELLED', 'CANCEL_REQUESTED', 'FAILED_PERMANENT', 'EXPIRED')
                     order by accepted_at limit 1""")
                    .param("tenant", tenant.value())
                    .param("fingerprint", scan.fingerprint().value())
                    .query((rs, row) -> map(rs))
                    .optional();
            if (duplicate.isPresent()) {
                insertKey(tenant, command, duplicate.get().scanId());
                return new AcceptOutcome(Kind.DEDUPLICATED, duplicate.get(), 0, 0);
            }

            int tenantActive = jdbc.sql("""
                    select count(*) from comply.scan
                     where tenant_id = :tenant
                       and status not in ('COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED')""")
                    .param("tenant", tenant.value())
                    .query(Integer.class).single();
            int globalActive = jdbc.sql("select active_count from comply.scan_admission where singleton")
                    .query(Integer.class).single();
            if (tenantActive >= TENANT_LIMIT || globalActive >= GLOBAL_LIMIT) {
                return new AcceptOutcome(Kind.ADMISSION_LIMIT, null, tenantActive, globalActive);
            }

            insertScan(scan);
            insertKey(tenant, command, scan.scanId());
            insertEvent(command.event());
            return new AcceptOutcome(Kind.ACCEPTED, scan, tenantActive + 1, globalActive + 1);
        });
    }

    @Override
    public Optional<Scan> find(UUID scanId) {
        TenantId tenant = io.github.mjh5153.comply.tenancy.application.TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            return load(tenant, scanId);
        });
    }

    @Override
    public boolean update(Scan next, long expectedVersion) {
        TenantGuard.requireSameTenant(next.tenantId());
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, next.tenantId());
            int rows = jdbc.sql("""
                    update comply.scan set status = :status, version = :version, resume_status = :resume,
                           status_changed_at = :changed, completed_at = :completed, failure_code = :code
                     where tenant_id = :tenant and scan_id = :id and version = :expected""")
                    .param("status", next.status().name())
                    .param("version", next.version())
                    .param("resume", next.resumeStatus() == null ? null : next.resumeStatus().name(), Types.VARCHAR)
                    .param("changed", offset(next.statusChangedAt()))
                    .param("completed", next.completedAt() == null ? null : offset(next.completedAt()),
                            Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("code", next.failureCode(), Types.VARCHAR)
                    .param("tenant", next.tenantId().value())
                    .param("id", next.scanId())
                    .param("expected", expectedVersion)
                    .update();
            return rows == 1;
        });
    }

    @Override
    public void insertOutbox(OutboxEvent event) {
        TenantGuard.requireSameTenant(event.tenantId());
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, event.tenantId());
            insertEvent(event);
            return null;
        });
    }

    private Optional<Scan> load(TenantId tenant, UUID scanId) {
        return jdbc.sql("select " + COLUMNS + " from comply.scan where tenant_id = :tenant and scan_id = :id")
                .param("tenant", tenant.value())
                .param("id", scanId)
                .query((rs, row) -> map(rs))
                .optional();
    }

    private void insertScan(Scan scan) {
        PinnedVersions pinned = scan.pinned();
        jdbc.sql("""
                insert into comply.scan (tenant_id, scan_id, status, version, resume_status, context_version_id,
                    scope_version_id, catalog_version_id, ruleset_version_id, engine_version, classifier_version,
                    prompt_version, model_version, fingerprint, options_hash, accepted_at, status_changed_at,
                    completed_at, failure_code)
                values (:tenant, :id, :status, :version, null, :context, :scope, :catalog, :ruleset, :engine,
                    :classifier, :prompt, :model, :fingerprint, :options, :accepted, :changed, null, null)""")
                .param("tenant", scan.tenantId().value())
                .param("id", scan.scanId())
                .param("status", scan.status().name())
                .param("version", scan.version())
                .param("context", scan.contextVersionId())
                .param("scope", scan.scopeVersionId())
                .param("catalog", pinned.catalog().value())
                .param("ruleset", pinned.ruleset().value())
                .param("engine", pinned.engineVersion())
                .param("classifier", pinned.classifierVersion(), Types.VARCHAR)
                .param("prompt", pinned.promptVersion(), Types.VARCHAR)
                .param("model", pinned.modelVersion(), Types.VARCHAR)
                .param("fingerprint", scan.fingerprint().value())
                .param("options", scan.optionsHash().value())
                .param("accepted", offset(scan.acceptedAt()))
                .param("changed", offset(scan.statusChangedAt()))
                .update();
    }

    private void insertKey(TenantId tenant, AcceptCommand command, UUID scanId) {
        jdbc.sql("""
                insert into comply.scan_idempotency_key (tenant_id, idempotency_key, request_hash, scan_id, created_at)
                values (:tenant, :key, :hash, :scan, :created)""")
                .param("tenant", tenant.value())
                .param("key", command.idempotencyKey())
                .param("hash", command.requestHash().value())
                .param("scan", scanId)
                .param("created", offset(command.now()))
                .update();
    }

    private void insertEvent(OutboxEvent event) {
        jdbc.sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at,
                    traceparent)
                values (:tenant, :event, :type, :version, cast(:payload as jsonb), :created, :traceparent)""")
                .param("tenant", event.tenantId().value())
                .param("event", event.eventId())
                .param("type", event.eventType())
                .param("version", event.schemaVersion())
                .param("payload", event.payloadJson())
                .param("created", offset(event.createdAt()))
                .param("traceparent", traceparents.current().orElse(null), Types.VARCHAR)
                .update();
    }

    private static OffsetDateTime offset(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private record StoredKey(String requestHash, UUID scanId) {
    }

    private static Scan map(ResultSet rs) throws SQLException {
        String resume = rs.getString("resume_status");
        OffsetDateTime completed = rs.getObject("completed_at", OffsetDateTime.class);
        return new Scan(TenantId.of(rs.getObject("tenant_id", UUID.class).toString()),
                rs.getObject("scan_id", UUID.class), ScanState.valueOf(rs.getString("status")),
                rs.getLong("version"), resume == null ? null : ScanState.valueOf(resume),
                rs.getObject("context_version_id", UUID.class), rs.getObject("scope_version_id", UUID.class),
                new PinnedVersions(CatalogVersionId.of(rs.getString("catalog_version_id")),
                        RulesetVersionId.of(rs.getString("ruleset_version_id")), rs.getString("engine_version"),
                        rs.getString("classifier_version"), rs.getString("prompt_version"),
                        rs.getString("model_version")),
                ContentHash.parse(rs.getString("fingerprint")), ContentHash.parse(rs.getString("options_hash")),
                rs.getObject("accepted_at", OffsetDateTime.class).toInstant(),
                rs.getObject("status_changed_at", OffsetDateTime.class).toInstant(),
                completed == null ? null : completed.toInstant(), rs.getString("failure_code"));
    }
}
