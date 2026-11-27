package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** Thrown by ModelGateway adapters; message-free (OBS-03). */
@Implements({"INV-20", "OBS-03"})
public final class ModelCallException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public enum Kind { TIMEOUT, RATE_LIMITED, UNAVAILABLE, INVALID_RESPONSE, OVERSIZE }

    private final Kind kind;

    public ModelCallException(Kind kind) {
        super(null, null, false, false);
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    public Kind kind() {
        return kind;
    }

    public FailReason reason() {
        return kind == Kind.TIMEOUT ? FailReason.MODEL_TIMEOUT : FailReason.MODEL_ERROR;
    }
}
