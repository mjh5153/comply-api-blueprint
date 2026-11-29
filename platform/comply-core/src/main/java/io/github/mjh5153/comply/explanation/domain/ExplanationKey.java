package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/**
 * What one stored explanation is an explanation of: the scan, the exact result and evidence it read, and the prompt
 * and model that wrote it. A new prompt version or model is a new key, so an old explanation never answers it (INV-13).
 */
@Implements({"INV-13", "AGT-19"})
public record ExplanationKey(UUID scanId, ContentHash resultHash, ContentHash evidenceHash, String promptVersion,
                             String modelId) {
    public ExplanationKey {
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(resultHash, "resultHash");
        Objects.requireNonNull(evidenceHash, "evidenceHash");
        if (promptVersion == null || promptVersion.isBlank()) {
            throw new IllegalArgumentException("promptVersion must not be blank");
        }
        if (modelId == null || modelId.isBlank()) {
            throw new IllegalArgumentException("modelId must not be blank");
        }
    }
}
