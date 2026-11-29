package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.lifecycle.domain.TombstoneTarget;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Disposal as the data_disposer role (DEC-DISPOSER-ROLE). A tenant's work runs in one transaction that binds the tenant
 * and takes its row lock with {@code FOR NO KEY UPDATE} (it excludes a concurrent hold placement and another run, but
 * not the foreign key checks of inserts that reference the tenant), so a legal hold placed meanwhile waits for the transaction to commit
 * (INV-14). With a pool of one connection nothing here nests a second connection: the tenant list is read and released
 * before any tenant lock is taken. Tombstones hold ids only (DATA-28); every delete names the tenant besides RLS.
 */
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "DATA-28", "DATA-29"})
public final class JdbcDisposalStore implements DisposalStore {
    private static final String TERMINAL = "('COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED')";

    private final DisposerPool pool;
    private volatile Handles handles;

    public JdbcDisposalStore(DisposerPool pool) {
        this.pool = Objects.requireNonNull(pool, "pool");
    }

    private record Handles(JdbcClient jdbc, TransactionTemplate tx) {
    }

    private Handles handles() {
        Handles h = handles;
        if (h == null) {
            DataSource ds = pool.dataSource()
                    .orElseThrow(() -> new IllegalStateException("the disposer pool is not configured"));
            h = new Handles(JdbcClient.create(ds), new TransactionTemplate(new DataSourceTransactionManager(ds)));
            handles = h;
        }
        return h;
    }

    @Override
    public List<UUID> tenantIds() {
        return handles().jdbc().sql("select tenant_id from comply.tenant order by tenant_id").query(UUID.class).list();
    }

    @Override
    public <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work) {
        Handles h = handles();
        return h.tx().execute(status -> {
            h.jdbc().sql("select set_config('app.tenant_id', :t, true)").param("t", tenantId.toString())
                    .query(String.class).single();
            String tenantStatus = h.jdbc().sql("select status from comply.tenant where tenant_id = :t for no key update")
                    .param("t", tenantId).query(String.class).optional()
                    .orElseThrow(() -> new IllegalStateException("tenant not found"));
            return work.apply(new Disposal(h.jdbc(), tenantId, TenantStatus.valueOf(tenantStatus)));
        });
    }

    /** Agent records are shared catalog data with no tenant: one transaction, no binding. */
    @Override
    public long deleteAgentRecordsEndedBefore(Instant cutoff) {
        Handles h = handles();
        Long deleted = h.tx().execute(status -> {
            String ended = " where agent_run_id in (select agent_run_id from comply.agent_run"
                    + " where state in ('STAGED', 'FAILED_CLOSED') and ended_at < :c)";
            long tools = h.jdbc().sql("delete from comply.agent_tool_invocation" + ended)
                    .param("c", at(cutoff)).update();
            long inferences = h.jdbc().sql("delete from comply.inference_run" + ended)
                    .param("c", at(cutoff)).update();
            return tools + inferences;
        });
        return deleted == null ? 0 : deleted;
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static final class Disposal implements TenantDisposal {
        private final JdbcClient jdbc;
        private final UUID tenant;
        private final TenantStatus status;

        Disposal(JdbcClient jdbc, UUID tenant, TenantStatus status) {
            this.jdbc = jdbc;
            this.tenant = tenant;
            this.status = status;
        }

        /** A parent that was listed but is not there to delete means the tenant's state moved: roll the tenant back. */
        private static void exactlyOne(int deleted) {
            if (deleted != 1) {
                throw new IllegalStateException("a disposal delete removed " + deleted + " rows, expected 1");
            }
        }

        @Override
        public TenantStatus status() {
            return status;
        }

        @Override
        public Optional<LegalHold> activeHold() {
            return jdbc.sql("""
                    select hold_id, reason_code, placed_at, placed_by from comply.legal_hold
                    where tenant_id = :t and released_at is null order by placed_at limit 1""")
                    .param("t", tenant)
                    .query((rs, n) -> new LegalHold(rs.getObject("hold_id", UUID.class), rs.getString("reason_code"),
                            rs.getObject("placed_at", OffsetDateTime.class).toInstant(), rs.getString("placed_by"),
                            Optional.empty(), Optional.empty()))
                    .optional();
        }

        @Override
        public long deleteExpiredOutbox(Instant publishedBefore) {
            return jdbc.sql("delete from comply.outbox_event where tenant_id = :t and published_at < :c")
                    .param("t", tenant).param("c", at(publishedBefore)).update();
        }

        @Override
        public long deleteExpiredIdempotencyKeys(Instant createdBefore) {
            return jdbc.sql("delete from comply.scan_idempotency_key where tenant_id = :t and created_at < :c")
                    .param("t", tenant).param("c", at(createdBefore)).update();
        }

        @Override
        public long deleteExpiredExplanations(Instant createdBefore) {
            return jdbc.sql("delete from comply.scan_explanation where tenant_id = :t and created_at < :c")
                    .param("t", tenant).param("c", at(createdBefore)).update();
        }

        @Override
        public long deleteExpiredUsage(YearMonth before) {
            return jdbc.sql("delete from comply.tenant_model_usage where tenant_id = :t and month < :m")
                    .param("t", tenant).param("m", before.atDay(1)).update();
        }

        @Override
        public List<UUID> terminalScansEndedBefore(Instant cutoff) {
            return jdbc.sql("select scan_id from comply.scan where tenant_id = :t and status in " + TERMINAL
                    + " and coalesce(completed_at, status_changed_at) < :c order by scan_id")
                    .param("t", tenant).param("c", at(cutoff)).query(UUID.class).list();
        }

        @Override
        public void deleteScan(UUID scanId) {
            for (String table : List.of("scan_explanation", "applicability_result", "scan_result",
                    "scan_idempotency_key")) {
                jdbc.sql("delete from comply." + table + " where tenant_id = :t and scan_id = :s")
                        .param("t", tenant).param("s", scanId).update();
            }
            exactlyOne(jdbc.sql("delete from comply.scan where tenant_id = :t and scan_id = :s")
                    .param("t", tenant).param("s", scanId).update());
        }

        @Override
        public List<UUID> disposableScopeVersions(Instant supersededBefore) {
            return jdbc.sql("""
                    select v.scope_version_id from comply.assessment_scope_version v
                    where v.tenant_id = :t
                      and exists (select 1 from comply.assessment_scope_version n
                                  where n.tenant_id = v.tenant_id and n.supersedes = v.scope_version_id
                                    and n.created_at < :c)
                      and not exists (select 1 from comply.scan s
                                      where s.tenant_id = v.tenant_id and s.scope_version_id = v.scope_version_id)
                    order by v.scope_version_id""")
                    .param("t", tenant).param("c", at(supersededBefore)).query(UUID.class).list();
        }

        @Override
        public void deleteScopeVersion(UUID scopeVersionId) {
            for (String table : List.of("scope_item", "scope_regulation")) {
                jdbc.sql("delete from comply." + table + " where tenant_id = :t and scope_version_id = :v")
                        .param("t", tenant).param("v", scopeVersionId).update();
            }
            exactlyOne(jdbc.sql("delete from comply.assessment_scope_version"
                    + " where tenant_id = :t and scope_version_id = :v")
                    .param("t", tenant).param("v", scopeVersionId).update());
        }

        @Override
        public List<UUID> disposableContextVersions(Instant supersededBefore) {
            return jdbc.sql("""
                    select v.context_version_id from comply.operating_context_version v
                    where v.tenant_id = :t
                      and exists (select 1 from comply.operating_context_version n
                                  where n.tenant_id = v.tenant_id and n.supersedes = v.context_version_id
                                    and n.created_at < :c)
                      and not exists (select 1 from comply.scan s
                                      where s.tenant_id = v.tenant_id and s.context_version_id = v.context_version_id)
                      and not exists (select 1 from comply.assessment_scope_version sv
                                      where sv.tenant_id = v.tenant_id and sv.context_version_id = v.context_version_id)
                    order by v.context_version_id""")
                    .param("t", tenant).param("c", at(supersededBefore)).query(UUID.class).list();
        }

        @Override
        public void deleteContextVersion(UUID contextVersionId) {
            jdbc.sql("delete from comply.fact_assertion where tenant_id = :t and context_version_id = :v")
                    .param("t", tenant).param("v", contextVersionId).update();
            exactlyOne(jdbc.sql("delete from comply.operating_context_version"
                    + " where tenant_id = :t and context_version_id = :v")
                    .param("t", tenant).param("v", contextVersionId).update());
        }

        @Override
        public void tombstone(TombstoneTarget target, Instant at, String actorRef) {
            jdbc.sql("""
                    insert into comply.disposition_tombstone (tenant_id, tombstone_id, data_class, record_ref,
                        policy_id, reason, disposed_at, actor_ref)
                    values (:t, :id, :class, :ref, :policy, :reason, :at, :actor)
                    on conflict (tenant_id, data_class, record_ref) do nothing""")
                    .param("t", tenant).param("id", UUID.randomUUID()).param("class", target.dataClass())
                    .param("ref", target.recordRef()).param("policy", target.policy().id())
                    .param("reason", target.reason()).param("at", at(at)).param("actor", actorRef).update();
        }

        @Override
        public boolean hasActiveScans() {
            return jdbc.sql("select exists (select 1 from comply.scan where tenant_id = :t and status not in "
                    + TERMINAL + ")").param("t", tenant).query(Boolean.class).single();
        }

        @Override
        public void audit(String action, String actorRef, Instant at, Map<String, String> attributes) {
            String targetType = Objects.requireNonNull(attributes.get("targetType"), "targetType");
            String targetRef = Objects.requireNonNull(attributes.get("targetRef"), "targetRef");
            jdbc.sql("""
                    insert into comply.tenant_audit_event (tenant_id, audit_id, actor_ref, action, target_type,
                        target_ref, target_version, outcome, occurred_at)
                    values (:t, :id, :actor, :action, :type, :ref, :version, 'SUCCEEDED', :at)""")
                    .param("t", tenant).param("id", UUID.randomUUID()).param("actor", actorRef)
                    .param("action", action).param("type", targetType).param("ref", targetRef)
                    .param("version", attributes.get("targetVersion")).param("at", at(at)).update();
        }

        // The tenant deletion methods belong to the next task.

        @Override
        public Optional<TenantDeletion> deletion() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void saveDeletion(TenantDeletion deletion) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long purge(DisposalStep step) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long auditEventCount() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertHold(LegalHold hold) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void releaseHold(UUID holdId, Instant at, String actorRef) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markDeletionRequested() {
            throw new UnsupportedOperationException();
        }
    }
}
