package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** Per-field categorical confidence; never a single numeric score (DATA-34, EVAL-15). */
@Implements({"DATA-34"})
public record Confidence(ConfidenceLevel predicate, ConfidenceLevel citation) {
    public Confidence {
        Objects.requireNonNull(predicate, "predicate");
        Objects.requireNonNull(citation, "citation");
    }
}
