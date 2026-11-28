package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.UUID;

/** A tenant's submission of an operating context; supersedes names the version it replaces. */
@Implements({"DOM-02"})
public record ContextDraft(UUID supersedes, List<AssertionDraft> assertions) {
    public ContextDraft {
        assertions = List.copyOf(assertions);
    }
}
