package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Flyway's DataSource is built from the migrator credentials and is not pooled, so every Flyway.info() call opens a
 * fresh migrator connection. The info endpoint is unauthenticated, so it must never reach Flyway per request.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiInfoIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @LocalManagementPort
    int managementPort;

    @MockitoSpyBean
    Flyway flyway;

    @Test
    @Tag("ARCH-21")
    @Tag("NFR-08")
    @Tag("TF-05")
    @SuppressWarnings("unchecked")
    void ARCH21_NFR08_TF05_repeatedInfoCallsServeACachedSchemaVersionAndNeverAskFlyway() {
        long before = flywayCalls();

        Map<String, Object> last = null;
        for (int i = 0; i < 25; i++) {
            last = http.getForObject("http://localhost:" + managementPort + "/actuator/info", Map.class);
        }

        assertThat((Map<String, Object>) last.get("comply")).containsEntry("schemaVersion", "11");
        assertThat(flywayCalls()).as("Flyway calls made while serving 25 info requests").isEqualTo(before);
    }

    private long flywayCalls() {
        return Mockito.mockingDetails(flyway).getInvocations().stream()
                .filter(i -> !i.getMethod().getName().equals("toString")).count();
    }
}
