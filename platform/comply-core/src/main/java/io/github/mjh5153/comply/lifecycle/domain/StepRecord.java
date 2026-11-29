package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

@Implements({"DATA-15", "DATA-26"})
public record StepRecord(DisposalStep step, StepOutcome outcome, long count, String note) {
    public StepRecord {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(outcome, "outcome");
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        note = note == null ? "" : note;
    }
}
