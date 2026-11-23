package io.github.mjh5153.comply.adapters.store;

import io.github.mjh5153.comply.adapters.fetch.TempFileStagedContent;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;

/** Builders shared by the store tests and the store contract. */
public final class StoreFixtures {
    public static final SourceId SOURCE = SourceId.of("ecfr-title45-hipaa");
    public static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));

    private StoreFixtures() {
    }

    public static StagedContent staged(Path dir, String body) throws IOException {
        return TempFileStagedContent.stage(dir, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
                "application/xml", null);
    }

    public static ArtifactKey keyFor(StagedContent content) {
        return new ArtifactKey("ecfr", SOURCE, content.sha256());
    }

    public static RetrievalManifest manifestFor(StagedContent content, String etag) {
        URI uri = URI.create("https://www.ecfr.gov/api/versioner/v1/full/2026-10-01/title-45.xml?part=164");
        return new RetrievalManifest(SOURCE, "part-164", uri, uri, 200, etag, "Thu, 01 Oct 2026 00:00:00 GMT",
                content.contentType(), content.bytes(), content.compressedBytes(), content.sha256(),
                new RecordedInstant(Instant.parse("2026-11-22T08:00:05Z")),
                SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z")), REGISTRY, "secure-fetcher/1");
    }
}
