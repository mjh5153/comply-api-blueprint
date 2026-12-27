package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * RKG-0b: a copy run may stay in a catalog only while every unit it holds matches, by body hash, a crawler unit of the
 * same locator in that catalog. The draft's own stale copy is refused; any other stale copy is dropped. Pure.
 */
@Implements({"RKG-12", "RKG-13", "RKG-14"})
public final class MembershipCheck {
    private MembershipCheck() {
    }

    /** A copy unit with no matching crawler text; {@code crawlerHash} is null when the crawler lacks the locator. */
    public record StaleCitation(UUID runId, String locator, ContentHash copyHash, ContentHash crawlerHash) {
    }

    public record Result(List<CatalogUnit> units, List<UUID> droppedCopyRuns, List<StaleCitation> staleCitations) {
        public Result {
            units = List.copyOf(units);
            droppedCopyRuns = List.copyOf(droppedCopyRuns);
            staleCitations = List.copyOf(staleCitations);
        }

        public boolean refused() {
            return !staleCitations.isEmpty();
        }
    }

    /** {@code draftRunId} null: nothing is refused and every stale copy is dropped (the old catalog's view). */
    public static Result check(List<CatalogUnit> units, UUID draftRunId) {
        Map<String, List<ContentHash>> crawler = new HashMap<>();
        Map<UUID, List<CatalogUnit>> copies = new TreeMap<>();
        for (CatalogUnit u : units) {
            if (u.copy()) {
                copies.computeIfAbsent(u.runId(), k -> new ArrayList<>()).add(u);
            } else {
                crawler.computeIfAbsent(u.locator(), k -> new ArrayList<>()).add(u.bodyHash());
            }
        }
        Set<UUID> excluded = new HashSet<>();
        List<UUID> dropped = new ArrayList<>();
        List<StaleCitation> refused = new ArrayList<>();
        for (Map.Entry<UUID, List<CatalogUnit>> e : copies.entrySet()) {
            List<StaleCitation> stale = new ArrayList<>();
            for (CatalogUnit u : e.getValue()) {
                List<ContentHash> hashes = crawler.getOrDefault(u.locator(), List.of());
                if (!hashes.contains(u.bodyHash())) {
                    stale.add(new StaleCitation(e.getKey(), u.locator(), u.bodyHash(),
                            hashes.isEmpty() ? null : hashes.get(0)));
                }
            }
            if (stale.isEmpty()) {
                continue;
            }
            excluded.add(e.getKey());
            if (e.getKey().equals(draftRunId)) {
                refused.addAll(stale);
            } else {
                dropped.add(e.getKey());
            }
        }
        refused.sort(Comparator.comparing(StaleCitation::locator));
        List<CatalogUnit> kept = units.stream().filter(u -> !excluded.contains(u.runId())).toList();
        return new Result(kept, dropped, refused);
    }
}
