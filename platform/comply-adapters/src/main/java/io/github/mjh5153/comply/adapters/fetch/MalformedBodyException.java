package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;

/** The body's content encoding could not be decoded (not gzip, or truncated gzip). Not a transport failure. */
@Implements({"ING-10"})
public final class MalformedBodyException extends IOException {
    private static final long serialVersionUID = 1L;

    public MalformedBodyException(String message, Throwable cause) {
        super(message, cause);
    }
}
