package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A builder's output: units in document order (parents first), the source's own times and an edition note. */
@Implements({"FR-04", "NORM-10"})
public record NormalizedDocument(List<NormalizedUnit> units, SourcePublishedTime sourcePublished,
        SourceEffectiveTime sourceEffective, String editionNote) {
    public static final String ECFR_EDITION_NOTE = "eCFR editorial compilation; not the official legal edition";

    public NormalizedDocument {
        units = List.copyOf(units);
        Objects.requireNonNull(sourcePublished, "sourcePublished");
        Objects.requireNonNull(sourceEffective, "sourceEffective");
        if (units.isEmpty()) {
            throw new IllegalArgumentException("a document has at least one unit");
        }
        Set<String> seen = new HashSet<>();
        for (NormalizedUnit unit : units) {
            if (unit.parentLocator() != null && !seen.contains(unit.parentLocator())) {
                throw new IllegalArgumentException("parent must come before its child");
            }
            if (!seen.add(unit.locator())) {
                throw new IllegalArgumentException("duplicate locator");
            }
        }
    }

    public Map<UnitKind, Integer> countsByKind() {
        Map<UnitKind, Integer> counts = new EnumMap<>(UnitKind.class);
        for (NormalizedUnit unit : units) {
            counts.merge(unit.kind(), 1, Integer::sum);
        }
        return Collections.unmodifiableMap(counts);
    }
}
