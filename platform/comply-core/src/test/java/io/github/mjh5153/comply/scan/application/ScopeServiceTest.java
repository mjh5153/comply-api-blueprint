package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static io.github.mjh5153.comply.scan.application.ScanFakes.NOW;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_A;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.scan.domain.AssertionMethod;
import io.github.mjh5153.comply.scan.domain.AssertionSource;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScopeItem;
import io.github.mjh5153.comply.scan.domain.ScopeKind;
import io.github.mjh5153.comply.scan.domain.VerificationStatus;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"CTX-03", "DEC-SCOPE-SEL"})
class ScopeServiceTest {
    private final ScanFakes.InMemoryContextRepository contexts = new ScanFakes.InMemoryContextRepository();
    private final ScanFakes.InMemoryScopeRepository scopes = new ScanFakes.InMemoryScopeRepository();
    private final ScanFakes.FakeRulesetReader reader = new ScanFakes.FakeRulesetReader();
    private final ContextService contextService =
            new ContextService(contexts, reader, ScanFakes.settings(Set.of()), CLOCK);
    private final ScopeService scopeService = new ScopeService(scopes, contexts, CLOCK);

    private static <T> T as(TenantId tenant, Supplier<T> work) {
        return TenantContext.callAs(new AuthenticatedPrincipal(tenant, "tester", Set.of()), work);
    }

    private UUID newContext(TenantId tenant) {
        return as(tenant, () -> contextService.submit(new ContextDraft(null, List.of(new AssertionDraft(
                "hipaa.covered_entity", 1, "acme-corp", FactValue.known(Boolean.TRUE), AssertionSource.ORGANIZATION,
                AssertionMethod.DECLARED, NOW.minus(Duration.ofDays(1)), VerificationStatus.SELF_ATTESTED, null,
                null)))).contextVersionId());
    }

    private static ScanError refusedWith(ScopeService service, ScopeDraft draft, TenantId tenant) {
        return as(tenant, () -> {
            try {
                service.submit(draft);
            } catch (ScanException e) {
                return e.error();
            }
            return null;
        });
    }

    private static ScopeDraft draft(UUID context, List<String> included, List<String> excluded,
            List<ScopeItem> items) {
        return new ScopeDraft(context, null, included, excluded, items);
    }

    @Test
    @Tag("CTX-03")
    void CTX03_aScopePinsItsContextAndRefusesBadPrefixesAndItems() {
        UUID context = newContext(TENANT_A);
        ScopeItem included = new ScopeItem(ScopeKind.SYSTEM, "ehr-prod", true, "holds ePHI");
        ScopeItem excluded = new ScopeItem(ScopeKind.LOCATION, "branch-7", false, "no ePHI on site");

        AssessmentScopeVersion stored = as(TENANT_A, () -> scopeService.submit(
                draft(context, List.of("nist-800-53r5:ac-", "hipaa"), List.of("hipaa:164.502(b)"),
                        List.of(included, excluded))));
        assertThat(stored.includedPrefixes()).containsExactly("hipaa", "nist-800-53r5:ac-");
        assertThat(stored.items()).containsExactly(included, excluded);
        assertThat(stored.selection().selects("hipaa:164.104")).isTrue();
        assertThat(stored.selection().selects("hipaa:164.502(b)")).isFalse();
        assertThat(as(TENANT_A, () -> scopeService.get(stored.scopeVersionId()))).contains(stored);
        assertThat(as(TENANT_B, () -> scopeService.get(stored.scopeVersionId()))).isEmpty();

        assertThat(refusedWith(scopeService, draft(UUID.randomUUID(), List.of("hipaa"), List.of(), List.of()),
                TENANT_A)).isEqualTo(ScanError.CONTEXT_NOT_FOUND);
        assertThat(refusedWith(scopeService, draft(context, List.of("hipaa"), List.of(), List.of()), TENANT_B))
                .as("another tenant's context").isEqualTo(ScanError.CONTEXT_NOT_FOUND);
        assertThat(refusedWith(scopeService, draft(context, List.of(), List.of(), List.of()), TENANT_A))
                .isEqualTo(ScanError.INVALID_REQUEST);
        assertThat(refusedWith(scopeService, draft(context, List.of("hipaa"), List.of("hipaa"), List.of()),
                TENANT_A)).as("a prefix in both lists").isEqualTo(ScanError.INVALID_REQUEST);
        assertThat(refusedWith(scopeService, draft(context, List.of("HIPAA"), List.of(), List.of()), TENANT_A))
                .isEqualTo(ScanError.INVALID_REQUEST);
        assertThat(refusedWith(scopeService, draft(context, List.of("hipaa"), List.of(),
                List.of(included, new ScopeItem(ScopeKind.SYSTEM, "ehr-prod", false, "again"))), TENANT_A))
                .as("one entry per kind and ref").isEqualTo(ScanError.INVALID_REQUEST);
        assertThat(refusedWith(scopeService, new ScopeDraft(context, UUID.randomUUID(), List.of("hipaa"), List.of(),
                List.of()), TENANT_A)).isEqualTo(ScanError.SCOPE_NOT_FOUND);

        assertThatThrownBy(() -> new ScopeItem(ScopeKind.SYSTEM, "ehr prod", true, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScopeItem(ScopeKind.SYSTEM, "ehr-prod", true, ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScopeItem(ScopeKind.SYSTEM, "ehr-prod", true, "r".repeat(501)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DEC-SCOPE-SEL")
    void DECSCOPESEL_theScopeHashCoversPrefixesAndItemsNotTheContextOrTheOrder() {
        ScopeItem a = new ScopeItem(ScopeKind.SYSTEM, "a-sys", true, "one");
        ScopeItem b = new ScopeItem(ScopeKind.ENTITY, "b-ent", false, "two");
        assertThat(AssessmentScopeVersion.hashOf(List.of("hipaa", "nist-"), List.of("x-"), List.of(a, b)))
                .isEqualTo(AssessmentScopeVersion.hashOf(List.of("nist-", "hipaa"), List.of("x-"), List.of(b, a)));
        assertThat(AssessmentScopeVersion.hashOf(List.of("hipaa"), List.of(), List.of(a)))
                .isNotEqualTo(AssessmentScopeVersion.hashOf(List.of("hipaa"), List.of(), List.of(b)));
        assertThat(AssessmentScopeVersion.hashOf(List.of("hipaa"), List.of(), List.of(a)))
                .as("an included prefix is not an excluded one")
                .isNotEqualTo(AssessmentScopeVersion.hashOf(List.of(), List.of("hipaa"), List.of(a)));
    }
}
