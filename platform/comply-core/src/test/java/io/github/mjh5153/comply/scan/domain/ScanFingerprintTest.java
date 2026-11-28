package io.github.mjh5153.comply.scan.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SCAN-11", "ING-21", "ING-22", "TEST-03"})
class ScanFingerprintTest {
    private static final TenantId TENANT = TenantId.of("00000000-0000-0000-0000-0000000000a1");
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final CatalogVersionId CATALOG = CatalogVersionId.of("catalog_2026_11_28_1");
    private static final ContentHash CONTEXT = ContentHash.of("context".getBytes(StandardCharsets.UTF_8));
    private static final ContentHash SCOPE = ContentHash.of("scope".getBytes(StandardCharsets.UTF_8));

    private static PinnedVersions pinned() {
        return new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, null, null);
    }

    private static FactAssertion assertion(String factId, boolean value) {
        return new FactAssertion(factId, 1, "acme-corp", FactValue.known(value), AssertionSource.ORGANIZATION,
                AssertionMethod.DECLARED, NOW.minus(Duration.ofDays(1)), NOW, VerificationStatus.SELF_ATTESTED, null,
                null, false);
    }

    private static OperatingContextVersion context(List<FactAssertion> assertions) {
        return new OperatingContextVersion(TENANT, UUID.randomUUID(), null, assertions,
                OperatingContextVersion.hashOf(assertions), NOW);
    }

    private static AssessmentScopeVersion scope(List<String> included, List<ScopeItem> items) {
        return new AssessmentScopeVersion(TENANT, UUID.randomUUID(), UUID.randomUUID(), null, included, List.of(),
                items, AssessmentScopeVersion.hashOf(included, List.of(), items), NOW);
    }

    private static ContentHash fingerprint(OperatingContextVersion context, AssessmentScopeVersion scope) {
        return ScanFingerprint.of(TENANT, context.contentHash(), scope.contentHash(), ScanOptions.none(), pinned());
    }

    private static List<FactAssertion> threeAssertions() {
        return List.of(assertion("hipaa.covered_entity", true), assertion("hipaa.business_associate", false),
                assertion("nist.system_in_scope", true));
    }

    private static List<ScopeItem> threeItems() {
        return List.of(new ScopeItem(ScopeKind.SYSTEM, "ehr", true, "primary record system"),
                new ScopeItem(ScopeKind.DATASET, "claims", true, "claims data"),
                new ScopeItem(ScopeKind.LOCATION, "hq", false, "out of scope"));
    }

    @Test
    @Tag("TEST-03")
    @Tag("ING-21")
    void TEST03_ING21_theFingerprintIsStableUnderReordering() {
        List<FactAssertion> assertions = threeAssertions();
        List<FactAssertion> reversed = new ArrayList<>(assertions);
        Collections.reverse(reversed);
        OperatingContextVersion first = context(assertions);
        OperatingContextVersion second = context(reversed);
        assertThat(second.contentHash()).isEqualTo(first.contentHash());

        List<String> prefixes = List.of("hipaa:164", "nist:800-53", "gdpr:art-5");
        List<String> shuffledPrefixes = List.of("nist:800-53", "gdpr:art-5", "hipaa:164");
        List<ScopeItem> items = threeItems();
        List<ScopeItem> shuffledItems = List.of(items.get(2), items.get(0), items.get(1));
        AssessmentScopeVersion scopeA = scope(prefixes, items);
        AssessmentScopeVersion scopeB = scope(shuffledPrefixes, shuffledItems);
        assertThat(scopeB.contentHash()).isEqualTo(scopeA.contentHash());
        assertThat(fingerprint(second, scopeB)).isEqualTo(fingerprint(first, scopeA));

        Random random = new Random(7);
        Set<ContentHash> fingerprints = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            List<FactAssertion> permutedAssertions = new ArrayList<>(assertions);
            Collections.shuffle(permutedAssertions, random);
            List<String> permutedPrefixes = new ArrayList<>(prefixes);
            Collections.shuffle(permutedPrefixes, random);
            List<ScopeItem> permutedItems = new ArrayList<>(items);
            Collections.shuffle(permutedItems, random);
            fingerprints.add(fingerprint(context(permutedAssertions), scope(permutedPrefixes, permutedItems)));
        }
        assertThat(fingerprints).hasSize(1).containsExactly(fingerprint(first, scopeA));
    }

    @Test
    @Tag("ING-21")
    @Tag("ING-22")
    void ING21_ING22_everyInputChangesTheFingerprint() {
        ContentHash base = ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(), pinned());
        CatalogVersionId otherCatalog = CatalogVersionId.of("catalog_2026_11_28_2");
        PinnedVersions p = pinned();
        Set<ContentHash> all = new HashSet<>();
        all.add(base);
        all.add(ScanFingerprint.of(TenantId.of("00000000-0000-0000-0000-0000000000b2"), CONTEXT, SCOPE,
                ScanOptions.none(), p));
        all.add(ScanFingerprint.of(TENANT, ContentHash.of("other".getBytes(StandardCharsets.UTF_8)), SCOPE,
                ScanOptions.none(), p));
        all.add(ScanFingerprint.of(TENANT, CONTEXT, ContentHash.of("other".getBytes(StandardCharsets.UTF_8)),
                ScanOptions.none(), p));
        all.add(ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(),
                new PinnedVersions(otherCatalog, RulesetVersionId.boundTo(otherCatalog), "engine/1", null, null,
                        null)));
        all.add(ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/2", null, null, null)));
        all.add(ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", "c1", null, null)));
        all.add(ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, "p1", null)));
        all.add(ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, null, "m1")));
        assertThat(all).as("nine single-input changes and the base").hasSize(9);

        // The ruleset id moves with the catalog id, so it is also covered on its own by the text of the fingerprint.
        PinnedVersions allSet = new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", "c1", "p1",
                "m1");
        all.add(ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(), allSet));
        all.add(ScanFingerprint.of(TENANT, SCOPE, CONTEXT, ScanOptions.none(), p));
        assertThat(all).as("eleven distinct inputs").hasSize(11);
    }

    @Test
    @Tag("SCAN-11")
    void SCAN11_theFingerprintIsSha256OverTheCanonicalInputs() {
        PinnedVersions p = new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, "p1",
                null);
        ContentHash options = ScanOptions.none().hash();
        String expectedText = "scan-fingerprint/1\n"
                + "tenant|00000000-0000-0000-0000-0000000000a1\n"
                + "context|" + CONTEXT.value() + "\n"
                + "scope|" + SCOPE.value() + "\n"
                + "options|" + options.value() + "\n"
                + "catalog|catalog_2026_11_28_1\n"
                + "ruleset|ruleset_2026_11_28_1\n"
                + "engine|engine/1\n"
                + "classifier|-\n"
                + "prompt|p1\n"
                + "model|-";
        assertThat(expectedText.split("\n")).hasSize(11);
        ContentHash actual = ScanFingerprint.of(TENANT, CONTEXT, SCOPE, ScanOptions.none(), p);
        assertThat(actual).isEqualTo(ContentHash.of(expectedText.getBytes(StandardCharsets.UTF_8)));
        assertThat(actual.value()).matches("^sha256:[0-9a-f]{64}$");
        assertThat(ScanOptions.none().canonical()).isEqualTo("options/1{}");

        UUID contextId = UUID.fromString("00000000-0000-0000-0000-000000000c01");
        UUID scopeId = UUID.fromString("00000000-0000-0000-0000-000000000501");
        String requestText = "scan-request/1\ncontext|" + contextId + "\nscope|" + scopeId + "\noptions|options/1{}";
        assertThat(ScanFingerprint.requestHash(contextId, scopeId, ScanOptions.none()))
                .isEqualTo(ContentHash.of(requestText.getBytes(StandardCharsets.UTF_8)));
    }
}
