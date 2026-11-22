package io.github.mjh5153.comply.runtime.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(OutputCaptureExtension.class)
class IngestionJobIT {

    static final ObjectMapper JSON = new ObjectMapper();

    /** Every path under the module directory (recursively), except build output under target/. */
    static List<Path> workingDirectory() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path target = root.resolve("target");
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(path -> !path.startsWith(target)).sorted().toList();
        }
    }

    /** The job as Cloud Run starts it: connection settings arrive as configuration, here as the ingestion_rw login. */
    static SpringApplicationBuilder job(Login login) {
        return new SpringApplicationBuilder(ComplyIngestionApplication.class)
                .properties("COMPLY_DB_URL=" + login.url(), "COMPLY_DB_USER=" + login.username(),
                        "COMPLY_DB_PASSWORD=" + login.password());
    }

    @Test
    @Tag("TF-06")
    @Tag("TF-11")
    @Tag("OBS-01")
    void TF06_TF11_OBS01_ingestionJobRunsToCompletionWithJsonStdoutLogsAndNoLocalState(CapturedOutput output)
            throws Exception {
        Login ingestion = PostgresTestDatabase.get().loginAs("ingestion_rw");
        List<Path> before = workingDirectory();
        int from = output.getOut().length();
        int errFrom = output.getErr().length();

        ConfigurableApplicationContext context = job(ingestion).run();
        int exitCode = SpringApplication.exit(context);

        assertThat(exitCode).isZero();
        assertThat(context).isNotInstanceOf(WebServerApplicationContext.class);
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        assertThat(lines).isNotEmpty()
                .allSatisfy(line -> assertThat(line.has("@timestamp") && line.has("level")).isTrue())
                .anySatisfy(line -> assertThat(line.path("event").asText()).isEqualTo("ingestion_run_completed"));
        assertThat(output.getErr().substring(errFrom)).isBlank();
        assertThat(workingDirectory()).as("job must not write local files").isEqualTo(before);
    }

    /**
     * A job whose backing service is unreachable or rejects its credentials must fail, never exit 0 or fall back to
     * local state: the only durable state is the database (TF-06). execute(...) is the body of main(...) minus
     * System.exit, so the exit status Cloud Run would see is asserted without terminating the test JVM.
     */
    @Test
    @Tag("TF-06")
    void TF06_aJobThatCannotReachItsDatabaseExitsNonZeroInsteadOfCompleting(CapturedOutput output) throws Exception {
        Login good = PostgresTestDatabase.get().loginAs("ingestion_rw");
        List<Path> before = workingDirectory();

        int success = ComplyIngestionApplication.execute("--COMPLY_DB_URL=" + good.url(),
                "--COMPLY_DB_USER=" + good.username(), "--COMPLY_DB_PASSWORD=" + good.password());
        int badCredentials = ComplyIngestionApplication.execute("--COMPLY_DB_URL=" + good.url(),
                "--COMPLY_DB_USER=" + good.username(), "--COMPLY_DB_PASSWORD=wrong-" + good.password());
        int unreachable = ComplyIngestionApplication.execute("--COMPLY_DB_URL=jdbc:postgresql://127.0.0.1:1/none",
                "--COMPLY_DB_USER=" + good.username(), "--COMPLY_DB_PASSWORD=" + good.password());

        assertThat(success).as("control: the same entry point succeeds with valid credentials").isZero();
        assertThat(badCredentials).isNotZero();
        assertThat(unreachable).isNotZero();
        // Exactly one completion event: the two failed runs never reported completion.
        assertThat(output.getOut().split("ingestion_run_completed", -1).length - 1).isEqualTo(1);
        assertThat(workingDirectory()).isEqualTo(before);
    }

    @Test
    @Tag("SEC-03")
    void SEC03_theIngestionSessionIsNeitherSuperuserNorBypassRlsAndIsAnIngestionRwMember() {
        try (ConfigurableApplicationContext context = job(PostgresTestDatabase.get().loginAs("ingestion_rw")).run()) {
            JdbcClient jdbc = JdbcClient.create(context.getBean(DataSource.class));

            Map<String, Object> role = jdbc.sql("select rolsuper, rolbypassrls,"
                    + " pg_has_role(current_user, 'ingestion_rw', 'member') as ingestion_rw"
                    + " from pg_roles where rolname = current_user").query().singleRow();

            assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false)
                    .containsEntry("ingestion_rw", true);
        }
    }

    @Test
    @Tag("TF-08")
    void TF08_theIngestionConnectionPoolIsBoundedAtTwoOnTheLiveDataSource() throws Exception {
        try (ConfigurableApplicationContext context = job(PostgresTestDatabase.get().loginAs("ingestion_rw")).run()) {
            HikariDataSource hikari = context.getBean(DataSource.class).unwrap(HikariDataSource.class);

            assertThat(context.getEnvironment().getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class))
                    .isEqualTo(2);
            assertThat(hikari.getMaximumPoolSize()).isEqualTo(2);
            assertThat(hikari.getConnectionTimeout()).isEqualTo(3000);
        }
    }
}
