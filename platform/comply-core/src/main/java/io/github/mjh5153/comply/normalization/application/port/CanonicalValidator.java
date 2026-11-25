package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParserId;

/** Validates every unit and the run metadata against the canonical schemas; fails with UNIT_INVALID (FR-05). */
@Implements({"FR-05"})
public interface CanonicalValidator {
    void validate(ParserId parser, NormalizedDocument document) throws NormalizationException;
}
