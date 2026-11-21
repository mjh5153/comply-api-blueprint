package io.github.mjh5153.comply.shared.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;

/** Writes in the caller's transaction. Returns false when eventId already exists (REL-02). */
@Implements({"REL-02", "DATA-19"})
public interface OutboxWriter {
    boolean enqueue(OutboxEvent event);
}
