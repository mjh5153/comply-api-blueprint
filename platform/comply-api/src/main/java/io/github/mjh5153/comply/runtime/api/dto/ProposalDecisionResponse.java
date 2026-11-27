package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ProposalDecisionResult;

/** The recorded outcome of one accept or reject. */
@Implements({"FR-06"})
public record ProposalDecisionResponse(String proposalId, String status) {
    public static ProposalDecisionResponse of(ProposalDecisionResult r) {
        return new ProposalDecisionResponse(r.proposalId().toString(), r.status().name());
    }
}
