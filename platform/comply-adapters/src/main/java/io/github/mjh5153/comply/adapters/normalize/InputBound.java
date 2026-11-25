package io.github.mjh5153.comply.adapters.normalize;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.LimitExceededException;
import io.github.mjh5153.comply.adapters.fetch.LimitedInputStream;
import java.io.InputStream;

/**
 * The 200 MB bound on one artifact's decompressed bytes, the same bound P2a stores under (TEST-06). Reuses the P2a
 * {@link LimitedInputStream}, so an oversized artifact fails on the read that crosses the bound.
 */
@Implements({"TEST-06"})
public final class InputBound {
    public static final long MAX_INPUT_BYTES = 209_715_200L;

    private InputBound() {
    }

    public static InputStream bounded(InputStream in, long maxBytes) {
        return new LimitedInputStream(in, maxBytes, "normalization input");
    }

    /** True when the bound was crossed; parsers wrap stream errors, so the whole cause chain is searched. */
    public static boolean exceeded(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof LimitExceededException) {
                return true;
            }
        }
        return false;
    }
}
