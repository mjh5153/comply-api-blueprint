package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Optional;

/** Per-run limits (INV-19, AGT-23). Each limit maps to its own {@link FailReason}. */
@Implements({"INV-19", "AGT-23"})
public record RunBudget(int maxUnits, int maxModelCalls, long maxTokens, Duration maxWallTime, long maxCostMicros) {
    public static final RunBudget DEFAULT = new RunBudget(25, 80, 400_000, Duration.ofSeconds(120), 2_000_000);

    /** The first limit exceeded, in declaration order. */
    public Optional<FailReason> exceeded(int units, int calls, long tokens, Duration elapsed, long costMicros) {
        if (units > maxUnits) {
            return Optional.of(FailReason.BUDGET_UNITS);
        }
        if (calls > maxModelCalls) {
            return Optional.of(FailReason.BUDGET_CALLS);
        }
        if (tokens > maxTokens) {
            return Optional.of(FailReason.BUDGET_TOKENS);
        }
        if (elapsed.compareTo(maxWallTime) > 0) {
            return Optional.of(FailReason.BUDGET_TIME);
        }
        if (costMicros > maxCostMicros) {
            return Optional.of(FailReason.BUDGET_COST);
        }
        return Optional.empty();
    }
}
