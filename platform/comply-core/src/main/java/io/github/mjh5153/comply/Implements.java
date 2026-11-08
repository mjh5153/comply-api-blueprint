package io.github.mjh5153.comply;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks production code (or a test class whose existence is the requirement, e.g. TEST-11)
 * as fulfilling the listed requirement IDs from the spec register (Appendix A).
 * Read by comply-traceability-check from source; no runtime behaviour.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface Implements {
    String[] value();
}
