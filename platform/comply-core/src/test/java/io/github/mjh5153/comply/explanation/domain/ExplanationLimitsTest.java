package io.github.mjh5153.comply.explanation.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-06"})
class ExplanationLimitsTest {
    private static final CostModel COST = new CostModel(300, 2500);
    private static final ExplanationLimits LIMITS = new ExplanationLimits(2, 5, 1000, 500, 10_000, 1_000_000);

    @Test
    @Tag("SEC-06")
    void SEC06_monthlyChecksReserveEveryInFlightCall() {
        long callMax = LIMITS.callMaxTokens();                               // 1500
        long monthTokensJustFits = 10_000 - 2 * callMax;                     // one in flight + this one
        assertEquals(Optional.empty(),
                LIMITS.refusal(new MonthUsage(monthTokensJustFits, 0, 1, 0), 900, COST));
        assertEquals(Optional.of(ExplanationError.EXPLANATION_BUDGET_EXCEEDED),
                LIMITS.refusal(new MonthUsage(monthTokensJustFits + 1, 0, 1, 0), 900, COST));
    }

    @Test
    @Tag("SEC-06")
    void SEC06_refusalOrderIsConcurrencyRateSizeBudget() {
        assertEquals(Optional.of(ExplanationError.EXPLANATION_CONCURRENCY_LIMITED),
                LIMITS.refusal(new MonthUsage(0, 0, 2, 99), 99_999, COST));
        assertEquals(Optional.of(ExplanationError.EXPLANATION_RATE_LIMITED),
                LIMITS.refusal(new MonthUsage(0, 0, 0, 5), 99_999, COST));
        assertEquals(Optional.of(ExplanationError.EXPLANATION_TOO_LARGE),
                LIMITS.refusal(new MonthUsage(0, 0, 0, 0), 1001, COST));
    }

    @Test
    @Tag("SEC-06")
    void SEC06_costBudgetUsesCallMaximumCost() {
        long callCost = COST.costMicros(1000, 500);
        assertEquals(Optional.of(ExplanationError.EXPLANATION_BUDGET_EXCEEDED),
                LIMITS.refusal(new MonthUsage(0, 1_000_000 - callCost + 1, 0, 0), 10, COST));
    }

    @Test
    @Tag("SEC-06")
    void SEC06_inputEstimateIsUtf8BytesOverThreeRoundedUp() {
        assertEquals(1, ExplanationLimits.estimateInputTokens("a", ""));
        assertEquals(2, ExplanationLimits.estimateInputTokens("abcd", ""));
        assertEquals(2, ExplanationLimits.estimateInputTokens("é", "é"));    // 4 bytes
    }

    @Test
    @Tag("SEC-06")
    void SEC06_limitsMustBePositiveAndOutputWithinModelMaximum() {
        assertThrows(IllegalArgumentException.class, () -> new ExplanationLimits(0, 5, 1000, 500, 1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new ExplanationLimits(1, 5, 1000, ModelRequest.MAX_OUTPUT_TOKENS + 1, 1, 1));
    }
}
