package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;

/** Every error code of the scan path with its HTTP status. The last two are worker failure codes, never sent. */
@Implements({"SCAN-07", "OBS-03"})
public enum ScanError {
    TENANT_ID_NOT_ALLOWED(400),
    IDEMPOTENCY_KEY_REQUIRED(400),
    INVALID_REQUEST(400),
    CONTEXT_NOT_FOUND(404),
    SCOPE_NOT_FOUND(404),
    SCAN_NOT_FOUND(404),
    SCOPE_CONTEXT_MISMATCH(422),
    FACT_UNDEFINED(422),
    FACT_NOT_REQUIRED(422),
    FACT_VALUE_INVALID(422),
    NO_PUBLISHED_RULESET(409),
    IDEMPOTENCY_KEY_REUSED(422),
    ADMISSION_LIMIT(429),
    RESULT_NOT_READY(409),
    SCAN_TERMINAL(409),
    NOT_OPERATOR(403),
    RELAY_NOT_CONFIGURED(503),
    SCAN_RULE_INVALID(500),
    PINNED_VERSION_MISSING(500);

    private final int status;

    ScanError(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }

    public String code() {
        return name();
    }
}
