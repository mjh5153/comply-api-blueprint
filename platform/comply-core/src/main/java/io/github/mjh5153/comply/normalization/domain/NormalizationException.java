package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A normalization failure with its fixed reason. The message is the reason name only, never document content. */
@Implements({"OBS-07"})
public final class NormalizationException extends Exception {
    private final NormalizationFailure failure;

    public NormalizationException(NormalizationFailure failure) {
        super(Objects.requireNonNull(failure, "failure").name(), null, false, false);
        this.failure = failure;
    }

    public NormalizationFailure failure() {
        return failure;
    }
}
