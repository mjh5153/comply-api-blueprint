package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;

@Implements({"AGT-14", "DATA-34"})
public record FactDefinition(String factId, FactType type, List<String> allowedValues, int version, boolean provisional) {
    public FactDefinition {
        Objects.requireNonNull(factId, "factId");
        Objects.requireNonNull(type, "type");
        allowedValues = List.copyOf(allowedValues);
        if ((type == FactType.ENUM) != !allowedValues.isEmpty()) {
            throw new IllegalArgumentException("an ENUM fact, and only an ENUM fact, lists its values");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version must be >= 1");
        }
    }
}
