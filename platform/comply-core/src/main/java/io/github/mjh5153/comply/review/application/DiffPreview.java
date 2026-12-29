package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import java.util.List;
import java.util.Objects;

/** What publishing a draft now would change; {@code against} is null before the first publication (RKG-22). */
@Implements({"RKG-22"})
public record DiffPreview(CatalogVersionId against, DiffResult result, List<FindingCode> findings,
                          boolean rulesIncluded) {
    public DiffPreview {
        Objects.requireNonNull(result, "result");
        findings = List.copyOf(findings);
    }
}
