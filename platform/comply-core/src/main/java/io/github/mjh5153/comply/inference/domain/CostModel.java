package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

/** Micro-dollar cost of a model call, integer division (OBS-14, EVAL-07). */
@Implements({"OBS-14", "EVAL-07"})
public record CostModel(long inputMicrosPer1k, long outputMicrosPer1k) {
    public long costMicros(long inputTokens, long outputTokens) {
        return (inputTokens * inputMicrosPer1k + outputTokens * outputMicrosPer1k) / 1000;
    }
}
