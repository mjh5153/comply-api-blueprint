package io.github.mjh5153.comply.adapters.jdbc;

import static io.github.mjh5153.comply.adapters.jdbc.SchemaIT.inTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** V10: the explanation cache, model usage, legal holds, tenant deletion and tombstones, and their database guards. */
@Implements({"SCAN-22", "DATA-28", "INV-14", "DATA-26", "DEC-DISPOSER-ROLE", "DATA-14", "DATA-15"})
class ExplanationSchemaIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String BODY = "{\"items\":[]}";

    final Login disposer = DB.loginAs("data_disposer");
    final Login api = DB.loginAs("api_rw");
    final Login owner = DB.migrator();

    static TenantId tenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static void assertSqlState(Supplier<?> action, String sqlState) {
        assertThatThrownBy(action::get).rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo(sqlState));
    }

    /** One scan (ACCEPTED) of the tenant, seeded by the superuser; returns its id. */
    static UUID scanOf(TenantId tenant) {
        Published published = ScanSeeds.publishedRuleset(DB, List.of("{\"always\":true}"), List.of("nist:ac-1"));
        UUID context = ScanSeeds.context(DB.admin(), tenant);
        UUID scope = ScanSeeds.scope(DB.admin(), tenant, context);
        return ScanSeeds.scan(DB.admin(), tenant, context, scope, published);
    }

    /** The status-dependent column values of a consistent explanation row, as SQL literals. */
    static String statusColumns(String status) {
        switch (status) {
            case "IN_PROGRESS":
                return "'IN_PROGRESS', null, null, null";
            case "SUCCEEDED":
                return "'SUCCEEDED', null, cast('" + BODY + "' as jsonb), now()";
            case "REJECTED":
                return "'REJECTED', 'SCHEMA', null, now()";
            case "FAILED":
                return "'FAILED', 'MODEL_ERROR', null, now()";
            default:
                throw new IllegalArgumentException(status);
        }
    }

    static UUID explanation(JdbcClient jdbc, TenantId tenant, UUID scan, String resultHash, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into comply.scan_explanation (tenant_id, explanation_id, scan_id, result_hash, evidence_hash,
                    prompt_version, model_id, status, finding_code, body, finished_at, created_at)
                select :t, :id, :s, :rh, :eh, 'explanation.v1', 'model-x', """ + statusColumns(status) + ", now()")
                .param("t", tenant.value()).param("id", id).param("s", scan).param("rh", resultHash)
                .param("eh", resultHash).update();
        return id;
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_liveKeyIsUniqueForInProgressAndSucceeded() {
        TenantId tenant = tenant();
        UUID scan = scanOf(tenant);
        String key = ScanSeeds.randomHash();

        explanation(DB.admin(), tenant, scan, key, "IN_PROGRESS");
        assertSqlState(() -> explanation(DB.admin(), tenant, scan, key, "IN_PROGRESS"), "23505");
        assertSqlState(() -> explanation(DB.admin(), tenant, scan, key, "SUCCEEDED"), "23505");
        explanation(DB.admin(), tenant, scan, key, "REJECTED");
        explanation(DB.admin(), tenant, scan, key, "FAILED");

        String other = ScanSeeds.randomHash();
        explanation(DB.admin(), tenant, scan, other, "REJECTED");
        explanation(DB.admin(), tenant, scan, other, "IN_PROGRESS");
        assertThat(DB.admin().sql("select count(*) from comply.scan_explanation where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single()).isEqualTo(5);
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_statusTransitionsAreForwardOnly() {
        TenantId tenant = tenant();
        UUID scan = scanOf(tenant);
        UUID inProgress = explanation(DB.admin(), tenant, scan, ScanSeeds.randomHash(), "IN_PROGRESS");

        for (String keyUpdate : List.of("model_id = 'other'", "prompt_version = 'explanation.v2'",
                "result_hash = '" + ScanSeeds.randomHash() + "'", "evidence_hash = '" + ScanSeeds.randomHash() + "'",
                "created_at = created_at + interval '1 second'")) {
            assertSqlState(() -> DB.admin().sql("update comply.scan_explanation set " + keyUpdate
                    + " where explanation_id = :e").param("e", inProgress).update(), "23514");
        }
        int moved = DB.admin().sql("""
                update comply.scan_explanation set status = 'SUCCEEDED', body = cast(:b as jsonb), finished_at = now()
                where explanation_id = :e""").param("b", BODY).param("e", inProgress).update();
        assertThat(moved).isEqualTo(1);
        assertSqlState(() -> DB.admin().sql("""
                update comply.scan_explanation set status = 'FAILED', finding_code = 'MODEL_ERROR', body = null
                where explanation_id = :e""").param("e", inProgress).update(), "23514");
        assertThat(DB.admin().sql("select status from comply.scan_explanation where explanation_id = :e")
                .param("e", inProgress).query(String.class).single()).isEqualTo("SUCCEEDED");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_bodyPresentIffSucceeded() {
        TenantId tenant = tenant();
        UUID scan = scanOf(tenant);
        String insert = """
                insert into comply.scan_explanation (tenant_id, explanation_id, scan_id, result_hash, evidence_hash,
                    prompt_version, model_id, status, finding_code, body, finished_at, created_at)
                values (:t, gen_random_uuid(), :s, :h, :h, 'explanation.v1', 'model-x', %s, now())""";

        for (String values : List.of("'SUCCEEDED', null, null, now()",
                "'IN_PROGRESS', null, cast('" + BODY + "' as jsonb), null",
                "'REJECTED', 'SCHEMA', cast('" + BODY + "' as jsonb), now()",
                "'FAILED', null, null, now()",
                "'SUCCEEDED', 'SCHEMA', cast('" + BODY + "' as jsonb), now()",
                "'IN_PROGRESS', null, null, now()",
                "'SUCCEEDED', null, cast('" + BODY + "' as jsonb), null")) {
            assertSqlState(() -> DB.admin().sql(String.format(insert, values)).param("t", tenant.value())
                    .param("s", scan).param("h", ScanSeeds.randomHash()).update(), "23514");
        }
        explanation(DB.admin(), tenant, scan, ScanSeeds.randomHash(), "SUCCEEDED");
    }

    @Test
    @Tag("DATA-28")
    void DATA28_tombstonesAreAppendOnly() {
        TenantId tenant = tenant();
        UUID tombstone = UUID.randomUUID();
        int inserted = inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                insert into comply.disposition_tombstone (tenant_id, tombstone_id, data_class, record_ref, policy_id,
                    reason, disposed_at, actor_ref)
                values (:t, :id, 'scan', gen_random_uuid(), 'POL-TENANT-RESULT', 'RETENTION', now(), 'disposer-it')""")
                .param("t", tenant.value()).param("id", tombstone).update());
        assertThat(inserted).isEqualTo(1);

        String update = "update comply.disposition_tombstone set reason = 'TENANT_DELETION'";
        String delete = "delete from comply.disposition_tombstone";
        for (String sql : List.of(update, delete)) {
            assertSqlState(() -> DB.admin().sql(sql).update(), "42501");
            assertSqlState(() -> inTenant(owner, tenant, jdbc -> jdbc.sql(sql).update()), "42501");
            assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc.sql(sql).update()), "42501");
            assertSqlState(() -> inTenant(api, tenant, jdbc -> jdbc.sql(sql).update()), "42501");
        }
        assertSqlState(() -> DB.admin().sql("truncate comply.disposition_tombstone").update(), "42501");
        assertThat(DB.admin().sql("select reason from comply.disposition_tombstone where tombstone_id = :id")
                .param("id", tombstone).query(String.class).single()).isEqualTo("RETENTION");
    }

    @Test
    @Tag("INV-14")
    void INV14_holdReleaseIsOnceAndHoldsAreNeverDeleted() {
        TenantId tenant = tenant();
        UUID hold = UUID.randomUUID();
        inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                insert into comply.legal_hold (tenant_id, hold_id, reason_code, placed_at, placed_by)
                values (:t, :h, 'LITIGATION', now(), 'operator-it')""")
                .param("t", tenant.value()).param("h", hold).update());
        String release = "update comply.legal_hold set released_at = now(), released_by = 'operator-it' "
                + "where hold_id = :h";

        int released = inTenant(disposer, tenant, jdbc -> jdbc.sql(release).param("h", hold).update());
        assertThat(released).isEqualTo(1);
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc.sql(release).param("h", hold).update()),
                "23514");
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc
                .sql("update comply.legal_hold set reason_code = 'OTHER' where hold_id = :h")
                .param("h", hold).update()), "23514");

        String delete = "delete from comply.legal_hold";
        assertSqlState(() -> DB.admin().sql(delete).update(), "42501");
        assertSqlState(() -> inTenant(owner, tenant, jdbc -> jdbc.sql(delete).update()), "42501");
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc.sql(delete).update()), "42501");
        assertSqlState(() -> inTenant(api, tenant, jdbc -> jdbc.sql(delete).update()), "42501");
        assertThat(DB.admin().sql("select count(*) from comply.legal_hold where hold_id = :h and released_at is not null")
                .param("h", hold).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    @Tag("DATA-26")
    void DATA26_deletionStateMovesForwardOnly() {
        TenantId tenant = tenant();
        inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                insert into comply.tenant_deletion (tenant_id, state, requested_at, requested_by, report)
                values (:t, 'REQUESTED', now(), 'operator-it', '{}'::jsonb)""").param("t", tenant.value()).update());

        int purged = inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                update comply.tenant_deletion set state = 'PURGED', purged_at = now()""").update());
        assertThat(purged).isEqualTo(1);
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                update comply.tenant_deletion set state = 'REQUESTED', purged_at = null""").update()), "23514");
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                update comply.tenant_deletion set state = 'COMPLETE'""").update()), "23514");
        int complete = inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                update comply.tenant_deletion set state = 'COMPLETE', completed_at = now(),
                    backups_expire_at = now() + interval '1 day'""").update());
        assertThat(complete).isEqualTo(1);
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc.sql("""
                update comply.tenant_deletion set state = 'PURGED', completed_at = null""").update()), "23514");
        assertSqlState(() -> DB.admin().sql("delete from comply.tenant_deletion").update(), "42501");
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_tenantStatusOnlyMovesToDeletionRequested() {
        TenantId active = tenant();
        TenantId suspended = new TenantId(UUID.randomUUID());
        DB.seedTenant(suspended, "SUSPENDED");
        String toRequested = "update comply.tenant set status = 'DELETION_REQUESTED' where tenant_id = :t";

        int fromActive = inTenant(disposer, active, jdbc -> jdbc.sql(toRequested).param("t", active.value())
                .update());
        int fromSuspended = inTenant(disposer, suspended, jdbc -> jdbc.sql(toRequested)
                .param("t", suspended.value()).update());
        assertThat(fromActive).isEqualTo(1);
        assertThat(fromSuspended).isEqualTo(1);
        assertSqlState(() -> inTenant(disposer, active, jdbc -> jdbc
                .sql("update comply.tenant set status = 'ACTIVE' where tenant_id = :t")
                .param("t", active.value()).update()), "23514");
        assertSqlState(() -> inTenant(disposer, active, jdbc -> jdbc
                .sql("update comply.tenant set tenant_id = gen_random_uuid() where tenant_id = :t")
                .param("t", active.value()).update()), "42501");

        TenantId another = tenant();
        assertSqlState(() -> inTenant(disposer, another, jdbc -> jdbc
                .sql("update comply.tenant set status = 'SUSPENDED' where tenant_id = :t")
                .param("t", another.value()).update()), "23514");
        assertThat(DB.admin().sql("select status from comply.tenant where tenant_id = :t")
                .param("t", active.value()).query(String.class).single()).isEqualTo("DELETION_REQUESTED");
    }

    @Test
    @Tag("DATA-14")
    void DATA14_supersedesMustNameAnExistingVersionAtInsert() {
        TenantId tenant = tenant();
        TenantId other = tenant();
        UUID context = ScanSeeds.context(DB.admin(), tenant);
        UUID scope = ScanSeeds.scope(DB.admin(), tenant, context);
        String insertContext = "insert into comply.operating_context_version (tenant_id, context_version_id, "
                + "supersedes, content_hash, created_at) values (:t, gen_random_uuid(), :sup, :h, now())";
        String insertScope = "insert into comply.assessment_scope_version (tenant_id, scope_version_id, "
                + "context_version_id, supersedes, content_hash, created_at) "
                + "values (:t, gen_random_uuid(), :c, :sup, :h, now())";

        assertSqlState(() -> DB.admin().sql(insertContext).param("t", tenant.value())
                .param("sup", UUID.randomUUID()).param("h", ScanSeeds.randomHash()).update(), "23503");
        assertSqlState(() -> DB.admin().sql(insertScope).param("t", tenant.value()).param("c", context)
                .param("sup", UUID.randomUUID()).param("h", ScanSeeds.randomHash()).update(), "23503");
        // Another tenant's version does not count.
        UUID othersContext = ScanSeeds.context(DB.admin(), other);
        assertSqlState(() -> DB.admin().sql(insertContext).param("t", tenant.value()).param("sup", othersContext)
                .param("h", ScanSeeds.randomHash()).update(), "23503");
        assertThat(DB.admin().sql(insertContext).param("t", tenant.value()).param("sup", context)
                .param("h", ScanSeeds.randomHash()).update()).isEqualTo(1);
        assertThat(DB.admin().sql(insertScope).param("t", tenant.value()).param("c", context).param("sup", scope)
                .param("h", ScanSeeds.randomHash()).update()).isEqualTo(1);
        assertThat(DB.admin().sql("""
                select count(*) from pg_constraint where conname in (
                    'operating_context_version_tenant_id_supersedes_fkey',
                    'assessment_scope_version_tenant_id_supersedes_fkey')""").query(Long.class).single()).isZero();
    }

    static int activeCount() {
        return DB.admin().sql("select active_count from comply.scan_admission").query(Integer.class).single();
    }

    @Test
    @Tag("DATA-15")
    void DATA15_admissionSlotIsReleasedWhenAnActiveScanIsDeleted() {
        TenantId tenant = tenant();
        int before = activeCount();

        UUID active = scanOf(tenant);
        assertThat(activeCount()).isEqualTo(before + 1);
        int deletedActive = inTenant(disposer, tenant, jdbc -> jdbc
                .sql("delete from comply.scan where scan_id = :s").param("s", active).update());
        assertThat(deletedActive).isEqualTo(1);
        assertThat(activeCount()).isEqualTo(before);

        UUID completed = scanOf(tenant);
        ScanSeeds.completedResult(DB.admin(), tenant, completed, 1);
        int afterCompletion = activeCount();
        assertThat(afterCompletion).isEqualTo(before);
        inTenant(disposer, tenant, jdbc -> {
            jdbc.sql("delete from comply.applicability_result where scan_id = :s").param("s", completed).update();
            jdbc.sql("delete from comply.scan_result where scan_id = :s").param("s", completed).update();
            return jdbc.sql("delete from comply.scan where scan_id = :s").param("s", completed).update();
        });
        assertThat(activeCount()).isEqualTo(afterCompletion);
        assertThat(DB.admin().sql("select count(*) from comply.scan where scan_id = :s").param("s", completed)
                .query(Long.class).single()).isZero();
    }

    @Test
    @Tag("DATA-15")
    @Tag("INV-14")
    void DATA15_INV14_publicHasNoExecuteOnTheLifecycleTriggerFunctions() {
        List<String> functions = List.of("guard_explanation_update", "guard_usage_growth", "guard_hold_release",
                "guard_deletion_state", "check_supersedes_exists", "reject_mutation_unless_disposer_delete",
                "reject_record_change_unless_disposer_delete", "track_scan_admission", "guard_tenant_status");
        List<String> executable = DB.admin().sql("""
                select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                where n.nspname = 'comply' and p.proname = any (string_to_array(:names, ','))
                  and has_function_privilege('public', p.oid, 'EXECUTE') order by p.proname""")
                .param("names", String.join(",", functions)).query(String.class).list();
        assertThat(executable).as("trigger functions PUBLIC may execute").isEmpty();
        assertThat(DB.admin().sql("""
                select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                where n.nspname = 'comply' and p.proname = any (string_to_array(:names, ','))""")
                .param("names", String.join(",", functions)).query(Long.class).single())
                .as("all named functions exist").isEqualTo((long) functions.size());
    }
}
