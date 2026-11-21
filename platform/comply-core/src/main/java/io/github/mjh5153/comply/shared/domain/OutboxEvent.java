package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Delivery mechanism, not the business record: small payload of references (DATA-19). */
@Implements({"DATA-19", "REC-01", "OBS-03"})
public record OutboxEvent(TenantId tenantId, UUID eventId, String eventType, int schemaVersion, String payloadJson,
                          Instant createdAt) {
    public static final int MAX_PAYLOAD_BYTES = 2048;
    private static final Pattern TYPE = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    public OutboxEvent {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (eventType == null || eventType.length() > 64 || !TYPE.matcher(eventType).matches()) {
            throw new IllegalArgumentException("eventType must be dotted lower-case, at most 64 characters");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1");
        }
        if (payloadJson == null || payloadJson.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("payload must be at most " + MAX_PAYLOAD_BYTES + " bytes");
        }
    }

    /** Never prints the tenant identifier or the payload (OBS-03). */
    @Override
    public String toString() {
        return "OutboxEvent[eventId=" + eventId + ", eventType=" + eventType + ", schemaVersion=" + schemaVersion
                + "]";
    }
}
