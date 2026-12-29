package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"RKG-16"})
public record DiffCounts(int unitAdded, int unitRemoved, int unitTextChanged, int unitFormatOnly, int unitMoved,
                         int ruleNew, int ruleCarried, int ruleChanged, int ruleReaccepted, int ruleRetired,
                         int ruleNotCarried, int candidateCount) {
}
