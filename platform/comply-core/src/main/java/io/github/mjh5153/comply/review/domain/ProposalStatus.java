package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** A staged proposal's status. Only a human moves it past AI_PROPOSED or VERIFIER_FAILED (ARCH-18, AC-05). */
@Implements({"ARCH-18", "DATA-17", "AC-05"})
public enum ProposalStatus {
    AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED;

    /**
     * True while a human still has to decide the proposal: AI_PROPOSED (accept or reject) or VERIFIER_FAILED
     * (reject only). Validation and publication refuse PROPOSAL_UNDECIDED while any remain (plan decision 23).
     */
    public boolean undecided() {
        return this == AI_PROPOSED || this == VERIFIER_FAILED;
    }

    public boolean canMoveTo(ProposalStatus to) {
        switch (this) {
            case AI_PROPOSED:
                return to == ACCEPTED || to == REJECTED;
            case VERIFIER_FAILED:
                return to == REJECTED;
            default:
                return false;
        }
    }
}
