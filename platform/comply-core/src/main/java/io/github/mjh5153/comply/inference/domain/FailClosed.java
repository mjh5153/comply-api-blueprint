package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** Stackless and message-free: carries only the reason (OBS-03). */
@Implements({"AGT-24", "INV-20"})
public final class FailClosed extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final FailReason reason;

    public FailClosed(FailReason reason) {
        super(null, null, false, false);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public FailReason reason() {
        return reason;
    }
}
