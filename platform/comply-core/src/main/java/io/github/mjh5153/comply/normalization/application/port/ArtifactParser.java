package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.InputStream;

/** Turns one artifact's bytes into a neutral tree; one implementation per source format (ARCH-10, FR-04). */
@Implements({"ARCH-10", "FR-04"})
public interface ArtifactParser {
    ParserId id();

    /** Reads and closes nothing it was not given; the caller closes {@code in}. */
    ParsedSource parse(InputStream in) throws NormalizationException;
}
