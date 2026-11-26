package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** The message is the code only: never document text, SQL or a cause's message (OBS-03). */
@Implements({"SCAN-23", "AC-06", "OBS-03"})
public final class ReviewException extends RuntimeException {
    private final ReviewErrorCode code;

    public ReviewException(ReviewErrorCode code) {
        this(code, null);
    }

    public ReviewException(ReviewErrorCode code, Throwable cause) {
        super(Objects.requireNonNull(code, "code").name(), cause);
        this.code = code;
    }

    public ReviewErrorCode code() {
        return code;
    }
}
