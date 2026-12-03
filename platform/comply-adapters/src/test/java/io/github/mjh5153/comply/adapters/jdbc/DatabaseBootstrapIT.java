package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Runs infra/terraform/modules/comply-stack/db-bootstrap.sh inside a fresh postgres:16-alpine container, as the
 * comply-db-bootstrap Cloud Run job runs it: logins and passwords from the environment, never printed.
 */
@Implements({"GCP-08", "GCP-10", "DEC-IDP"})
// The login test runs first: it proves post-v1 refuses to run before Flyway V1 on the shared container.
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DatabaseBootstrapIT {
    static final Path SCRIPT = Path.of("../../infra/terraform/modules/comply-stack/db-bootstrap.sh");
    static final String IN_CONTAINER = "/opt/db-bootstrap.sh";
    static final Map<String, String> LOGIN_GROUPS = new LinkedHashMap<>();
    static final Map<String, String> LOGIN_ENV = new LinkedHashMap<>();
    static final Map<String, String> SECRETS = new LinkedHashMap<>();
    static PostgreSQLContainer<?> db;

    static {
        LOGIN_GROUPS.put("comply_api", "api_rw");
        LOGIN_GROUPS.put("comply_worker", "worker_rw");
        LOGIN_GROUPS.put("comply_ingestion", "ingestion_rw");
        LOGIN_GROUPS.put("comply_relay", "outbox_relay");
        LOGIN_GROUPS.put("comply_disposer", "data_disposer");
        LOGIN_GROUPS.put("comply_publisher", "publisher");
        LOGIN_ENV.put("comply_api", "COMPLY_API_DB_PASSWORD");
        LOGIN_ENV.put("comply_worker", "COMPLY_WORKER_DB_PASSWORD");
        LOGIN_ENV.put("comply_ingestion", "COMPLY_INGESTION_DB_PASSWORD");
        LOGIN_ENV.put("comply_relay", "COMPLY_RELAY_DB_PASSWORD");
        LOGIN_ENV.put("comply_disposer", "COMPLY_DISPOSER_DB_PASSWORD");
        LOGIN_ENV.put("comply_publisher", "COMPLY_PUBLISHER_DB_PASSWORD");
    }

    @BeforeAll
    static void start() throws Exception {
        assertThat(SCRIPT).exists();
        SECRETS.put("COMPLY_DB_ADMIN_PASSWORD", secret());
        SECRETS.put("COMPLY_MIGRATOR_PASSWORD", secret());
        for (String env : LOGIN_ENV.values()) {
            SECRETS.put(env, secret());
        }
        db = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                .withDatabaseName("comply").withUsername("postgres")
                .withPassword(SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"))
                .withCopyFileToContainer(MountableFile.forHostPath(SCRIPT), IN_CONTAINER);
        db.start();
    }

    @AfterAll
    static void stop() {
        if (db != null) {
            db.stop();
        }
    }

    /** A password with a quote, a backslash and a colon, so quoting mistakes fail loudly. */
    static String secret() {
        return "p'w\\:" + UUID.randomUUID();
    }

    static Container.ExecResult run(String step, Map<String, String> extra) throws Exception {
        List<String> command = new ArrayList<>(List.of("env", "COMPLY_DB_HOST=localhost", "PGSSLMODE=disable"));
        SECRETS.forEach((k, v) -> command.add(k + "=" + v));
        extra.forEach((k, v) -> command.add(k + "=" + v));
        command.addAll(List.of("/bin/sh", IN_CONTAINER, step));
        Container.ExecResult result = db.execInContainer(command.toArray(String[]::new));
        String output = result.getStdout() + result.getStderr();
        for (String value : SECRETS.values()) {
            assertThat(output).as("%s output never holds a password", step).doesNotContain(value);
        }
        return result;
    }

    /** Mirrors PostgresTestDatabase: Flyway as the non-superuser CREATEROLE migrator, schema comply. */
    static void migrate() {
        Flyway.configure().dataSource(db.getJdbcUrl(), "comply_migrator", SECRETS.get("COMPLY_MIGRATOR_PASSWORD"))
                .schemas("comply").locations("classpath:db/migration").load().migrate();
    }

    static JdbcClient as(String login, String password) {
        return JdbcClient.create(new DriverManagerDataSource(db.getJdbcUrl(), login, password));
    }

    static synchronized void bootstrapped() throws Exception {
        if (as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"))
                .sql("select count(*) from pg_roles where rolname = 'comply_api'").query(Integer.class).single() == 0) {
            assertThat(run("pre-v1", Map.of()).getExitCode()).isZero();
            migrate();
            assertThat(run("post-v1", Map.of()).getExitCode()).isZero();
        }
    }

    @Test
    @Order(1)
    @Tag("GCP-08")
    @Tag("GCP-10")
    void GCP08_GCP10_theBootstrapCreatesEachLoginWithItsGroupAndSecretPasswordAndNeverPrintsOne() throws Exception {
        // pre-v1 first, so post-v1 fails on the missing V1 group roles rather than on a missing migrator login.
        assertThat(run("pre-v1", Map.of()).getExitCode()).isZero();
        Container.ExecResult early = run("post-v1", Map.of());
        assertThat(early.getExitCode()).as("post-v1 before V1 fails").isNotZero();
        assertThat(early.getStderr()).contains("run Flyway V1 first");
        bootstrapped();

        for (Map.Entry<String, String> login : LOGIN_GROUPS.entrySet()) {
            JdbcClient client = as(login.getKey(), SECRETS.get(LOGIN_ENV.get(login.getKey())));
            assertThat(client.sql("select pg_has_role(current_user, :g, 'MEMBER')").param("g", login.getValue())
                    .query(Boolean.class).single()).as(login.getKey()).isTrue();
        }
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        assertThat(admin.sql("select rolcreaterole and rolcanlogin from pg_roles where rolname = 'comply_migrator'")
                .query(Boolean.class).single()).isTrue();
        assertThat(admin.sql("select rolsuper or rolbypassrls from pg_roles where rolname like 'comply\\_%'")
                .query(Boolean.class).list()).containsOnly(false);

        // A rerun changes nothing; a new secret value rotates the password.
        assertThat(run("pre-v1", Map.of()).getExitCode()).isZero();
        assertThat(run("post-v1", Map.of()).getExitCode()).isZero();
        String rotated = secret();
        SECRETS.put("COMPLY_API_DB_PASSWORD", rotated);
        assertThat(run("post-v1", Map.of()).getExitCode()).isZero();
        assertThat(as("comply_api", rotated).sql("select 1").query(Integer.class).single()).isEqualTo(1);

        assertThat(run("drop-everything", Map.of()).getExitCode()).isEqualTo(2);
        assertThat(run("", Map.of()).getExitCode()).isEqualTo(2);
    }

    @Test
    @Order(2)
    @Tag("DEC-IDP")
    void DECIDP_theBootstrapAddsActiveTenantsAndMappingsOnceAndRefusesConflicts() throws Exception {
        bootstrapped();
        String a = UUID.randomUUID().toString();
        String b = UUID.randomUUID().toString();
        String idp = "tenant-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, String> tenants = Map.of("COMPLY_BOOTSTRAP_TENANTS", a + "\n " + b + ":" + idp);

        assertThat(run("tenants", tenants).getExitCode()).isZero();
        assertThat(run("tenants", tenants).getExitCode()).as("rerun").isZero();
        JdbcClient migrator = as("comply_migrator", SECRETS.get("COMPLY_MIGRATOR_PASSWORD"));
        DataSource ds = new DriverManagerDataSource(db.getJdbcUrl(), "comply_migrator",
                SECRETS.get("COMPLY_MIGRATOR_PASSWORD"));
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        for (String tenant : List.of(a, b)) {
            // comply.tenant forces row-level security, so the read sets the tenant first, in one transaction.
            String status = tx.execute(t -> {
                JdbcClient jdbc = JdbcClient.create(ds);
                jdbc.sql("select set_config('app.tenant_id', :t, true)").param("t", tenant).query().singleRow();
                return jdbc.sql("select status from comply.tenant where tenant_id = cast(:t as uuid)")
                        .param("t", tenant).query(String.class).single();
            });
            assertThat(status).as(tenant).isEqualTo("ACTIVE");
        }
        assertThat(migrator.sql("select comply_tenant_id::text from comply.idp_tenant where idp_tenant_id = :i")
                .param("i", idp).query(String.class).list()).containsExactly(b);

        // The same IdP tenant for another Comply tenant, and malformed entries, fail without writing.
        String c = UUID.randomUUID().toString();
        assertThat(run("tenants", Map.of("COMPLY_BOOTSTRAP_TENANTS", c + ":" + idp)).getExitCode()).isNotZero();
        for (String bad : List.of("not-a-uuid", a + ":", a + ":bad id", a.toUpperCase(Locale.ROOT))) {
            assertThat(run("tenants", Map.of("COMPLY_BOOTSTRAP_TENANTS", c + " " + bad)).getExitCode())
                    .as("[%s]", bad).isEqualTo(2);
        }
        // An empty or blank list is refused too ("c " alone would be the valid one-entry list "c").
        for (String blank : List.of("", " \n\t")) {
            assertThat(run("tenants", Map.of("COMPLY_BOOTSTRAP_TENANTS", blank)).getExitCode())
                    .as("[%s]", blank).isEqualTo(2);
        }
        assertThat(migrator.sql("select count(*) from comply.idp_tenant where comply_tenant_id = cast(:c as uuid)")
                .param("c", c).query(Integer.class).single()).isZero();
        assertThat(as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"))
                .sql("select count(*) from comply.tenant where tenant_id = cast(:c as uuid)")
                .param("c", c).query(Integer.class).single()).as("no tenant row for the refused entry").isZero();

        Container.ExecResult counts = run("counts", tenants);
        assertThat(counts.getExitCode()).isZero();
        assertThat(counts.getStdout()).contains("count|-|catalog_version|0", "count|" + a + "|scan|0",
                "count|" + b + "|tenant|1", "checksum|" + a + "|scan|", "checksum|-|catalog_version|",
                "latest|" + a + "|scan|");
        assertThat(counts.getStdout().lines().filter(l -> !l.isBlank()))
                .allMatch(l -> l.matches("(count|checksum|latest)\\|[^|]+\\|[a-z_]+\\|.*"));
    }

    /** The review-publish runbook needs a draft id; the database has only a private address (P5b dev). */
    @Test
    @Order(3)
    @Tag("GCP-10")
    void GCP10_theDraftsStepListsOpenDraftsReadOnlyWithTheirSource() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        admin.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, 'nist-sp-800-53-r5-oscal', 'catalog', :hash, 'oscal-catalog-json', 1, 'canonical/1',
                    :hash, 'SUCCEEDED', null, 1, now())""")
                .param("run", run).param("hash", "sha256:" + "ab".repeat(32)).update();
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", run).update();
        long drafts = admin.sql("select count(*) from comply.catalog_draft").query(Long.class).single();

        Container.ExecResult result = run("drafts", Map.of());

        assertThat(result.getExitCode()).isZero();
        List<String> lines = result.getStdout().lines().filter(l -> !l.isBlank()).toList();
        assertThat(lines).anyMatch(l -> l.startsWith("draft|" + draft + "|DRAFT_PARSED|nist-sp-800-53-r5-oscal|catalog|"));
        assertThat(lines).allMatch(l -> l.matches("draft\\|[0-9a-f-]{36}\\|[A-Z_]+\\|[a-z0-9-]+\\|[a-z0-9-]+\\|\\S+"));
        assertThat(result.getStdout() + result.getStderr()).doesNotContainIgnoringCase("password");
        assertThat(admin.sql("select count(*) from comply.catalog_draft").query(Long.class).single())
                .as("read-only").isEqualTo(drafts);
    }
}
