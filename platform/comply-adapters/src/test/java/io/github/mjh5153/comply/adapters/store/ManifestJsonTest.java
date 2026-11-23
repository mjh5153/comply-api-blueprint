package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"DATA-07", "DEC-TIME"})
class ManifestJsonTest {

    @TempDir
    Path dir;

    @Test
    @Tag("DATA-07")
    @Tag("DEC-TIME")
    void DATA07_DECTIME_theManifestHasExactlyTheListedFieldsAndAnUnknownSourceTimeIsNull() throws Exception {
        try (StagedContent content = StoreFixtures.staged(dir, "<x/>")) {
            RetrievalManifest known = StoreFixtures.manifestFor(content, "\"v1\"");
            JsonNode json = new ObjectMapper().readTree(ManifestJson.toJson(known));
            List<String> names = new ArrayList<>();
            json.fieldNames().forEachRemaining(names::add);
            assertThat(names).containsExactlyElementsOf(ManifestJson.FIELDS);
            assertThat(ManifestJson.FIELDS).containsExactly("sourceId", "requestKey", "requestUri", "finalUri",
                    "httpStatus", "etag", "lastModified", "contentType", "bytes", "compressedBytes", "sha256",
                    "retrievedAt", "sourceStatedAt", "sourceStatedAtUnknownReason", "registryHash", "fetcherVersion");
            assertThat(json.get("sha256").asText()).isEqualTo(content.sha256().value());
            assertThat(json.get("retrievedAt").asText()).isEqualTo("2026-11-22T08:00:05Z");
            assertThat(json.get("sourceStatedAt").asText()).isEqualTo("2026-10-01T00:00:00Z");
            assertThat(json.get("sourceStatedAtUnknownReason").isNull()).isTrue();

            RetrievalManifest unknown = new RetrievalManifest(known.sourceId(), known.requestKey(),
                    known.requestUri(), known.finalUri(), 200, null, null, known.contentType(), known.bytes(),
                    known.compressedBytes(), known.sha256(), known.retrievedAt(),
                    SourcePublishedTime.unknown("source states no date"), known.registryHash(),
                    known.fetcherVersion());
            JsonNode unknownJson = new ObjectMapper().readTree(ManifestJson.toJson(unknown));
            assertThat(unknownJson.get("sourceStatedAt").isNull()).isTrue();
            assertThat(unknownJson.get("sourceStatedAtUnknownReason").asText()).isEqualTo("source states no date");
            assertThat(unknownJson.get("etag").isNull()).isTrue();
        }
    }
}
