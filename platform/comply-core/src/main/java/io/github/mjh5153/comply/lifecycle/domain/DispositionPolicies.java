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

    private DispositionPolicies() {
    }

    public static DispositionPolicies of(Map<DispositionPolicyId, String> raw) {
        DispositionPolicies policies = new DispositionPolicies();
        for (Map.Entry<DispositionPolicyId, String> e : raw.entrySet()) {
            String value = e.getValue();
            if (value == null || value.isBlank()) {
                continue;
            }
            Duration d;
            try {
                d = Duration.parse(value.trim());
            } catch (DateTimeException ex) {
                throw new IllegalArgumentException(e.getKey().id() + " must be an ISO-8601 duration");
            }
            if (d.isZero() || d.isNegative()) {
                throw new IllegalArgumentException(e.getKey().id() + " must be a positive duration");
            }
            policies.durations.put(e.getKey(), d);
        }
        return policies;
    }

    public Optional<Duration> duration(DispositionPolicyId id) {
        return Optional.ofNullable(durations.get(id));
    }
}
