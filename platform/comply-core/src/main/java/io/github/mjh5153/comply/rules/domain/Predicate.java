package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Applicability predicate AST, wire form predicate/1: {"schemaVersion":"predicate/1","root":node}. Ops: all, any,
 * not, fact.equals, fact.in, fact.exists, fact.atLeast, scope.includes, exception.
 */
@Implements({"FR-06", "AGT-14"})
public sealed interface Predicate {
    record All(List<Predicate> of) implements Predicate {
        public All {
            of = List.copyOf(of);
            if (of.isEmpty()) {
                throw new IllegalArgumentException("all needs at least one operand");
            }
        }
    }

    record Any(List<Predicate> of) implements Predicate {
        public Any {
            of = List.copyOf(of);
            if (of.isEmpty()) {
                throw new IllegalArgumentException("any needs at least one operand");
            }
        }
    }

    record Not(Predicate of) implements Predicate {
        public Not {
            Objects.requireNonNull(of, "of");
        }
    }

    /** value is a Boolean, a String or a BigDecimal. */
    record FactEquals(String fact, Object value) implements Predicate {
        public FactEquals {
            Objects.requireNonNull(fact, "fact");
            if (!(value instanceof Boolean || value instanceof String || value instanceof BigDecimal)) {
                throw new IllegalArgumentException("value must be a boolean, string or number");
            }
        }
    }

    record FactIn(String fact, List<String> values) implements Predicate {
        public static final int MAX_VALUES = 50;

        public FactIn {
            Objects.requireNonNull(fact, "fact");
            values = List.copyOf(values);
            if (values.isEmpty() || values.size() > MAX_VALUES) {
                throw new IllegalArgumentException("fact.in needs 1.." + MAX_VALUES + " values");
            }
        }
    }

    record FactExists(String fact) implements Predicate {
        public FactExists {
            Objects.requireNonNull(fact, "fact");
        }
    }

    record FactAtLeast(String fact, BigDecimal min) implements Predicate {
        public FactAtLeast {
            Objects.requireNonNull(fact, "fact");
            Objects.requireNonNull(min, "min");
        }
    }

    record ScopeIncludes(String locator) implements Predicate {
        public ScopeIncludes {
            Objects.requireNonNull(locator, "locator");
        }
    }

    /**
     * The rule does not apply when {@code unless} holds, per the exception text at {@code locator}. Legal only as the
     * root or a direct operand of {@code all}; the type check and the evaluator reject any other placement.
     */
    record ExceptionClause(String locator, Predicate unless) implements Predicate {
        public ExceptionClause {
            Objects.requireNonNull(locator, "locator");
            Objects.requireNonNull(unless, "unless");
        }
    }
}
