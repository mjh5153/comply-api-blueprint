package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

@Implements({"AGT-14"})
public record PredicateFinding(Kind kind, String subject) {
    public enum Kind {
        FACT_UNDEFINED,
        TYPE_MISMATCH,
        VALUE_NOT_ALLOWED,
        LOCATOR_UNKNOWN,
        DEPTH_EXCEEDED,
        NODES_EXCEEDED,
        /** An exception node that is neither the root nor a direct operand of all (DEC-AST placement rule). */
        MISPLACED_EXCEPTION
    }

    public PredicateFinding {
        Objects.requireNonNull(kind, "kind");
    }
}
