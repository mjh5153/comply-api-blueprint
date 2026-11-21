package io.github.mjh5153.comply.tenancy.domain;

/**
 * Thrown when a nested tenant binding names a different principal than the one already bound,
 * even within the same tenant. A distinct type keeps the diagnosis accurate (the access is not
 * cross-tenant) while the message stays constant and identifier-free.
 */
public final class ConflictingPrincipalBindingException extends RuntimeException {
    public ConflictingPrincipalBindingException() {
        super("a different principal is already bound to this unit of work");
    }
}
