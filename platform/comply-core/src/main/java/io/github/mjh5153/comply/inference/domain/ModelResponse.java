package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

/** Model output plus token usage. Top-level so port packages hold interfaces only (ARCH-02). */
@Implements({"NFR-08", "OBS-03"})
public record ModelResponse(String outputJson, int inputTokens, int outputTokens) {

    /** Never prints the model output (OBS-03). */
    @Override
    public String toString() {
        return "ModelResponse[inputTokens=" + inputTokens + ", outputTokens=" + outputTokens + "]";
    }
}
