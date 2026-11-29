package io.github.mjh5153.comply.lifecycle.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** INV-14: holds carry a reason code, release is idempotent, and a malformed tenant id is a client error. */
@Implements({"INV-14", "DATA-15"})
class LegalHoldsTest {
    private static final Instant T0 = Instant.parse("2026-11-29T00:00:00Z");

    private final InMemoryDisposalStore store = new InMemoryDisposalStore();
    private final LegalHolds holds = new LegalHolds(store, Clock.fixed(T0, ZoneOffset.UTC));

    private static LifecycleError errorOf(Runnable r) {
        try {
            r.run();
        } catch (LifecycleException e) {
            return e.error();
        }
        return null;
    }

    @Test
    @Tag("INV-14")
    void INV14_reasonCodeMustMatchThePattern() {
        UUID tenant = UUID.randomUUID();
        store.add(tenant);
        assertThat(errorOf(() -> holds.place(tenant.toString(), "legal", "op-1"))).isEqualTo(LifecycleError.INVALID_REQUEST);
        assertThat(errorOf(() -> holds.place(tenant.toString(), "A", "op-1"))).isEqualTo(LifecycleError.INVALID_REQUEST);
        assertThat(errorOf(() -> holds.place(tenant.toString(), null, "op-1"))).isEqualTo(LifecycleError.INVALID_REQUEST);
        LegalHold placed = holds.place(tenant.toString(), "LITIGATION_2026", "op-1");
        assertThat(placed.reasonCode()).isEqualTo("LITIGATION_2026");
        assertThat(placed.active()).isTrue();
        assertThat(placed.placedAt()).isEqualTo(T0);
        assertThat(store.tenants.get(tenant).auditActions()).containsExactly("legal_hold.placed");
    }

    @Test
    @Tag("INV-14")
    void INV14_releaseOfAReleasedHoldIsIdempotent() {
        UUID tenant = UUID.randomUUID();
        InMemoryDisposalStore.Tenant t = store.add(tenant);
        LegalHold placed = holds.place(tenant.toString(), "LITIGATION_2026", "op-1");
        LegalHold first = holds.release(tenant.toString(), placed.holdId().toString(), "op-2");
        LegalHold second = holds.release(tenant.toString(), placed.holdId().toString(), "op-3");
        assertThat(first.active()).isFalse();
        assertThat(second).isEqualTo(first);
        assertThat(second.releasedBy()).hasValue("op-2");
        assertThat(t.auditActions()).containsExactly("legal_hold.placed", "legal_hold.released");
        assertThat(errorOf(() -> holds.release(tenant.toString(), UUID.randomUUID().toString(), "op-2")))
                .isEqualTo(LifecycleError.HOLD_NOT_FOUND);
        assertThat(errorOf(() -> holds.release(tenant.toString(), "not-a-uuid", "op-2")))
                .isEqualTo(LifecycleError.INVALID_REQUEST);
    }

    @Test
    @Tag("DATA-15")
    void DATA15_malformedTenantIdIsInvalidRequest() {
        assertThat(errorOf(() -> holds.place("not-a-uuid", "LITIGATION_2026", "op-1"))).isEqualTo(LifecycleError.INVALID_REQUEST);
        assertThat(errorOf(() -> holds.release("not-a-uuid", UUID.randomUUID().toString(), "op-1")))
                .isEqualTo(LifecycleError.INVALID_REQUEST);
        assertThat(errorOf(() -> holds.place(UUID.randomUUID().toString(), "LITIGATION_2026", "op-1")))
                .isEqualTo(LifecycleError.TENANT_NOT_FOUND);
        assertThatThrownBy(() -> new LegalHolds(null, Clock.systemUTC())).isInstanceOf(NullPointerException.class);
    }
}
