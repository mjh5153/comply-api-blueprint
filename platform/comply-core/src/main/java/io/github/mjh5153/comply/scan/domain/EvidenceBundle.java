package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The clause bodies one rule set cites in one catalog version, shared by every tenant. It holds catalog text only,
 * never tenant data. The key is the catalog version and the hash of the rule ids; it carries no locale (DEC-LOCALE).
 */
@Implements({"DEC-LOCALE", "ARCH-20"})
public record EvidenceBundle(CatalogVersionId catalog, ContentHash ruleSetHash, ContentHash bundleHash,
                             SortedMap<String, String> bodies, Instant createdAt) {
    public EvidenceBundle {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(ruleSetHash, "ruleSetHash");
        Objects.requireNonNull(bundleHash, "bundleHash");
        Objects.requireNonNull(createdAt, "createdAt");
        bodies = Collections.unmodifiableSortedMap(new TreeMap<>(bodies));
    }

    /** A bundle whose bundleHash is computed from its bodies. */
    public static EvidenceBundle of(CatalogVersionId catalog, List<UUID> ruleIds, SortedMap<String, String> bodies,
                                    Instant createdAt) {
        return new EvidenceBundle(catalog, ruleSetHashOf(ruleIds), bundleHashOf(catalog, bodies), bodies, createdAt);
    }

    /** {@code rule-set/1}, then one rule id per line in sorted order, so the order the rules arrive in is moot. */
    public static ContentHash ruleSetHashOf(List<UUID> ruleIds) {
        List<String> lines = new ArrayList<>();
        lines.add("rule-set/1");
        ruleIds.stream().map(UUID::toString).sorted().forEach(lines::add);
        return ContentHash.of(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
    }

    /** {@code evidence-bundle/1}, {@code catalog|<id>}, then {@code <locator>|<sha256 of body>} per locator in order. */
    public static ContentHash bundleHashOf(CatalogVersionId catalog, SortedMap<String, String> bodies) {
        List<String> lines = new ArrayList<>();
        lines.add("evidence-bundle/1");
        lines.add("catalog|" + catalog.value());
        bodies.forEach((locator, body) ->
                lines.add(locator + "|" + ContentHash.of(body.getBytes(StandardCharsets.UTF_8)).value()));
        return ContentHash.of(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
    }
}
