package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;

/**
 * The operator actions of the scan path: the outbox drain and the replay of a scan. Only principals of the configured
 * operator tenant that hold the named role pass; unset or malformed configuration denies everyone (decision 14).
 * Replay acts in a tenant the operator names, so the body runs bound to that tenant (SCAN-23, SEC-04).
 */
@Implements({"SCAN-23", "SEC-01", "SEC-04"})
public final class ScanOperatorAccess {
    private final Optional<UUID> operatorTenant;
    private final OperatorTargetAuthenticator targets = new OperatorTargetAuthenticator();

    public ScanOperatorAccess(String configuredTenantId) {
        this.operatorTenant = parse(configuredTenantId);
    }

    private static Optional<UUID> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** NOT_OPERATOR unless the caller belongs to the operator tenant and holds {@code role}. */
    public void require(String role) {
        AuthenticatedPrincipal principal = TenantContext.requireCurrent();
        if (operatorTenant.isEmpty() || !operatorTenant.get().equals(principal.tenantId().value())
                || !principal.roles().contains(role)) {
            throw new ScanException(ScanError.NOT_OPERATOR);
        }
    }

    /** The caller's opaque subject reference, for the audit trail. */
    public String actorRef() {
        return TenantContext.requireCurrent().subjectRef();
    }

    /**
     * Runs {@code body} bound to {@code targetTenant}. The request thread is already bound to the operator's own
     * tenant, and a thread never rebinds to another tenant (CrossTenantAccessException), so the body runs on a thread
     * of its own that holds only the target binding. The caller waits for it; its exception, if any, is rethrown as is.
     * A target that is not a UUID is INVALID_REQUEST.
     */
    public <T> T asTenant(String targetTenant, Callable<T> body) {
        AuthenticatedPrincipal principal = targets.authenticate(OperatorTargetAuthenticator.PREFIX + targetTenant)
                .orElseThrow(() -> new ScanException(ScanError.INVALID_REQUEST));
        Outcome<T> outcome = new Outcome<>();
        Thread worker = new Thread(() -> {
            try {
                outcome.value = TenantContext.callAs(principal, () -> {
                    try {
                        return body.call();
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new IllegalStateException("operator action failed", e);
                    }
                });
            } catch (Throwable t) {
                outcome.failure = t;
            }
        }, "scan-operator-target");
        worker.start();
        try {
            worker.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the operator action");
        }
        if (outcome.failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (outcome.failure instanceof Error error) {
            throw error;
        }
        return outcome.value;
    }

    private static final class Outcome<T> {
        T value;
        Throwable failure;
    }
}
