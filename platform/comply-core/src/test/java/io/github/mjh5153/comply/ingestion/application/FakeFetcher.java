package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Answers by exact URI. Unknown URIs fail the test loudly, so no test can depend on an unplanned request. */
final class FakeFetcher implements SourceFetcher {
    static final FetchStats ONE_ATTEMPT = new FetchStats(1, 0, 0, 10, Duration.ofMillis(5));

    private final Map<URI, Object> answers = new HashMap<>();
    final List<FetchRequest> requests = new ArrayList<>();
    final List<BytesStagedContent> served = new ArrayList<>();

    FakeFetcher ok(URI uri, String body, String contentType, String etag) {
        answers.put(uri, new Ok(body, contentType, etag, null));
        return this;
    }

    FakeFetcher okWithValidators(URI uri, String body, String contentType, String etag, String lastModified) {
        answers.put(uri, new Ok(body, contentType, etag, lastModified));
        return this;
    }

    FakeFetcher throwsRuntime(URI uri, RuntimeException failure) {
        answers.put(uri, failure);
        return this;
    }

    FakeFetcher notModified(URI uri) {
        answers.put(uri, Boolean.TRUE);
        return this;
    }

    FakeFetcher fails(URI uri, FailureClass failureClass, Integer status) {
        answers.put(uri, new FetchFailedException(failureClass, "HTTP " + status, status,
                new FetchStats(3, 2, 0, 0, Duration.ofSeconds(1)), null));
        return this;
    }

    @Override
    public FetchResult fetch(FetchRequest request) throws FetchFailedException {
        requests.add(request);
        Object answer = answers.get(request.uri());
        if (answer == null) {
            throw new AssertionError("unplanned request " + request.uri());
        }
        if (answer instanceof FetchFailedException failure) {
            throw failure;
        }
        if (answer instanceof RuntimeException failure) {
            throw failure;
        }
        if (answer instanceof Ok ok) {
            BytesStagedContent content = new BytesStagedContent(ok.body(), ok.contentType());
            served.add(content);
            return new FetchResult(200, request.uri(), ok.etag(), ok.lastModified(), content, ONE_ATTEMPT);
        }
        return new FetchResult(304, request.uri(), request.etag(), request.lastModified(), null, ONE_ATTEMPT);
    }

    private record Ok(String body, String contentType, String etag, String lastModified) {
    }
}
