package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

/** Model output plus token usage. Top-level so port packages hold interfaces only (ARCH-02). */
@Implements({"NFR-08", "OBS-03", "DEC-THINKING-TOKENS"})
public record ModelResponse(String outputJson, int inputTokens, int outputTokens, int thinkingTokens) {

    public ModelResponse {
        if (inputTokens < 0 || outputTokens < 0 || thinkingTokens < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
    }

    public ModelResponse(String outputJson, int inputTokens, int outputTokens) {
        this(outputJson, inputTokens, outputTokens, 0);
    }

    /** Thinking tokens are billed as output (DEC-THINKING-TOKENS). */
    public int billableOutputTokens() {
        return Math.addExact(outputTokens, thinkingTokens);
    }

    /** Never prints the model output (OBS-03). */
    @Override
    public String toString() {
        return "ModelResponse[inputTokens=" + inputTokens + ", outputTokens=" + outputTokens
                + ", thinkingTokens=" + thinkingTokens + "]";
    }
}
