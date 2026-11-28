package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;

/** Input checks shared by the context and scope value types; every failure is an IllegalArgumentException. */
@Implements({"DATA-31", "CTX-06"})
final class ScanText {
    /** The range PostgreSQL timestamptz stores with room to spare. */
    private static final Instant EARLIEST = Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("2200-01-01T00:00:00Z");

    private ScanText() {
    }

    /** Rejects NUL (which PostgreSQL text cannot hold) and unpaired surrogates (which JSON and UTF-8 cannot hold). */
    static String storable(String text, String what) {
        if (text == null) {
            throw new IllegalArgumentException(what + " is required");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 0) {
                throw new IllegalArgumentException(what + " holds a NUL character");
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    throw new IllegalArgumentException(what + " holds an unpaired surrogate");
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException(what + " holds an unpaired surrogate");
            }
        }
        return text;
    }

    /** Free text of 1..max characters with no control characters. */
    static String line(String text, int max, String what) {
        storable(text, what);
        if (text.isEmpty() || text.length() > max) {
            throw new IllegalArgumentException(what + " must be 1 to " + max + " characters");
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.getType(text.charAt(i)) == Character.CONTROL) {
                throw new IllegalArgumentException(what + " holds a control character");
            }
        }
        return text;
    }

    static Instant observed(Instant at, String what) {
        if (at == null) {
            throw new IllegalArgumentException(what + " is required");
        }
        if (at.isBefore(EARLIEST) || !at.isBefore(LATEST)) {
            throw new IllegalArgumentException(what + " is out of range");
        }
        return at;
    }

    /** One canonical field of a hash line: the separator, the escape and line breaks cannot be forged. */
    static String escaped(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\':
                    out.append("\\\\");
                    break;
                case '|':
                    out.append("\\|");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                default:
                    out.append(c);
            }
        }
        return out.toString();
    }
}
