package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/** Builders for source_check rows. Each test uses a fresh source id, so tests share the container safely. */
final class SourceChecks {
    static final URI URI_164 = URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164");
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));

    private SourceChecks() {
    }

    static SourceId freshSource() {
        return SourceId.of("it-" + UUID.randomUUID().toString().substring(0, 8));
    }

    static RecordedInstant at(LocalDate day) {
        return new RecordedInstant(day.atTime(8, 0).toInstant(ZoneOffset.UTC));
    }

    static SourceCheck stored(SourceId source, LocalDate day, String body, String etag, SourcePublishedTime stated) {
        return SourceCheck.changedStored(source, "part-164", day, URI_164,
                ContentHash.of(body.getBytes(StandardCharsets.UTF_8)), (long) body.length(), 200, etag,
                "Thu, 01 Oct 2026 00:00:00 GMT", 1, REGISTRY, at(day), stated, at(day), at(day));
    }

    static SourceCheck unchanged(SourceId source, LocalDate day) {
        return SourceCheck.unchanged(source, "part-164", day, URI_164, null, 304, null, null, 1, REGISTRY, at(day),
                SourcePublishedTime.unknown("not modified"), at(day), at(day));
    }

    static SourceCheck failed(SourceId source, LocalDate day) {
        return SourceCheck.failed(source, "part-164", day, URI_164, FailureClass.TRANSIENT, "HTTP 503", 503, 3,
                REGISTRY, at(day), at(day), at(day));
    }

    static SourcePublishedTime stated(String instant) {
        return SourcePublishedTime.known(Instant.parse(instant));
    }
}
