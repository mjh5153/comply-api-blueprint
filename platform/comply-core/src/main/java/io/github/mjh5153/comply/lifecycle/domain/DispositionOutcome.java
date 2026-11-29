package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

/** What a retention run did for one policy (DATA-14). */
@Implements({"DATA-14"})
public enum DispositionOutcome {
    DISPOSED, BLOCKED_BY_HOLD, NO_DURATION, WAITING_FOR_ACTIVE_SCANS
}
