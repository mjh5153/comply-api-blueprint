package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Places and releases legal holds (INV-14). Both run under the tenant row lock, so a hold waits for a disposal in
 * flight and a disposal never starts under a hold that is committing. The reason is a code, never free text.
 */
@Implements({"INV-14"})
public final class LegalHolds {
    private static final Pattern REASON = Pattern.compile("^[A-Z][A-Z0-9_]{1,63}$");

    private final DisposalStore store;
    private final Clock clock;

    public LegalHolds(DisposalStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public LegalHold place(String tenantId, String reasonCode, String actorRef) {
        UUID tenant = tenant(tenantId);
        if (reasonCode == null || !REASON.matcher(reasonCode).matches()) {
            throw new LifecycleException(LifecycleError.INVALID_REQUEST);
        }
        LegalHold hold = new LegalHold(UUID.randomUUID(), reasonCode, clock.instant(), actorRef, Optional.empty(),
                Optional.empty());
        return store.withTenantLock(tenant, t -> {
            t.insertHold(hold);
            t.audit("legal_hold.placed", actorRef, hold.placedAt(), Map.of("targetType", "legal_hold",
                    "targetRef", hold.holdId().toString(), "targetVersion", hold.reasonCode()));
            return hold;
        });
    }

    public LegalHold release(String tenantId, String holdId, String actorRef) {
        UUID tenant = tenant(tenantId);
        UUID id = uuid(holdId);
        return store.withTenantLock(tenant, t -> {
            LegalHold hold = t.hold(id).orElseThrow(() -> new LifecycleException(LifecycleError.HOLD_NOT_FOUND));
            if (!hold.active()) {
                return hold;
            }
            Instant at = clock.instant();
            t.releaseHold(id, at, actorRef);
            t.audit("legal_hold.released", actorRef, at, Map.of("targetType", "legal_hold",
                    "targetRef", id.toString(), "targetVersion", hold.reasonCode()));
            return t.hold(id).orElseThrow(() -> new LifecycleException(LifecycleError.HOLD_NOT_FOUND));
        });
    }

    static UUID tenant(String tenantId) {
        try {
            return TenantId.of(tenantId).value();
        } catch (RuntimeException e) {
            throw new LifecycleException(LifecycleError.INVALID_REQUEST);
        }
    }

    static UUID uuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (RuntimeException e) {
            throw new LifecycleException(LifecycleError.INVALID_REQUEST);
        }
    }
}
