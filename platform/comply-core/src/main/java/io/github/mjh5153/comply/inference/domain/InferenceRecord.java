package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.Objects;
import java.util.UUID;

/**
 * One model call's record: hashes, token counts, codes and versions, never the prompt or output (DATA-16, OBS-03).
 * A null failure means the call succeeded; a null outputHash means no output was received.
 */
@Implements({"AGT-21", "OBS-26", "OBS-14", "DATA-16"})
public record InferenceRecord(UUID inferenceId, UUID agentRunId, AgentStage stage, String unitLocator, String modelId,
        String promptVersion, ContentHash inputHash, ContentHash outputHash, String schemaName, Validation validation,
        FailReason failure, int inputTokens, int outputTokens, long latencyMs, long costMicros,
        RecordedInstant recordedAt) {
    public enum Validation { VALID, INVALID, NOT_RUN }

    public InferenceRecord {
        Objects.requireNonNull(inferenceId, "inferenceId");
        Objects.requireNonNull(agentRunId, "agentRunId");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(modelId, "modelId");
        Objects.requireNonNull(promptVersion, "promptVersion");
        Objects.requireNonNull(inputHash, "inputHash");
        Objects.requireNonNull(schemaName, "schemaName");
        Objects.requireNonNull(validation, "validation");
        Objects.requireNonNull(recordedAt, "recordedAt");
    }

    public boolean succeeded() {
        return failure == null;
    }
}
