package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The outcome of one run: reason is null when the run staged its proposals. impactCounts has every ImpactClass in
 * enum order, zero when the run ended before change impact (RGW-API-10).
 */
@Implements({"ARCH-13", "INV-20", "RGW-API-10"})
public record RunResult(UUID runId, AgentRunState state, FailReason reason, List<UUID> proposalIds,
        Map<ImpactClass, Integer> impactCounts) {
    public RunResult {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(state, "state");
        proposalIds = List.copyOf(proposalIds);
        EnumMap<ImpactClass, Integer> counts = ChangeImpact.zeroCounts();
        counts.putAll(Objects.requireNonNull(impactCounts, "impactCounts"));
        impactCounts = Collections.unmodifiableMap(counts);
    }

    public RunOutcome outcome() {
        return RunOutcome.of(state, proposalIds);
    }
}
