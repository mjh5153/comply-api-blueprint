package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.Optional;
import java.util.UUID;

/** Runs, units and drafts. Implementations throw unchecked exceptions when the database fails. */
@Implements({"INV-11", "REL-07", "DATA-10", "DATA-23", "NORM-03"})
public interface NormalizationRepository {
    boolean hasSucceeded(ReuseKey key);

    /**
     * In one transaction: the SUCCEEDED run, every unit and a DRAFT_PARSED draft. Returns the draft, or empty when a
     * SUCCEEDED run with the same key already exists (another execution won; nothing was written).
     */
    Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document);

    void recordFailure(NormalizationRun run);

    /** Compare-and-set on the draft's version; false when the version or state moved, or the move is not allowed. */
    boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to);

    Optional<CatalogDraft> draftFor(UUID runId);
}
