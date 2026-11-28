package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ScopeSelection;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The regulations a scan covers (by locator prefix, DEC-SCOPE-SEL) and the entities, systems and so on in or out of
 * it (CTX-03), pinned to one context version. Immutable; a change is a new version.
 */
@Implements({"CTX-03", "DEC-SCOPE-SEL"})
public record AssessmentScopeVersion(TenantId tenantId, UUID scopeVersionId, UUID contextVersionId, UUID supersedes,
                                     List<String> includedPrefixes, List<String> excludedPrefixes,
                                     List<ScopeItem> items, ContentHash contentHash, Instant createdAt) {
    public static final int MAX_PREFIXES = 50;
    public static final int MAX_ITEMS = 200;

    private static final Pattern PREFIX = Pattern.compile("^[a-z0-9][a-z0-9:._()-]{0,199}$");

    public AssessmentScopeVersion {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(scopeVersionId, "scopeVersionId");
        Objects.requireNonNull(contextVersionId, "contextVersionId");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(createdAt, "createdAt");
        createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        includedPrefixes = includedPrefixes.stream().sorted().toList();
        excludedPrefixes = excludedPrefixes.stream().sorted().toList();
        items = List.copyOf(items);
        if (includedPrefixes.isEmpty() || includedPrefixes.size() > MAX_PREFIXES
                || excludedPrefixes.size() > MAX_PREFIXES) {
            throw new IllegalArgumentException("a scope includes 1 to " + MAX_PREFIXES + " and excludes at most "
                    + MAX_PREFIXES + " regulation prefixes");
        }
        Set<String> seen = new HashSet<>();
        for (List<String> prefixes : List.of(includedPrefixes, excludedPrefixes)) {
            for (String prefix : prefixes) {
                if (prefix == null || !PREFIX.matcher(prefix).matches()) {
                    throw new IllegalArgumentException("not a valid regulation prefix");
                }
                if (!seen.add(prefix)) {
                    throw new IllegalArgumentException("a prefix is listed once, in one list");
                }
            }
        }
        if (items.size() > MAX_ITEMS) {
            throw new IllegalArgumentException("a scope holds at most " + MAX_ITEMS + " items");
        }
        Set<String> keys = new HashSet<>();
        for (ScopeItem item : items) {
            if (!keys.add(item.kind().name() + "/" + item.ref())) {
                throw new IllegalArgumentException("an item is listed once");
            }
        }
        if (!hashOf(includedPrefixes, excludedPrefixes, items).equals(contentHash)) {
            throw new IllegalArgumentException("contentHash does not match the scope");
        }
    }

    public ScopeSelection selection() {
        return new ScopeSelection(includedPrefixes, excludedPrefixes);
    }

    /**
     * SHA-256 of the prefixes (sorted) and items (sorted by kind then ref). The context and supersedes ids are left
     * out so equal content hashes equal and the scan fingerprint compares what is scanned.
     */
    public static ContentHash hashOf(List<String> included, List<String> excluded, List<ScopeItem> items) {
        StringBuilder text = new StringBuilder();
        included.stream().sorted().forEach(p -> text.append("include|").append(p).append('\n'));
        excluded.stream().sorted().forEach(p -> text.append("exclude|").append(p).append('\n'));
        items.stream().sorted(Comparator.comparing((ScopeItem i) -> i.kind().name()).thenComparing(ScopeItem::ref))
                .forEach(i -> text.append("item|").append(i.kind().name()).append('|').append(i.ref()).append('|')
                        .append(i.included()).append('|').append(ScanText.escaped(i.reason())).append('\n'));
        return ContentHash.of(text.toString().getBytes(StandardCharsets.UTF_8));
    }
}
