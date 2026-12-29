package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Normalizer version 1 (spec §3, plan clarification 2). Text keys' string values, at any depth, in sorted-key order,
 * NFKC, lower-cased, every run of non-letters/digits to one space, trimmed, joined by one space. Everything else is
 * the "rest", serialized as compact sorted-key JSON. An unknown top-level key: no normalization (both null).
 */
@Implements({"RKG-17"})
final class UnitText {
    static final Set<String> TEXT_KEYS = Set.of("text", "heading", "term", "title", "prose");
    static final Set<String> KNOWN_KEYS = Set.of("text", "heading", "term", "title", "prose", "designator", "implicit",
            "element", "section", "subpart", "part", "authority", "source", "id", "name", "class", "group", "links",
            "props", "withdrawn", "guidelines", "label", "select", "last-modified", "oscal-version", "uuid", "version");
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    record Normalized(String text, ContentHash formatHash) {
    }

    private UnitText() {
    }

    static Normalized of(String kind, String bodyJson) {
        JsonNode body;
        try {
            body = JSON.readTree(bodyJson);
        } catch (JsonProcessingException e) {
            return new Normalized(null, null);
        }
        if (body == null || !body.isObject()) {
            return new Normalized(null, null);
        }
        for (Iterator<String> it = body.fieldNames(); it.hasNext(); ) {
            if (!KNOWN_KEYS.contains(it.next())) {
                return new Normalized(null, null);
            }
        }
        List<String> parts = new ArrayList<>();
        JsonNode rest = strip(body, false, parts);
        String text = parts.stream().map(UnitText::normalize).filter(s -> !s.isEmpty())
                .collect(Collectors.joining(" "));
        String restJson;
        try {
            restJson = JSON.writeValueAsString(JSON.convertValue(rest, Object.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return new Normalized(text, ContentHash.of((kind + "\n" + text + "\n" + restJson)
                .getBytes(StandardCharsets.UTF_8)));
    }

    /** Copy of node without text-key strings; their values are appended to parts in sorted-key, array order. */
    private static JsonNode strip(JsonNode node, boolean underTextKey, List<String> parts) {
        if (node.isTextual() && underTextKey) {
            parts.add(node.asText());
            return null;
        }
        if (node.isObject()) {
            ObjectNode out = JSON.createObjectNode();
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            Collections.sort(names);
            for (String name : names) {
                JsonNode child = strip(node.get(name), TEXT_KEYS.contains(name), parts);
                if (child != null) {
                    out.set(name, child);
                }
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = JSON.createArrayNode();
            for (JsonNode child : node) {
                JsonNode c = strip(child, underTextKey, parts);
                if (c != null) {
                    out.add(c);
                }
            }
            return out;
        }
        return node;
    }

    static String normalize(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
