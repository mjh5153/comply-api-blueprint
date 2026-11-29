package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/** An explanation request that ends in an error code. The message is the code only, never any input text. */
@Implements({"SEC-06", "SCAN-22"})
public final class ExplanationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final ExplanationError error;
    private final Duration retryAfter;
    private final GateFinding finding;

    public ExplanationException(ExplanationError error) {
        this(error, null, null);
    }

    private ExplanationException(ExplanationError error, Duration retryAfter, GateFinding finding) {
        super(Objects.requireNonNull(error, "error").name());
        this.error = error;
        this.retryAfter = retryAfter;
        this.finding = finding;
    }

    public static ExplanationException of(ExplanationError error) {
        return new ExplanationException(error);
    }

    public static ExplanationException retryAfter(ExplanationError error, Duration retryAfter) {
        return new ExplanationException(error, Objects.requireNonNull(retryAfter, "retryAfter"), null);
    }

    /** EXPLANATION_REJECTED carrying the finding that refused the output. */
    public static ExplanationException rejected(GateFinding finding) {
        return new ExplanationException(ExplanationError.EXPLANATION_REJECTED, null,
                Objects.requireNonNull(finding, "finding"));
    }

    public ExplanationError error() {
        return error;
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }

    public Optional<GateFinding> finding() {
        return Optional.ofNullable(finding);
    }
}
