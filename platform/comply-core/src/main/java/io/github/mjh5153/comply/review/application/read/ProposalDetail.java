package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A proposal with its evidence and provenance. Never carries a prompt, model output or storage URL. */
@Implements({"RGW-API-04"})
public record ProposalDetail(UUID proposalId, UUID draftId, String unitLocator, ProposalStatus status,
        String bodyJson, String findingsJson, List<CitedUnit> citedUnits, List<DecisionEntry> history,
        String modelId, String promptVersion, Instant stagedAt) {
    public ProposalDetail {
        citedUnits = List.copyOf(citedUnits);
        history = List.copyOf(history);
    }
}
