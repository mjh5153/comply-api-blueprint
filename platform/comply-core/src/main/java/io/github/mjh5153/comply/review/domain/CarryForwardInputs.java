package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Everything CarryForwardPlan reads (spec §4 Inputs). The adapter loads it in one consistent transaction. */
@Implements({"RKG-01"})
public record CarryForwardInputs(UUID newRunId, List<CatalogUnit> oldCatalog, List<CatalogUnit> newCatalog,
                                 List<BaseRule> baseRules, List<AcceptedRule> accepted, List<CarryDecision> decisions) {
    public CarryForwardInputs {
        Objects.requireNonNull(newRunId, "newRunId");
        oldCatalog = List.copyOf(oldCatalog);
        newCatalog = List.copyOf(newCatalog);
        baseRules = List.copyOf(baseRules);
        accepted = List.copyOf(accepted);
        decisions = List.copyOf(decisions);
    }
}
