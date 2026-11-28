package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.AcceptCommand;
import io.github.mjh5153.comply.scan.application.AcceptOutcome;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.util.Optional;
import java.util.UUID;

/** Scans of the current tenant. accept is one transaction; update is a compare-and-set on the version (SCAN-15). */
@Implements({"SCAN-12", "SCAN-13", "SCAN-15", "REL-11"})
public interface ScanRepository {
    AcceptOutcome accept(AcceptCommand command);

    Optional<Scan> find(UUID scanId);

    /** False when the stored version is not expectedVersion. */
    boolean update(Scan next, long expectedVersion);

    /** A plain insert of one outbox row in the current tenant (replay, REL-06). */
    void insertOutbox(OutboxEvent event);
}
