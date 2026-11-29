package io.github.mjh5153.comply.runtime.api.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.ExplanationTelemetry;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Explanation request outcomes, tokens and cost (SEC-06, OBS-14). Tags are outcome, reason and kind only: never a
 * tenant, a scan, a summary or any model text (OBS-03, OBS-29).
 */
@Implements({"SEC-06", "SCAN-22", "OBS-14"})
public final class MicrometerExplanationTelemetry implements ExplanationTelemetry {
    private final MeterRegistry registry;

    public MicrometerExplanationTelemetry(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void request(String outcome, String reason) {
        registry.counter("comply.explanation.requests", "outcome", outcome, "reason", reason).increment();
    }

    @Override
    public void tokens(long input, long output, long thinking) {
        registry.counter("comply.explanation.tokens", "kind", "input").increment(input);
        registry.counter("comply.explanation.tokens", "kind", "output").increment(output);
        registry.counter("comply.explanation.tokens", "kind", "thinking").increment(thinking);
    }

    @Override
    public void costMicros(long micros) {
        registry.counter("comply.explanation.cost_micros").increment(micros);
    }
}
