package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Map;

/** Counts only: records per policy and outcome, tenants visited and held, deletions advanced (DATA-14, DATA-28). */
@Implements({"DATA-14", "DATA-28"})
public record RunSummary(Instant startedAt, Map<DispositionPolicyId, Map<DispositionOutcome, Long>> records,
        int tenantsVisited, int tenantsHeld, int deletionsAdvanced) {
}
