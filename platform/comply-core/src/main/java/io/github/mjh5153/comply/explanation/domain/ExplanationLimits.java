package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Per-tenant explanation limits; the monthly checks reserve the call maximum for every call in flight (SEC-06). */
@Implements({"SEC-06"})
public record ExplanationLimits(int maxInFlight, int perMinute, int maxInputTokens, int maxOutputTokens,
        long monthlyTokens, long monthlyCostMicros) {

    public ExplanationLimits {
        if (maxInFlight < 1 || perMinute < 1 || maxInputTokens < 1 || maxOutputTokens < 1
                || monthlyTokens < 1 || monthlyCostMicros < 1) {
            throw new IllegalArgumentException("explanation limits must be positive");
        }
        if (maxOutputTokens > ModelRequest.MAX_OUTPUT_TOKENS) {
            throw new IllegalArgumentException("max-output-tokens exceeds " + ModelRequest.MAX_OUTPUT_TOKENS);
        }
    }

    public static int estimateInputTokens(String instructions, String inputJson) {
        long bytes = (long) instructions.getBytes(StandardCharsets.UTF_8).length
                + inputJson.getBytes(StandardCharsets.UTF_8).length;
        return (int) Math.min(Integer.MAX_VALUE, (bytes + 2) / 3);
    }

    public long callMaxTokens() {
        return (long) maxInputTokens + maxOutputTokens;
    }

    public long callMaxCostMicros(CostModel cost) {
        return cost.costMicros(maxInputTokens, maxOutputTokens);
    }

    /** The first limit the request breaks, in the order concurrency, rate, size, budget. */
    public Optional<ExplanationError> refusal(MonthUsage usage, int estimatedInputTokens, CostModel cost) {
        if (usage.inFlight() >= maxInFlight) {
            return Optional.of(ExplanationError.EXPLANATION_CONCURRENCY_LIMITED);
        }
        if (usage.lastMinute() >= perMinute) {
            return Optional.of(ExplanationError.EXPLANATION_RATE_LIMITED);
        }
        if (estimatedInputTokens > maxInputTokens) {
            return Optional.of(ExplanationError.EXPLANATION_TOO_LARGE);
        }
        long reserved = usage.inFlight() + 1L;
        if (usage.tokens() + reserved * callMaxTokens() > monthlyTokens
                || usage.costMicros() + reserved * callMaxCostMicros(cost) > monthlyCostMicros) {
            return Optional.of(ExplanationError.EXPLANATION_BUDGET_EXCEEDED);
        }
        return Optional.empty();
    }
}
