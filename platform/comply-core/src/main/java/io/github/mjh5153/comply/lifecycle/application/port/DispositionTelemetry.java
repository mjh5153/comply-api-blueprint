package io.github.mjh5153.comply.lifecycle.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.TenantId;

/** What a retention run reports: counts per policy and outcome, and the type (never the message) of a failure. */
@Implements({"DATA-14"})
public interface DispositionTelemetry {
    void records(DispositionPolicyId policy, DispositionOutcome outcome, long count);

    void tenantFailed(TenantId tenant, String failureType);

    /** The shared agent-record disposal failed. */
    default void catalogFailed(String failureType) {
    }
}
