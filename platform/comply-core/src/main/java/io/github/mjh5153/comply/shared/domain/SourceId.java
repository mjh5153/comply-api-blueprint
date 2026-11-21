package io.github.mjh5153.comply.shared.domain;

import java.util.regex.Pattern;

public record SourceId(String value) {
    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9][a-z0-9-]{1,62}$");

    public SourceId {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("source id must match " + FORMAT.pattern());
        }
    }

    public static SourceId of(String value) {
        return new SourceId(value);
    }
}
