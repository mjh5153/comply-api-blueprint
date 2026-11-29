package io.github.mjh5153.comply.lifecycle.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** DATA-14: only an owner-supplied duration disposes anything; a bad duration refuses to start. */
@Implements({"DATA-14"})
class DispositionPoliciesTest {
    @Test
    @Tag("DATA-14")
    void DATA14_policyWithoutDurationDisposesNothing() {
        DispositionPolicies p = DispositionPolicies.of(Map.of(
                DispositionPolicyId.POL_OUTBOX, "P30D",
                DispositionPolicyId.POL_OPS_ATTEMPT, ""));
        assertEquals(Optional.of(Duration.ofDays(30)), p.duration(DispositionPolicyId.POL_OUTBOX));
        assertEquals(Optional.empty(), p.duration(DispositionPolicyId.POL_OPS_ATTEMPT));
        assertEquals(Optional.empty(), p.duration(DispositionPolicyId.POL_TENANT_RESULT));
    }

    @Test
    @Tag("DATA-14")
    void DATA14_unparseableOrNonPositiveDurationRefusesToStart() {
        assertThrows(IllegalArgumentException.class,
                () -> DispositionPolicies.of(Map.of(DispositionPolicyId.POL_OUTBOX, "thirty days")));
        assertThrows(IllegalArgumentException.class,
                () -> DispositionPolicies.of(Map.of(DispositionPolicyId.POL_OUTBOX, "PT0S")));
    }
}
