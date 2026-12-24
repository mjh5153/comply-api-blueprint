package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/** A reviewer's carry decision as the API received it (spec §5). The client echoes baseRuleId and baseHash. */
@Implements({"RKG-08"})
public record CarryCommand(String unitLocator, UUID baseRuleId, ContentHash baseHash, CarryChoice choice,
                           CarryReason reason) {
    public CarryCommand {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(baseRuleId, "baseRuleId");
        Objects.requireNonNull(baseHash, "baseHash");
        Objects.requireNonNull(choice, "choice");
        Objects.requireNonNull(reason, "reason");
    }
}
