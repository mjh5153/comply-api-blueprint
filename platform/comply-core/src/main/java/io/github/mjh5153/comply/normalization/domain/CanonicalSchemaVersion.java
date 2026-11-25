package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.regex.Pattern;

/** The version of the canonical unit schemas; part of the reuse key (ING-18). */
@Implements({"ING-18"})
public record CanonicalSchemaVersion(String value) {
    // FORMAT must be initialized before CURRENT, whose construction validates against it.
    private static final Pattern FORMAT = Pattern.compile("^canonical/[1-9][0-9]{0,3}$");
    public static final CanonicalSchemaVersion CURRENT = new CanonicalSchemaVersion("canonical/1");

    public CanonicalSchemaVersion {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("schema version must match " + FORMAT.pattern());
        }
    }
}
