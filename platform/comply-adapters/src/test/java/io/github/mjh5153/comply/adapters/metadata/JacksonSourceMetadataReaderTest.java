package io.github.mjh5153.comply.adapters.metadata;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.TempFileStagedContent;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"FR-02", "DEC-TIME"})
class JacksonSourceMetadataReaderTest {
    final JacksonSourceMetadataReader reader = new JacksonSourceMetadataReader();

    @TempDir
    Path dir;

    StagedContent fixture(String path, String contentType) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/" + path)) {
            return TempFileStagedContent.stage(dir, in, contentType, null);
        }
    }

    StagedContent text(String body) throws IOException {
        return TempFileStagedContent.stage(dir, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)),
                "text/plain", null);
    }

    @Test
    @Tag("FR-02")
    void FR02_theEcfrVersionsResponseGivesTheLatestAmendmentDateAsUtcMidnight() throws IOException {
        try (StagedContent versions = fixture("ecfr/versions-title-45-part-164.json", "application/json")) {
            assertThat(reader.ecfrLatestAmendment(versions))
                    .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-10-01T00:00:00Z")));
        }
        try (StagedContent noMeta = text("{\"content_versions\":[]}")) {
            assertThat(reader.ecfrLatestAmendment(noMeta).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
        try (StagedContent badDate = text("{\"meta\":{\"latest_amendment_date\":\"yesterday\"}}")) {
            assertThat(reader.ecfrLatestAmendment(badDate).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_theOscalLastModifiedIsTheStatedTimeAndAnythingElseIsUnknownNotNow() throws IOException {
        try (StagedContent catalog = fixture("oscal/nist-sp-800-53-r5-catalog-excerpt.json", "text/plain")) {
            assertThat(reader.documentLastModified(catalog))
                    .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-08-15T04:00:00Z")));
        }
        try (StagedContent xml = fixture("ecfr/full-title-45-part-164.xml", "application/xml")) {
            assertThat(reader.documentLastModified(xml).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
        try (StagedContent noField = text("{\"catalog\":{\"metadata\":{\"title\":\"x\"},\"groups\":[]}}")) {
            assertThat(reader.documentLastModified(noField).value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        }
        try (StagedContent late = text("{\"catalog\":{\"groups\":[{\"metadata\":{\"last-modified\":"
                + "\"2020-01-01T00:00:00Z\"}}],\"metadata\":{\"last-modified\":\"2026-01-01T00:00:00Z\"}}}")) {
            assertThat(reader.documentLastModified(late)).as("only the model's own metadata counts")
                    .isEqualTo(SourcePublishedTime.known(Instant.parse("2026-01-01T00:00:00Z")));
        }
    }
}
