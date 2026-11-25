package io.github.mjh5153.comply.adapters.normalize.schema;

import com.networknt.schema.format.AbstractFormat;
import io.github.mjh5153.comply.Implements;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The JSON Schema {@code date-time} format as RFC 3339 §5.6 defines it. Unlike the library's built-in check it accepts
 * {@code -00:00}, the §4.3 "unknown local offset", which the pinned NIST catalog uses in its {@code last-modified}
 * values (FR-05, NORM-04). Fractional seconds may have any length; a missing offset is rejected.
 */
@Implements({"FR-05", "NORM-04"})
final class Rfc3339DateTimeFormat extends AbstractFormat {
    private static final Pattern SHAPE = Pattern.compile(
            "([0-9]{4})-([0-9]{2})-([0-9]{2})[Tt]([0-9]{2}):([0-9]{2}):([0-9]{2})(?:\\.[0-9]+)?"
                    + "(?:[Zz]|[+-]([0-9]{2}):([0-9]{2}))");

    Rfc3339DateTimeFormat() {
        super("date-time", "must be a valid RFC 3339 date-time");
    }

    @Override
    public boolean matches(String value) {
        Matcher m = SHAPE.matcher(value);
        if (!m.matches()) {
            return false;
        }
        try {
            LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        } catch (DateTimeException e) {
            return false;
        }
        boolean offsetOk = m.group(7) == null
                || (Integer.parseInt(m.group(7)) <= 23 && Integer.parseInt(m.group(8)) <= 59);
        return Integer.parseInt(m.group(4)) <= 23
                && Integer.parseInt(m.group(5)) <= 59
                && Integer.parseInt(m.group(6)) <= 60
                && offsetOk;
    }
}
