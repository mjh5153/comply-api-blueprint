package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;

/** The model output is not an explanation/1 document. Carries no text from the output (OBS-03). */
@Implements({"AGT-20", "SCAN-22"})
public final class InvalidExplanationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public InvalidExplanationException() {
        super("INVALID_EXPLANATION");
    }
}
