package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Everything a run may read for one draft; built by EvidenceReader from the draft's own run only (AGT-26). */
@Implements({"AGT-03", "AGT-26"})
public record DraftContext(UUID draftId, UUID runId, String parserId, DraftState state, long version,
        List<EvidenceUnit> units, Map<String, String> publishedBodies) {
    public DraftContext {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(parserId, "parserId");
        Objects.requireNonNull(state, "state");
        units = List.copyOf(units);
        publishedBodies = Map.copyOf(publishedBodies);
    }

    public Optional<EvidenceUnit> unit(String locator) {
        return units.stream().filter(u -> u.locator().equals(locator)).findFirst();
    }

    public Set<String> locators() {
        return units.stream().map(EvidenceUnit::locator).collect(Collectors.toUnmodifiableSet());
    }
}
