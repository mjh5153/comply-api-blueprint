package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** With the flag off (the default) both explanation endpoints answer 404 and nothing calls the model (SEC-06). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher.Config.class,
        ExplanationItSupport.Config.class})
@Implements({"SEC-06"})
class ExplanationFlagOffIT extends ExplanationItSupport {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        database(registry);
    }

    @Test
    @Tag("SEC-06")
    void SEC06_flagOffIs404() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String scanId = completedScan(tenant);
        problem(explain(tenant, scanId), 404, "NOT_FOUND");
        problem(read(tenant, scanId), 404, "NOT_FOUND");
        problem(explain(tenant, UUID.randomUUID().toString()), 404, "NOT_FOUND");
        assertThat(model.requests).isEmpty();
        assertThat(explanationRows(scanId, "SUCCEEDED")).isZero();
    }
}
