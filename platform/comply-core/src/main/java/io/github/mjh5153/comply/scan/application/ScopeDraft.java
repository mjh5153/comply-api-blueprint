package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScopeItem;
import java.util.List;
import java.util.UUID;

/** A tenant's submission of an assessment scope against one context version. */
@Implements({"DOM-02", "CTX-03"})
public record ScopeDraft(UUID contextVersionId, UUID supersedes, List<String> includedPrefixes,
                         List<String> excludedPrefixes, List<ScopeItem> items) {
    public ScopeDraft {
        includedPrefixes = List.copyOf(includedPrefixes);
        excludedPrefixes = List.copyOf(excludedPrefixes);
        items = List.copyOf(items);
    }
}
