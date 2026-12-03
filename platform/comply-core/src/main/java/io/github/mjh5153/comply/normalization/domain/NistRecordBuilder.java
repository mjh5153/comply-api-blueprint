package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OSCAL catalog tree to units (NORM-05): the catalog metadata, each group, each control and enhancement with its
 * parameters, links and parts tree. Each part keeps only its own prose (NORM-06). Source times come only from the
 * catalog metadata (NORM-02).
 */
@Implements({"NORM-05", "NORM-06", "FR-04", "ARCH-10", "DOM-01"})
public final class NistRecordBuilder implements DocumentBuilder {
    private static final String CATALOG = "nist:catalog";
    private static final List<String> METADATA = List.of("title", "version", "oscal-version", "last-modified",
            "published");

    @Override
    public ParserId id() {
        return ParserId.OSCAL_CATALOG_JSON;
    }

    @Override
    public NormalizedDocument build(ParsedSource source, BuildContext context) throws NormalizationException {
        if (!(source instanceof ParsedSource.JsonDocument json) || !(json.root() instanceof Map<?, ?> root)
                || !(root.get("catalog") instanceof Map<?, ?> catalog)) {
            throw parseError();
        }
        Map<?, ?> metadata = map(catalog.get("metadata"));
        UnitList units = new UnitList();
        Map<String, Object> catalogBody = new LinkedHashMap<>();
        catalogBody.put("name", "catalog");
        catalogBody.put("uuid", string(catalog.get("uuid")));
        for (String key : METADATA) {
            if (metadata.get(key) != null) {
                catalogBody.put(key, neutral(metadata.get(key)));
            }
        }
        units.add(CATALOG, null, UnitKind.PART, catalogBody);
        for (Object group : list(catalog.get("groups"))) {
            group(units, map(group), CATALOG);
        }
        for (Object control : list(catalog.get("controls"))) {
            control(units, map(control), CATALOG, null, UnitKind.CONTROL);
        }
        SourcePublishedTime published = metadata.get("published") == null
                ? SourcePublishedTime.unknown("catalog states no published time")
                : SourcePublishedTime.known(instant(metadata.get("published")));
        SourceEffectiveTime effective = metadata.get("last-modified") == null
                ? SourceEffectiveTime.unknown("catalog states no last-modified time")
                : SourceEffectiveTime.known(instant(metadata.get("last-modified")));
        return units.document(published, effective, null);
    }

    private void group(UnitList units, Map<?, ?> group, String parent) throws NormalizationException {
        String id = string(group.get("id"));
        String locator = "nist:group/" + id;
        Map<String, Object> body = without(group, Set.of("parts", "controls", "groups"));
        body.put("name", "group");
        units.add(locator, parent, UnitKind.PART, body);
        // A group's parts (the PM family's overview) are child units, as a control's are: a PART body holds no parts.
        Map<String, Integer> unnamed = new HashMap<>();
        for (Object part : list(group.get("parts"))) {
            part(units, map(part), locator, locator, unnamed);
        }
        for (Object nested : list(group.get("groups"))) {
            group(units, map(nested), locator);
        }
        for (Object control : list(group.get("controls"))) {
            control(units, map(control), locator, id, UnitKind.CONTROL);
        }
    }

    private void control(UnitList units, Map<?, ?> control, String parent, String groupId, UnitKind kind)
            throws NormalizationException {
        String locator = "nist:" + string(control.get("id"));
        Map<String, Object> body = without(control, Set.of("params", "parts", "controls"));
        body.put("withdrawn", withdrawn(control));
        if (groupId != null) {
            body.put("group", groupId);
        }
        units.add(locator, parent, kind, body);
        for (Object param : list(control.get("params"))) {
            Map<?, ?> values = map(param);
            units.add(locator + "/" + string(values.get("id")), locator, UnitKind.PARAMETER, without(values, Set.of()));
        }
        Map<String, Integer> unnamed = new HashMap<>();
        for (Object part : list(control.get("parts"))) {
            part(units, map(part), locator, locator, unnamed);
        }
        for (Object enhancement : list(control.get("controls"))) {
            control(units, map(enhancement), locator, groupId, UnitKind.CONTROL_ENHANCEMENT);
        }
    }

    /** A part with an id is {@code <control>/<id>}; one without is {@code <parent>/~<name>.<n>} (n from 1). */
    private void part(UnitList units, Map<?, ?> part, String parent, String control, Map<String, Integer> unnamed)
            throws NormalizationException {
        String locator;
        if (part.get("id") != null) {
            locator = control + "/" + string(part.get("id"));
        } else {
            String name = string(part.get("name"));
            int n = unnamed.merge(parent + "|" + name, 1, Integer::sum);
            locator = parent + "/~" + name + "." + n;
        }
        units.add(locator, parent, UnitKind.PART, without(part, Set.of("parts")));
        for (Object child : list(part.get("parts"))) {
            part(units, map(child), locator, control, unnamed);
        }
    }

    private static boolean withdrawn(Map<?, ?> control) throws NormalizationException {
        for (Object prop : list(control.get("props"))) {
            Map<?, ?> values = map(prop);
            if ("status".equals(values.get("name")) && "withdrawn".equals(values.get("value"))) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> without(Map<?, ?> source, Set<String> excluded) throws NormalizationException {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!excluded.contains(entry.getKey()) && entry.getValue() != null) {
                result.put(string(entry.getKey()), neutral(entry.getValue()));
            }
        }
        return result;
    }

    private static Object neutral(Object value) throws NormalizationException {
        if (value instanceof String || value instanceof Boolean) {
            return value;
        }
        if (value instanceof BigDecimal number) {
            try {
                return number.longValueExact();
            } catch (ArithmeticException e) {
                return number.toPlainString();
            }
        }
        if (value instanceof Map<?, ?> map) {
            return without(map, Set.of());
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    result.add(neutral(item));
                }
            }
            return result;
        }
        throw parseError();
    }

    private static Instant instant(Object value) throws NormalizationException {
        try {
            return OffsetDateTime.parse(string(value)).toInstant();
        } catch (DateTimeParseException e) {
            throw parseError();
        }
    }

    private static Map<?, ?> map(Object value) throws NormalizationException {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw parseError();
    }

    private static List<?> list(Object value) throws NormalizationException {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return list;
        }
        throw parseError();
    }

    private static String string(Object value) throws NormalizationException {
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw parseError();
    }

    private static NormalizationException parseError() {
        return new NormalizationException(NormalizationFailure.PARSE_ERROR);
    }
}
