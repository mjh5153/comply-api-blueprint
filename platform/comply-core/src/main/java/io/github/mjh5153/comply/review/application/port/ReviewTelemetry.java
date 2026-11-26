package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import java.util.UUID;
import java.util.function.Supplier;

/** Wraps one review action in a span, a log line and the outcome (OBS-08). Never sees document content. */
@Implements({"OBS-08"})
public interface ReviewTelemetry {
    ReviewResult observe(ReviewAction action, UUID draftId, String subjectRef, RejectReason reason,
                         Supplier<ReviewResult> work);
}
