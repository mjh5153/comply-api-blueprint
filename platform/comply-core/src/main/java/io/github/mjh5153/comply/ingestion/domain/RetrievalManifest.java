package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.net.URI;
import java.util.Objects;

/**
 * What was retrieved and how (DATA-07). It holds no body bytes, request headers, cookies or credentials. The
 * source-stated time and the retrieval time are different types, so one is never filled from the other (DEC-TIME).
 */
@Implements({"DATA-07", "DEC-TIME"})
public record RetrievalManifest(SourceId sourceId, String requestKey, URI requestUri, URI finalUri, int httpStatus,
        String etag, String lastModified, String contentType, long bytes, long compressedBytes, ContentHash sha256,
        RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, ContentHash registryHash,
        String fetcherVersion) {

    public RetrievalManifest {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestUri, "requestUri");
        Objects.requireNonNull(finalUri, "finalUri");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(retrievedAt, "retrievedAt");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
        Objects.requireNonNull(registryHash, "registryHash");
        Objects.requireNonNull(fetcherVersion, "fetcherVersion");
        if (httpStatus != 200) {
            throw new IllegalArgumentException("only a 200 response is stored");
        }
        if (bytes < 0 || compressedBytes < 0) {
            throw new IllegalArgumentException("byte counts must not be negative");
        }
    }

    public static RetrievalManifest of(SourceId sourceId, String requestKey, URI requestUri, FetchResult result,
            RecordedInstant retrievedAt, SourcePublishedTime sourceStatedAt, ContentHash registryHash,
            String fetcherVersion) {
        StagedContent content = result.content();
        return new RetrievalManifest(sourceId, requestKey, requestUri, result.finalUri(), result.httpStatus(),
                result.etag(), result.lastModified(), content.contentType(), content.bytes(),
                content.compressedBytes(), content.sha256(), retrievedAt, sourceStatedAt, registryHash,
                fetcherVersion);
    }
}
