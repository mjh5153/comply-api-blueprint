package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.IngestionTelemetry;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-source meters for each recorded check (OBS-04, OBS-05, OBS-06). Every meter carries {@code source_id}.
 * In Prometheus naming they are:
 * <ul>
 * <li>{@code comply_source_checks_total{outcome}}: one per recorded check, outcome in lower case;</li>
 * <li>{@code comply_source_last_success_timestamp_seconds}: when the last non-FAILED check finished; absent for a
 * source that has not succeeded in this process;</li>
 * <li>{@code comply_fetch_bytes_total}, {@code comply_fetch_duration_seconds}, {@code comply_fetch_retries_total},
 * {@code comply_fetch_rate_limited_total}: what the fetcher reported for the check.</li>
 * <li>a {@code comply.source.check} span per recorded check, with {@code source_id}, {@code outcome} and {@code request_key}.</li>
 * </ul>
 * The job exits after one run, so these live in process only; alerting reads the run log (Task 11).
 */
@Implements({"OBS-04", "OBS-05", "OBS-06", "OBS-29"})
public final class MicrometerIngestionTelemetry implements IngestionTelemetry {
    private final ObservationRegistry observations;
    private final MeterRegistry registry;
    private final ConcurrentMap<SourceId, AtomicLong> lastSuccess = new ConcurrentHashMap<>();

    public MicrometerIngestionTelemetry(ObservationRegistry observations, MeterRegistry registry) {
        this.observations = observations;
        this.registry = registry;
    }

    @Override
    public void recorded(SourceDefinition source, CheckReport report) {
        String id = source.sourceId().value();
        SourceCheck check = report.check();
        FetchStats stats = report.stats();
        String outcome = check.outcome().name().toLowerCase(Locale.ROOT);
        // A point span when the outcome is recorded (decision 22): the check's duration is comply.fetch.duration.
        Observation.createNotStarted("comply.source.check", observations).lowCardinalityKeyValue("source_id", id)
                .lowCardinalityKeyValue("outcome", outcome).highCardinalityKeyValue("request_key", check.requestKey())
                .observe(() -> { });
        Counter.builder("comply.source.checks").tag("source_id", id).tag("outcome", outcome).register(registry)
                .increment();
        if (check.outcome() != CheckOutcome.FAILED) {
            lastSuccess.computeIfAbsent(source.sourceId(), key -> {
                AtomicLong seconds = new AtomicLong();
                Gauge.builder("comply.source.last.success.timestamp", seconds, AtomicLong::get).baseUnit("seconds")
                        .tag("source_id", id).register(registry);
                return seconds;
            }).set(check.finishedAt().value().getEpochSecond());
        }
        Counter.builder("comply.fetch.bytes").baseUnit("bytes").tag("source_id", id).register(registry)
                .increment(stats.compressedBytes());
        Timer.builder("comply.fetch.duration").tag("source_id", id).register(registry).record(stats.duration());
        Counter.builder("comply.fetch.retries").tag("source_id", id).register(registry).increment(stats.retries());
        Counter.builder("comply.fetch.rate.limited").tag("source_id", id).register(registry)
                .increment(stats.rateLimitedWaits());
    }
}
