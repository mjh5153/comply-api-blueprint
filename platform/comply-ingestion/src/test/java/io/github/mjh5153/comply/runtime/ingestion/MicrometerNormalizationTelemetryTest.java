package io.github.mjh5153.comply.runtime.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.micrometer.common.KeyValue;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class MicrometerNormalizationTelemetryTest {
    static final SourceDefinition NIST = SourceRegistryLoader.fromClasspath().enabled().stream()
            .filter(source -> source.sourceId().value().equals("nist-sp-800-53-r5-oscal")).findFirst().orElseThrow();
    static final ContentHash HASH = ContentHash.of("catalog bytes".getBytes(StandardCharsets.UTF_8));

    final MeterRegistry meters = new SimpleMeterRegistry();
    final List<Observation.Context> stopped = new ArrayList<>();
    final ObservationRegistry observations = ObservationRegistry.create();

    MicrometerNormalizationTelemetryTest() {
        observations.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStop(Observation.Context context) {
                stopped.add(context);
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
    }

    static NormalizationReport report(NormalizationOutcome outcome, NormalizationFailure failure, int units,
            String errorType) {
        return new NormalizationReport(NIST.sourceId(), "catalog", HASH, ParserId.OSCAL_CATALOG_JSON,
                ParserId.OSCAL_CATALOG_JSON.currentVersion(), outcome, failure, units,
                units == 0 ? Map.of() : Map.of(UnitKind.CONTROL, units - 1, UnitKind.PART, 1),
                Duration.ofMillis(40), errorType);
    }

    static Map<String, String> keyValues(Observation.Context context) {
        return StreamSupport.stream(context.getAllKeyValues().spliterator(), false)
                .collect(Collectors.toMap(KeyValue::getKey, KeyValue::getValue));
    }

    @Test
    @Tag("OBS-07")
    void OBS07_aNormalizedArtifactGetsOneObservationAndItsMetersFromAllowListedKeysOnly() {
        AtomicInteger calls = new AtomicInteger();
        NormalizationReport expected = report(NormalizationOutcome.SUCCEEDED, null, 5, null);

        NormalizationReport actual = new MicrometerNormalizationTelemetry(observations, meters)
                .observe(NIST, "catalog", () -> {
                    calls.incrementAndGet();
                    return expected;
                });

        assertThat(actual).isSameAs(expected);
        assertThat(calls).hasValue(1);
        assertThat(stopped).singleElement().satisfies(context -> {
            assertThat(context.getName()).isEqualTo("comply.normalize");
            assertThat(keyValues(context)).containsOnly(
                    Map.entry("source_id", "nist-sp-800-53-r5-oscal"), Map.entry("status", "succeeded"),
                    Map.entry("request_key", "catalog"), Map.entry("artifact_hash", HASH.value().substring(0, 19)),
                    Map.entry("parser_id", "oscal-catalog-json"), Map.entry("parser_version", "1"),
                    Map.entry("failure_reason", "none"), Map.entry("unit_count", "5"));
            assertThat(context.getLowCardinalityKeyValues().stream().map(KeyValue::getKey))
                    .containsExactlyInAnyOrder("source_id", "status");
        });
        assertThat(meters.get("comply.normalization.runs")
                .tags("source_id", "nist-sp-800-53-r5-oscal", "status", "succeeded", "reason", "none")
                .counter().count()).isEqualTo(1.0);
        assertThat(meters.get("comply.normalization.units").tags("source_id", "nist-sp-800-53-r5-oscal",
                "kind", "control").counter().count()).isEqualTo(4.0);
        assertThat(meters.get("comply.normalization.units").tags("source_id", "nist-sp-800-53-r5-oscal",
                "kind", "part").counter().count()).isEqualTo(1.0);
        assertThat(meters.get("comply.normalization.duration").tag("source_id", "nist-sp-800-53-r5-oscal")
                .timer().count()).isEqualTo(1);
    }

    @Test
    @Tag("OBS-07")
    void OBS07_aFailedArtifactCarriesItsReasonAndErrorTypeButNoUnits() {
        new MicrometerNormalizationTelemetry(observations, meters).observe(NIST, "catalog",
                () -> report(NormalizationOutcome.FAILED, NormalizationFailure.INTERNAL_ERROR, 0,
                        "IllegalStateException"));

        assertThat(keyValues(stopped.get(0))).containsEntry("status", "failed")
                .containsEntry("failure_reason", "internal_error").containsEntry("error_type", "IllegalStateException");
        assertThat(meters.get("comply.normalization.runs").tags("status", "failed", "reason", "internal_error")
                .counter().count()).isEqualTo(1.0);
        assertThat(meters.find("comply.normalization.units").counters()).isEmpty();
    }

    @Test
    @Tag("OBS-07")
    void OBS07_aBrokenTelemetryBackendNeitherFailsNorRepeatsTheWork() {
        ObservationRegistry broken = ObservationRegistry.create();
        broken.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStart(Observation.Context context) {
                throw new IllegalStateException("handler down");
            }

            @Override
            public void onStop(Observation.Context context) {
                throw new IllegalStateException("handler down");
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
        AtomicInteger calls = new AtomicInteger();
        NormalizationReport expected = report(NormalizationOutcome.REUSED, null, 0, null);

        NormalizationReport actual = new MicrometerNormalizationTelemetry(broken, meters).observe(NIST, "catalog",
                () -> {
                    calls.incrementAndGet();
                    return expected;
                });

        assertThat(actual).isSameAs(expected);
        assertThat(calls).hasValue(1);
    }

    @Test
    @Tag("OBS-07")
    void OBS07_anExceptionFromTheWorkIsRethrownAfterOneRunAndEndsTheObservation() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> new MicrometerNormalizationTelemetry(observations, meters).observe(NIST, "catalog",
                () -> {
                    calls.incrementAndGet();
                    throw new IllegalArgumentException("boom");
                })).isInstanceOf(IllegalArgumentException.class);

        assertThat(calls).hasValue(1);
        assertThat(stopped).singleElement()
                .satisfies(context -> assertThat(context.getError()).isInstanceOf(IllegalArgumentException.class));
        assertThat(meters.find("comply.normalization.runs").counters()).isEmpty();
    }
}
