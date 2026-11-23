package io.github.mjh5153.comply.adapters.metadata;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/**
 * Stated times from the documents themselves (DEC-TIME). The eCFR versions response is small and read as a tree.
 * An OSCAL catalog is large, so it is streamed and reading stops at the model's top-level metadata, which OSCAL places
 * first. Content that is not JSON, or has no usable date, gives unknown.
 */
@Implements({"DEC-TIME", "FR-02"})
public final class JacksonSourceMetadataReader implements SourceMetadataReader {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonFactory factory = mapper.getFactory();

    @Override
    public SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException {
        JsonNode root;
        try (InputStream in = versionsJson.open()) {
            root = mapper.readTree(in);
        } catch (JsonProcessingException e) {
            return SourcePublishedTime.unknown("versions response is not JSON");
        }
        JsonNode date = root == null ? null : root.path("meta").path("latest_amendment_date");
        if (date == null || !date.isTextual()) {
            return SourcePublishedTime.unknown("versions response states no latest_amendment_date");
        }
        try {
            return SourcePublishedTime.known(LocalDate.parse(date.asText()).atStartOfDay().toInstant(ZoneOffset.UTC));
        } catch (DateTimeParseException e) {
            return SourcePublishedTime.unknown("latest_amendment_date is not an ISO date");
        }
    }

    @Override
    public SourcePublishedTime documentLastModified(StagedContent document) throws IOException {
        try (InputStream in = document.open(); JsonParser parser = factory.createParser(in)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return SourcePublishedTime.unknown("document is not a JSON object");
            }
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                if (parser.nextToken() != JsonToken.START_OBJECT) {
                    parser.skipChildren();
                    continue;
                }
                return modelLastModified(parser);
            }
            return SourcePublishedTime.unknown("document has no model object");
        } catch (JsonProcessingException e) {
            return SourcePublishedTime.unknown("document is not JSON");
        }
    }

    /** Positioned on the model's START_OBJECT; looks only at its direct {@code metadata} member. */
    private static SourcePublishedTime modelLastModified(JsonParser parser) throws IOException {
        while (parser.nextToken() == JsonToken.FIELD_NAME) {
            String name = parser.currentName();
            JsonToken value = parser.nextToken();
            if ("metadata".equals(name) && value == JsonToken.START_OBJECT) {
                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                    String field = parser.currentName();
                    JsonToken fieldValue = parser.nextToken();
                    if ("last-modified".equals(field) && fieldValue == JsonToken.VALUE_STRING) {
                        try {
                            return SourcePublishedTime.known(OffsetDateTime.parse(parser.getText()).toInstant());
                        } catch (DateTimeParseException e) {
                            return SourcePublishedTime.unknown("last-modified is not an RFC 3339 date-time");
                        }
                    }
                    parser.skipChildren();
                }
                return SourcePublishedTime.unknown("metadata has no last-modified");
            }
            parser.skipChildren();
        }
        return SourcePublishedTime.unknown("document has no metadata");
    }
}
