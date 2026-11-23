package io.github.mjh5153.comply.adapters.store;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The manifest's JSON form, built from an explicit field list so nothing is added by reflection: no body bytes, no
 * request headers, no cookies, no credentials (DATA-07). Times are ISO-8601 UTC.
 */
@Implements({"DATA-07", "DEC-TIME"})
public final class ManifestJson {
    public static final List<String> FIELDS = List.of("sourceId", "requestKey", "requestUri", "finalUri",
            "httpStatus", "etag", "lastModified", "contentType", "bytes", "compressedBytes", "sha256", "retrievedAt",
            "sourceStatedAt", "sourceStatedAtUnknownReason", "registryHash", "fetcherVersion");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ManifestJson() {
    }

    public static byte[] toJson(RetrievalManifest m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceId", m.sourceId().value());
        out.put("requestKey", m.requestKey());
        out.put("requestUri", m.requestUri().toString());
        out.put("finalUri", m.finalUri().toString());
        out.put("httpStatus", m.httpStatus());
        out.put("etag", m.etag());
        out.put("lastModified", m.lastModified());
        out.put("contentType", m.contentType());
        out.put("bytes", m.bytes());
        out.put("compressedBytes", m.compressedBytes());
        out.put("sha256", m.sha256().value());
        out.put("retrievedAt", m.retrievedAt().value().toString());
        if (m.sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> known) {
            out.put("sourceStatedAt", known.value().toString());
            out.put("sourceStatedAtUnknownReason", null);
        } else if (m.sourceStatedAt().value() instanceof KnownOrUnknown.Unknown<Instant> unknown) {
            out.put("sourceStatedAt", null);
            out.put("sourceStatedAtUnknownReason", unknown.reason());
        }
        out.put("registryHash", m.registryHash().value());
        out.put("fetcherVersion", m.fetcherVersion());
        if (!List.copyOf(out.keySet()).equals(FIELDS)) {
            throw new IllegalStateException("manifest fields drifted from FIELDS");
        }
        try {
            return MAPPER.writeValueAsBytes(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialize manifest", e);
        }
    }
}
