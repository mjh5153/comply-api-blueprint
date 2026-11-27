package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import java.util.UUID;

/** The outcome of one proposal decision. */
@Implements({"DATA-17"})
public record ProposalDecisionResult(UUID proposalId, ProposalStatus status) {
}
