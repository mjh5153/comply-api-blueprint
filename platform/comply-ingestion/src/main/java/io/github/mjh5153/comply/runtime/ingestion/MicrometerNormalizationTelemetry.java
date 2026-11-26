package io.github.mjh5153.comply.runtime.ingestion;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import io.github.mjh5153.comply.normalization.application.port.NormalizationTelemetry;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Locale;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One {@code comply.normalize} observation and the OBS-07 meters per stored artifact. Meter tags use only the
 * approved low-cardinality keys (decision 21); everything else is a high-cardinality key value, so it reaches the
 * span and never a meter. No value comes from document content (OBS-03). A telemetry failure is logged by type and
 * swallowed: it never fails the artifact or runs the work a second time.
 */
@Implements({"OBS-07", "OBS-29"})
public final class MicrometerNormalizationTelemetry implements NormalizationTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(MicrometerNormalizationTelemetry.class);
    private static final int HASH_PREFIX = "sha256:".length() + 12;
    private final ObservationRegistry observations;
    private final MeterRegistry registry;

    public MicrometerNormalizationTelemetry(ObservationRegistry observations, MeterRegistry registry) {
        this.observations = observations;
        this.registry = registry;
    }

    @Override
    public NormalizationReport observe(SourceDefinition source, String requestKey,
            Supplier<NormalizationReport> work) {
        Observation observation = start(source);
        NormalizationReport report;
        try {
            report = work.get();
        } catch (RuntimeException e) {
            // OBS07_anExceptionFromTheWork... pins context.getError() for a RuntimeException (M-3 conflict, see report).
            quietly(() -> observation.error(e).stop());
            throw e;
        } catch (Error e) {
            // Never observation.error(e): the bridge would put the message and stack on the span (OBS-03).
            String errorType = e.getClass().getSimpleName();
            quietly(() -> observation.lowCardinalityKeyValue("error_type", errorType).stop());
            throw e;
        }
        quietly(() -> record(observation, report));
        return report;
    }

    private Observation start(SourceDefinition source) {
        try {
            return Observation.createNotStarted("comply.normalize", observations)
                    .lowCardinalityKeyValue("source_id", source.sourceId().value()).start();
        } catch (RuntimeException e) {
            failed(e);
            return Observation.NOOP;
        }
    }

    private void record(Observation observation, NormalizationReport report) {
        String sourceId = report.sourceId().value();
        String status = report.outcome().name().toLowerCase(Locale.ROOT);
        String reason = report.failure() == null ? "none" : report.failure().name().toLowerCase(Locale.ROOT);
        observation.lowCardinalityKeyValue("status", status)
                .highCardinalityKeyValue("request_key", report.requestKey())
                .highCardinalityKeyValue("artifact_hash", report.contentHash().value().substring(0, HASH_PREFIX))
                .highCardinalityKeyValue("parser_id", report.parserId().wireName())
                .highCardinalityKeyValue("parser_version", String.valueOf(report.parserVersion().value()))
                .highCardinalityKeyValue("failure_reason", reason)
                .highCardinalityKeyValue("unit_count", String.valueOf(report.unitCount()));
        if (report.errorType() != null) {
            observation.highCardinalityKeyValue("error_type", report.errorType());
        }
        try {
            observation.stop();
        } finally {
            Counter.builder("comply.normalization.runs").tag("source_id", sourceId).tag("status", status)
                    .tag("reason", reason).register(registry).increment();
            // UnitKind declaration order, because unitsByKind is an unordered map.
            for (UnitKind kind : UnitKind.values()) {
                Integer count = report.unitsByKind().get(kind);
                if (count != null) {
                    Counter.builder("comply.normalization.units").tag("source_id", sourceId)
                            .tag("kind", kind.name().toLowerCase(Locale.ROOT)).register(registry).increment(count);
                }
            }
            Timer.builder("comply.normalization.duration").tag("source_id", sourceId).register(registry)
                    .record(report.duration());
        }
    }

    private static void quietly(Runnable telemetry) {
        try {
            telemetry.run();
        } catch (RuntimeException e) {
            failed(e);
        }
    }

    private static void failed(RuntimeException e) {
        LOG.warn("normalization telemetry failed", kv("event", "normalization_telemetry_failed"),
                kv("error_type", e.getClass().getSimpleName()));
    }
}
