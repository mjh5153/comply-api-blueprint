package io.github.mjh5153.comply.normalization.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationOutcome;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ParserVersion;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * One artifact's result for logs, spans and meters: identifiers, counts and fixed reasons only (OBS-03, OBS-07).
 * {@code errorType} is an exception's simple class name for INTERNAL_ERROR and UNRECORDED, never its message.
 */
@Implements({"OBS-07", "OBS-03"})
public record NormalizationReport(SourceId sourceId, String requestKey, ContentHash contentHash, ParserId parserId,
        ParserVersion parserVersion, NormalizationOutcome outcome, NormalizationFailure failure, int unitCount,
        Map<UnitKind, Integer> unitsByKind, Duration duration, String errorType) {
    public NormalizationReport {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(parserId, "parserId");
        Objects.requireNonNull(parserVersion, "parserVersion");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(duration, "duration");
        unitsByKind = Map.copyOf(unitsByKind);
    }
}
