package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;

/** The explanation error codes and their HTTP statuses (Global Constraints, Errors). */
@Implements({"SEC-06", "SCAN-22"})
public enum ExplanationError {
    NOT_FOUND(404),
    SCAN_NOT_COMPLETED(409),
    EXPLANATION_IN_PROGRESS(409),
    EXPLANATION_CONCURRENCY_LIMITED(429),
    EXPLANATION_RATE_LIMITED(429),
    EXPLANATION_TOO_LARGE(422),
    EXPLANATION_BUDGET_EXCEEDED(429),
    EXPLANATION_REJECTED(422),
    EXPLANATION_NOT_FOUND(404),
    MODEL_UNAVAILABLE(503);

    private final int status;

    ExplanationError(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }
}
