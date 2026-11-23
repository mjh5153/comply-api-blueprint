package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Same semantics as JdbcSourceCheckRepository (verified there against PostgreSQL). Can be made to fail. */
final class InMemorySourceChecks implements SourceCheckRepository {
    final List<SourceCheck> rows = new ArrayList<>();
    SourceId failRecordsFor;

    @Override
    public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
        return rows.stream().anyMatch(r -> r.sourceId().equals(sourceId) && r.requestKey().equals(requestKey)
                && r.scheduledDate().equals(scheduledDate));
    }

    @Override
    public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
        return of(sourceId, requestKey).stream().filter(r -> r.outcome() == CheckOutcome.CHANGED_STORED)
                .max(Comparator.comparing(SourceCheck::scheduledDate))
                .map(r -> new StoredCheck(r.sha256(), r.etag(), r.lastModified(), r.sourceStatedAt()));
    }

    @Override
    public boolean record(SourceCheck check) {
        if (check.sourceId().equals(failRecordsFor)) {
            throw new IllegalStateException("database unavailable");
        }
        if (hasCheck(check.sourceId(), check.requestKey(), check.scheduledDate())) {
            return false;
        }
        return rows.add(check);
    }

    @Override
    public CheckHistory history(SourceId sourceId, String requestKey) {
        List<SourceCheck> ok = of(sourceId, requestKey).stream().filter(r -> r.outcome() != CheckOutcome.FAILED)
                .toList();
        LocalDate lastOkDay = ok.stream().map(SourceCheck::scheduledDate).max(Comparator.naturalOrder())
                .orElse(LocalDate.MIN);
        Instant lastOkAt = ok.stream().map(r -> r.finishedAt().value()).max(Comparator.naturalOrder()).orElse(null);
        int failures = (int) of(sourceId, requestKey).stream()
                .filter(r -> r.outcome() == CheckOutcome.FAILED && r.scheduledDate().isAfter(lastOkDay)).count();
        return new CheckHistory(lastOkAt, failures);
    }

    private List<SourceCheck> of(SourceId sourceId, String requestKey) {
        return rows.stream().filter(r -> r.sourceId().equals(sourceId) && r.requestKey().equals(requestKey)).toList();
    }
}
