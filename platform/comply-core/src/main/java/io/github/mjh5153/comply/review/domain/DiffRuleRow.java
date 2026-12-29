package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.UUID;

@Implements({"RKG-20"})
public record DiffRuleRow(String unitLocator, RuleChange change, UUID beforeRuleId, UUID afterRuleId,
                          ContentHash beforePredicateHash, ContentHash afterPredicateHash) {
}
