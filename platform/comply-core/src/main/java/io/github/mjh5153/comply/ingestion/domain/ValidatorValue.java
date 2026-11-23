package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;

/**
 * An upstream ETag or Last-Modified is remote-controlled text. It is kept, stored and sent back only when it is at
 * most 512 characters of printable US-ASCII (0x20 to 0x7E); anything else is treated as absent, which only costs a
 * full download (ING-16, ING-08). The same limit is the {@code source_check.etag} and {@code last_modified} bound.
 */
@Implements({"ING-16", "ING-08"})
public final class ValidatorValue {
    public static final int MAX_LENGTH = 512;

    private ValidatorValue() {
    }

    /** The value itself when it conforms, otherwise null. An empty value is absent too. */
    public static String orNull(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_LENGTH) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return null;
            }
        }
        return value;
    }
}
