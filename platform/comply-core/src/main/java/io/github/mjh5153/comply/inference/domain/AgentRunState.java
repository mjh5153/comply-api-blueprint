package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

/** Agent run states (ARCH-13); every move goes through {@link #moveTo}, which rejects illegal transitions (INV-19). */
@Implements({"ARCH-13", "INV-19"})
public enum AgentRunState {
    STARTED, IMPACT_DONE, PROPOSED, VERIFIED, CORRECTING, STAGED, FAILED_CLOSED;

    public boolean terminal() {
        return this == STAGED || this == FAILED_CLOSED;
    }

    public boolean canMoveTo(AgentRunState to) {
        if (terminal()) {
            return false;
        }
        if (to == FAILED_CLOSED) {
            return true;
        }
        switch (this) {
            case STARTED:
                return to == IMPACT_DONE;
            case IMPACT_DONE:
                return to == PROPOSED || to == STAGED;
            case PROPOSED:
                return to == VERIFIED;
            case VERIFIED:
                return to == CORRECTING || to == PROPOSED || to == STAGED;
            case CORRECTING:
                return to == VERIFIED;
            default:
                return false;
        }
    }

    public AgentRunState moveTo(AgentRunState to) {
        if (!canMoveTo(to)) {
            throw new IllegalStateException("illegal agent transition " + this + " -> " + to);
        }
        return to;
    }
}
