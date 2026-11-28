package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.UUID;

/** The outbox rows the relay acts on (DEC-RELAY). */
@Implements({"DEC-RELAY", "DATA-37"})
public interface OutboxRelayRepository {
    /** A no-op when the row is already published. */
    void markPublished(UUID eventId, Instant at);
}
