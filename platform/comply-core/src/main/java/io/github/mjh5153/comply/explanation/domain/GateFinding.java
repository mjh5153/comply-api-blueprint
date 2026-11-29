package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;

/**
 * Why an explanation was refused or failed. The first seven are the output gate's checks, in check order;
 * MODEL_ERROR is stored on FAILED and LEASE_LAPSED on a lapsed IN_PROGRESS row (neither comes from the gate).
 */
@Implements({"AGT-20", "SCAN-22"})
public enum GateFinding {
    SCHEMA, RULE_SET, CITATION, STATUS, MISSING_FACT, AUTHORITY, LEAK, MODEL_ERROR, LEASE_LAPSED
}
