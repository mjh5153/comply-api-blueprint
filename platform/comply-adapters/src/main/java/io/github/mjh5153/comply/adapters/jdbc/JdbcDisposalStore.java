package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.DeletionState;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.StepOutcome;
import io.github.mjh5153.comply.lifecycle.domain.StepRecord;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.lifecycle.domain.TombstoneTarget;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
    private static final ObjectMapper JSON = new ObjectMapper();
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
    public List<UUID> tenantIdsWithDeletionRequested() {
        return handles().jdbc().sql("select tenant_id from comply.tenant where status = 'DELETION_REQUESTED'"
                + " order by tenant_id").query(UUID.class).list();
    }

    @Override
    public <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work) {
        Handles h = handles();
        return h.tx().execute(status -> {
            h.jdbc().sql("select set_config('app.tenant_id', :t, true)").param("t", tenantId.toString())
                    .query(String.class).single();
            String tenantStatus = h.jdbc().sql("select status from comply.tenant where tenant_id = :t for no key update")
                    .param("t", tenantId).query(String.class).optional()
                    .orElseThrow(() -> new LifecycleException(LifecycleError.TENANT_NOT_FOUND));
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

        private static LegalHold hold(java.sql.ResultSet rs) throws java.sql.SQLException {
            OffsetDateTime released = rs.getObject("released_at", OffsetDateTime.class);
            return new LegalHold(rs.getObject("hold_id", UUID.class), rs.getString("reason_code"),
                    rs.getObject("placed_at", OffsetDateTime.class).toInstant(), rs.getString("placed_by"),
                    Optional.ofNullable(released).map(OffsetDateTime::toInstant),
                    Optional.ofNullable(rs.getString("released_by")));
        }

        @Override
        public Optional<LegalHold> activeHold() {
            return jdbc.sql("""
                    select hold_id, reason_code, placed_at, placed_by, released_at, released_by from comply.legal_hold
                    where tenant_id = :t and released_at is null order by placed_at limit 1""")
                    .param("t", tenant).query((rs, n) -> hold(rs)).optional();
        }

        @Override
        public Optional<LegalHold> hold(UUID holdId) {
            return jdbc.sql("""
                    select hold_id, reason_code, placed_at, placed_by, released_at, released_by from comply.legal_hold
                    where tenant_id = :t and hold_id = :h""")
                    .param("t", tenant).param("h", holdId).query((rs, n) -> hold(rs)).optional();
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

        @Override
        public Optional<TenantDeletion> deletion() {
            return jdbc.sql("""
                    select state, requested_at, requested_by, purged_at, completed_at, backups_expire_at,
                           report::text as report
                    from comply.tenant_deletion where tenant_id = :t""")
                    .param("t", tenant).query((rs, n) -> new TenantDeletion(
                            DeletionState.valueOf(rs.getString("state")),
                            rs.getObject("requested_at", OffsetDateTime.class).toInstant(), rs.getString("requested_by"),
                            instant(rs, "purged_at"), instant(rs, "completed_at"), instant(rs, "backups_expire_at"),
                            steps(rs.getString("report")))).optional();
        }

        private static Optional<Instant> instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
            return Optional.ofNullable(rs.getObject(column, OffsetDateTime.class)).map(OffsetDateTime::toInstant);
        }

        private static List<StepRecord> steps(String report) {
            try {
                List<StepRecord> steps = new ArrayList<>();
                for (JsonNode n : JSON.readTree(report).path("steps")) {
                    steps.add(new StepRecord(
                            DisposalStep.valueOf(n.path("step").asText().toUpperCase(java.util.Locale.ROOT)),
                            StepOutcome.valueOf(n.path("outcome").asText()), n.path("count").asLong(),
                            n.path("note").asText("")));
                }
                return steps;
            } catch (java.io.IOException e) {
                throw new IllegalStateException("the deletion report is not readable", e);
            }
        }

        private static String report(TenantDeletion deletion) {
            ObjectNode root = JSON.createObjectNode();
            ArrayNode array = root.putArray("steps");
            for (StepRecord r : deletion.steps()) {
                ObjectNode n = array.addObject();
                n.put("step", r.step().reportName());
                n.put("outcome", r.outcome().name());
                n.put("count", r.count());
                n.put("note", r.note());
            }
            return root.toString();
        }

        @Override
        public void saveDeletion(TenantDeletion d) {
            jdbc.sql("""
                    insert into comply.tenant_deletion (tenant_id, state, requested_at, requested_by, purged_at,
                        completed_at, backups_expire_at, report)
                    values (:t, :state, :requestedAt, :requestedBy, :purgedAt, :completedAt, :expires,
                        cast(:report as jsonb))
                    on conflict (tenant_id) do update set state = excluded.state, purged_at = excluded.purged_at,
                        completed_at = excluded.completed_at, backups_expire_at = excluded.backups_expire_at,
                        report = excluded.report""")
                    .param("t", tenant).param("state", d.state().name()).param("requestedAt", at(d.requestedAt()))
                    .param("requestedBy", d.requestedBy())
                    .param("purgedAt", d.purgedAt().map(JdbcDisposalStore::at).orElse(null))
                    .param("completedAt", d.completedAt().map(JdbcDisposalStore::at).orElse(null))
                    .param("expires", d.backupsExpireAt().map(JdbcDisposalStore::at).orElse(null))
                    .param("report", report(d)).update();
        }

        private long delete(String table) {
            return jdbc.sql("delete from comply." + table + " where tenant_id = :t").param("t", tenant).update();
        }

        /** Ids only (DATA-28): one tombstone per record about to go, for the whole tenant. */
        private void tombstoneAll(String dataClass, String table, String idColumn) {
            jdbc.sql("insert into comply.disposition_tombstone (tenant_id, tombstone_id, data_class, record_ref,"
                    + " policy_id, reason, disposed_at, actor_ref)"
                    + " select :t, gen_random_uuid(), :class, " + idColumn + ", :policy, 'TENANT_DELETION', now(),"
                    + " (select requested_by from comply.tenant_deletion where tenant_id = :t)"
                    + " from comply." + table + " where tenant_id = :t"
                    + " on conflict (tenant_id, data_class, record_ref) do nothing")
                    .param("t", tenant).param("class", dataClass)
                    .param("policy", DispositionPolicyId.POL_TENANT_RESULT.id()).update();
        }

        @Override
        public long purge(DisposalStep step) {
            switch (step) {
                case RESULTS:
                    return delete("applicability_result") + delete("scan_result");
                case EXPLANATIONS:
                    return delete("scan_explanation");
                case SCANS:
                    tombstoneAll("scan", "scan", "scan_id");
                    return delete("outbox_event") + delete("scan_idempotency_key") + delete("scan");
                case CONTEXT_AND_SCOPE:
                    tombstoneAll("assessment_scope_version", "assessment_scope_version", "scope_version_id");
                    tombstoneAll("operating_context_version", "operating_context_version", "context_version_id");
                    return delete("scope_item") + delete("scope_regulation") + delete("assessment_scope_version")
                            + delete("fact_assertion") + delete("operating_context_version");
                case USAGE:
                    return delete("tenant_model_usage");
                default:
                    throw new IllegalArgumentException("step " + step + " is not a purge of rows");
            }
        }

        @Override
        public long auditEventCount() {
            return jdbc.sql("select count(*) from comply.tenant_audit_event where tenant_id = :t")
                    .param("t", tenant).query(Long.class).single();
        }

        @Override
        public void insertHold(LegalHold hold) {
            jdbc.sql("""
                    insert into comply.legal_hold (tenant_id, hold_id, reason_code, placed_at, placed_by)
                    values (:t, :h, :reason, :at, :by)""")
                    .param("t", tenant).param("h", hold.holdId()).param("reason", hold.reasonCode())
                    .param("at", at(hold.placedAt())).param("by", hold.placedBy()).update();
        }

        @Override
        public void releaseHold(UUID holdId, Instant at, String actorRef) {
            exactlyOne(jdbc.sql("update comply.legal_hold set released_at = :at, released_by = :by"
                    + " where tenant_id = :t and hold_id = :h and released_at is null")
                    .param("t", tenant).param("h", holdId).param("at", at(at)).param("by", actorRef).update());
        }

        @Override
        public void markDeletionRequested() {
            exactlyOne(jdbc.sql("update comply.tenant set status = 'DELETION_REQUESTED' where tenant_id = :t")
                    .param("t", tenant).update());
        }
    }
}
