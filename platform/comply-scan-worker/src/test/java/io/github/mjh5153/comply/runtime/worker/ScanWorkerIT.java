package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.tracing.Tracer;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import javax.sql.DataSource;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

// @SpringBootTest turns metrics export off by default; the Prometheus endpoint is what is under test here.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class ScanWorkerIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        Login worker = PostgresTestDatabase.get().loginAs("worker_rw");
        registry.add("COMPLY_DB_URL", worker::url);
        registry.add("COMPLY_DB_USER", worker::username);
        registry.add("COMPLY_DB_PASSWORD", worker::password);
        registry.add("COMPLY_TENANT_REF_KEY", () -> "test-tenant-ref-key-0123456789abcdef0123456789");
    }

    static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    TestRestTemplate http;

    @LocalManagementPort
    int managementPort;

    @LocalServerPort
    int serverPort;

    /** Actuator listens only on the internal management port (TF-07, decision 20). */
    private String management(String path) {
        return "http://localhost:" + managementPort + path;
    }

    @Autowired
    Tracer tracer;

    @Autowired
    Environment env;

    @Autowired
    DataSource dataSource;

    @Autowired
    ServletWebServerApplicationContext webContext;

    @Test
    @Tag("TF-07")
    void TF07_scanWorkerExposesHealthWithoutDetailsAndPrometheusAndNothingElse() {
        ResponseEntity<String> health = http.getForEntity(management("/actuator/health"), String.class);
        ResponseEntity<String> metrics = http.getForEntity(management("/actuator/prometheus"), String.class);

        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"UP\"").doesNotContain("components").doesNotContain("details");
        assertThat(metrics.getStatusCode().value()).isEqualTo(200);
        assertThat(metrics.getBody()).contains("hikaricp_connections_max");
        for (String path : new String[] {"env", "beans", "configprops", "heapdump"}) {
            assertThat(http.getForEntity(management("/actuator/" + path), String.class).getStatusCode().value())
                    .as("/actuator/%s", path).isEqualTo(404);
        }
        assertThat(managementPort).isPositive().isNotEqualTo(serverPort);
        for (String path : new String[] {"health", "info", "prometheus"}) {
            assertThat(http.getForEntity("/actuator/" + path, String.class).getStatusCode().value())
                    .as("serving port /actuator/%s", path).isEqualTo(404);
        }
        for (String probe : new String[] {"/readyz", "/livez"}) {
            ResponseEntity<String> response = http.getForEntity(probe, String.class);
            assertThat(response.getStatusCode().value()).as(probe).isEqualTo(200);
            assertThat(response.getBody()).as(probe).isEqualTo("{\"status\":\"UP\"}");
        }
    }

    @Test
    @Tag("TF-08")
    void TF08_theWorkerPoolAndThreadsAreBoundedOnTheLiveBeans() throws Exception {
        assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(5);
        assertThat(env.getProperty("spring.flyway.enabled", Boolean.class)).isFalse();
        assertThat(env.getProperty("server.tomcat.threads.max", Integer.class)).isEqualTo(8);
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getMaximumPoolSize()).isEqualTo(5);
        assertThat(hikari.getConnectionTimeout()).isEqualTo(3000);
        AbstractProtocol<?> protocol = (AbstractProtocol<?>) ((TomcatWebServer) webContext.getWebServer())
                .getTomcat().getConnector().getProtocolHandler();
        assertThat(protocol.getMaxThreads()).isEqualTo(8);
    }

    @Test
    @Tag("SEC-03")
    void SEC03_theWorkerSessionIsNeitherSuperuserNorBypassRlsAndIsAWorkerRwMember() {
        Map<String, Object> role = JdbcClient.create(dataSource)
                .sql("select rolsuper, rolbypassrls, pg_has_role(current_user, 'worker_rw', 'member') as worker_rw"
                        + " from pg_roles where rolname = current_user").query().singleRow();

        assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false)
                .containsEntry("worker_rw", true);
    }

    /**
     * Tomcat consults java.util.logging, which Boot keeps in step with the Logback level; the effective level is
     * deterministic (Tomcat's once-per-24h UserDataHelper state is JVM-static), so that is what is asserted. The
     * unknown-path request checks the static-resource handler and PageNotFound stay silent about the raw path.
     */
    @Test
    @Tag("OBS-03")
    void OBS03_theTomcatLoggersThatEchoRawInputAreNotEnabledAtInfoAndAnUnknownPathIsNotLogged(CapturedOutput output) {
        List<String> loggers = List.of("org.apache.coyote.http11.Http11Processor",
                "org.apache.catalina.connector.CoyoteAdapter",
                "org.apache.tomcat.util.http.parser.Cookie",
                "org.apache.tomcat.util.http.Parameters");
        ch.qos.logback.classic.LoggerContext logback =
                (ch.qos.logback.classic.LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory();
        for (String name : loggers) {
            assertThat(java.util.logging.Logger.getLogger(name).isLoggable(Level.INFO))
                    .as("JUL %s loggable at INFO", name).isFalse();
            assertThat(logback.getLogger(name).getEffectiveLevel().isGreaterOrEqual(ch.qos.logback.classic.Level.WARN))
                    .as("Logback %s effective level", name).isTrue();
        }
        assertThat(env.getProperty("spring.web.resources.add-mappings", Boolean.class)).isFalse();

        ResponseEntity<String> missing = http.getForEntity("/LEAKPATH-marker-91ab/x", String.class);

        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(output.getAll()).doesNotContain("LEAKPATH");
    }

    @Test
    @Tag("OBS-01")
    @Tag("TF-11")
    void OBS01_TF11_everyWorkerLogLineIsJsonOnStdoutNamingItsServiceAndTracingIsOpenTelemetry(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();
        int errFrom = output.getErr().length();

        assertThat(http.getForEntity(management("/actuator/health"), String.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.getForEntity("/LEAKPATH-obs01/x", String.class).getStatusCode().value()).isEqualTo(404);

        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        assertThat(lines).isNotEmpty()
                .allSatisfy(line -> assertThat(line.has("@timestamp") && line.has("level")).isTrue())
                .allSatisfy(line -> assertThat(line.path("service").asText()).isEqualTo("comply-scan-worker"));
        assertThat(output.getErr().substring(errFrom)).isBlank();
        assertThat(tracer.getClass().getName()).isEqualTo("io.micrometer.tracing.otel.bridge.OtelTracer");
    }

    /** With no tenant set, RLS hides tenant-scoped rows from the worker's own login even though rows exist. */
    @Test
    @Tag("SEC-03")
    void SEC03_withNoTenantSetTheWorkerSessionSeesNoTenantScopedRows() {
        PostgresTestDatabase.get().seedTenant(new TenantId(UUID.randomUUID()), "ACTIVE");

        Long visible = JdbcClient.create(dataSource).sql("select count(*) from comply.tenant").query(Long.class).single();
        Long existing = PostgresTestDatabase.get().admin().sql("select count(*) from comply.tenant")
                .query(Long.class).single();

        assertThat(existing).as("control: a row exists").isPositive();
        assertThat(visible).isZero();
    }
}
