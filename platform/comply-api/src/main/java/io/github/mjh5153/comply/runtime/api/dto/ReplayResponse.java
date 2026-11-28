package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import java.util.UUID;

/** The scan that was replayed and the outbox event written for it (SCAN-23). */
@Implements({"SCAN-23"})
public record ReplayResponse(UUID scanId, UUID eventId) {
}
