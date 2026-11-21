package io.github.mjh5153.comply.tenancy.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.ConflictingPrincipalBindingException;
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
        // Pin the full public surface: any added way to bind fails this test. The ArchUnit rule
        // in ArchitectureTest additionally restricts who may construct a principal.
        List<Method> surface = Arrays.stream(TenantContext.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()))
                .toList();
        assertThat(surface).extracting(Method::getName)
                .containsExactlyInAnyOrder("callAs", "runAs", "requireCurrent", "current");
        assertThat(surface).filteredOn(m -> m.getName().endsWith("As")).hasSize(2).allSatisfy(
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
                    .hasMessageNotContaining(TENANT_B.value().toString());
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
    void SEC04_nestedIdenticalPrincipalRestoresThePreviousBindingEvenWhenWorkThrows() {
        AuthenticatedPrincipal aliceTwo = new AuthenticatedPrincipal(TENANT_A, "sub-ref-a", Set.of("analyst"));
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
    void SEC04_nestedSameTenantDifferentPrincipalIsRejectedAndOuterBindingStaysIntact() {
        AuthenticatedPrincipal otherSubject = new AuthenticatedPrincipal(TENANT_A, "sub-ref-other", Set.of("analyst"));
        AuthenticatedPrincipal otherRoles = new AuthenticatedPrincipal(TENANT_A, "sub-ref-a", Set.of("admin"));
        TenantContext.runAs(ALICE, () -> {
            assertThatThrownBy(() -> TenantContext.runAs(otherSubject, () -> { }))
                    .isInstanceOf(ConflictingPrincipalBindingException.class)
                    .hasMessageNotContaining("sub-ref-a").hasMessageNotContaining("sub-ref-other")
                    .hasMessageNotContaining(TENANT_A.value().toString());
            assertThatThrownBy(() -> TenantContext.runAs(otherRoles, () -> { }))
                    .isInstanceOf(ConflictingPrincipalBindingException.class);
            assertThat(TenantContext.requireCurrent()).isSameAs(ALICE);
        });
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_nullPrincipalOrWorkIsRejectedWithoutBinding() {
        assertThatThrownBy(() -> TenantContext.callAs(null, () -> "x")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> TenantContext.runAs(null, () -> { })).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> TenantContext.callAs(ALICE, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> TenantContext.runAs(ALICE, null)).isInstanceOf(NullPointerException.class);
        assertThat(TenantContext.current()).isEmpty();
        TenantContext.runAs(ALICE, () -> {
            assertThatThrownBy(() -> TenantContext.callAs(null, () -> "x")).isInstanceOf(NullPointerException.class);
            assertThat(TenantContext.requireCurrent()).isSameAs(ALICE);
        });
    }

    @Test
    @Tag("SEC-01")
    @Tag("OBS-03")
    void SEC01_OBS03_principalToStringRedactsTenantAndSubjectButKeepsRoles() {
        String text = ALICE.toString();
        assertThat(text).doesNotContain(TENANT_A.value().toString()).doesNotContain("sub-ref-a").contains("analyst");
    }

    @Test
    @Tag("TEST-01")
    void TEST01_principalRolesAreADefensiveImmutableCopyAndSubjectRefIsRequired() {
        Set<String> mutable = new java.util.HashSet<>(Set.of("analyst"));
        AuthenticatedPrincipal p = new AuthenticatedPrincipal(TENANT_A, "s", mutable);
        mutable.add("admin");
        assertThat(p.roles()).containsExactly("analyst");
        assertThatThrownBy(() -> p.roles().add("admin")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new AuthenticatedPrincipal(TENANT_A, null, Set.of()))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @Tag("SEC-08")
    void SEC08_guardFailsClosedOnNullOwnerAndNeverLeaksTheCurrentTenantInTheMessage() {
        TenantContext.runAs(ALICE, () -> {
            assertThatThrownBy(() -> TenantGuard.requireSameTenant(null))
                    .isInstanceOf(CrossTenantAccessException.class);
            assertThatThrownBy(() -> TenantGuard.requireSameTenant(TENANT_B))
                    .hasMessageNotContaining(TENANT_A.value().toString())
                    .hasMessageNotContaining(TENANT_B.value().toString());
        });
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
