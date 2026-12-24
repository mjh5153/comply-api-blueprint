package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A base rule that needs a reviewer decision; effective is null while it is pending. */
@Implements({"RKG-03"})
public record CarryUnit(String unitLocator, BaseRule baseRule, ChangeKind changeKind, List<String> changedLocators,
                        ContentHash baseHash, UUID newUnitRunId, CarryDecision effective) {
    public CarryUnit {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(baseRule, "baseRule");
        Objects.requireNonNull(changeKind, "changeKind");
        Objects.requireNonNull(baseHash, "baseHash");
        Objects.requireNonNull(newUnitRunId, "newUnitRunId");
        changedLocators = List.copyOf(changedLocators);
    }

    public boolean pending() {
        return effective == null;
    }
}
