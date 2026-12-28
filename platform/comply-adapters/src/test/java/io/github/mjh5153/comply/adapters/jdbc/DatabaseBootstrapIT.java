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
@Implements({"GCP-08", "GCP-10", "DEC-IDP", "RGW-OPS-01", "RKG-07", "RKG-15"})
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
        return run(List.of(step), extra);
    }

    /** A step with one argument (sample-draft, ai-usage), passed as its own word as gcloud --args passes it. */
    static Container.ExecResult run(String step, String argument, Map<String, String> extra) throws Exception {
        return run(List.of(step, argument), extra);
    }

    static Container.ExecResult run(List<String> arguments, Map<String, String> extra) throws Exception {
        List<String> command = new ArrayList<>(List.of("env", "COMPLY_DB_HOST=localhost", "PGSSLMODE=disable"));
        SECRETS.forEach((k, v) -> command.add(k + "=" + v));
        extra.forEach((k, v) -> command.add(k + "=" + v));
        command.addAll(List.of("/bin/sh", IN_CONTAINER));
        command.addAll(arguments);
        Container.ExecResult result = db.execInContainer(command.toArray(String[]::new));
        String output = result.getStdout() + result.getStderr();
        for (String value : SECRETS.values()) {
            assertThat(output).as("%s output never holds a password", arguments.get(0)).doesNotContain(value);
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

    /** Inserts one SUCCEEDED ecfr-title45-hipaa run with the given units, as the P5b ingestion would. */
    static UUID hipaaRun(JdbcClient admin, String requestKey, String processedAt, List<String[]> units) {
        UUID run = UUID.randomUUID();
        admin.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    edition_note, processed_at)
                values (:run, 'ecfr-title45-hipaa', :key, :hash, 'ecfr-full-xml', 1, 'canonical/1', :registry,
                    'SUCCEEDED', null, :count, 'eCFR edition', cast(:at as timestamptz))""")
                .param("run", run).param("key", requestKey)
                .param("hash", "sha256:" + run.toString().replace("-", "").repeat(2))
                .param("registry", "sha256:" + "cd".repeat(32)).param("count", units.size()).param("at", processedAt)
                .update();
        int ordinal = 1;
        for (String[] u : units) {
            admin.sql("insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body) "
                    + "values (:run, :locator, :parent, :ordinal, :kind, cast(:body as jsonb))")
                    .param("run", run).param("locator", u[0]).param("parent", u[1]).param("ordinal", ordinal++)
                    .param("kind", u[2]).param("body", u.length > 3 ? u[3] : "{\"text\": \"" + u[0] + "\"}")
                    .update();
        }
        return run;
    }

    /** A unit row: locator, parent locator (or null) and kind. */
    static String[] unit(String locator, String parent, String kind) {
        return new String[] {locator, parent, kind};
    }

    static final Map<String, String> ALLOWED = Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "true");

    /** A unit row with its own JSON body: locator, parent locator (or null), kind and body. */
    static String[] unitWithBody(String locator, String parent, String kind, String bodyJson) {
        return new String[] {locator, parent, kind, bodyJson};
    }

    static long count(JdbcClient admin, String table) {
        return admin.sql("select count(*) from comply." + table).query(Long.class).single();
    }

    /** Runs demo-draft, checks its one output line, and returns the new draft's id. */
    static UUID demoDraft(String locator, int units, int routed) throws Exception {
        Container.ExecResult made = run("demo-draft", locator, ALLOWED);
        assertThat(made.getExitCode()).as(made.getStderr()).isZero();
        List<String> lines = made.getStdout().lines().filter(l -> !l.isBlank()).toList();
        assertThat(lines).hasSize(1);
        String[] parts = lines.get(0).split("\\|", -1);
        assertThat(parts).hasSize(6);
        assertThat(parts[0]).isEqualTo("demo");
        assertThat(parts[1]).matches("[0-9a-f-]{36}");
        assertThat(parts[2]).isEqualTo("DRAFT_PARSED");
        assertThat(parts[3]).isEqualTo(String.valueOf(units));
        assertThat(parts[4]).isEqualTo(String.valueOf(routed));
        assertThat(parts[5]).isEqualTo(locator);
        return UUID.fromString(parts[1]);
    }

    /** The copied run's units, each compared with the same unit in the source run. */
    static List<String> copiedUnits(JdbcClient admin, UUID source, UUID copy) {
        return admin.sql("""
                select s.locator || '|' || coalesce(s.parent_locator, '-') || '|' || s.ordinal || '|' || s.kind
                       || '|' || (s.body = o.body)
                  from comply.normalized_unit s
                  join comply.normalized_unit o on o.run_id = :source and o.locator = s.locator
                 where s.run_id = :copy order by s.ordinal""")
                .param("source", source).param("copy", copy).query(String.class).list();
    }

    static UUID runOf(JdbcClient admin, UUID draft) {
        return admin.sql("select run_id from comply.catalog_draft where draft_id = :d").param("d", draft)
                .query(UUID.class).single();
    }

    /** RGW-5 needs one DRAFT_PARSED HIPAA draft for its one AI run; the P5b draft is published. */
    @Test
    @Order(4)
    @Tag("RGW-OPS-01")
    void RGWOPS01_theSampleDraftStepCopiesOneHipaaSubtreeIntoANewDraftOnceAndOnlyWhenAllowed() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        Map<String, String> allowed = Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "true");
        String section = "ecfr:45/164/C/164.312";
        String root = section + "(a)";

        assertThat(run("sample-draft", root, Map.of()).getExitCode()).as("not allowed").isEqualTo(3);
        assertThat(run("sample-draft", root, Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "TRUE")).getExitCode())
                .as("only the exact value true").isEqualTo(3);
        Container.ExecResult none = run("sample-draft", root, allowed);
        assertThat(none.getExitCode()).as("no HIPAA run yet").isNotZero();
        assertThat(none.getStderr()).contains("no SUCCEEDED ecfr-title45-hipaa run");

        hipaaRun(admin, "title-45-old", "2026-11-01T00:00:00Z",
                List.of(unit(section, "ecfr:45/164/C", "SECTION"), unit(root, section, "REQUIREMENT")));
        List<String[]> units = new ArrayList<>(List.of(unit("ecfr:45/164", null, "PART"),
                unit("ecfr:45/164/C", "ecfr:45/164", "SUBPART"), unit(section, "ecfr:45/164/C", "SECTION"),
                unit(root, section, "REQUIREMENT"), unit(root + "(1)", root, "REQUIREMENT"),
                unit(root + "(2)", root, "APPLICABILITY"), unit(root + "(2)(i)", root + "(2)", "REQUIREMENT"),
                unit(root + "(note1)", root, "NOTE"), unit(section + "(b)", section, "REQUIREMENT"),
                unit(section + "(c)", section, "REQUIREMENT")));
        for (int i = 1; i <= 4; i++) {
            units.add(unit(section + "(c)(" + i + ")", section + "(c)", "REQUIREMENT"));
        }
        UUID latest = hipaaRun(admin, "title-45", "2026-12-01T00:00:00Z", units);
        long runs = admin.sql("select count(*) from comply.normalization_run").query(Long.class).single();

        for (String bad : List.of("", "ecfr:45/160/A", root + ";x", "nist:ac-2", root + " " + root)) {
            assertThat(run("sample-draft", bad, allowed).getExitCode()).as("[%s]", bad).isEqualTo(2);
        }
        assertThat(run("sample-draft", section + "(z)", allowed).getExitCode()).as("unknown locator").isNotZero();
        Container.ExecResult tooMany = run("sample-draft", section + "(c)", allowed);
        assertThat(tooMany.getExitCode()).as("5 routed units exceed the budget bound").isNotZero();
        assertThat(tooMany.getStderr()).contains("1 to 4 REQUIREMENT or APPLICABILITY units, found 5");
        assertThat(admin.sql("select count(*) from comply.normalization_run").query(Long.class).single())
                .as("refusals write nothing").isEqualTo(runs);

        Container.ExecResult made = run("sample-draft", root, allowed);

        assertThat(made.getExitCode()).as(made.getStderr()).isZero();
        List<String> lines = made.getStdout().lines().filter(l -> !l.isBlank()).toList();
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).matches("sample\\|[0-9a-f-]{36}\\|DRAFT_PARSED\\|5\\|4");
        UUID draft = UUID.fromString(lines.get(0).split("\\|")[1]);
        Map<String, Object> sample = admin.sql("""
                select r.run_id, r.request_key, r.parser_id, r.status, r.unit_count, r.registry_hash, r.content_hash,
                       d.state, d.version
                  from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
                 where d.draft_id = :d""").param("d", draft).query().singleRow();
        assertThat(sample).containsEntry("request_key", "rgw5-sample").containsEntry("parser_id", "ecfr-full-xml")
                .containsEntry("status", "SUCCEEDED").containsEntry("unit_count", 5)
                .containsEntry("registry_hash", "sha256:" + "cd".repeat(32)).containsEntry("state", "DRAFT_PARSED")
                .containsEntry("version", 0L);
        assertThat((String) sample.get("content_hash")).matches("sha256:[0-9a-f]{64}");
        assertThat(admin.sql("""
                select s.locator || '|' || coalesce(s.parent_locator, '-') || '|' || s.ordinal || '|' || s.kind
                       || '|' || (s.body = o.body)
                  from comply.normalized_unit s
                  join comply.normalized_unit o on o.run_id = :latest and o.locator = s.locator
                 where s.run_id = :run order by s.ordinal""")
                .param("latest", latest).param("run", sample.get("run_id")).query(String.class).list())
                .containsExactly(root + "|-|4|REQUIREMENT|true", root + "(1)|" + root + "|5|REQUIREMENT|true",
                        root + "(2)|" + root + "|6|APPLICABILITY|true",
                        root + "(2)(i)|" + root + "(2)|7|REQUIREMENT|true", root + "(note1)|" + root + "|8|NOTE|true");

        Container.ExecResult again = run("sample-draft", root, allowed);
        assertThat(again.getExitCode()).as("runs once").isNotZero();
        assertThat(again.getStderr()).contains("a sample draft exists already");
        assertThat(admin.sql("select count(*) from comply.normalization_run where request_key = 'rgw5-sample'")
                .query(Long.class).single()).isEqualTo(1L);
        assertThat(run("drafts", Map.of()).getStdout())
                .contains("draft|" + draft + "|DRAFT_PARSED|ecfr-title45-hipaa|rgw5-sample|");
    }

    /** The RGW-5 cost table reads the AI run's recorded calls, tokens and cost; the database is private. */
    @Test
    @Order(5)
    @Tag("RGW-OPS-01")
    void RGWOPS01_theAiUsageStepReportsOneDraftsCallsTokensCostAndProposalsReadOnly() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        String locator = "ecfr:45/164/C/164.312(d)";
        UUID normalizationRun = hipaaRun(admin, "ai-usage-test", "2026-12-02T00:00:00Z",
                List.<String[]>of(unit(locator, null, "REQUIREMENT")));
        UUID draft = UUID.randomUUID();
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_AI_PROPOSED', 1, now())").param("d", draft).param("r", normalizationRun)
                .update();
        UUID agentRun = UUID.randomUUID();
        admin.sql("""
                insert into comply.agent_run (agent_run_id, draft_id, scope_type, agent_type, agent_version,
                    tool_policy_version, state, reason, iterations, budget_outcome, started_at, ended_at)
                values (:a, :d, 'SHARED_CATALOG', 'RULE_PROPOSAL_WORKFLOW', 1, 'tool-policy/1', 'STAGED', null, 1,
                    'WITHIN', timestamptz '2026-12-07T10:00:00Z', timestamptz '2026-12-07T10:00:42Z')""")
                .param("a", agentRun).param("d", draft).update();
        List<UUID> inferences = new ArrayList<>();
        Object[][] calls = {{"CHANGE_IMPACT", null, 1000, 200, 900L}, {"RULE_PROPOSAL", locator, 3000, 800, 2900L},
                {"VERIFIER", locator, 2000, 100, 850L}};
        for (Object[] c : calls) {
            UUID id = UUID.randomUUID();
            inferences.add(id);
            admin.sql("""
                    insert into comply.inference_run (inference_id, agent_run_id, scope_type, stage, unit_locator,
                        model_id, prompt_version, input_hash, output_hash, schema_name, validation, status, failure,
                        input_tokens, output_tokens, latency_ms, cost_micros, recorded_at)
                    values (:id, :a, 'SHARED_CATALOG', :stage, :locator, 'model-x', 'rule-proposal.v1', :hash, :hash,
                        'rule-proposal/1', 'VALID', 'SUCCEEDED', null, :in, :out, 1500, :cost, now())""")
                    .param("id", id).param("a", agentRun).param("stage", c[0]).param("locator", c[1])
                    .param("hash", "sha256:" + "ef".repeat(32)).param("in", c[2]).param("out", c[3])
                    .param("cost", c[4]).update();
        }
        admin.sql("""
                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                values (:p, :d, :a, :locator, 'AI_PROPOSED', 0, '{}'::jsonb, :hash, '[]'::jsonb,
                    cast(:ids as uuid[]), now())""")
                .param("p", UUID.randomUUID()).param("d", draft).param("a", agentRun).param("locator", locator)
                .param("hash", "sha256:" + "ab".repeat(32))
                .param("ids", "{" + inferences.get(1) + "," + inferences.get(2) + "}").update();
        long inferenceRows = admin.sql("select count(*) from comply.inference_run").query(Long.class).single();

        Container.ExecResult usage = run("ai-usage", draft.toString(), Map.of());

        assertThat(usage.getExitCode()).as(usage.getStderr()).isZero();
        assertThat(usage.getStdout().lines().filter(l -> !l.isBlank())).containsExactly(
                "draft|" + draft + "|DRAFT_AI_PROPOSED",
                "run|" + agentRun + "|STAGED|-|1|WITHIN|42",
                "usage|model-x|CHANGE_IMPACT|1|1000|200|900|1500",
                "usage|model-x|RULE_PROPOSAL|1|3000|800|2900|1500",
                "usage|model-x|VERIFIER|1|2000|100|850|1500",
                "total|3|6000|1100|4650",
                "proposals|AI_PROPOSED|1");
        assertThat(usage.getStdout() + usage.getStderr()).doesNotContainIgnoringCase("password");
        assertThat(admin.sql("select count(*) from comply.inference_run").query(Long.class).single())
                .as("read-only").isEqualTo(inferenceRows);
        for (String bad : List.of("", "not-a-uuid", draft.toString().toUpperCase(Locale.ROOT))) {
            assertThat(run("ai-usage", bad, Map.of()).getExitCode()).as("[%s]", bad).isEqualTo(2);
        }
    }

    /** Demo drafts (spec 2026-12-22): one shared request key, on demand, refused while one for the locator is open. */
    @Test
    @Order(6)
    @Tag("RGW-OPS-01")
    void RGWOPS01_theDemoDraftStepCopiesAHipaaSubtreeUnderTheDemoKeyAndRefusesWhileOneForTheLocatorIsOpen()
            throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        String section = "ecfr:45/164/C/164.308";
        String root = section + "(a)";
        String other = section + "(b)";

        assertThat(run("demo-draft", root, Map.of()).getExitCode()).as("not allowed").isEqualTo(3);
        assertThat(run("demo-draft", root, Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "TRUE")).getExitCode())
                .as("only the exact value true").isEqualTo(3);

        // Ordinals: PART 1, SUBPART 2, SECTION 3, root 4, root(1) 5, root(note1) 6, other 7, (c) 8, (c)(1..4) 9-12.
        List<String[]> units = new ArrayList<>(List.of(unit("ecfr:45/164", null, "PART"),
                unit("ecfr:45/164/C", "ecfr:45/164", "SUBPART"), unit(section, "ecfr:45/164/C", "SECTION"),
                unit(root, section, "REQUIREMENT"), unit(root + "(1)", root, "REQUIREMENT"),
                unit(root + "(note1)", root, "NOTE"), unit(other, section, "APPLICABILITY"),
                unit(section + "(c)", section, "REQUIREMENT")));
        for (int i = 1; i <= 4; i++) {
            units.add(unit(section + "(c)(" + i + ")", section + "(c)", "REQUIREMENT"));
        }
        UUID crawler = hipaaRun(admin, "part-164", "2026-12-10T00:00:00Z", units);
        // A newer crawler run for another part must not hide part 164.
        hipaaRun(admin, "part-162", "2026-12-11T00:00:00Z", List.<String[]>of(unit("ecfr:45/162", null, "PART"),
                unit("ecfr:45/162/A/162.100", "ecfr:45/162", "REQUIREMENT")));
        long runs = count(admin, "normalization_run");

        for (String bad : List.of("", "ecfr:45/160/A", root + ";x", "nist:ac-2", root + " " + root)) {
            assertThat(run("demo-draft", bad, ALLOWED).getExitCode()).as("[%s]", bad).isEqualTo(2);
        }
        Container.ExecResult unknown = run("demo-draft", section + "(z)", ALLOWED);
        assertThat(unknown.getExitCode()).as("unknown locator").isNotZero();
        assertThat(unknown.getStderr()).contains("no SUCCEEDED ecfr-title45-hipaa run holds " + section + "(z)");
        Container.ExecResult tooMany = run("demo-draft", section + "(c)", ALLOWED);
        assertThat(tooMany.getExitCode()).as("5 routed units exceed the budget bound").isNotZero();
        assertThat(tooMany.getStderr()).contains("1 to 4 REQUIREMENT or APPLICABILITY units, found 5");
        assertThat(count(admin, "normalization_run")).as("refusals write nothing").isEqualTo(runs);

        UUID first = demoDraft(root, 3, 2);

        Map<String, Object> made = admin.sql("""
                select r.request_key, r.status, r.unit_count, r.content_hash, d.state, d.version
                  from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
                 where d.draft_id = :d""").param("d", first).query().singleRow();
        assertThat(made).containsEntry("request_key", "demo").containsEntry("status", "SUCCEEDED")
                .containsEntry("unit_count", 3).containsEntry("state", "DRAFT_PARSED").containsEntry("version", 0L);
        assertThat((String) made.get("content_hash")).matches("sha256:[0-9a-f]{64}");
        assertThat(copiedUnits(admin, crawler, runOf(admin, first))).containsExactly(
                root + "|-|4|REQUIREMENT|true", root + "(1)|" + root + "|5|REQUIREMENT|true",
                root + "(note1)|" + root + "|6|NOTE|true");

        Container.ExecResult again = run("demo-draft", root, ALLOWED);
        assertThat(again.getExitCode()).as("refused while open").isNotZero();
        assertThat(again.getStderr()).contains("an open demo draft exists for this locator");
        assertThat(count(admin, "normalization_run")).as("the refusal writes nothing").isEqualTo(runs + 1);

        UUID second = demoDraft(other, 1, 1);
        assertThat(copiedUnits(admin, crawler, runOf(admin, second))).containsExactly(other + "|-|7|APPLICABILITY|true");
        assertThat(run("drafts", Map.of()).getStdout())
                .contains("draft|" + second + "|DRAFT_PARSED|ecfr-title45-hipaa|demo|");

        // A newer demo-keyed run holding the root, with one unit, must never be the source.
        hipaaRun(admin, "demo", "2026-12-12T00:00:00Z", List.<String[]>of(unit(root, null, "REQUIREMENT")));
        admin.sql("update comply.catalog_draft set state = 'REJECTED', version = version + 1 where draft_id = :d")
                .param("d", first).update();

        UUID third = demoDraft(root, 3, 2);

        assertThat(third).isNotEqualTo(first);
        assertThat(copiedUnits(admin, crawler, runOf(admin, third))).hasSize(3);
    }

    /** Demo drafts: the read-only list of locators that fit, with each one's demo status. */
    @Test
    @Order(7)
    @Tag("RGW-OPS-01")
    void RGWOPS01_theDemoLocatorsStepListsLocatorsThatFitWithTheirDemoStatusReadOnly() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
        String section = "ecfr:45/164/C/164.310";
        // The section holds 7 routed units and (c) holds 5: both too many. (a)(1) is a NOTE only: none routed.
        List<String[]> units = new ArrayList<>(List.of(unit("ecfr:45/164", null, "PART"),
                unit("ecfr:45/164/C", "ecfr:45/164", "SUBPART"), unit(section, "ecfr:45/164/C", "SECTION"),
                unit(section + "(a)", section, "REQUIREMENT"), unit(section + "(a)(1)", section + "(a)", "NOTE"),
                unitWithBody(section + "(b)", section, "APPLICABILITY",
                        "{\"heading\": \"Facility | access\\ncontrols\"}"),
                unit(section + "(c)", section, "REQUIREMENT")));
        for (int i = 1; i <= 4; i++) {
            units.add(unit(section + "(c)(" + i + ")", section + "(c)", "REQUIREMENT"));
        }
        // Must stay the newest crawler run holding ecfr:45/164 units: the no-prefix assertion below reads it.
        hipaaRun(admin, "part-164", "2026-12-15T00:00:00Z", units);

        assertThat(run("demo-locators", section, Map.of()).getExitCode()).as("not allowed").isEqualTo(3);
        for (String bad : List.of("nist:ac", "ecfr:45/164;x", "ecfr:45/160", section + " x")) {
            assertThat(run("demo-locators", bad, ALLOWED).getExitCode()).as("[%s]", bad).isEqualTo(2);
        }
        long runs = count(admin, "normalization_run");
        long drafts = count(admin, "catalog_draft");

        Container.ExecResult listed = run("demo-locators", section, ALLOWED);

        assertThat(listed.getExitCode()).as(listed.getStderr()).isZero();
        List<String> expected = new ArrayList<>(List.of(
                "locator|" + section + "(a)|2|1|-|" + section + "(a)",
                "locator|" + section + "(b)|1|1|-|Facility  accesscontrols"));
        for (int i = 1; i <= 4; i++) {
            expected.add("locator|" + section + "(c)(" + i + ")|1|1|-|" + section + "(c)(" + i + ")");
        }
        assertThat(listed.getStdout().lines().filter(l -> !l.isBlank())).containsExactlyElementsOf(expected);
        assertThat(count(admin, "normalization_run")).as("read-only").isEqualTo(runs);
        assertThat(count(admin, "catalog_draft")).as("read-only").isEqualTo(drafts);

        Container.ExecResult everything = run(List.of("demo-locators"), ALLOWED);
        assertThat(everything.getExitCode()).as(everything.getStderr()).isZero();
        assertThat(everything.getStdout().lines().filter(l -> !l.isBlank()))
                .as("without a prefix: every candidate in the newest part-164 run").containsExactlyElementsOf(expected);

        UUID draft = demoDraft(section + "(a)", 2, 1);
        assertThat(run("demo-locators", section + "(a)", ALLOWED).getStdout().lines().filter(l -> !l.isBlank()))
                .containsExactly("locator|" + section + "(a)|2|1|open|" + section + "(a)");

        publishForTest(admin, draft);
        assertThat(run("demo-locators", section + "(a)", ALLOWED).getStdout().lines().filter(l -> !l.isBlank()))
                .containsExactly("locator|" + section + "(a)|2|1|published|" + section + "(a)");
    }

    /** The read-only pre-V15 checks of docs/runbooks/carry-forward.md, as the job runs them before the deploy. */
    @Test
    @Order(8)
    @Tag("RKG-07")
    @Tag("RKG-15")
    void RKG07_RKG15_theCarryPrecheckStepReportsCrawlerConflictsAndCopiesReadOnly() throws Exception {
        bootstrapped();
        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));

        Container.ExecResult before = run("carry-precheck", Map.of());
        assertThat(before.getExitCode()).as(before.getStderr()).isZero();
        assertThat(before.getStdout().lines().filter(l -> !l.isBlank())).as("nothing published yet").containsExactly(
                "current|-|-", "summary|dup-rule|0|dropped|0|dup-locator|0|same-copy|0|stale-copy|0");

        String same = "ecfr:45/164/C/164.312(z)";
        String stale = "ecfr:45/164/C/164.312(y)";
        String conflict = "ecfr:45/164/C/164.312(x)";
        UUID a = hipaaRun(admin, "precheck-a", "2026-12-25T00:00:00Z", List.of(
                unitWithBody(same, null, "REQUIREMENT", "{\"text\": \"z\"}"),
                unitWithBody(stale, null, "REQUIREMENT", "{\"text\": \"y\"}"),
                unitWithBody(conflict, null, "REQUIREMENT", "{\"text\": \"x\"}")));
        UUID b = hipaaRun(admin, "precheck-b", "2026-12-25T00:00:01Z", List.<String[]>of(
                unitWithBody(conflict, null, "REQUIREMENT", "{\"text\": \"x2\"}")));
        UUID demo = hipaaRun(admin, "demo", "2026-12-25T00:00:02Z", List.<String[]>of(
                unitWithBody(same, null, "REQUIREMENT", "{\"text\": \"z\"}")));
        UUID sample = hipaaRun(admin, "rgw5-sample", "2026-12-25T00:00:03Z", List.<String[]>of(
                unitWithBody(stale, null, "REQUIREMENT", "{\"text\": \"y-old\"}")));
        UUID draft = UUID.randomUUID();
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", a).update();
        for (String state : List.of("VALIDATED", "HUMAN_APPROVED")) {
            admin.sql("update comply.catalog_draft set state = :s, version = version + 1 where draft_id = :d")
                    .param("s", state).param("d", draft).update();
        }
        admin.sql("""
                insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                values ('catalog_2026_12_25_1', :d, null, 'precheck-test', now())""").param("d", draft).update();
        for (UUID member : List.of(a, b, demo, sample)) {
            admin.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) "
                    + "values ('catalog_2026_12_25_1', :r)").param("r", member).update();
        }
        admin.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values ('ruleset_2026_12_25_1', 'catalog_2026_12_25_1', 0)").update();
        admin.sql("update comply.catalog_draft set state = 'PUBLISHED', version = version + 1 where draft_id = :d")
                .param("d", draft).update();
        admin.sql("update comply.current_published set catalog_version_id = 'catalog_2026_12_25_1', "
                + "ruleset_version_id = 'ruleset_2026_12_25_1', version = version + 1").update();
        long drafts = count(admin, "catalog_draft");
        long rules = count(admin, "catalog_rule");

        Container.ExecResult found = run("carry-precheck", Map.of());

        assertThat(found.getExitCode()).as(found.getStderr()).isZero();
        assertThat(found.getStdout().lines().filter(l -> !l.isBlank())).containsExactly(
                "current|catalog_2026_12_25_1|ruleset_2026_12_25_1",
                "dup-locator|" + conflict + "|2",
                "same-copy|" + demo + "|" + same,
                "stale-copy|" + sample + "|" + stale,
                "summary|dup-rule|0|dropped|0|dup-locator|1|same-copy|1|stale-copy|1");
        assertThat(count(admin, "catalog_draft")).as("read-only").isEqualTo(drafts);
        assertThat(count(admin, "catalog_rule")).as("read-only").isEqualTo(rules);
    }

    /** Walks a draft to PUBLISHED as check_catalog_draft_transition requires; leaves comply.current_published alone. */
    private static void publishForTest(JdbcClient admin, UUID draft) {
        for (String state : List.of("VALIDATED", "HUMAN_APPROVED")) {
            admin.sql("update comply.catalog_draft set state = :s, version = version + 1 where draft_id = :d")
                    .param("s", state).param("d", draft).update();
        }
        admin.sql("""
                insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                values ('catalog_2026_12_22_1', :d, null, 'demo-test', now())""").param("d", draft).update();
        admin.sql("update comply.catalog_draft set state = 'PUBLISHED', version = version + 1 where draft_id = :d")
                .param("d", draft).update();
    }
}
