package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Objects;
import java.util.UUID;

/** An unpublished outbox row as the relay reads it. Top level for ARCH-02; never prints the payload (OBS-03). */
@Implements({"DEC-RELAY", "DATA-37"})
public record PendingEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson) {
    public PendingEvent {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(payloadJson, "payloadJson");
    }

    @Override
    public String toString() {
        return "PendingEvent[eventId=" + eventId + ", eventType=" + eventType + ", schemaVersion=" + schemaVersion
                + "]";
    }
}
