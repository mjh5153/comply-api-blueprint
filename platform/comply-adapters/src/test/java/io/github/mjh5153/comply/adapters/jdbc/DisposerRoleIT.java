package io.github.mjh5153.comply.adapters.jdbc;

import static io.github.mjh5153.comply.adapters.jdbc.SchemaIT.inContext;
import static io.github.mjh5153.comply.adapters.jdbc.SchemaIT.inTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** DEC-DISPOSER-ROLE: the disposer reaches exactly the named tables, deletes immutable rows and nothing else. */
@Implements({"DEC-DISPOSER-ROLE"})
class DisposerRoleIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String INSERT_AUDIT = """
            insert into comply.tenant_audit_event
              (tenant_id, audit_id, actor_ref, action, target_type, target_ref, outcome, occurred_at)
            values (:t, :a, 'disposer-it', 'legal_hold.placed', 'legal_hold', 'hold-ref', 'SUCCEEDED', now())""";

    final Login disposer = DB.loginAs("data_disposer");
    final Login api = DB.loginAs("api_rw");

    static TenantId tenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static void assertSqlState(Supplier<?> action, String sqlState) {
        assertThatThrownBy(action::get).rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo(sqlState));
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_disposerReachIsExactlyTheNamedTables() {
        Set<String> actual = new TreeSet<>(DB.admin().sql("""
                select table_name || ': ' || privilege_type from information_schema.role_table_grants
                where grantee = 'data_disposer' and table_schema = 'comply'""").query(String.class).list());
        Set<String> expected = new TreeSet<>();
        expected.add("tenant: SELECT");
        for (String table : List.of("scan", "scan_result", "applicability_result", "scan_idempotency_key",
                "outbox_event", "scan_explanation", "tenant_model_usage", "operating_context_version",
                "fact_assertion", "assessment_scope_version", "scope_regulation", "scope_item", "inference_run",
                "agent_tool_invocation")) {
            expected.add(table + ": SELECT");
            expected.add(table + ": DELETE");
        }
        expected.add("agent_run: SELECT");
        for (String table : List.of("legal_hold", "tenant_deletion")) {
            expected.add(table + ": SELECT");
            expected.add(table + ": INSERT");
            expected.add(table + ": UPDATE");
        }
        expected.add("disposition_tombstone: SELECT");
        expected.add("disposition_tombstone: INSERT");
        expected.add("tenant_audit_event: INSERT");

        List<String> tenantColumnUpdates = DB.admin().sql("""
                select column_name from information_schema.column_privileges
                where grantee = 'data_disposer' and table_schema = 'comply' and table_name = 'tenant'
                  and privilege_type = 'UPDATE'""").query(String.class).list();

        assertThat(actual).isEqualTo(expected);
        assertThat(tenantColumnUpdates).containsExactly("status");

        // Added in Task 7: the deletion report counts audit events, so the disposer may read this one column only.
        List<String> auditColumnReads = DB.admin().sql("""
                select column_name from information_schema.column_privileges
                where grantee = 'data_disposer' and table_schema = 'comply' and table_name = 'tenant_audit_event'
                  and privilege_type = 'SELECT'""").query(String.class).list();
        assertThat(auditColumnReads).containsExactly("tenant_id");
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_disposerCannotTouchAuditTables() {
        TenantId tenant = tenant();
        UUID audit = UUID.randomUUID();

        int inserted = inTenant(disposer, tenant, jdbc -> jdbc.sql(INSERT_AUDIT)
                .param("t", tenant.value()).param("a", audit).update());

        assertThat(inserted).isEqualTo(1);
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc
                .sql("delete from comply.tenant_audit_event").update()), "42501");
        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc
                .sql("update comply.tenant_audit_event set outcome = 'FAILED'").update()), "42501");
        assertThat(DB.admin().sql("select outcome from comply.tenant_audit_event where audit_id = :a")
                .param("a", audit).query(String.class).single()).isEqualTo("SUCCEEDED");
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_disposerDeletesImmutableRowsOthersCannot() {
        TenantId tenant = tenant();
        Login owner = DB.migrator();

        // An operating context version: api_rw writes it, only the disposer may delete it.
        UUID context = inTenant(api, tenant, jdbc -> ScanSeeds.context(jdbc, tenant));
        assertSqlState(() -> inTenant(api, tenant, jdbc -> jdbc
                .sql("delete from comply.operating_context_version where context_version_id = :c")
                .param("c", context).update()), "42501");
        // The owner holds the DELETE privilege itself, so the trigger is what refuses it.
        assertThatThrownBy(() -> inTenant(owner, tenant, jdbc -> jdbc
                .sql("delete from comply.operating_context_version where context_version_id = :c")
                .param("c", context).update()))
                .rootCause().isInstanceOf(SQLException.class)
                .hasMessageContaining("comply: DELETE on comply.operating_context_version rejected: "
                        + "the record is immutable")
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
        int deletedContext = inTenant(disposer, tenant, jdbc -> jdbc
                .sql("delete from comply.operating_context_version where context_version_id = :c")
                .param("c", context).update());
        assertThat(deletedContext).isEqualTo(1);

        // An inference run: written by the agent run through api_rw, deleted only by the disposer.
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        UUID inference = DB.admin().sql("select inference_id from comply.inference_run where agent_run_id = :r")
                .param("r", staged.runId()).query(UUID.class).single();
        assertSqlState(() -> inTenant(api, tenant, jdbc -> jdbc
                .sql("delete from comply.inference_run where inference_id = :i").param("i", inference).update()),
                "42501");
        assertThatThrownBy(() -> inTenant(owner, tenant, jdbc -> jdbc
                .sql("delete from comply.inference_run where inference_id = :i").param("i", inference).update()))
                .rootCause().isInstanceOf(SQLException.class).hasMessageContaining("append-only")
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
        int deletedInference = inTenant(disposer, tenant, jdbc -> jdbc
                .sql("delete from comply.inference_run where inference_id = :i").param("i", inference).update());
        assertThat(deletedInference).isEqualTo(1);
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_disposerUpdateOfImmutableRowsStillRejected() {
        TenantId tenant = tenant();
        UUID context = inTenant(api, tenant, jdbc -> ScanSeeds.context(jdbc, tenant));

        assertSqlState(() -> inTenant(disposer, tenant, jdbc -> jdbc
                .sql("update comply.operating_context_version set created_at = created_at "
                        + "where context_version_id = :c").param("c", context).update()), "42501");
        assertThat(DB.admin().sql("select count(*) from comply.operating_context_version "
                + "where context_version_id = :c").param("c", context).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_disposerSeesEveryTenantRowButOtherTablesOnlyInTenant() {
        TenantId a = tenant();
        TenantId b = tenant();
        Published published = ScanSeeds.publishedRuleset(DB, List.of("{\"always\":true}"), List.of("nist:ac-1"));
        for (TenantId t : List.of(a, b)) {
            UUID context = ScanSeeds.context(DB.admin(), t);
            UUID scope = ScanSeeds.scope(DB.admin(), t, context);
            ScanSeeds.scan(DB.admin(), t, context, scope, published);
        }
        long allTenants = DB.admin().sql("select count(*) from comply.tenant").query(Long.class).single();
        long scansOfA = DB.admin().sql("select count(*) from comply.scan where tenant_id = :t")
                .param("t", a.value()).query(Long.class).single();

        long tenantsUnbound = inContext(disposer, "", jdbc -> jdbc.sql("select count(*) from comply.tenant")
                .query(Long.class).single());
        long scansUnbound = inContext(disposer, "", jdbc -> jdbc.sql("select count(*) from comply.scan")
                .query(Long.class).single());
        long scansBoundToA = inTenant(disposer, a, jdbc -> jdbc.sql("select count(*) from comply.scan")
                .query(Long.class).single());

        assertThat(tenantsUnbound).isEqualTo(allTenants).isGreaterThanOrEqualTo(2);
        assertThat(scansUnbound).isZero();
        assertThat(scansOfA).isEqualTo(1);
        assertThat(scansBoundToA).isEqualTo(scansOfA);
    }
}
