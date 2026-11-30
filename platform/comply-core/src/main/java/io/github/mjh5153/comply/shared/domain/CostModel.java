package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;

/** The one cost model: model tokens and runtime, in micro-dollars. Rates are configuration (OBS-14, OBS-16). */
@Implements({"OBS-14", "EVAL-07", "OBS-16"})
public record CostModel(long inputMicrosPer1k, long outputMicrosPer1k, long runtimeMicrosPerSecond) {
    public CostModel {
        if (inputMicrosPer1k < 0 || outputMicrosPer1k < 0 || runtimeMicrosPerSecond < 0) {
            throw new IllegalArgumentException("cost rates must not be negative");
        }
    }

    /** Token-only model, as the inference and explanation code built it before P5a. */
    public CostModel(long inputMicrosPer1k, long outputMicrosPer1k) {
        this(inputMicrosPer1k, outputMicrosPer1k, 0);
    }

    public long costMicros(long inputTokens, long outputTokens) {
        return (inputTokens * inputMicrosPer1k + outputTokens * outputMicrosPer1k) / 1000;
    }

    /** Runtime plus billable (output and thinking) tokens. */
    public long scanCostMicros(Duration runtime, long billableTokens) {
        return runtime.toMillis() * runtimeMicrosPerSecond / 1000 + billableTokens * outputMicrosPer1k / 1000;
    }
}
