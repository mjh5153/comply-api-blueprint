package io.github.mjh5153.comply.runtime.api.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ReviewMetricsSource;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Draft age by unpublished status and the last publication's lag, in seconds (OBS-08). Values are cached and refreshed
 * on a schedule, so a scrape never hits the database; a failed read keeps the last values.
 */
@Implements({"OBS-08"})
public final class ReviewGauges {
    private static final Logger LOG = LoggerFactory.getLogger(ReviewGauges.class);
    private static final List<DraftState> TRACKED = List.of(DraftState.DRAFT_PARSED, DraftState.VALIDATED,
            DraftState.HUMAN_APPROVED);

    private final ReviewMetricsSource source;
    private final Clock clock;
    private final Map<DraftState, AtomicReference<Double>> ages = new EnumMap<>(DraftState.class);
    private final AtomicReference<Double> lag = new AtomicReference<>(0.0);

    public ReviewGauges(ReviewMetricsSource source, MeterRegistry registry, Clock clock) {
        this.source = source;
        this.clock = clock;
        for (DraftState state : TRACKED) {
            AtomicReference<Double> value = new AtomicReference<>(0.0);
            ages.put(state, value);
            Gauge.builder("comply.review.draft.age", value, AtomicReference::get).baseUnit("seconds")
                    .tag("status", state.name().toLowerCase(Locale.ROOT)).register(registry);
        }
        Gauge.builder("comply.review.publication.lag", lag, AtomicReference::get).baseUnit("seconds").register(registry);
    }

    @Scheduled(fixedDelayString = "PT30S")
    public void refresh() {
        try {
            Map<DraftState, Instant> oldest = source.oldestUnpublished();
            Instant now = clock.instant();
            for (DraftState state : TRACKED) {
                Instant created = oldest.get(state);
                ages.get(state).set(created == null ? 0.0 : Math.max(0, Duration.between(created, now).toMillis()) / 1000.0);
            }
            source.lastPublicationLag().ifPresent(d -> lag.set(d.toMillis() / 1000.0));
        } catch (RuntimeException e) {
            LOG.warn("review gauge refresh failed", kv("event", "review_gauge_refresh_failed"),
                    kv("failure_reason", e.getClass().getSimpleName()));
        }
    }
}
