package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Collects a builder's units in document order and numbers siblings from 1. */
@Implements({"FR-04"})
final class UnitList {
    private final List<NormalizedUnit> units = new ArrayList<>();
    private final Set<String> locators = new HashSet<>();
    private final Map<String, Integer> children = new HashMap<>();

    /** The locator itself, or the first free {@code ~2}, {@code ~3}, … variant (eCFR rule R15). */
    String unique(String locator) {
        if (!locators.contains(locator)) {
            return locator;
        }
        int n = 2;
        while (locators.contains(locator + "~" + n)) {
            n++;
        }
        return locator + "~" + n;
    }

    void add(String locator, String parentLocator, UnitKind kind, Map<String, Object> body)
            throws NormalizationException {
        if (!locators.add(locator)) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
        int ordinal = children.merge(parentLocator == null ? "" : parentLocator, 1, Integer::sum);
        try {
            units.add(new NormalizedUnit(locator, parentLocator, ordinal, kind, body));
        } catch (IllegalArgumentException e) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }

    NormalizedDocument document(SourcePublishedTime published, SourceEffectiveTime effective, String editionNote)
            throws NormalizationException {
        try {
            return new NormalizedDocument(units, published, effective, editionNote);
        } catch (IllegalArgumentException e) {
            throw new NormalizationException(NormalizationFailure.UNIT_INVALID);
        }
    }
}
