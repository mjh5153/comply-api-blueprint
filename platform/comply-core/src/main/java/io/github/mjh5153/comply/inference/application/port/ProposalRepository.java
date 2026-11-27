package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.List;
import java.util.UUID;

@Implements({"NORM-12", "NORM-14", "ARCH-18", "AGT-13"})
public interface ProposalRepository {
    /**
     * In one transaction: compare-and-set the draft from (expectedVersion, DRAFT_PARSED) to (expectedVersion + 1,
     * DRAFT_AI_PROPOSED), then insert every proposal. False, with nothing written, when the draft moved.
     *
     * <p>Each proposal is inserted at version 0 with the status it carries, which is only ever {@code AI_PROPOSED}
     * or {@code VERIFIER_FAILED}. A move to {@code ACCEPTED} or {@code REJECTED} is never made here; it needs a
     * successful review decision in the same transaction (decision 21).
     */
    boolean stageAll(UUID draftId, long expectedVersion, UUID agentRunId, List<StagedProposal> proposals,
            RecordedInstant stagedAt);
}
