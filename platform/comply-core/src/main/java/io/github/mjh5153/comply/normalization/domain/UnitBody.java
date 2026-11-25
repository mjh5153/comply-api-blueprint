package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A unit's body as a neutral, deep-immutable tree with sorted keys, so output is deterministic (FR-04) and core needs
 * no JSON library. Values are String, Boolean, Long, List or Map only; adapters turn it into canonical JSON.
 */
@Implements({"FR-04", "DOM-01"})
public final class UnitBody {
    private UnitBody() {
    }

    public static Map<String, Object> of(Map<String, ?> body) {
        return copyMap(body);
    }

    private static Map<String, Object> copyMap(Map<?, ?> source) {
        TreeMap<String, Object> copy = new TreeMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("unit body keys must be strings");
            }
            copy.put(key, copyValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Object copyValue(Object value) {
        if (value instanceof String || value instanceof Boolean || value instanceof Long) {
            return value;
        }
        if (value instanceof Integer number) {
            return number.longValue();
        }
        if (value instanceof Map<?, ?> map) {
            return copyMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(copyValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        throw new IllegalArgumentException("unsupported unit body value: "
                + (value == null ? "null" : value.getClass().getSimpleName()));
    }
}
