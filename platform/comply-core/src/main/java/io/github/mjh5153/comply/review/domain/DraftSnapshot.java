package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A draft with its run and units, as loaded for validation. */
@Implements({"NORM-16", "DATA-34"})
public record DraftSnapshot(UUID draftId, DraftState state, long version, RecordedInstant createdAt, MemberRun run,
                            boolean runSucceeded, int recordedUnitCount, List<UnitCheck> units,
                            List<ProposalCheck> proposals) {
    public DraftSnapshot {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(run, "run");
        units = List.copyOf(units);
        proposals = List.copyOf(proposals);
    }
}
