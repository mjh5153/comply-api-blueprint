package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Implements({"OBS-08"})
public interface ReviewMetricsSource {
    /** Oldest created_at among drafts in DRAFT_PARSED, VALIDATED and HUMAN_APPROVED; states with no draft are absent. */
    Map<DraftState, Instant> oldestUnpublished();

    /** published_at minus the draft's created_at for the current catalog version; empty before the first publication. */
    Optional<Duration> lastPublicationLag();
}
