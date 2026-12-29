package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;

@Implements({"RKG-18"})
public record DiffCandidate(CandidateKind kind, List<String> removedLocators, List<String> addedLocators,
                            ContentHash normalizedHash) {
    public DiffCandidate {
        removedLocators = List.copyOf(removedLocators);
        addedLocators = List.copyOf(addedLocators);
    }
}
