package io.github.mjh5153.comply.tenancy.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import io.github.mjh5153.comply.tenancy.domain.TenantContextMissingException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    static final TenantId TENANT_A = TenantId.of("11111111-1111-4111-8111-111111111111");
    static final TenantId TENANT_B = TenantId.of("22222222-2222-4222-8222-222222222222");
    static final AuthenticatedPrincipal ALICE = new AuthenticatedPrincipal(TENANT_A, "sub-ref-a", Set.of("analyst"));

    @Test
    @Tag("SEC-04")
    @Tag("TEST-01")
    void SEC04_TEST01_requireCurrentFailsClosedWhenNoTenantIsBound() {
        assertThatThrownBy(TenantContext::requireCurrent).isInstanceOf(TenantContextMissingException.class);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_tenantContextIsScopedToTheUnitOfWorkAndClearedAfterwards() {
        TenantId inside = TenantContext.callAs(ALICE, () -> TenantContext.requireCurrent().tenantId());

        assertThat(inside).isEqualTo(TENANT_A);
        assertThat(TenantContext.current()).isEmpty();
        assertThatThrownBy(() -> TenantContext.runAs(ALICE, () -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_tenantContextCanOnlyBeBoundFromAnAuthenticatedPrincipal() {
        List<Method> binders = Arrays.stream(TenantContext.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .filter(m -> m.getName().endsWith("As"))
                .toList();
        // Non-vacuous: the binder set is pinned, so an empty or widened set fails.
        assertThat(binders).extracting(Method::getName).containsExactlyInAnyOrder("callAs", "runAs");
        assertThat(binders).allSatisfy(
                m -> assertThat(m.getParameterTypes()[0]).isEqualTo(AuthenticatedPrincipal.class));
        assertThatThrownBy(() -> new AuthenticatedPrincipal(null, "s", Set.of()))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @Tag("SEC-08")
    @Tag("TEST-01")
    void SEC08_TEST01_serviceGuardRejectsCrossTenantAccess() {
        TenantContext.runAs(ALICE, () -> {
            TenantGuard.requireSameTenant(TENANT_A);
            assertThatThrownBy(() -> TenantGuard.requireSameTenant(TENANT_B))
                    .isInstanceOf(CrossTenantAccessException.class)
                    .hasMessageNotContaining(TENANT_B.toString());
        });
        assertThatThrownBy(() -> TenantGuard.requireSameTenant(TENANT_A))
                .isInstanceOf(TenantContextMissingException.class);
    }

    @Test
    @Tag("SEC-04")
    void SEC04_nestedBindingToADifferentTenantIsRejected() {
        AuthenticatedPrincipal bob = new AuthenticatedPrincipal(TENANT_B, "sub-ref-b", Set.of());
        TenantContext.runAs(ALICE, () -> {
            assertThatThrownBy(() -> TenantContext.runAs(bob, () -> { }))
                    .isInstanceOf(CrossTenantAccessException.class);
            // the rejected nested bind must leave the outer binding intact
            assertThat(TenantContext.requireCurrent()).isSameAs(ALICE);
        });
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_nestedSameTenantBindingRestoresThePreviousPrincipalEvenWhenWorkThrows() {
        AuthenticatedPrincipal aliceTwo = new AuthenticatedPrincipal(TENANT_A, "sub-ref-a2", Set.of());
        TenantContext.runAs(ALICE, () -> {
            assertThatThrownBy(() -> TenantContext.runAs(aliceTwo, () -> {
                assertThat(TenantContext.requireCurrent()).isSameAs(aliceTwo);
                throw new IllegalStateException("boom");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(TenantContext.requireCurrent()).isSameAs(ALICE);
            TenantContext.runAs(aliceTwo, () -> { });
            assertThat(TenantContext.requireCurrent()).isSameAs(ALICE);
        });
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_principalDoesNotLeakOntoAPooledThreadAfterWorkCompletes() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> TenantContext.runAs(ALICE, () -> { })).get(5, TimeUnit.SECONDS);
            assertThatThrownBy(() -> pool.submit(() -> TenantContext.runAs(ALICE, () -> {
                throw new IllegalStateException("boom");
            })).get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
            // same single worker thread is reused
            boolean leaked = pool.submit(() -> TenantContext.current().isPresent()).get(5, TimeUnit.SECONDS);
            assertThat(leaked).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }
}
