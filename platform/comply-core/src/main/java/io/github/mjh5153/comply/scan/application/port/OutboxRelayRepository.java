package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.PendingEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** The outbox rows the relay acts on (DEC-RELAY). */
@Implements({"DEC-RELAY", "DATA-37", "DEC-RELAY-ROLE"})
public interface OutboxRelayRepository {
    /** A no-op when the row is already published. Runs in the current tenant (the fast path). */
    void markPublished(UUID eventId, Instant at);

    /**
     * Across tenants, on the relay role: in one transaction, lock the oldest unpublished row created before
     * {@code now - minAge}, skipping rows other drains hold, call {@code publish}, then set published_at to
     * {@code now}. If {@code publish} throws the transaction rolls back and the exception propagates. Empty when
     * there is no such row.
     */
    Optional<PendingEvent> publishOldest(Duration minAge, Instant now, Consumer<PendingEvent> publish);

    /** The age of the oldest unpublished row, across tenants; empty when there is none. */
    Optional<Duration> oldestUnpublishedAge(Instant now);
}
