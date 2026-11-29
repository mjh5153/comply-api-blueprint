package io.github.mjh5153.comply.runtime.worker;

import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.push;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.Kleene;
import io.github.mjh5153.comply.rules.domain.ReviewStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The worker's scan metrics (OBS-11, OBS-13), read from the registry of the running worker: one real delivery through
 * the push endpoint, then direct calls with a three-outcome result. Every assertion is a difference against a baseline
 * taken first, because the registry is shared by every test of this context. The API's own metrics (OBS-09, OBS-10)
 * are asserted in the API module's ScanObservabilityIT, which cannot see this class.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPushAuthenticator.class)
@Implements({"OBS-11", "OBS-13"})
class ScanWorkerObservabilityIT {
    static Published published;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @BeforeAll
    static void publish() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
        published = WorkerTestSupport.publishRuleset();
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    MeterRegistry meters;

    @Autowired
    ScanTelemetry telemetry;

    private long timerCount(String stage) {
        Timer timer = meters.find("comply.scan.duration").tag("stage", stage).timer();
        return timer == null ? 0 : timer.count();
    }

    private double counter(String name, String tagKey, String tagValue) {
        Counter counter = meters.find(name).tag(tagKey, tagValue).counter();
        return counter == null ? 0 : counter.count();
    }

    private double resultsTotal() {
        return meters.find("comply.scan.results").counters().stream().mapToDouble(Counter::count).sum();
    }

    private long summaryCount(String name) {
        DistributionSummary summary = meters.find(name).summary();
        return summary == null ? 0 : summary.count();
    }

    private double summaryTotal(String name) {
        DistributionSummary summary = meters.find(name).summary();
        return summary == null ? 0 : summary.totalAmount();
    }

    private static RuleOutcome outcome(ApplicabilityStatus status, List<String> missingFacts) {
        TraceNode trace = new TraceNode("$", "fact.equals", Kleene.UNKNOWN, List.of(), List.of());
        return new RuleOutcome(UUID.randomUUID(), ContentHash.of(UUID.randomUUID().toString().getBytes()), status,
                Kleene.UNKNOWN, ReviewStatus.NOT_REQUIRED, trace, List.of(), List.of(), List.of(), missingFacts,
                List.of(), Instant.now(), "engine/1");
    }

    @Test
    @Tag("OBS-11")
    @Tag("OBS-13")
    void OBS11_OBS13_stageLatencyAndResultDistributionsArePublished() {
        assertThat(telemetry).isInstanceOf(MicrometerWorkerTelemetry.class);

        // One real delivery: the three working stages and the delivery as a whole (end_to_end) are timed, and the
        // two-rule result is counted.
        List<String> stages = List.of("evaluating", "retrieving_evidence", "persisting", "end_to_end");
        List<Long> stagesBefore = new ArrayList<>();
        stages.forEach(s -> stagesBefore.add(timerCount(s)));
        double processedBefore = counter("comply.scan.deliveries", "outcome", "processed");
        double resultsBefore = resultsTotal();
        long ruleCountsBefore = summaryCount("comply.scan.rule_count");
        double ruleCountTotalBefore = summaryTotal("comply.scan.rule_count");
        Seeded seeded = WorkerTestSupport.queuedScan(published);

        assertThat(push(http, seeded.message())).isEqualTo(204);

        for (int i = 0; i < stages.size(); i++) {
            assertThat(timerCount(stages.get(i)) - stagesBefore.get(i)).as(stages.get(i)).isEqualTo(1);
        }
        assertThat(counter("comply.scan.deliveries", "outcome", "processed") - processedBefore).isEqualTo(1);
        assertThat(resultsTotal() - resultsBefore).isEqualTo(2);
        assertThat(summaryCount("comply.scan.rule_count") - ruleCountsBefore).isEqualTo(1);
        assertThat(summaryTotal("comply.scan.rule_count") - ruleCountTotalBefore).isEqualTo(2.0);

        // Direct calls: every stage, then a three-outcome result with one out-of-scope rule.
        long[] seen = new long[stages.size()];
        for (int i = 0; i < stages.size(); i++) {
            seen[i] = timerCount(stages.get(i));
            telemetry.stage(stages.get(i), Duration.ofMillis(10L * (i + 1)));
        }
        for (int i = 0; i < stages.size(); i++) {
            String stage = stages.get(i);
            Timer timer = meters.find("comply.scan.duration").tag("stage", stage).timer();
            assertThat(timer).as(stage).isNotNull();
            assertThat(timer.count() - seen[i]).as(stage).isEqualTo(1);
            List<Double> percentiles = new ArrayList<>();
            for (ValueAtPercentile p : timer.takeSnapshot().percentileValues()) {
                percentiles.add(p.percentile());
            }
            assertThat(percentiles).as("percentiles of %s", stage).containsExactlyInAnyOrder(0.5, 0.95, 0.99);
        }

        double applicable = counter("comply.scan.results", "status", "applicable");
        double needMore = counter("comply.scan.results", "status", "requires_more_information");
        double outOfScope = counter("comply.scan.results", "status", "out_of_scope");
        long rateCount = summaryCount("comply.scan.missing_fact_rate");
        double rateTotal = summaryTotal("comply.scan.missing_fact_rate");
        long ruleCount = summaryCount("comply.scan.rule_count");
        double ruleTotal = summaryTotal("comply.scan.rule_count");
        List<RuleOutcome> outcomes = List.of(
                outcome(ApplicabilityStatus.APPLICABLE, List.of()),
                outcome(ApplicabilityStatus.REQUIRES_MORE_INFORMATION, List.of("hipaa.covered_entity")),
                // Out of scope is not missing facts: it counts in neither the numerator nor the denominator.
                outcome(ApplicabilityStatus.OUT_OF_SCOPE, List.of("hipaa.workforce_size")));
        ScanResult result = new ScanResult(TenantId.of(UUID.randomUUID().toString()), UUID.randomUUID(), outcomes,
                ScanResult.contentHashOf(outcomes), ContentHash.of("bundle".getBytes()), "engine/1", Instant.now());

        telemetry.results(result);

        assertThat(counter("comply.scan.results", "status", "applicable") - applicable).isEqualTo(1);
        assertThat(counter("comply.scan.results", "status", "requires_more_information") - needMore).isEqualTo(1);
        assertThat(counter("comply.scan.results", "status", "out_of_scope") - outOfScope).isEqualTo(1);
        assertThat(counter("comply.scan.results", "status", "not_applicable")).isZero();
        assertThat(summaryCount("comply.scan.rule_count") - ruleCount).isEqualTo(1);
        assertThat(summaryTotal("comply.scan.rule_count") - ruleTotal).isEqualTo(3.0);
        // One of the two in-scope outcomes is missing facts.
        assertThat(summaryCount("comply.scan.missing_fact_rate") - rateCount).isEqualTo(1);
        assertThat(summaryTotal("comply.scan.missing_fact_rate") - rateTotal).isEqualTo(0.5);

        // Deliveries are counted by outcome.
        double duplicate = counter("comply.scan.deliveries", "outcome", "duplicate");
        telemetry.delivery("duplicate");
        assertThat(counter("comply.scan.deliveries", "outcome", "duplicate") - duplicate).isEqualTo(1);

        // A result with nothing in scope records a rate of zero, not a division by zero.
        List<RuleOutcome> none = List.of(outcome(ApplicabilityStatus.OUT_OF_SCOPE, List.of("x.y")));
        double before = summaryTotal("comply.scan.missing_fact_rate");
        telemetry.results(new ScanResult(TenantId.of(UUID.randomUUID().toString()), UUID.randomUUID(), none,
                ScanResult.contentHashOf(none), ContentHash.of("bundle".getBytes()), "engine/1", Instant.now()));
        assertThat(summaryTotal("comply.scan.missing_fact_rate") - before).isZero();
    }
}
