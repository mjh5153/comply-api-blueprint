package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;

/** A context assertion's value: known, asserted unknown, or asserted absent. A fact with no assertion is a missing key. */
@Implements({"DEC-AST", "INV-09"})
public sealed interface FactValue permits FactValue.Known, FactValue.Unknown, FactValue.Absent {
    FactValue UNKNOWN = new Unknown();
    FactValue ABSENT = new Absent();

    static FactValue known(Object value) {
        return new Known(value);
    }

    /** value is a Boolean, a String or a BigDecimal, as in {@link Predicate.FactEquals}. */
    record Known(Object value) implements FactValue {
        public Known {
            if (!(value instanceof Boolean || value instanceof String || value instanceof BigDecimal)) {
                throw new IllegalArgumentException("value must be a boolean, string or number");
            }
        }
    }

    record Unknown() implements FactValue {
    }

    record Absent() implements FactValue {
    }
}
