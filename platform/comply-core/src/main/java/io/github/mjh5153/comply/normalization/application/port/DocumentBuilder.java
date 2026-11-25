package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;

/** Pure, deterministic tree-to-units mapping for one parser (FR-04). */
@Implements({"FR-04"})
public interface DocumentBuilder {
    ParserId id();

    NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException;
}
