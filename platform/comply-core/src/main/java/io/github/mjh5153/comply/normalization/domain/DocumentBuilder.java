package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** Pure, deterministic tree-to-units mapping for one parser (FR-04). */
@Implements({"FR-04"})
public interface DocumentBuilder {
    ParserId id();

    NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException;
}
