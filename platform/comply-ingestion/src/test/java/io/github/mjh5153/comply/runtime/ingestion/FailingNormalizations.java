package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.dao.DataAccessResourceFailureException;

/** The real repository, except that every call fails while the switch is on, or throws the Error once one is set. */
final class FailingNormalizations implements NormalizationRepository {
    private final NormalizationRepository delegate;
    private final AtomicBoolean failing;
    private final AtomicReference<Error> error;

    FailingNormalizations(NormalizationRepository delegate, AtomicBoolean failing,
            AtomicReference<Error> error) {
        this.delegate = delegate;
        this.failing = failing;
        this.error = error;
    }

    private void check() {
        if (error.get() != null) {
            throw error.get();
        }
        if (failing.get()) {
            throw new DataAccessResourceFailureException("injected normalization repository failure");
        }
    }

    @Override
    public boolean hasSucceeded(ReuseKey key) {
        check();
        return delegate.hasSucceeded(key);
    }

    @Override
    public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
        check();
        return delegate.recordSuccess(run, document);
    }

    @Override
    public void recordFailure(NormalizationRun run) {
        check();
        delegate.recordFailure(run);
    }

    @Override
    public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        check();
        return delegate.advanceDraft(draftId, expectedVersion, from, to);
    }

    @Override
    public Optional<CatalogDraft> draftFor(UUID runId) {
        check();
        return delegate.draftFor(runId);
    }
}
