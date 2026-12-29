package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.UUID;

@Implements({"RKG-17", "RKG-19"})
public record DiffUnitRow(String locator, UnitChange change, boolean moved, boolean reordered, UUID beforeRunId,
                          UUID afterRunId, ContentHash beforeBodyHash, ContentHash afterBodyHash, String beforeParent,
                          String afterParent, String beforeKind, String afterKind, EffectiveFlag effectiveFlag) {
}
