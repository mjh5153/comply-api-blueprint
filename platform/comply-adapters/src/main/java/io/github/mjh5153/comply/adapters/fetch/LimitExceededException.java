package io.github.mjh5153.comply.adapters.fetch;

import java.io.IOException;

/** A body grew past a fetch limit. An IOException so it surfaces from the read that crossed the limit. */
public final class LimitExceededException extends IOException {
    private static final long serialVersionUID = 1L;

    public LimitExceededException(String message) {
        super(message);
    }
}
