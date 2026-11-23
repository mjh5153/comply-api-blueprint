package io.github.mjh5153.comply.ingestion.domain;

import java.net.URI;
import java.util.Objects;

/** A finished fetch: 200 with staged content, or 304 with none. Closing it deletes the staged content. */
public record FetchResult(int httpStatus, URI finalUri, String etag, String lastModified, StagedContent content,
        FetchStats stats) implements AutoCloseable {

    public FetchResult {
        Objects.requireNonNull(finalUri, "finalUri");
        Objects.requireNonNull(stats, "stats");
        etag = ValidatorValue.orNull(etag);
        lastModified = ValidatorValue.orNull(lastModified);
        if (httpStatus == 200 && content == null) {
            throw new IllegalArgumentException("a 200 result needs content");
        }
        if (httpStatus == 304 && content != null) {
            throw new IllegalArgumentException("a 304 result has no content");
        }
        if (httpStatus != 200 && httpStatus != 304) {
            throw new IllegalArgumentException("a fetch result is 200 or 304, not " + httpStatus);
        }
    }

    public boolean notModified() {
        return httpStatus == 304;
    }

    @Override
    public void close() {
        if (content != null) {
            content.close();
        }
    }
}
