package io.github.mjh5153.comply.runtime.worker;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.ScanMeasurement;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The worker side of the scan metrics: stage latency with 0.5, 0.95 and 0.99 percentiles (OBS-11), delivery outcomes,
 * result counts by status, the rule count and the share of in-scope rules with missing facts (OBS-13). Tags are stage,
 * outcome and status only, never an id (OBS-29). The scan.failed log event stays with the delegate.
 */
@Implements({"OBS-11", "OBS-13", "FR-14", "OBS-16"})
final class MicrometerWorkerTelemetry implements ScanTelemetry {
    /** The working stages and the whole delivery; a stage outside this set (a resumed EXPLAINING) is not timed. */
    private static final Set<String> STAGES = Set.of("evaluating", "retrieving_evidence", "persisting", "end_to_end");

    private final MeterRegistry registry;
    private final ScanTelemetry logs;
    private final DistributionSummary ruleCount;
    private final DistributionSummary missingFactRate;

    MicrometerWorkerTelemetry(MeterRegistry registry, ScanTelemetry logs) {
        this.registry = registry;
        this.logs = logs;
        this.ruleCount = DistributionSummary.builder("comply.scan.rule_count")
                .description("Rules evaluated by one scan")
                .register(registry);
        this.missingFactRate = DistributionSummary.builder("comply.scan.missing_fact_rate")
                .description("Share of a scan's in-scope rules that name at least one missing fact")
                .register(registry);
    }

    @Override
    public void stage(String stage, Duration took) {
        String name = stage.toLowerCase(Locale.ROOT);
        if (!STAGES.contains(name)) {
            return;
        }
        Timer.builder("comply.scan.duration")
                .tag("stage", name)
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry)
                .record(took);
    }

    @Override
    public void delivery(String outcome) {
        registry.counter("comply.scan.deliveries", "outcome", outcome).increment();
    }

    @Override
    public void results(ScanResult result) {
        for (Map.Entry<ApplicabilityStatus, Integer> count : result.counts().entrySet()) {
            if (count.getValue() > 0) {
                registry.counter("comply.scan.results", "status", count.getKey().name().toLowerCase(Locale.ROOT))
                        .increment(count.getValue());
            }
        }
        ruleCount.record(result.outcomes().size());
        // Out of scope is not a missing fact: it is left out of the numerator and the denominator.
        int inScope = 0;
        int missing = 0;
        for (RuleOutcome outcome : result.outcomes()) {
            if (outcome.status() == ApplicabilityStatus.OUT_OF_SCOPE) {
                continue;
            }
            inScope++;
            if (!outcome.missingFacts().isEmpty()) {
                missing++;
            }
        }
        missingFactRate.record(inScope == 0 ? 0.0 : (double) missing / inScope);
    }

    /** Per-scan measurement (FR-14, OBS-16): outcome is the only tag; a tenant is never a tag (OBS-29). */
    @Override
    public void terminal(ScanMeasurement m) {
        String outcome = m.outcome().name();
        Timer.builder("comply.scan.accept_to_terminal").tag("outcome", outcome)
                .publishPercentiles(0.5, 0.95, 0.99).register(registry).record(m.acceptToTerminal());
        DistributionSummary.builder("comply.scan.retries").tag("outcome", outcome).register(registry)
                .record(m.retries());
        m.catalogAge().ifPresent(age -> DistributionSummary.builder("comply.scan.catalog_age_seconds")
                .register(registry).record(age.toSeconds()));
        DistributionSummary.builder("comply.scan.cost_micros").register(registry).record(m.costMicros());
        logs.terminal(m);
    }

    /** Counts a measurement that could not be taken; no tags, so no tenant (OBS-29). */
    @Override
    public void measurementFailed(String errorType) {
        registry.counter("comply.scan.measurement_failures").increment();
        logs.measurementFailed(errorType);
    }

    @Override
    public void scanFailed(UUID scanId, String failureReason, String errorType) {
        logs.scanFailed(scanId, failureReason, errorType);
    }
}
