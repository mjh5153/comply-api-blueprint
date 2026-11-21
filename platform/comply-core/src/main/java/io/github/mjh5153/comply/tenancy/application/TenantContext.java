package io.github.mjh5153.comply.tenancy.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import java.util.Optional;
import java.util.function.Supplier;

/** Unit-of-work scoped tenant binding; fails closed when absent (SEC-04). */
@Implements({"SEC-04", "SEC-01", "INV-07"})
public final class TenantContext {
    private static final ThreadLocal<AuthenticatedPrincipal> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static <T> T callAs(AuthenticatedPrincipal principal, Supplier<T> work) {
        AuthenticatedPrincipal previous = CURRENT.get();
        if (previous != null && !previous.tenantId().equals(principal.tenantId())) {
            throw new CrossTenantAccessException();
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

    public static Optional<AuthenticatedPrincipal> current() {
        return Optional.ofNullable(CURRENT.get());
    }
}
