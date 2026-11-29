package io.github.mjh5153.comply.adapters.jdbc.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** One PostgreSQL 16 container per JVM, migrated once. Superuser bypasses RLS: use loginAs(...) for RLS tests. */
@Implements({"TEST-04", "TF-10"})
public final class PostgresTestDatabase {
    private static final Set<String> GROUP_ROLES = Set.of("api_rw", "worker_rw", "ingestion_rw", "publisher",
            "outbox_relay", "data_disposer");
    private static final PostgreSQLContainer<?> CONTAINER =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));
    private static final String MIGRATOR_LOGIN = "comply_migrator_login";
    private static PostgresTestDatabase instance;
    private static Login migrator;

    public record Login(String url, String username, String password) {
        public DataSource dataSource() {
            return new DriverManagerDataSource(url, username, password);
        }
    }

    private PostgresTestDatabase() {
    }

    public static synchronized PostgresTestDatabase get() {
        if (instance == null) {
            CONTAINER.start();
            // Migrate as a non-superuser (LOGIN CREATEROLE), as in production: tables are then owned by a role
            // that is neither superuser nor BYPASSRLS.
            String migratorSecret = UUID.randomUUID().toString();
            JdbcClient root = JdbcClient.create(
                    new DriverManagerDataSource(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword()));
            root.sql("CREATE ROLE " + MIGRATOR_LOGIN + " LOGIN CREATEROLE PASSWORD '" + migratorSecret + "'").update();
            root.sql("GRANT CREATE ON DATABASE \"" + CONTAINER.getDatabaseName() + "\" TO " + MIGRATOR_LOGIN).update();
            migrator = new Login(CONTAINER.getJdbcUrl(), MIGRATOR_LOGIN, migratorSecret);
            Flyway.configure()
                    .dataSource(migrator.url(), migrator.username(), migrator.password())
                    .schemas("comply")
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();
            instance = new PostgresTestDatabase();
        }
        return instance;
    }

    /** The non-superuser role that ran the migrations and therefore owns the tables. */
    public Login migrator() {
        return migrator;
    }

    public Login superuser() {
        return new Login(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword());
    }

    public JdbcClient admin() {
        return JdbcClient.create(superuser().dataSource());
    }

    /** Creates a fresh LOGIN role that is a member of the given NOLOGIN group role. */
    public Login loginAs(String groupRole) {
        if (!GROUP_ROLES.contains(groupRole)) {
            throw new IllegalArgumentException("unknown group role " + groupRole);
        }
        String name = groupRole + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String secret = UUID.randomUUID().toString();
        admin().sql("CREATE ROLE " + name + " LOGIN PASSWORD '" + secret + "' IN ROLE " + groupRole).update();
        return new Login(CONTAINER.getJdbcUrl(), name, secret);
    }

    public void seedTenant(TenantId tenantId, String status) {
        admin().sql("insert into comply.tenant (tenant_id, status) values (:t, :s) on conflict do nothing")
                .param("t", tenantId.value()).param("s", status).update();
    }

    public UUID seedTenantAudit(TenantId tenantId) {
        UUID auditId = UUID.randomUUID();
        admin().sql("""
                insert into comply.tenant_audit_event
                  (tenant_id, audit_id, actor_ref, action, target_type, target_ref, outcome, occurred_at)
                values (:t, :a, 'seed', 'tenant.seed', 'tenant', 'seed', 'SUCCEEDED', :at)""")
                .param("t", tenantId.value()).param("a", auditId)
                .param("at", OffsetDateTime.now(ZoneOffset.UTC)).update();
        return auditId;
    }
}
