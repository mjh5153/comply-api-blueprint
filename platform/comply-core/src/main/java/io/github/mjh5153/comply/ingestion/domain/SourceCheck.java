package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.net.URI;
import java.time.LocalDate;
import java.util.Objects;

/**
 * One finished check of one request on one scheduled date: a {@code source_check} row. The source-stated time comes
 * only from the source and is unknown when the source states none; it is never derived from the retrieval time
 * (DEC-TIME).
 */
@Implements({"DEC-TIME", "ING-04"})
public record SourceCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate, URI requestUri,
        CheckOutcome outcome, FailureClass failureClass, String failureDetail, ContentHash sha256, Long bytes,
        Integer httpStatus, String etag, String lastModified, int attempts, ContentHash registryHash,
        RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, RecordedInstant startedAt,
        RecordedInstant finishedAt) {

    public SourceCheck {
        Objects.requireNonNull(sourceId, "sourceId");
        if (requestKey == null || !requestKey.matches("^[a-z0-9][a-z0-9-]{0,62}$")) {
            throw new IllegalArgumentException("requestKey must be a lower-case token");
        }
        Objects.requireNonNull(scheduledDate, "scheduledDate");
        Objects.requireNonNull(requestUri, "requestUri");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(registryHash, "registryHash");
        Objects.requireNonNull(retrievedAt, "retrievedAt");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(finishedAt, "finishedAt");
        if ((outcome == CheckOutcome.FAILED) != (failureClass != null)) {
            throw new IllegalArgumentException("a failure class is required for FAILED and only for FAILED");
        }
        if (outcome != CheckOutcome.FAILED && failureDetail != null) {
            throw new IllegalArgumentException("only FAILED has a failure detail");
        }
        if (outcome == CheckOutcome.CHANGED_STORED && (sha256 == null || bytes == null)) {
            throw new IllegalArgumentException("CHANGED_STORED needs sha256 and bytes");
        }
        if (attempts < 0 || (outcome != CheckOutcome.UNCHANGED && attempts < 1)) {
            throw new IllegalArgumentException("a fetched or failed check has at least one attempt");
        }
        if (finishedAt.value().isBefore(startedAt.value())) {
            throw new IllegalArgumentException("finishedAt is before startedAt");
        }
        etag = ValidatorValue.orNull(etag);
        lastModified = ValidatorValue.orNull(lastModified);
        failureDetail = failureDetail == null ? null : FetchFailedException.bounded(failureDetail);
    }

    public static SourceCheck unchanged(SourceId sourceId, String requestKey, LocalDate scheduledDate, URI requestUri,
            ContentHash lastSha256, Integer httpStatus, String etag, String lastModified, int attempts,
            ContentHash registryHash, RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt,
            RecordedInstant startedAt, RecordedInstant finishedAt) {
        return new SourceCheck(sourceId, requestKey, scheduledDate, requestUri, CheckOutcome.UNCHANGED, null, null,
                lastSha256, null, httpStatus, etag, lastModified, attempts, registryHash, retrievedAt, sourceStatedAt,
                startedAt, finishedAt);
    }

    public static SourceCheck changedStored(SourceId sourceId, String requestKey, LocalDate scheduledDate,
            URI requestUri, ContentHash sha256, Long bytes, int httpStatus, String etag, String lastModified,
            int attempts, ContentHash registryHash, RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt,
            RecordedInstant startedAt, RecordedInstant finishedAt) {
        return new SourceCheck(sourceId, requestKey, scheduledDate, requestUri, CheckOutcome.CHANGED_STORED, null,
                null, sha256, bytes, httpStatus, etag, lastModified, attempts, registryHash, retrievedAt,
                sourceStatedAt, startedAt, finishedAt);
    }

    public static SourceCheck failed(SourceId sourceId, String requestKey, LocalDate scheduledDate, URI requestUri,
            FailureClass failureClass, String failureDetail, Integer httpStatus, int attempts,
            ContentHash registryHash, RecordedInstant retrievedAt, RecordedInstant startedAt,
            RecordedInstant finishedAt) {
        return new SourceCheck(sourceId, requestKey, scheduledDate, requestUri, CheckOutcome.FAILED,
                Objects.requireNonNull(failureClass, "failureClass"), failureDetail, null, null, httpStatus, null,
                null, attempts, registryHash, retrievedAt, SourcePublishedTime.unknown("check failed"), startedAt,
                finishedAt);
    }
}
