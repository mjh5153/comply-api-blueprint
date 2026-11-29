package io.github.mjh5153.comply.explanation.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.domain.ExplanationKey;
import io.github.mjh5153.comply.explanation.domain.ExplanationStatus;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.MonthUsage;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** The current tenant's stored explanations and monthly model usage (SCAN-22, SEC-06). */
@Implements({"SCAN-22", "SEC-06"})
public interface ExplanationStore {
    /**
     * Locks the tenant's usage row for this month (creating it), lapses expired leases, and runs the callback in one
     * transaction. A lapsed lease is charged {@code lapsedChargeTokens} and {@code lapsedChargeCostMicros}. The
     * callback returns its refusals as values: a thrown exception would roll the lapse back.
     */
    <T> T withUsageLock(YearMonth month, Instant now, Duration lease, long lapsedChargeTokens,
            long lapsedChargeCostMicros, Function<UsageWindow, T> work);

    /** The IN_PROGRESS or SUCCEEDED row for the key, if any. */
    Optional<StoredExplanation> live(ExplanationKey key);

    Optional<StoredExplanation> latestSucceeded(UUID scanId, String promptVersion, String modelId);

    /** Ends an IN_PROGRESS row. {@code usage} supplies the token counts stored on the row. */
    boolean finish(UUID explanationId, ExplanationStatus status, Optional<GateFinding> finding,
            Optional<String> bodyJson, ModelResponse usage, long costMicros, long latencyMs, Instant finishedAt);

    void addUsage(YearMonth month, long tokens, long costMicros);

    /** The view inside {@link #withUsageLock}. */
    interface UsageWindow {
        MonthUsage usage(Instant now);

        /** Inserts IN_PROGRESS; empty when the live key already exists. */
        Optional<UUID> reserve(ExplanationKey key, Instant createdAt);
    }
}
