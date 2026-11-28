package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Builds or reuses the evidence bundle of a rule set. The stored bundle is a cache: the scan result keeps the locators
 * and the bundle hash, and a rebuild from the catalog reproduces that hash (DATA-22).
 */
@Implements({"ING-20", "DATA-22"})
public final class EvidenceAssembler {
    private final PublishedRulesetReader reader;
    private final EvidenceBundleStore store;
    private final Clock clock;

    public EvidenceAssembler(PublishedRulesetReader reader, EvidenceBundleStore store, Clock clock) {
        this.reader = Objects.requireNonNull(reader, "reader");
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public EvidenceBundle assemble(CatalogVersionId catalog, List<PublishedRule> rules) {
        List<UUID> ruleIds = rules.stream().map(PublishedRule::ruleId).toList();
        ContentHash ruleSetHash = EvidenceBundle.ruleSetHashOf(ruleIds);
        return store.find(catalog, ruleSetHash).orElseGet(() -> build(catalog, ruleIds, rules, ruleSetHash));
    }

    private EvidenceBundle build(CatalogVersionId catalog, List<UUID> ruleIds, List<PublishedRule> rules,
                                 ContentHash ruleSetHash) {
        TreeSet<String> locators = new TreeSet<>();
        for (PublishedRule rule : rules) {
            locators.add(rule.unitLocator());
            locators.addAll(rule.supportingLocators());
        }
        Map<String, String> found = reader.unitBodies(catalog, locators);
        SortedMap<String, String> bodies = new TreeMap<>();
        for (String locator : locators) {
            String body = found.get(locator);
            if (body == null) {
                throw new ScanException(ScanError.PINNED_VERSION_MISSING);
            }
            bodies.put(locator, body);
        }
        EvidenceBundle bundle = EvidenceBundle.of(catalog, ruleIds, bodies, clock.instant());
        store.put(bundle);
        // A concurrent writer's row wins, so every scan of this rule set cites the same bundle.
        return store.find(catalog, ruleSetHash).orElse(bundle);
    }
}
