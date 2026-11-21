package io.github.mjh5153.comply.tenancy.domain;

/** Message never includes tenant identifiers. */
public final class CrossTenantAccessException extends RuntimeException {
    public CrossTenantAccessException() {
        super("resource does not belong to the current tenant");
    }
}
