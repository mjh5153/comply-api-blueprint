package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static io.github.mjh5153.comply.scan.application.ScanFakes.NOW;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.scan.domain.AssertionMethod;
import io.github.mjh5153.comply.scan.domain.AssertionSource;
import io.github.mjh5153.comply.scan.domain.FactAssertion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.VerificationStatus;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DOM-02", "DATA-12", "NG-10", "CTX-01", "CTX-02", "CTX-04", "CTX-05"})
class ContextServiceTest {
    private final ScanFakes.InMemoryContextRepository contexts = new ScanFakes.InMemoryContextRepository();
    private final ScanFakes.FakeRulesetReader reader = new ScanFakes.FakeRulesetReader();

    private ContextService service(Set<String> namedUseCases) {
        return new ContextService(contexts, reader, ScanFakes.settings(namedUseCases), CLOCK);
    }

    private static <T> T asTenantA(Supplier<T> work) {
        return TenantContext.callAs(new AuthenticatedPrincipal(TENANT_A, "tester", Set.of()), work);
    }

    private static AssertionDraft draft(String factId, int version, FactValue value) {
        return draft(factId, version, value, NOW.minus(Duration.ofDays(1)));
    }

    private static AssertionDraft draft(String factId, int version, FactValue value, Instant observedAt) {
        return new AssertionDraft(factId, version, "acme-corp", value, AssertionSource.ORGANIZATION,
                AssertionMethod.DECLARED, observedAt, VerificationStatus.SELF_ATTESTED, null, null);
    }

    private static ContextDraft one(AssertionDraft assertion) {
        return new ContextDraft(null, List.of(assertion));
    }

    private static ScanError refusedWith(ContextService service, ContextDraft draft) {
        return asTenantA(() -> {
            try {
                service.submit(draft);
            } catch (ScanException e) {
                return e.error();
            }
            return null;
        });
    }

    private static FactAssertion assertion(String factId, int version, String evidenceRef) {
        return new FactAssertion(factId, version, "acme-corp", FactValue.known(Boolean.TRUE),
                AssertionSource.ORGANIZATION, AssertionMethod.DECLARED, NOW.minus(Duration.ofDays(1)), NOW,
                VerificationStatus.UNVERIFIED, null, evidenceRef, false);
    }

    @Test
    @Tag("DATA-12")
    void DATA12_onlyFactsARuleOrNamedUseCaseNeedsAreAccepted() {
        ContextService service = service(Set.of());

        OperatingContextVersion stored = asTenantA(() -> service.submit(
                one(draft("hipaa.covered_entity", 1, FactValue.known(Boolean.TRUE)))));
        assertThat(stored.facts()).containsEntry("hipaa.covered_entity", FactValue.known(Boolean.TRUE));

        ContextDraft notRequired = one(draft("hipaa.workforce_size", 1, FactValue.known(new BigDecimal("50"))));
        assertThat(refusedWith(service, notRequired)).isEqualTo(ScanError.FACT_NOT_REQUIRED);

        ContextService withUseCase = service(Set.of("hipaa.workforce_size"));
        assertThat(asTenantA(() -> withUseCase.submit(notRequired)).facts()).containsKey("hipaa.workforce_size");

        assertThat(refusedWith(service, one(draft("unknown.fact", 1, FactValue.known(Boolean.TRUE)))))
                .isEqualTo(ScanError.FACT_UNDEFINED);
        assertThat(refusedWith(service, one(draft("hipaa.covered_entity", 2, FactValue.known(Boolean.TRUE)))))
                .isEqualTo(ScanError.FACT_UNDEFINED);

        reader.pointer = Optional.empty();
        assertThat(refusedWith(service, one(draft("hipaa.covered_entity", 1, FactValue.known(Boolean.TRUE)))))
                .as("with no published ruleset only the named use cases are required")
                .isEqualTo(ScanError.FACT_NOT_REQUIRED);
        assertThat(asTenantA(() -> withUseCase.submit(notRequired)).facts()).containsKey("hipaa.workforce_size");

        List<AssertionDraft> tooMany = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            tooMany.add(draft("hipaa.covered_entity", 1, FactValue.UNKNOWN));
        }
        assertThat(refusedWith(service, new ContextDraft(null, tooMany))).isEqualTo(ScanError.INVALID_REQUEST);
        assertThat(refusedWith(service, new ContextDraft(null, List.of(
                draft("hipaa.covered_entity", 1, FactValue.UNKNOWN),
                draft("hipaa.covered_entity", 1, FactValue.ABSENT))))).isEqualTo(ScanError.INVALID_REQUEST);
    }

    @Test
    @Tag("NG-10")
    @Tag("CTX-01")
    void NG10_CTX01_noAssertionSourceOrMethodDerivesFromAuthorityDocuments() {
        assertThat(AssertionSource.values())
                .containsExactlyInAnyOrder(AssertionSource.ORGANIZATION, AssertionSource.THIRD_PARTY_ATTESTATION);
        assertThat(AssertionMethod.values()).containsExactlyInAnyOrder(AssertionMethod.DECLARED,
                AssertionMethod.DOCUMENT_REVIEW, AssertionMethod.SYSTEM_INVENTORY, AssertionMethod.ATTESTATION);
        List<String> names = new ArrayList<>();
        for (AssertionSource source : AssertionSource.values()) {
            names.add(source.name());
        }
        for (AssertionMethod method : AssertionMethod.values()) {
            names.add(method.name());
        }
        for (String name : names) {
            for (String banned : List.of("AUTHORITY", "REGULATION", "CRAWL", "SOURCE_DOCUMENT")) {
                assertThat(name).as(name).doesNotContain(banned);
            }
        }
    }

    @Test
    @Tag("CTX-02")
    void CTX02_aJurisdictionFactIsAcceptedOnlyWhenARulePredicateReadsIt() {
        reader.addRule("hipaa:164.105", new Predicate.FactIn("hipaa.entity_type", List.of("HEALTH_PLAN")));
        ContextService service = service(Set.of());

        OperatingContextVersion accepted = asTenantA(() -> service.submit(
                one(draft("hipaa.entity_type", 1, FactValue.known("HEALTH_PLAN")))));
        assertThat(accepted.facts()).containsEntry("hipaa.entity_type", FactValue.known("HEALTH_PLAN"));

        assertThat(refusedWith(service, one(draft("hipaa.entity_type", 1, FactValue.known("PREPAID_PLAN")))))
                .isEqualTo(ScanError.FACT_VALUE_INVALID);
        assertThat(refusedWith(service, one(draft("hipaa.covered_entity", 1, FactValue.known("yes")))))
                .as("a string for a boolean fact").isEqualTo(ScanError.FACT_VALUE_INVALID);
        assertThat(refusedWith(service, one(draft("hipaa.entity_type", 1, FactValue.known(Boolean.TRUE)))))
                .as("a boolean for an enum fact").isEqualTo(ScanError.FACT_VALUE_INVALID);
        assertThat(refusedWith(service, one(draft("hipaa.workforce_size", 1, FactValue.known("fifty")))))
                .as("a defined fact no rule reads is refused before its value is typed")
                .isEqualTo(ScanError.FACT_NOT_REQUIRED);
        assertThat(asTenantA(() -> service.submit(one(draft("hipaa.entity_type", 1, FactValue.UNKNOWN)))).facts())
                .containsEntry("hipaa.entity_type", FactValue.UNKNOWN);
    }

    @Test
    @Tag("CTX-04")
    void CTX04_everyAssertionNamesItsFactDefinitionAndVersion() {
        ContextService service = service(Set.of());
        OperatingContextVersion stored = asTenantA(() -> service.submit(
                one(draft("hipaa.covered_entity", 1, FactValue.known(Boolean.TRUE)))));

        FactAssertion assertion = stored.assertions().get(0);
        assertThat(assertion.factId()).isEqualTo(reader.facts().get("hipaa.covered_entity").factId());
        assertThat(assertion.factVersion()).isEqualTo(reader.facts().get("hipaa.covered_entity").version());
        assertThat(asTenantA(() -> contexts.find(stored.contextVersionId())).orElseThrow().assertions())
                .containsExactly(assertion);

        assertThatThrownBy(() -> assertion(" ", 1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assertion("", 1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assertion("hipaa.covered_entity", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("CTX-05")
    void CTX05_anEvidenceReferenceIsAUriShapedIdNeverABody() {
        assertThat(assertion("hipaa.covered_entity", 1, "doc:policies/hipaa-2026.pdf").evidenceRef())
                .isEqualTo("doc:policies/hipaa-2026.pdf");
        assertThat(assertion("hipaa.covered_entity", 1, null).evidenceRef()).isNull();
        assertThat(assertion("hipaa.covered_entity", 1, "doc:" + "a".repeat(500)).evidenceRef()).hasSize(504);

        for (String body : List.of("doc:" + "a".repeat(596), "has space", "{\"body\":1}", "doc:line1\nline2", "doc:",
                "Doc:upper", "doc:with space", "doc:nul\u0000byte")) {
            assertThatThrownBy(() -> assertion("hipaa.covered_entity", 1, body)).as(body)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @Tag("DOM-02")
    void DOM02_anAssertionIsLateWhenReceivedMoreThanTheThresholdAfterItWasObserved() {
        ContextService service = service(Set.of());
        OperatingContextVersion stored = asTenantA(() -> service.submit(new ContextDraft(null, List.of(
                draft("hipaa.covered_entity", 1, FactValue.known(Boolean.TRUE), NOW.minus(Duration.ofDays(8))),
                draft("hipaa.entity_type", 1, FactValue.known("HEALTH_PLAN"), NOW.minus(Duration.ofDays(6)))))));

        assertThat(stored.assertions().get(0).late()).isTrue();
        assertThat(stored.assertions().get(1).late()).isFalse();
        assertThat(stored.assertions().get(0).receivedAt()).isEqualTo(NOW);
        assertThat(stored.assertions().get(0).observedAt()).isEqualTo(NOW.minus(Duration.ofDays(8)));
    }
}
