package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** A staged proposal's status. Only a human moves it past AI_PROPOSED or VERIFIER_FAILED (ARCH-18, AC-05). */
@Implements({"ARCH-18", "DATA-17"})
public enum ProposalStatus {
    AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED;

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
