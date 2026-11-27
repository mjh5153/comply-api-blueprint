package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A rendered prompt: fixed instructions plus labelled untrusted JSON, never concatenated (ARCH-17). */
@Implements({"ARCH-17"})
public record Rendered(String promptVersion, String instructions, String untrustedLabel, String untrustedJson) {
    public Rendered {
        Objects.requireNonNull(promptVersion, "promptVersion");
        Objects.requireNonNull(instructions, "instructions");
        Objects.requireNonNull(untrustedLabel, "untrustedLabel");
        Objects.requireNonNull(untrustedJson, "untrustedJson");
    }

    /** Never prints the prompt body (OBS-03). */
    @Override
    public String toString() {
        return "Rendered[promptVersion=" + promptVersion + "]";
    }
}
