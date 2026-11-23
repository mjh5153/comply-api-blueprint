package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;

/** The real repository, except that recording fails for the listed sources, as a lost database connection would. */
final class FailingSourceChecks implements SourceCheckRepository {
    private final SourceCheckRepository delegate;
    private final Set<SourceId> failRecordsFor;

    FailingSourceChecks(SourceCheckRepository delegate, Set<SourceId> failRecordsFor) {
        this.delegate = delegate;
        this.failRecordsFor = failRecordsFor;
    }

    @Override
    public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
        return delegate.hasCheck(sourceId, requestKey, scheduledDate);
    }

    @Override
    public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
        return delegate.lastStored(sourceId, requestKey);
    }

    @Override
    public boolean record(SourceCheck check) {
        if (failRecordsFor.contains(check.sourceId())) {
            throw new DataAccessResourceFailureException("injected record failure for " + check.sourceId().value());
        }
        return delegate.record(check);
    }

    @Override
    public CheckHistory history(SourceId sourceId, String requestKey) {
        return delegate.history(sourceId, requestKey);
    }
}
