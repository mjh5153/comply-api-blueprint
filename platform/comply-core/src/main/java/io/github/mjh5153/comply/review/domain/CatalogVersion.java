package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Immutable published catalog version (INV-01). Scope is explicit and always the shared catalog (AGT-22, INV-06). */
@Implements({"INV-01", "AGT-22", "NORM-17", "DATA-11"})
public record CatalogVersion(CatalogVersionId id, UUID draftId, CatalogVersionId previous, List<UUID> memberRunIds,
                             String publishedBy, RecordedInstant publishedAt, Scope scope) {
    public CatalogVersion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(publishedAt, "publishedAt");
        memberRunIds = List.copyOf(memberRunIds);
        if (memberRunIds.isEmpty() || Set.copyOf(memberRunIds).size() != memberRunIds.size()) {
            throw new IllegalArgumentException("members must be non-empty and distinct");
        }
        if (publishedBy == null || publishedBy.isBlank() || publishedBy.length() > 200) {
            throw new IllegalArgumentException("publishedBy must be 1..200 characters");
        }
        if (!(scope instanceof Scope.SharedCatalog)) {
            throw new IllegalArgumentException("a catalog version is shared-catalog scoped");
        }
    }

    @Override
    public String toString() {
        return "CatalogVersion[id=" + id.value() + ", members=" + memberRunIds.size() + "]";
    }
}
