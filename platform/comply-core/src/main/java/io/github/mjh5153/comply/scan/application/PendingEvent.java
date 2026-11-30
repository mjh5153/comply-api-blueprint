package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * An unpublished outbox row as the relay reads it. Top level for ARCH-02; never prints the payload or the
 * traceparent (OBS-03). The traceparent is the W3C trace context of the request that wrote the row, or null (GCP-12).
 */
@Implements({"DEC-RELAY", "DATA-37", "GCP-12"})
public record PendingEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson,
                           String traceparent) {
    private static final Pattern TRACEPARENT = Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");

    public PendingEvent {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(payloadJson, "payloadJson");
        if (traceparent != null && !TRACEPARENT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException("traceparent is not W3C version 00");
        }
    }

    public PendingEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson) {
        this(tenantId, eventId, eventType, schemaVersion, payloadJson, null);
    }

    @Override
    public String toString() {
        return "PendingEvent[eventId=" + eventId + ", eventType=" + eventType + ", schemaVersion=" + schemaVersion
                + "]";
    }
}
