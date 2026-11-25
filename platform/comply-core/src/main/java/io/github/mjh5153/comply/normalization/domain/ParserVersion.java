package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"ING-18"})
public record ParserVersion(int value) {
    public ParserVersion {
        if (value < 1) {
            throw new IllegalArgumentException("parser version must be at least 1");
        }
    }
}
