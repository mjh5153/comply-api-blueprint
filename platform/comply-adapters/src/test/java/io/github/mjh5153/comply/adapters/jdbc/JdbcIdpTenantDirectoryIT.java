package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdpTenantDirectory;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** DEC-IDP: the API maps an Identity Platform tenant to a Comply tenant through a table it can only read. */
@Implements({"DEC-IDP", "SEC-04"})
class JdbcIdpTenantDirectoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final List<String> RUNTIME_ROLES =
            List.of("api_rw", "worker_rw", "ingestion_rw", "publisher", "outbox_relay", "data_disposer");

    final Login api = DB.loginAs("api_rw");

    static String idpTenant() {
        return "tenant-" + UUID.randomUUID().toString().substring(0, 8);
    }

    static TenantId mapped(String idpTenant) {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        DB.admin().sql("insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant).param("t", tenant.value()).update();
        return tenant;
    }

    @Test
    @Tag("DEC-IDP")
    void DECIDP_aMappedIdentityPlatformTenantGivesItsComplyTenantAndNothingElseDoes() {
        String idp = idpTenant();
        TenantId tenant = mapped(idp);
        TenantId other = mapped(idpTenant());
        IdpTenantDirectory directory = new JdbcIdpTenantDirectory(api.dataSource());

        assertThat(directory.tenantFor(idp)).contains(tenant);
        assertThat(directory.tenantFor(idp)).isNotEqualTo(Optional.of(other));
        assertThat(directory.tenantFor(idp + "x")).as("exact match only").isEmpty();
        assertThat(directory.tenantFor(idp.toUpperCase(Locale.ROOT))).as("case-sensitive").isEmpty();
        assertThat(directory.tenantFor(" " + idp)).as("no trimming").isEmpty();
        assertThat(directory.tenantFor(null)).isEmpty();
        assertThat(directory.tenantFor("")).isEmpty();
        assertThat(directory.tenantFor("   ")).isEmpty();
    }

    @Test
    @Tag("DEC-IDP")
    @Tag("SEC-04")
    void DECIDP_SEC04_theApiMayOnlyReadTheMappingAndAFailedLookupGivesNoTenant() {
        String idp = idpTenant();
        TenantId tenant = mapped(idp);
        List<String> grants = DB.admin().sql("""
                select grantee || ': ' || privilege_type from information_schema.role_table_grants
                where table_schema = 'comply' and table_name = 'idp_tenant' and grantee in (:roles)""")
                .param("roles", RUNTIME_ROLES).query(String.class).list();

        assertThat(grants).containsExactly("api_rw: SELECT");
        assertThatThrownBy(() -> JdbcClient.create(api.dataSource())
                .sql("insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant()).param("t", tenant.value()).update())
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
        // worker_rw has no grant: the lookup fails in the database and the directory answers empty.
        assertThat(new JdbcIdpTenantDirectory(DB.loginAs("worker_rw").dataSource()).tenantFor(idp)).isEmpty();
    }

    @Test
    @Tag("DEC-IDP")
    void DECIDP_oneIdentityPlatformTenantMapsToExactlyOneExistingComplyTenant() {
        String idp = idpTenant();
        TenantId tenant = mapped(idp);
        TenantId spare = new TenantId(UUID.randomUUID());
        DB.seedTenant(spare, "ACTIVE");
        JdbcClient admin = DB.admin();

        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idp).param("t", spare.value()).update()).as("same IdP tenant twice")
                .isInstanceOf(DataAccessException.class)
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23505"));
        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant()).param("t", tenant.value()).update()).as("same Comply tenant twice")
                .isInstanceOf(DataAccessException.class)
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23505"));
        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant()).param("t", UUID.randomUUID()).update()).as("unknown Comply tenant")
                .isInstanceOf(DataAccessException.class)
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23503"));
        assertThatThrownBy(() -> admin.sql(
                "insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values ('', :t)")
                .param("t", spare.value()).update()).as("empty IdP tenant")
                .isInstanceOf(DataAccessException.class)
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23514"));
    }
}
