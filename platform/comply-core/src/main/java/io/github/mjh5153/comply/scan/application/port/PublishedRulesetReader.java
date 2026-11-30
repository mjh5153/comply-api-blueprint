package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Reads the shared published catalog; no tenant data passes through it. */
@Implements({"SCAN-15", "DATA-12", "FR-14"})
public interface PublishedRulesetReader {
    /** The version pair the current_published pointer names, or empty before the first publication. */
    Optional<PublishedPointer> current();

    /** The rules of one ruleset, ordered by rule id. */
    List<PublishedRule> rules(RulesetVersionId ruleset);

    /** The latest definition of each fact, keyed by fact id. */
    Map<String, FactDefinition> facts();

    /** Fact ids whose definition is still PROVISIONAL. */
    Set<String> provisionalFacts();

    /** Locator mapped to the canonical JSON body of that unit in the catalog version. */
    Map<String, String> unitBodies(CatalogVersionId catalog, Collection<String> locators);

    boolean catalogExists(CatalogVersionId catalog);

    /** When the catalog version was published, if known (FR-14 catalog age). */
    default Optional<Instant> catalogPublishedAt(CatalogVersionId catalog) {
        return Optional.empty();
    }
}
