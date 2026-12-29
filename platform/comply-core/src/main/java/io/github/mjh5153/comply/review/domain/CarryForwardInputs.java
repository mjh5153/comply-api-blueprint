package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Everything CarryForwardPlan reads (spec §4 Inputs). The adapter loads it in one consistent transaction. */
@Implements({"RKG-01", "RKG-24"})
public record CarryForwardInputs(UUID newRunId, List<CatalogUnit> oldCatalog, List<CatalogUnit> newCatalog,
                                 List<BaseRule> baseRules, List<AcceptedRule> accepted, List<CarryDecision> decisions,
                                 Set<UUID> retiredProposals) {
    /** Without retired proposals: a caller that has no published RETIRE history to guard against. */
    public CarryForwardInputs(UUID newRunId, List<CatalogUnit> oldCatalog, List<CatalogUnit> newCatalog,
                              List<BaseRule> baseRules, List<AcceptedRule> accepted, List<CarryDecision> decisions) {
        this(newRunId, oldCatalog, newCatalog, baseRules, accepted, decisions, Set.of());
    }

    public CarryForwardInputs {
        Objects.requireNonNull(newRunId, "newRunId");
        oldCatalog = List.copyOf(oldCatalog);
        newCatalog = List.copyOf(newCatalog);
        baseRules = List.copyOf(baseRules);
        accepted = List.copyOf(accepted);
        decisions = List.copyOf(decisions);
        retiredProposals = Set.copyOf(retiredProposals);
    }
}
