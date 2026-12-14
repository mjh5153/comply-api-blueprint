package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.ENABLED;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.IN_FLIGHT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MAX_INPUT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MAX_OUTPUT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MODEL;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MONTHLY_COST;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MONTHLY_TOKENS;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.PER_MINUTE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A monthly token budget below one call's maximum refuses before the model is called (SEC-06). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {ENABLED, MODEL, AiTestConfiguration.LOCATION,
        AiTestConfiguration.INPUT_RATE, AiTestConfiguration.OUTPUT_RATE,
        IN_FLIGHT + "5", PER_MINUTE + "100", MAX_INPUT + "100000", MAX_OUTPUT + "1000",
        MONTHLY_TOKENS + "100", MONTHLY_COST + "100000000000"})
@ActiveProfiles("test")
@Import({io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher.Config.class,
        ExplanationItSupport.Config.class})
@Implements({"SEC-06"})
class ExplanationBudgetIT extends ExplanationItSupport {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        database(registry);
    }

    @Test
    @Tag("SEC-06")
    void SEC06_budgetBelowOneCallMaximumIsRefusedWithRetryAfter() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String scanId = completedScan(tenant);
        ResponseEntity<String> refused = explain(tenant, scanId);
        problem(refused, 429, "EXPLANATION_BUDGET_EXCEEDED");
        assertThat(Long.parseLong(refused.getHeaders().getFirst("Retry-After"))).isPositive();
        assertThat(model.requests).isEmpty();
    }
}
