package io.github.mjh5153.comply.audit.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Append-only accountability record: references only, never copied content (DATA-20, OBS-25). */
@Implements({"DATA-20", "OBS-25", "REC-01", "OBS-03"})
public record AuditEvent(UUID auditId, Scope scope, String actorRef, String action, String targetType,
                         String targetRef, String targetVersion, AuditOutcome outcome, Instant occurredAt,
                         String traceRef) {
    private static final Pattern ACTION = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");

    public AuditEvent {
        Objects.requireNonNull(auditId, "auditId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(occurredAt, "occurredAt");
        bounded("actorRef", actorRef, 200, false);
        bounded("targetType", targetType, 64, false);
        bounded("targetRef", targetRef, 200, false);
        bounded("targetVersion", targetVersion, 64, true);
        bounded("traceRef", traceRef, 64, true);
        if (action == null || action.length() > 64 || !ACTION.matcher(action).matches()) {
            throw new IllegalArgumentException("action must be dotted lower-case, e.g. scan.accept");
        }
    }

    private static void bounded(String name, String value, int max, boolean nullable) {
        if (value == null) {
            if (nullable) {
                return;
            }
            throw new IllegalArgumentException(name + " is required");
        }
        if (value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(name + " must be 1.." + max + " characters");
        }
    }

    /** Never prints actor, target or tenant identifiers (OBS-03). */
    @Override
    public String toString() {
        return "AuditEvent[auditId=" + auditId + ", action=" + action + ", outcome=" + outcome + "]";
    }
}
