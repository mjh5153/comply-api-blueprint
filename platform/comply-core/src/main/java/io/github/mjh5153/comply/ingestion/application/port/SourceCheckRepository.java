package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.LocalDate;
import java.util.Optional;

/** Insert-only run state. One finished outcome per source, request and scheduled date (ING-04, REL-01). */
@Implements({"ING-04", "ING-16", "REL-01"})
public interface SourceCheckRepository {
    boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate);

    Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey);

    /** Returns false, and changes nothing, when the request already has an outcome for that date. */
    boolean record(SourceCheck check);

    CheckHistory history(SourceId sourceId, String requestKey);
}
