package io.github.mjh5153.comply.tenancy.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.ConflictingPrincipalBindingException;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Unit-of-work scoped tenant binding; fails closed when absent (SEC-04). */
@Implements({"SEC-04", "SEC-01", "INV-07"})
public final class TenantContext {
    private static final ThreadLocal<AuthenticatedPrincipal> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static <T> T callAs(AuthenticatedPrincipal principal, Supplier<T> work) {
        Objects.requireNonNull(principal, "principal");
        Objects.requireNonNull(work, "work");
        AuthenticatedPrincipal previous = CURRENT.get();
        if (previous != null) {
            if (!previous.tenantId().equals(principal.tenantId())) {
                throw new CrossTenantAccessException();
            }
            // Fail closed: a nested bind may only repeat the identical principal.
            if (!previous.equals(principal)) {
                throw new ConflictingPrincipalBindingException();
            }
        }
        CURRENT.set(principal);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public static void runAs(AuthenticatedPrincipal principal, Runnable work) {
        Objects.requireNonNull(work, "work");
        callAs(principal, () -> {
            work.run();
            return null;
        });
    }

    public static AuthenticatedPrincipal requireCurrent() {
        AuthenticatedPrincipal principal = CURRENT.get();
        if (principal == null) {
            throw new TenantContextMissingException();
        }
        return principal;
    }

    /**
     * Diagnostic only. Tenant-scoped code must use {@link #requireCurrent()} so that a missing
     * binding fails closed instead of silently falling through an empty Optional.
     */
    public static Optional<AuthenticatedPrincipal> current() {
        return Optional.ofNullable(CURRENT.get());
    }
}
