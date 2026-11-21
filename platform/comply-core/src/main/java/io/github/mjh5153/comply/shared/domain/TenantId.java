package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.UUID;

@Implements({"FR-12", "INV-06"})
public record TenantId(UUID value) {
    public TenantId {
        Objects.requireNonNull(value, "tenant id");
    }

    public static TenantId of(String value) {
        return new TenantId(UUID.fromString(value));
    }

    /** Redacted: a tenant id must never reach a log line or message by accident. Use value() deliberately. */
    @Override
    public String toString() {
        return "TenantId[redacted]";
    }
}
