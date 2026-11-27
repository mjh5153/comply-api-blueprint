package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import java.util.Optional;
import java.util.UUID;

@Implements({"AGT-03", "AGT-26", "NORM-11"})
public interface EvidenceReader {
    /** The draft, its own run's units in document order, and the current published body of each of those locators. */
    Optional<DraftContext> load(UUID draftId);
}
