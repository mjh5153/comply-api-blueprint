package io.github.mjh5153.comply.adapters.normalize;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.CanonicalSchemaVersion;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The one JSON form of units and run metadata: keys sorted at every level, so the same document always gives the same
 * bytes (FR-04). Golden files use {@link #pretty}; the database body column uses {@link #compact} (TEST-02).
 */
@Implements({"FR-04", "TEST-02"})
public final class CanonicalJson {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final ObjectWriter PRETTY = MAPPER.writer(new DefaultPrettyPrinter()
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n")));
    private static final ObjectWriter COMPACT = MAPPER.writer();

    private CanonicalJson() {
    }

    public static Map<String, Object> unit(NormalizedUnit unit) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("locator", unit.locator());
        result.put("parentLocator", unit.parentLocator());
        result.put("ordinal", unit.ordinal());
        result.put("kind", unit.kind().name());
        result.put("body", unit.body());
        return result;
    }

    public static Map<String, Object> run(ParserId parser, NormalizedDocument document) {
        Map<String, Object> byKind = new TreeMap<>();
        for (Map.Entry<UnitKind, Integer> entry : document.countsByKind().entrySet()) {
            byKind.put(entry.getKey().name(), entry.getValue());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("parserId", parser.wireName());
        result.put("parserVersion", parser.currentVersion().value());
        result.put("canonicalSchemaVersion", CanonicalSchemaVersion.CURRENT.value());
        result.put("unitCount", document.units().size());
        result.put("unitsByKind", byKind);
        result.put("sourcePublished", time(document.sourcePublished().value()));
        result.put("sourceEffective", time(document.sourceEffective().value()));
        result.put("editionNote", document.editionNote());
        return result;
    }

    public static Map<String, Object> document(ParserId parser, NormalizedDocument document) {
        List<Object> units = new ArrayList<>();
        for (NormalizedUnit unit : document.units()) {
            units.add(unit(unit));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("run", run(parser, document));
        result.put("units", units);
        return result;
    }

    public static String pretty(Object value) {
        try {
            return PRETTY.writeValueAsString(value).replace("\r\n", "\n") + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("canonical JSON cannot be written", e);
        }
    }

    public static String compact(Object value) {
        try {
            return COMPACT.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("canonical JSON cannot be written", e);
        }
    }

    public static JsonNode tree(Object value) {
        return MAPPER.valueToTree(value);
    }

    private static Map<String, Object> time(KnownOrUnknown<Instant> value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof KnownOrUnknown.Known<Instant> known) {
            result.put("known", true);
            result.put("value", known.value().toString());
        } else {
            result.put("known", false);
            result.put("reason", ((KnownOrUnknown.Unknown<Instant>) value).reason());
        }
        return result;
    }
}
