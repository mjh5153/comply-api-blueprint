package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;

/**
 * How one scan.requested delivery ended, with the HTTP status the push endpoint answers and the metric tag it records.
 * 204 acknowledges the message; 503 asks Pub/Sub to redeliver; 400 marks a poison message for the dead-letter topic.
 */
@Implements({"REL-06", "SCAN-16"})
public enum DeliveryOutcome {
    PROCESSED(204, "processed"),
    DUPLICATE(204, "duplicate"),
    /** Another worker holds the stage lease: redeliver later, and count it as the duplicate it is. */
    LEASE_HELD(503, "duplicate"),
    STALE(204, "stale"),
    POISON(400, "poison"),
    TRANSIENT(503, "transient"),
    PERMANENT(204, "permanent"),
    CANCELLED(204, "cancelled"),
    EXPIRED(204, "expired");

    private final int status;
    private final String metricTag;

    DeliveryOutcome(int status, String metricTag) {
        this.status = status;
        this.metricTag = metricTag;
    }

    public int status() {
        return status;
    }

    public String metricTag() {
        return metricTag;
    }
}
