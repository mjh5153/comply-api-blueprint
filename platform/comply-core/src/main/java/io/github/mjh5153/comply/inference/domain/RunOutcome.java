package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/**
 * What a finished run means for the reviewer (RGW-API-10). Derived from the run, never stored: STAGED with at least
 * one proposal is PROPOSED, STAGED with none is NO_PROPOSALS, anything else is FAILED_CLOSED.
 */
@Implements({"RGW-API-10"})
public enum RunOutcome {
    PROPOSED("staged"), NO_PROPOSALS("staged_empty"), FAILED_CLOSED("failed_closed");

    private final String metricName;

    RunOutcome(String metricName) {
        this.metricName = metricName;
    }

    public static RunOutcome of(AgentRunState state, List<?> proposalIds) {
        if (state != AgentRunState.STAGED) {
            return FAILED_CLOSED;
        }
        return proposalIds.isEmpty() ? NO_PROPOSALS : PROPOSED;
    }

    /** The outcome tag on comply.agent.runs and the run observation; PROPOSED keeps the existing "staged". */
    public String metricName() {
        return metricName;
    }
}
