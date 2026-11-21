package io.github.mjh5153.comply.tenancy.domain;

public final class TenantContextMissingException extends RuntimeException {
    public TenantContextMissingException() {
        super("no tenant context bound; refusing tenant-scoped work");
    }
}
