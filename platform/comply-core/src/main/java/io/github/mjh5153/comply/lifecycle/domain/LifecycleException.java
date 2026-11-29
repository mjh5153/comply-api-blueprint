package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A lifecycle request that ends in an error code. The message is the code only, never any input. */
@Implements({"DATA-14", "DEC-DISPOSER-ROLE"})
public final class LifecycleException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final LifecycleError error;

    public LifecycleException(LifecycleError error) {
        super(Objects.requireNonNull(error, "error").name());
        this.error = error;
    }

    public LifecycleError error() {
        return error;
    }
}
