package io.github.mjh5153.comply.runtime.api.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One span (comply.review, low-cardinality outcome only) and one JSON log line per review action (OBS-08). The subject
 * is logged only as its keyed hash; exceptions are never attached to the span or logged with a message (OBS-03).
 */
@Implements({"OBS-08", "OBS-03"})
public final class MicrometerReviewTelemetry implements ReviewTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(MicrometerReviewTelemetry.class);

    private final ObservationRegistry registry;
    private final TenantRefHasher hasher;

    public MicrometerReviewTelemetry(ObservationRegistry registry, TenantRefHasher hasher) {
        this.registry = registry;
        this.hasher = hasher;
    }

    @Override
    public ReviewResult observe(ReviewAction action, UUID draftId, String subjectRef, RejectReason reason,
                                Supplier<ReviewResult> work) {
        long start = System.nanoTime();
        Observation observation = Observation.start("comply.review", registry);
        String outcome = "ERROR";
        try (Observation.Scope scope = observation.openScope()) {
            ReviewResult result = work.get();
            outcome = result.outcome().name();
            return result;
        } catch (ReviewException e) {
            outcome = e.code().name();
            throw e;
        } finally {
            observation.lowCardinalityKeyValue("outcome", outcome.toLowerCase(Locale.ROOT));
            observation.stop();
            LOG.info("review action completed",
                    kv("event", "review_action"),
                    kv("review_action", action.name()),
                    kv("draft_id", draftId.toString()),
                    kv("subject_ref", hasher.refForSubject(subjectRef)),
                    kv("outcome", outcome),
                    kv("reason", reason == null ? "" : reason.name()),
                    kv("duration_ms", (System.nanoTime() - start) / 1_000_000));
        }
    }
}
