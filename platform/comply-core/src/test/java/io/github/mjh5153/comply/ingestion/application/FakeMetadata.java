package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * The versions "JSON" in these tests is just an ISO date, or "none". The document stated time is set by the test.
 * The real parsing is tested in JacksonSourceMetadataReaderTest.
 */
final class FakeMetadata implements SourceMetadataReader {
    SourcePublishedTime documentStatedAt = SourcePublishedTime.unknown("not stated");

    @Override
    public SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException {
        try (InputStream in = versionsJson.open()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
            return text.equals("none") ? SourcePublishedTime.unknown("no amendment date")
                    : SourcePublishedTime.known(LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
    }

    @Override
    public SourcePublishedTime documentLastModified(StagedContent document) {
        return documentStatedAt;
    }
}
