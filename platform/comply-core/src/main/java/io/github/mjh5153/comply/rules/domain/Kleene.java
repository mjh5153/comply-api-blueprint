package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;

/** Strong Kleene three-valued logic (DEC-AST). */
@Implements({"DEC-AST"})
public enum Kleene {
    TRUE, FALSE, UNKNOWN;

    public static Kleene of(boolean value) {
        return value ? TRUE : FALSE;
    }

    public Kleene and(Kleene other) {
        if (this == FALSE || other == FALSE) {
            return FALSE;
        }
        return this == TRUE && other == TRUE ? TRUE : UNKNOWN;
    }

    public Kleene or(Kleene other) {
        if (this == TRUE || other == TRUE) {
            return TRUE;
        }
        return this == FALSE && other == FALSE ? FALSE : UNKNOWN;
    }

    public Kleene not() {
        return this == UNKNOWN ? UNKNOWN : (this == TRUE ? FALSE : TRUE);
    }
}
