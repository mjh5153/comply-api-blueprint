package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

class SchemaIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final Set<String> SHARED_TABLES = Set.of("catalog_audit_event", "flyway_schema_history");
    static final List<String> GROUP_ROLES = List.of("api_rw", "worker_rw", "ingestion_rw", "publisher", "migrator");
    static final String INSERT_OUTBOX = """
            insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
            values (:t, :e, 'scan.requested', 1, '{}'::jsonb, now())""";

    record KeyConstraint(String table, String name, String type, List<String> columns) {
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

        assertThat(versions).containsExactly("1", "2", "3", "4");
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
                       array(select att.attname::text from unnest(con.conkey) k
                             join pg_attribute att on att.attrelid = con.conrelid and att.attnum = k) as cols
                from pg_constraint con
                join pg_class rel on rel.oid = con.conrelid
                join pg_namespace n on n.oid = rel.relnamespace
                where n.nspname = 'comply' and con.contype in ('p', 'u', 'f')""")
                .query((rs, i) -> new KeyConstraint(rs.getString("tbl"), rs.getString("name"), rs.getString("type"),
                        Arrays.asList((String[]) rs.getArray("cols").getArray())))
                .list();

        assertThat(keys).filteredOn(k -> tenantTables.contains(k.table()))
                .isNotEmpty()
                .allSatisfy(k -> assertThat(k.columns()).as(k.name()).contains("tenant_id"));
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    @Tag("INV-05")
    @Tag("FR-12")
    void ARCH23_SEC03_INV05_FR12_everyTenantTableEnablesAndForcesTenantRowLevelSecurity() {
        List<String> tenantTables = tenantTables();
        List<String> protectedTables = DB.admin().sql("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                where n.nspname = 'comply' and c.relkind = 'r' and c.relrowsecurity and c.relforcerowsecurity
                  and exists (select 1 from pg_policies p
                              where p.schemaname = 'comply' and p.tablename = c.relname
                                and p.qual like '%current_tenant_id()%'
                                and coalesce(p.with_check, p.qual) like '%current_tenant_id()%')""")
                .query(String.class).list();

        assertThat(protectedTables).containsExactlyInAnyOrderElementsOf(tenantTables);
    }

    @Test
    @Tag("ARCH-23")
    @Tag("SEC-03")
    void ARCH23_SEC03_applicationRolesNeitherOwnTablesNorBypassRowLevelSecurity() {
        List<String> privilegedRoles = DB.admin().sql("""
                select rolname from pg_roles
                where rolname in ('api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator')
                  and (rolsuper or rolbypassrls)""").query(String.class).list();
        List<String> ownedByGroupRole = DB.admin().sql("""
                select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
                join pg_roles r on r.oid = c.relowner
                where n.nspname = 'comply' and c.relkind = 'r'
                  and r.rolname in ('api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator')""")
                .query(String.class).list();
        long existingGroupRoles = DB.admin().sql("""
                select count(*) from pg_roles
                where rolname in ('api_rw', 'worker_rw', 'ingestion_rw', 'publisher', 'migrator')""")
                .query(Long.class).single();
        // A login member of an app role must not inherit superuser or BYPASSRLS either.
        String memberName = DB.loginAs("api_rw").username();
        boolean memberBypasses = DB.admin().sql("select rolsuper or rolbypassrls from pg_roles where rolname = :n")
                .param("n", memberName).query(Boolean.class).single();

        assertThat(existingGroupRoles).isEqualTo(GROUP_ROLES.size());
        assertThat(privilegedRoles).isEmpty();
        assertThat(ownedByGroupRole).isEmpty();
        assertThat(memberBypasses).isFalse();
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
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @Tag("SEC-08")
    @Tag("SEC-03")
    @Tag("TEST-04")
    void SEC08_SEC03_TEST04_repositoryLayerCannotReadOrWriteAnotherTenantsRows() {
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
    @Tag("OBS-25")
    void OBS25_auditTablesRejectUpdateDeleteAndTruncateEvenForTheSuperuser() {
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
                    .param("a", auditId).update())).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> inTenant(login, tenant, jdbc -> jdbc
                    .sql("delete from comply.tenant_audit_event where audit_id = :a")
                    .param("a", auditId).update())).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> inTenant(login, tenant, jdbc -> jdbc
                    .sql("truncate comply.tenant_audit_event").update())).isInstanceOf(DataAccessException.class);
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
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
    }

    @Test
    @Tag("DATA-36")
    void DATA36_contentHashDomainAcceptsOnlyCanonicalSha256() {
        String valid = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

        assertThat(DB.admin().sql("select cast(:v as comply.content_hash)").param("v", valid)
                .query(String.class).single()).isEqualTo(valid);
        assertThatThrownBy(() -> DB.admin().sql("select cast(:v as comply.content_hash)")
                .param("v", valid.toUpperCase()).query(String.class).single())
                .rootCause().hasMessageContaining("content_hash");
    }
}
