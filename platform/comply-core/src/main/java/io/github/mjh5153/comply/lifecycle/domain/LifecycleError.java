package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

/** The lifecycle error codes and their HTTP statuses. */
@Implements({"DATA-14", "DEC-DISPOSER-ROLE"})
public enum LifecycleError {
    DISPOSER_NOT_CONFIGURED(503),
    RETENTION_FAILED(500),
    LEGAL_HOLD(409),
    OPERATOR_TENANT_NOT_DELETABLE(409),
    TENANT_NOT_ACTIVE(403),
    TENANT_NOT_FOUND(404),
    HOLD_NOT_FOUND(404),
    DELETION_NOT_FOUND(404),
    DERIVED_STATE_CHECK_FAILED(500),
    INVALID_REQUEST(400);

    private final int status;

    LifecycleError(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }
}
