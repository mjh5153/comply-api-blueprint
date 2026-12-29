package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Implements({"DATA-06", "DEC-REGISTRY"})
class SchemaIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    // idp_tenant (P5b, D1): the pre-sign-in tenant mapping; no tenant data and no RLS by design.
    static final Set<String> SHARED_TABLES = Set.of("catalog_audit_event", "flyway_schema_history", "source_check",
            "normalization_run", "normalized_unit", "catalog_draft", "review_decision", "catalog_version",
            "catalog_version_member", "ruleset_version", "catalog_version_status", "current_published",
            "agent_run", "inference_run", "agent_tool_invocation", "rule_proposal", "fact_definition", "catalog_rule",
            "scan_admission", "evidence_bundle", "idp_tenant", "rule_carry_decision",
            "catalog_diff", "catalog_diff_unit", "catalog_diff_rule", "catalog_diff_candidate", "catalog_diff_run");
    static final List<String> GROUP_ROLES =
            List.of("api_rw", "worker_rw", "ingestion_rw", "publisher", "migrator", "outbox_relay",
                    "data_disposer");
    // Canonical pg_policies deparse; the schema is not on the search_path, so it is schema-qualified.
    static final String CANONICAL_TENANT_PREDICATE = "(tenant_id = comply.current_tenant_id())";
    static final String INSERT_OUTBOX = """
            insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
            values (:t, :e, 'scan.requested', 1, '{}'::jsonb, now())""";

    record KeyConstraint(String table, String name, String type, List<String> columns, String referenced) {
    }

    static <T> T inContext(Login login, String tenantSetting, Function<JdbcClient, T> work) {
        DataSource ds = login.dataSource();
        JdbcClient jdbc = JdbcClient.create(ds);
        return new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :t, true)").param("t", tenantSetting)
                    .query(String.class).single();
            return work.apply(jdbc);
        });
    }

    // Uses tenant.value().toString(), never tenant.toString(): TenantId.toString() may be redacted later.
    static <T> T inTenant(Login login, TenantId tenant, Function<JdbcClient, T> work) {
        return inContext(login, tenant.value().toString(), work);
    }

    static List<String> tables() {
        return DB.admin().sql("""
                select table_name from information_schema.tables
                where table_schema = 'comply' and table_type = 'BASE TABLE' order by 1""")
                .query(String.class).list();
    }

    static List<String> tenantTables() {
        return DB.admin().sql("""
                select table_name from information_schema.columns
                where table_schema = 'comply' and column_name = 'tenant_id' order by 1""")
                .query(String.class).list();
    }

    @Test
    @Tag("ARCH-22")
    @Tag("TF-10")
    @Tag("TEST-04")
    void ARCH22_TF10_TEST04_flywayMigratesAFreshPostgresContainerAndNoOrmIsPresent() {
        List<String> versions = DB.admin()
                .sql("select version from comply.flyway_schema_history where success and version is not null order by installed_rank")
                .query(String.class).list();

        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16");
        assertThatThrownBy(() -> Class.forName("org.hibernate.Session")).isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName("jakarta.persistence.EntityManager"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    @Tag("SEC-02")
    @Tag("INV-05")
    void SEC02_INV05_everyTableIsTenantScopedOrDeclaredSharedAndTenantKeysIncludeTenantId() {
        List<String> tenantTables = tenantTables();
        assertThat(tables()).allSatisfy(t -> assertThat(tenantTables.contains(t) || SHARED_TABLES.contains(t))
                .as("table %s must have tenant_id or be declared shared", t).isTrue());

        List<KeyConstraint> keys = DB.admin().sql("""
                select rel.relname as tbl, con.conname as name, con.contype::text as type,
                       (select r.relname from pg_class r where r.oid = con.confrelid) as referenced,
                       array(select att.attname::text from unnest(con.conkey) k
                             join pg_attribute att on att.attrelid = con.conrelid and att.attnum = k) as cols
                from pg_constraint con
                join pg_class rel on rel.oid = con.conrelid
                join pg_namespace n on n.oid = rel.relnamespace
                where n.nspname = 'comply' and con.contype in ('p', 'u', 'f')""")
                .query((rs, i) -> new KeyConstraint(rs.getString("tbl"), rs.getString("name"), rs.getString("type"),
                        Arrays.asList((String[]) rs.getArray("cols").getArray()), rs.getString("referenced")))
                .list();

        // P4a (human ruling 2026-11-28, "exempt an exact list"): a tenant table may reference a shared catalog table
        // only through these pinned foreign keys, whose targets have no tenant_id. Any other such key fails here.
        List<KeyConstraint> tenantKeys = keys.stream().filter(k -> tenantTables.contains(k.table())).toList();
        List<KeyConstraint> toSharedTables = tenantKeys.stream()
                .filter(k -> k.type().equals("f") && !tenantTables.contains(k.referenced())).toList();
        assertThat(toSharedTables).extracting(KeyConstraint::table, KeyConstraint::columns, KeyConstraint::referenced)
                .containsExactlyInAnyOrder(
                        tuple("scan", List.of("catalog_version_id"), "catalog_version"),
                        tuple("scan", List.of("ruleset_version_id"), "ruleset_version"),
                        tuple("fact_assertion", List.of("fact_id", "fact_version"), "fact_definition"),
                        tuple("applicability_result", List.of("rule_id"), "catalog_rule"));
        // Every other key of a tenant table, including a reference to another tenant table, carries tenant_id.
        assertThat(tenantKeys).filteredOn(k -> !toSharedTables.contains(k))
                .isNotEmpty()
                .allSatisfy(k -> assertThat(k.columns()).as(k.name()).contains("tenant_id"));
    }

    record PolicyRow(String table, String name, String permissive, String cmd, String qual, String withCheck,
                     String roles) {
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    @Tag("INV-05")
    void ARCH23_SEC03_INV05_everyTenantTableEnablesForcesAndExactlyOnePermissiveTenantPolicy() {
        List<String> tenantTables = tenantTables();
        List<String> rlsForced = DB.admin().sql("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'comply' and c.relkind = 'r' and c.relrowsecurity and c.relforcerowsecurity""")
                .query(String.class).list();
        // Pin the search_path in the same transaction so the deparsed text is schema-qualified and exact.
        DataSource adminDs = DB.superuser().dataSource();
        JdbcClient adminJdbc = JdbcClient.create(adminDs);
        List<PolicyRow> policies = new TransactionTemplate(new DataSourceTransactionManager(adminDs)).execute(status -> {
            adminJdbc.sql("select set_config('search_path', 'pg_catalog', true)").query(String.class).single();
            return adminJdbc.sql("""
                    select tablename, policyname, permissive, cmd, qual, with_check, roles::text
                    from pg_policies where schemaname = 'comply'""")
                    .query((rs, i) -> new PolicyRow(rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)))
                    .list();
        });

        assertThat(tenantTables).isNotEmpty();
        assertThat(rlsForced).containsAll(tenantTables);
        for (String table : tenantTables) {
            // P4a decision 7: exactly one policy applies to PUBLIC (every role); the relay policies below are
            // role-specific and are pinned separately.
            List<PolicyRow> forTable = policies.stream()
                    .filter(p -> p.table().equals(table) && p.roles().equals("{public}")).toList();
            assertThat(forTable).as("policies on %s", table).hasSize(1);
            PolicyRow policy = forTable.get(0);
            assertThat(policy.name()).as("%s name", table).isEqualTo("tenant_isolation");
            assertThat(policy.permissive()).as("%s permissive", table).isEqualTo("PERMISSIVE");
            assertThat(policy.cmd()).as("%s cmd", table).isEqualTo("ALL");
            assertThat(policy.qual()).as("%s using", table).isEqualTo(CANONICAL_TENANT_PREDICATE);
            assertThat(policy.withCheck()).as("%s with check", table).isEqualTo(CANONICAL_TENANT_PREDICATE);
        }
        // The only policies for a named role are the two outbox relay policies (DEC-RELAY-ROLE) and the disposer's
        // read of the tenant table (DEC-DISPOSER-ROLE).
        List<PolicyRow> roleSpecific = policies.stream().filter(p -> !p.roles().equals("{public}")).toList();
        assertThat(roleSpecific).extracting(PolicyRow::table, PolicyRow::name, PolicyRow::permissive, PolicyRow::cmd,
                        PolicyRow::roles, PolicyRow::qual, PolicyRow::withCheck)
                .containsExactlyInAnyOrder(
                        tuple("outbox_event", "relay_read", "PERMISSIVE", "SELECT", "{outbox_relay}", "true", null),
                        tuple("outbox_event", "relay_publish", "PERMISSIVE", "UPDATE", "{outbox_relay}", "true",
                                "true"),
                        tuple("tenant", "disposer_read", "PERMISSIVE", "SELECT", "{data_disposer}", "true", null));
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    void ARCH23_SEC03_runtimeRolesAreUnprivilegedNoLoginGroupsAndOwnNoTables() {
        List<String> privilegedRoles = DB.admin().sql("""
                select rolname from pg_roles
                where rolname in ('api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator', 'outbox_relay', 'data_disposer')
                  and (rolcanlogin or rolcreaterole or rolcreatedb or rolsuper or rolbypassrls)""")
                .query(String.class).list();
        List<String> ownedByRuntimeRole = DB.admin().sql("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                join pg_roles r on r.oid = c.relowner
                where n.nspname = 'comply' and c.relkind = 'r'
                  and r.rolname in ('api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'outbox_relay', 'data_disposer')""")
                .query(String.class).list();
        long existingGroupRoles = DB.admin().sql("""
                select count(*) from pg_roles
                where rolname in ('api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator', 'outbox_relay', 'data_disposer')""")
                .query(Long.class).single();

        assertThat(existingGroupRoles).isEqualTo(GROUP_ROLES.size());
        assertThat(privilegedRoles).isEmpty();
        assertThat(ownedByRuntimeRole).isEmpty();
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    void ARCH23_SEC03_tablesAreOwnedByANonSuperuserNonBypassRoleThatForcedRlsStillFilters() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        DB.seedTenantAudit(tenant);
        List<String> ownerAttributes = DB.admin().sql("""
                select distinct r.rolname || ' super=' || r.rolsuper || ' bypass=' || r.rolbypassrls
                from pg_class c join pg_namespace n on n.oid = c.relnamespace
                join pg_roles r on r.oid = c.relowner
                where n.nspname = 'comply' and c.relkind = 'r'""").query(String.class).list();
        Login owner = DB.migrator();

        long ownerWithoutContext = JdbcClient.create(owner.dataSource())
                .sql("select count(*) from comply.tenant_audit_event").query(Long.class).single();
        long ownerWithContext = inTenant(owner, tenant, jdbc -> jdbc
                .sql("select count(*) from comply.tenant_audit_event").query(Long.class).single());

        assertThat(ownerAttributes).containsExactly(owner.username() + " super=false bypass=false");
        assertThat(ownerWithContext).isEqualTo(1);
        assertThat(ownerWithoutContext).isZero();
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    void ARCH23_SEC03_functionsCreatedLaterByTheMigratorAreNotExecutableByPublic() {
        JdbcClient owner = JdbcClient.create(DB.migrator().dataSource());
        String fn = "comply.throwaway_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        owner.sql("create function " + fn + "() returns int language sql as 'select 1'").update();
        try {
            boolean publicCanExecute = owner.sql("select has_function_privilege('public', '" + fn + "()', 'EXECUTE')")
                    .query(Boolean.class).single();
            boolean existingFunctionPublic = owner
                    .sql("select has_function_privilege('public', 'comply.current_tenant_id()', 'EXECUTE')")
                    .query(Boolean.class).single();

            assertThat(publicCanExecute).isFalse();
            assertThat(existingFunctionPublic).isFalse();
        } finally {
            owner.sql("drop function " + fn + "()").update();
        }
    }

    @Test
    @Tag("SEC-04")
    @Tag("TEST-04")
    void SEC04_TEST04_withoutTenantContextTheApplicationRoleSeesNothingAndCannotWrite() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        DB.seedTenantAudit(tenant);
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());

        assertThat(api.sql("select count(*) from comply.tenant_audit_event where tenant_id = :t")
                .param("t", tenant.value()).query(Long.class).single()).isZero();
        assertThatThrownBy(() -> api.sql(INSERT_OUTBOX).param("t", tenant.value()).param("e", UUID.randomUUID())
                .update()).isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("row-level security");
    }

    @Test
    @Tag("SEC-04")
    @Tag("TEST-04")
    void SEC04_TEST04_emptyOrMalformedTenantContextFailsClosedNeverShowingAllRows() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        DB.seedTenantAudit(tenant);
        Login api = DB.loginAs("api_rw");

        // Positive control: the same query does see the row when the context is correct.
        long withContext = inTenant(api, tenant, jdbc -> jdbc
                .sql("select count(*) from comply.tenant_audit_event").query(Long.class).single());
        long withEmpty = inContext(api, "", jdbc -> jdbc
                .sql("select count(*) from comply.tenant_audit_event").query(Long.class).single());
        boolean emptyFunctionIsNull = inContext(api, "", jdbc -> jdbc
                .sql("select comply.current_tenant_id() is null").query(Boolean.class).single());

        assertThat(withContext).isEqualTo(1);
        assertThat(withEmpty).isZero();
        assertThat(emptyFunctionIsNull).isTrue();
        assertThatThrownBy(() -> inContext(api, "", jdbc -> jdbc.sql(INSERT_OUTBOX)
                .param("t", tenant.value()).param("e", UUID.randomUUID()).update()))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("row-level security");
        assertThatThrownBy(() -> inContext(api, "not-a-uuid", jdbc -> jdbc
                .sql("select count(*) from comply.tenant_audit_event").query(Long.class).single()))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("invalid input syntax for type uuid");
    }

    @Test
    @Tag("SEC-03")
    @Tag("TEST-04")
    void SEC03_TEST04_databaseRlsRejectsCrossTenantReadAndWrite() {
        TenantId a = new TenantId(UUID.randomUUID());
        TenantId b = new TenantId(UUID.randomUUID());
        DB.seedTenant(a, "ACTIVE");
        DB.seedTenant(b, "ACTIVE");
        DB.seedTenantAudit(a);
        DB.seedTenantAudit(b);
        Login api = DB.loginAs("api_rw");

        long visibleB = inTenant(api, a, jdbc -> jdbc
                .sql("select count(*) from comply.tenant_audit_event where tenant_id = :b")
                .param("b", b.value()).query(Long.class).single());
        List<UUID> visibleTenants = inTenant(api, a, jdbc -> jdbc
                .sql("select distinct tenant_id from comply.tenant_audit_event").query(UUID.class).list());

        assertThat(visibleB).isZero();
        assertThat(visibleTenants).containsExactly(a.value());
        assertThatThrownBy(() -> inTenant(api, a, jdbc -> jdbc.sql(INSERT_OUTBOX)
                .param("t", b.value()).param("e", UUID.randomUUID()).update()))
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("row-level security");
    }

    @Test
    @Tag("SEC-03")
    @Tag("TEST-04")
    void SEC03_TEST04_otherTenantsTenantAndOutboxRowsAreInvisibleAndForeignOutboxUpdatesMatchNothing() {
        TenantId a = new TenantId(UUID.randomUUID());
        TenantId b = new TenantId(UUID.randomUUID());
        DB.seedTenant(a, "ACTIVE");
        DB.seedTenant(b, "ACTIVE");
        UUID eventA = UUID.randomUUID();
        UUID eventB = UUID.randomUUID();
        DB.admin().sql(INSERT_OUTBOX).param("t", a.value()).param("e", eventA).update();
        DB.admin().sql(INSERT_OUTBOX).param("t", b.value()).param("e", eventB).update();
        Login worker = DB.loginAs("worker_rw");

        List<UUID> visibleTenantRows = inTenant(worker, a, jdbc -> jdbc
                .sql("select tenant_id from comply.tenant").query(UUID.class).list());
        List<UUID> visibleOutbox = inTenant(worker, a, jdbc -> jdbc
                .sql("select event_id from comply.outbox_event").query(UUID.class).list());
        int foreignUpdate = inTenant(worker, a, jdbc -> jdbc
                .sql("update comply.outbox_event set published_at = now() where event_id = :e")
                .param("e", eventB).update());
        int ownUpdate = inTenant(worker, a, jdbc -> jdbc
                .sql("update comply.outbox_event set published_at = now() where event_id = :e")
                .param("e", eventA).update());
        long foreignPublished = DB.admin().sql("select count(*) from comply.outbox_event where event_id = :e and published_at is not null")
                .param("e", eventB).query(Long.class).single();

        assertThat(visibleTenantRows).containsExactly(a.value());
        assertThat(visibleOutbox).containsExactly(eventA);
        assertThat(ownUpdate).isEqualTo(1);
        assertThat(foreignUpdate).isZero();
        assertThat(foreignPublished).isZero();
    }

    @Test
    @Tag("OBS-25")
    void OBS25_auditTablesRejectPlainUpdateDeleteAndTruncateDmlEvenForTheSuperuser() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        UUID auditId = DB.seedTenantAudit(tenant);

        assertThatThrownBy(() -> DB.admin().sql("update comply.tenant_audit_event set outcome = 'FAILED' where audit_id = :a")
                .param("a", auditId).update()).rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> DB.admin().sql("delete from comply.tenant_audit_event where audit_id = :a")
                .param("a", auditId).update()).rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.tenant_audit_event").update())
                .rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.catalog_audit_event").update())
                .rootCause().hasMessageContaining("append-only");
    }

    @Test
    @Tag("OBS-25")
    void OBS25_applicationRolesCannotUpdateDeleteOrTruncateAuditRowsInTheirOwnTenant() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        UUID auditId = DB.seedTenantAudit(tenant);
        Login api = DB.loginAs("api_rw");
        Login worker = DB.loginAs("worker_rw");

        for (Login login : List.of(api, worker)) {
            assertThatThrownBy(() -> inTenant(login, tenant, jdbc -> jdbc
                    .sql("update comply.tenant_audit_event set outcome = 'FAILED' where audit_id = :a")
                    .param("a", auditId).update())).rootCause().hasMessageContaining("permission denied for table");
            assertThatThrownBy(() -> inTenant(login, tenant, jdbc -> jdbc
                    .sql("delete from comply.tenant_audit_event where audit_id = :a")
                    .param("a", auditId).update())).rootCause().hasMessageContaining("permission denied for table");
            assertThatThrownBy(() -> inTenant(login, tenant, jdbc -> jdbc
                    .sql("truncate comply.tenant_audit_event").update()))
                    .rootCause().hasMessageContaining("permission denied for table");
        }
        String outcome = DB.admin().sql("select outcome from comply.tenant_audit_event where audit_id = :a")
                .param("a", auditId).query(String.class).single();
        assertThat(outcome).isEqualTo("SUCCEEDED");
    }

    @Test
    @Tag("INV-06")
    @Tag("SEC-07")
    void INV06_SEC07_sharedCatalogAuditHasNoTenantColumnAndTenantRolesCannotWriteIt() {
        List<String> catalogColumns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'catalog_audit_event'""").query(String.class).list();
        String tenantIdNullable = DB.admin().sql("""
                select is_nullable from information_schema.columns
                where table_schema = 'comply' and table_name = 'tenant_audit_event' and column_name = 'tenant_id'""")
                .query(String.class).single();
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());

        assertThat(catalogColumns).doesNotContain("tenant_id");
        assertThat(tenantIdNullable).isEqualTo("NO");
        assertThatThrownBy(() -> api.sql("""
                insert into comply.catalog_audit_event
                  (audit_id, actor_ref, action, target_type, target_ref, outcome, occurred_at)
                values (gen_random_uuid(), 'x', 'catalog.publish', 'catalog', 'x', 'SUCCEEDED', now())""").update())
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied for table catalog_audit_event");
        JdbcClient worker = JdbcClient.create(DB.loginAs("worker_rw").dataSource());
        assertThatThrownBy(() -> worker.sql("""
                insert into comply.catalog_audit_event
                  (audit_id, actor_ref, action, target_type, target_ref, outcome, occurred_at)
                values (gen_random_uuid(), 'x', 'catalog.publish', 'catalog', 'x', 'SUCCEEDED', now())""").update())
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied for table catalog_audit_event");
    }

    @Test
    @Tag("DATA-06")
    @Tag("DEC-REGISTRY")
    void DATA06_DECREGISTRY_theDatabaseHoldsRunStateOnlyAndNoCopyOfTheSourceRegistry() {
        assertThat(tables()).filteredOn(name -> name.contains("source") || name.contains("registry"))
                .containsExactly("source_check");
        List<String> columns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'source_check'""").query(String.class).list();
        assertThat(columns).doesNotContain("host", "path_prefix", "allow", "enabled", "license", "owner",
                "max_requests_per_minute", "mime_types").doesNotContain("tenant_id");
    }

    @Test
    @Tag("DATA-36")
    void DATA36_contentHashDomainAcceptsOnlyCanonicalSha256() {
        String valid = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

        assertThat(DB.admin().sql("select cast(:v as comply.content_hash)").param("v", valid)
                .query(String.class).single()).isEqualTo(valid);
        assertThatThrownBy(() -> DB.admin().sql("select cast(:v as comply.content_hash)")
                .param("v", valid.toUpperCase()).query(String.class).single())
                .rootCause().hasMessageContaining("content_hash_format");
    }
}
