package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Objects;
import java.util.UUID;

/**
 * One normalization run of one stored artifact. Source times come only from the source; processedAt only from the
 * clock, and neither ever fills the other (NORM-02, INV-15, TEST-15). Lineage to the raw artifact is
 * (sourceId, requestKey, key.contentHash) (DATA-23).
 */
@Implements({"DOM-01", "NORM-02", "INV-15", "TEST-15", "DATA-23"})
public record NormalizationRun(UUID runId, SourceId sourceId, String requestKey, ReuseKey key,
        ContentHash registryHash, NormalizationStatus status, NormalizationFailure failureReason, int unitCount,
        SourcePublishedTime sourcePublished, SourceEffectiveTime sourceEffective, String editionNote,
        RecordedInstant processedAt) {
    private static final String NOT_NORMALIZED = "artifact not normalized";

    public NormalizationRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(registryHash, "registryHash");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(sourcePublished, "sourcePublished");
        Objects.requireNonNull(sourceEffective, "sourceEffective");
        Objects.requireNonNull(processedAt, "processedAt");
        if ((status == NormalizationStatus.FAILED) != (failureReason != null)) {
            throw new IllegalArgumentException("a reason is present exactly when the run failed");
        }
        if (status == NormalizationStatus.FAILED ? unitCount != 0 : unitCount < 1) {
            throw new IllegalArgumentException("a failed run has no units; a succeeded run has at least one");
        }
    }

    public static NormalizationRun succeeded(UUID runId, SourceId sourceId, String requestKey, ReuseKey key,
            ContentHash registryHash, NormalizedDocument document, RecordedInstant processedAt) {
        return new NormalizationRun(runId, sourceId, requestKey, key, registryHash, NormalizationStatus.SUCCEEDED,
                null, document.units().size(), document.sourcePublished(), document.sourceEffective(),
                document.editionNote(), processedAt);
    }

    public static NormalizationRun failed(UUID runId, SourceId sourceId, String requestKey, ReuseKey key,
            ContentHash registryHash, NormalizationFailure reason, RecordedInstant processedAt) {
        return new NormalizationRun(runId, sourceId, requestKey, key, registryHash, NormalizationStatus.FAILED,
                reason, 0, SourcePublishedTime.unknown(NOT_NORMALIZED), SourceEffectiveTime.unknown(NOT_NORMALIZED),
                null, processedAt);
    }
}
