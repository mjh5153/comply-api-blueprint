package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.time.DateTimeException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * The owner-supplied retention durations. A policy with no duration disposes nothing (DATA-14, DATA-27): nothing here
 * has a default. A value that is set but unparseable or not positive refuses to start; the message names the policy and
 * never the value.
 */
@Implements({"DATA-14", "DATA-27"})
public final class DispositionPolicies {
    private final Map<DispositionPolicyId, Duration> durations = new EnumMap<>(DispositionPolicyId.class);

    private final Duration backupRetention;

    private DispositionPolicies(Duration backupRetention) {
        this.backupRetention = backupRetention;
    }

    public static DispositionPolicies of(Map<DispositionPolicyId, String> raw) {
        return of(raw, null);
    }

    /** As {@link #of(Map)}, with the owner-supplied backup retention (DATA-26); null or blank means unknown. */
    public static DispositionPolicies of(Map<DispositionPolicyId, String> raw, String backupRetention) {
        DispositionPolicies policies = new DispositionPolicies(parse("backup retention", backupRetention));
        for (Map.Entry<DispositionPolicyId, String> e : raw.entrySet()) {
            Duration d = parse(e.getKey().id(), e.getValue());
            if (d != null) {
                policies.durations.put(e.getKey(), d);
            }
        }
        return policies;
    }

    private static Duration parse(String name, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        Duration d;
        try {
            d = Duration.parse(value.trim());
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException(name + " must be an ISO-8601 duration");
        }
        if (d.isZero() || d.isNegative()) {
            throw new IllegalArgumentException(name + " must be a positive duration");
        }
        return d;
    }

    public Optional<Duration> backupRetention() {
        return Optional.ofNullable(backupRetention);
    }

    public Optional<Duration> duration(DispositionPolicyId id) {
        return Optional.ofNullable(durations.get(id));
    }
}
