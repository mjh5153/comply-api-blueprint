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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** One call in flight and one request a minute per tenant (SEC-06). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {ENABLED, MODEL, AiTestConfiguration.LOCATION,
        AiTestConfiguration.INPUT_RATE, AiTestConfiguration.OUTPUT_RATE,
        IN_FLIGHT + "1", PER_MINUTE + "1", MAX_INPUT + "100000", MAX_OUTPUT + "1000",
        MONTHLY_TOKENS + "100000000", MONTHLY_COST + "100000000000"})
@ActiveProfiles("test")
@Import({io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher.Config.class,
        ExplanationItSupport.Config.class})
@Implements({"SEC-06"})
class ExplanationRefusalsIT extends ExplanationItSupport {
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        database(registry);
    }

    @Test
    @Tag("SEC-06")
    void SEC06_perMinuteLimitRefusesTheSecondDistinctScan() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String first = completedScan(tenant);
        assertThat(explain(tenant, first).getStatusCode().value()).isEqualTo(201);

        String second = anotherCompletedScan(tenant);
        ResponseEntity<String> refused = explain(tenant, second);
        problem(refused, 429, "EXPLANATION_RATE_LIMITED");
        assertRetryAfter(refused, "60");
        assertThat(model.requests).hasSize(1);
        assertThat(explanationRows(second, "IN_PROGRESS") + explanationRows(second, "SUCCEEDED")).isZero();
    }

    @Test
    @Tag("SEC-06")
    void SEC06_oneCallInFlightRefusesTheNextRequest() throws Exception {
        ScanIntake tenant = new ScanIntake(http);
        String first = completedScan(tenant);
        String second = anotherCompletedScan(tenant);
        model.entered = new CountDownLatch(1);
        model.release = new CountDownLatch(1);
        CompletableFuture<ResponseEntity<String>> running = CompletableFuture.supplyAsync(() -> explain(tenant, first));
        try {
            assertThat(model.entered.await(30, TimeUnit.SECONDS)).isTrue();
            ResponseEntity<String> refused = explain(tenant, second);
            problem(refused, 429, "EXPLANATION_CONCURRENCY_LIMITED");
            assertRetryAfter(refused, "30");
        } finally {
            model.release.countDown();
        }
        assertThat(running.get(30, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(201);
        assertThat(model.requests).hasSize(1);
    }
}
