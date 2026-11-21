package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

/** Policy identifiers only; durations come from owner-supplied configuration (DATA-27). */
@Implements({"DATA-27"})
public enum DispositionPolicyId {
    POL_REG_EVIDENCE,
    POL_TENANT_RESULT,
    POL_OPS_ATTEMPT,
    POL_OUTBOX,
    POL_AUDIT,
    POL_TELEMETRY;

    public String id() {
        return name().replace('_', '-');
    }
}
