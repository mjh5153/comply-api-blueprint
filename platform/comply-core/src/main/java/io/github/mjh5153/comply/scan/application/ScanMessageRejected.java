package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;

/** A scan message that cannot be accepted. It carries the reason only, never the input. Top level for ARCH-02. */
@Implements({"DATA-38", "TEST-12"})
public final class ScanMessageRejected extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public enum Reason { MALFORMED, UNKNOWN_MAJOR, MISSING_MEMBER }

    private final Reason reason;

    public ScanMessageRejected(Reason reason) {
        super(reason.name(), null, false, false);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
