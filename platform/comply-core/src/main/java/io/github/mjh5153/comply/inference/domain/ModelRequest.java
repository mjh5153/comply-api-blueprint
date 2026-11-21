package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

/** Bounded model invocation request (NFR-08). Top-level so port packages hold interfaces only (ARCH-02). */
@Implements({"NFR-08", "OBS-03"})
public record ModelRequest(String promptVersion, String modelId, String inputJson, int maxOutputTokens) {
    public static final int MAX_OUTPUT_TOKENS = 8192;

    public ModelRequest {
        if (maxOutputTokens < 1 || maxOutputTokens > MAX_OUTPUT_TOKENS) {
            throw new IllegalArgumentException("maxOutputTokens must be 1.." + MAX_OUTPUT_TOKENS);
        }
    }

    /** Never prints the prompt input (OBS-03). */
    @Override
    public String toString() {
        return "ModelRequest[promptVersion=" + promptVersion + ", modelId=" + modelId + ", maxOutputTokens="
                + maxOutputTokens + "]";
    }
}
