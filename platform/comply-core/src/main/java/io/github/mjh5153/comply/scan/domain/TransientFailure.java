package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/**
 * A failure worth retrying later: the dependency was slow or unavailable. The message is the code only, never a
 * cause, payload or credential (OBS-03); the relay and Pub/Sub own the retries (TEST-08).
 */
@Implements({"TEST-08", "OBS-03"})
public final class TransientFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String code;

    public TransientFailure(String code) {
        super(Objects.requireNonNull(code, "code"), null, false, false);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
