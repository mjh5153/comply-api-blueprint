package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.util.List;
import java.util.Objects;

/** One request to the fetcher. Conditional values come from the last stored check of the same request (ING-08). */
@Implements({"ING-06", "ING-08"})
public record FetchRequest(URI uri, AllowRule allow, List<String> mimeTypes, int maxRequestsPerMinute, String etag,
        String lastModified) {

    public FetchRequest {
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(allow, "allow");
        mimeTypes = List.copyOf(Objects.requireNonNull(mimeTypes, "mimeTypes"));
        if (mimeTypes.isEmpty()) {
            throw new IllegalArgumentException("mimeTypes must not be empty");
        }
        if (maxRequestsPerMinute < 1 || maxRequestsPerMinute > 600) {
            throw new IllegalArgumentException("maxRequestsPerMinute must be between 1 and 600");
        }
        requireHeaderValue("etag", etag);
        requireHeaderValue("lastModified", lastModified);
    }

    public static FetchRequest of(SourceDefinition source, URI uri, String etag, String lastModified) {
        return new FetchRequest(uri, source.allow(), source.mimeTypes(), source.maxRequestsPerMinute(), etag,
                lastModified);
    }

    private static void requireHeaderValue(String field, String value) {
        if (value != null && (value.length() > 512 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)) {
            throw new IllegalArgumentException(field + " must be a single header line of at most 512 characters");
        }
    }
}
