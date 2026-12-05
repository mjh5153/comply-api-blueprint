package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.apache.coyote.AbstractProtocol;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

// @SpringBootTest turns metrics export off by default; the Prometheus endpoint is what is under test here.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiRuntimeIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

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
    Environment env;

    @Autowired
    ServletWebServerApplicationContext webContext;

    @Autowired
    DataSource dataSource;

    @Autowired
    org.flywaydb.core.Flyway flyway;

    JdbcClient jdbc;

    @BeforeEach
    void client() {
        jdbc = JdbcClient.create(dataSource);
    }

    @Test
    @Tag("TF-07")
    void TF07_healthAndPrometheusEndpointsAreExposed() {
        ResponseEntity<String> health = http.getForEntity(management("/actuator/health"), String.class);
        ResponseEntity<String> metrics = http.getForEntity(management("/actuator/prometheus"), String.class);

        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"UP\"");
        assertThat(metrics.getStatusCode().value()).isEqualTo(200);
        assertThat(metrics.getBody()).contains("hikaricp_connections_max");
        assertNothingBeyondHealthInfoAndPrometheusIsExposedAndHealthShowsNoDetails();
        assertActuatorIsOffTheServingPortAndOnlyTheProbesRemain();
    }

    // Helper, not a test: no register ID covers "expose nothing beyond health, info and prometheus" (TF-07 only
    // requires health/metrics to be exposed) and the traceability rules reject untagged tests. It runs from the
    // TF-07 test as the closest honest home: it pins what the health endpoint reveals and the surrounding exposure set.
    private void assertNothingBeyondHealthInfoAndPrometheusIsExposedAndHealthShowsNoDetails() {
        for (String path : new String[] {"env", "beans", "configprops", "heapdump", "threaddump", "loggers", "mappings"}) {
            assertThat(http.getForEntity(management("/actuator/" + path), String.class).getStatusCode().value())
                    .as("/actuator/%s", path).isEqualTo(404);
        }

        String health = http.getForEntity(management("/actuator/health"), String.class).getBody();

        assertThat(health).doesNotContain("components").doesNotContain("details");
    }

    // Helper, not a test (same reason): Cloud Run routes only the serving port, which keeps just the two probes.
    private void assertActuatorIsOffTheServingPortAndOnlyTheProbesRemain() {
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
    @Tag("ARCH-22")
    @SuppressWarnings("unchecked")
    void ARCH22_infoBindsBuildAndSchemaVersionsAndMigrationsUseSeparateCredentials() throws java.sql.SQLException {
        Map<String, Object> info = http.getForObject(management("/actuator/info"), Map.class);

        assertThat((Map<String, Object>) info.get("comply")).containsEntry("schemaVersion", "13");
        assertThat(info).containsKey("build");
        String runtimeUser = jdbc.sql("select current_user").query(String.class).single();
        String migratorUser;
        try (java.sql.Connection connection = flyway.getConfiguration().getDataSource().getConnection();
                java.sql.ResultSet rs = connection.createStatement().executeQuery("select current_user")) {
            rs.next();
            migratorUser = rs.getString(1);
        }
        assertThat(migratorUser).isNotBlank().isNotEqualTo(runtimeUser);
    }

    @Test
    @Tag("SEC-03")
    void SEC03_theRuntimeSessionIsNeitherSuperuserNorBypassRlsAndIsAnApiRwMember() {
        Map<String, Object> role = jdbc.sql("select rolsuper, rolbypassrls, pg_has_role(current_user, 'api_rw', 'member') as api_rw"
                + " from pg_roles where rolname = current_user").query().singleRow();

        assertThat(role).containsEntry("rolsuper", false).containsEntry("rolbypassrls", false)
                .containsEntry("api_rw", true);
    }

    @Test
    @Tag("NFR-08")
    @Tag("ARCH-21")
    void NFR08_ARCH21_runtimeBoundsArePinnedInConfigurationAndHoldOnTheLiveBeans() {
        assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(5);
        assertThat(env.getProperty("server.tomcat.threads.max", Integer.class)).isEqualTo(20);
        assertThat(env.getProperty("server.tomcat.max-connections", Integer.class)).isEqualTo(200);
        assertThat(env.getProperty("comply.http.max-body-bytes", Integer.class)).isEqualTo(65536);
        assertThat(env.getProperty("spring.datasource.hikari.connection-timeout", Integer.class)).isEqualTo(3000);
        // The live objects, not just the property strings.
        try {
            HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
            assertThat(hikari.getMaximumPoolSize()).isEqualTo(5);
            assertThat(hikari.getConnectionTimeout()).isEqualTo(3000);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        AbstractProtocol<?> protocol = (AbstractProtocol<?>) ((TomcatWebServer) webContext.getWebServer())
                .getTomcat().getConnector().getProtocolHandler();
        assertThat(protocol.getMaxThreads()).isEqualTo(20);
        assertThat(protocol.getMaxConnections()).isEqualTo(200);
    }
}
