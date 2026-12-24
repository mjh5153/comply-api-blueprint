package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.MemberRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Implements({"FR-07", "NORM-16"})
public interface DraftRepository {
    Optional<DraftSnapshot> snapshot(UUID draftId);

    /** Members of the current published catalog version, empty before the first publication. */
    List<MemberRun> currentMembers();

    /** Spec §4 inputs for the draft's run against the current catalog (one read-only transaction). */
    CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current);
}
