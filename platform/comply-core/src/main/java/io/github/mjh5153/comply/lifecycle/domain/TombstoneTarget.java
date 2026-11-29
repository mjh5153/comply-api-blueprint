package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.UUID;

/** What a tombstone records: the class and id of a disposed record, the policy and the reason. Ids only (DATA-28). */
@Implements({"DATA-28"})
public record TombstoneTarget(String dataClass, UUID recordRef, DispositionPolicyId policy, String reason) {
    public TombstoneTarget {
        Objects.requireNonNull(dataClass, "dataClass");
        Objects.requireNonNull(recordRef, "recordRef");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(reason, "reason");
    }
}
