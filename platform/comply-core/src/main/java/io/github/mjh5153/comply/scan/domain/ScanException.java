package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A scan-path refusal. The message is the code only: no input is ever echoed (OBS-03, DATA-32). */
@Implements({"SCAN-07", "OBS-03"})
public final class ScanException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final ScanError error;

    public ScanException(ScanError error) {
        super(Objects.requireNonNull(error, "error").code(), null, false, false);
        this.error = error;
    }

    public ScanError error() {
        return error;
    }
}
