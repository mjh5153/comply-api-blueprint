package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"INV-01", "AGT-22", "NORM-17"})
class VersionRecordsTest {
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z"));
    static final ContentHash H1 = ContentHash.parse("sha256:" + "a".repeat(64));
    static final ContentHash H2 = ContentHash.parse("sha256:" + "b".repeat(64));

    static MemberRun run(String source, String request, ContentHash hash) {
        return new MemberRun(UUID.randomUUID(), SourceId.of(source), request, hash, AT);
    }

    @Test
    @Tag("INV-01")
    @Tag("AGT-22")
    void INV01_AGT22_versionRecordsAreImmutableAndSharedCatalogScoped() {
        CatalogVersionId id = CatalogVersionId.on(LocalDate.of(2026, 11, 26), 3);
        assertThat(id.value()).isEqualTo("catalog_2026_11_26_3");
        assertThat(RulesetVersionId.boundTo(id).value()).isEqualTo("ruleset_2026_11_26_3");
        List<UUID> members = new ArrayList<>(List.of(UUID.randomUUID()));
        CatalogVersion version = new CatalogVersion(id, UUID.randomUUID(), null, members, "publisher-1", AT,
                Scope.sharedCatalog());
        members.clear();
        assertThat(version.memberRunIds()).hasSize(1);
        assertThatThrownBy(() -> version.memberRunIds().add(UUID.randomUUID()))
                .isInstanceOf(UnsupportedOperationException.class);
        RulesetVersion ruleset = RulesetVersion.emptyFor(version);
        assertThat(ruleset.ruleCount()).isZero();
        assertThat(ruleset.catalogVersionId()).isEqualTo(id);
        assertThat(ruleset.scope()).isEqualTo(Scope.sharedCatalog());

        Scope tenant = Scope.tenant(TenantId.of("0b6d1c1e-8c1e-4f43-9d55-1f0d0a7f3c21"));
        assertThatThrownBy(() -> new CatalogVersion(id, UUID.randomUUID(), null, List.of(UUID.randomUUID()), "p", AT, tenant))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.boundTo(id), id, 0, tenant))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.boundTo(id), id, -1, Scope.sharedCatalog()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(RulesetVersion.forRules(version, 2).ruleCount()).isEqualTo(2);
        assertThatThrownBy(() -> new RulesetVersion(RulesetVersionId.of("ruleset_2026_11_26_4"), id, 0, Scope.sharedCatalog()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CatalogVersion(id, UUID.randomUUID(), null, List.of(), "p", AT, Scope.sharedCatalog()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CatalogVersionId.on(LocalDate.of(2026, 11, 26), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CatalogVersionId.of("catalog_2026_1_26_1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RulesetVersionId.of("catalog_2026_11_26_1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("NORM-17")
    void NORM17_membershipReplacesTheSameRequestAndKeepsTheRest() {
        MemberRun nistOld = run("nist-sp-800-53-r5", "catalog", H1);
        MemberRun hipaa = run("hipaa-45-cfr", "part-164", H1);
        MemberRun nistNew = run("nist-sp-800-53-r5", "catalog", H2);

        assertThat(CatalogMembership.next(List.of(), nistOld)).containsExactly(nistOld.runId());
        assertThat(CatalogMembership.next(List.of(nistOld, hipaa), nistNew)).containsExactly(hipaa.runId(), nistNew.runId());
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), nistOld)).isTrue();
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), run("nist-sp-800-53-r5", "catalog", H1))).isFalse();
        assertThat(CatalogMembership.conflicts(List.of(nistOld, hipaa), nistNew)).isFalse();
        assertThatThrownBy(() -> CatalogMembership.next(List.of(nistOld), nistOld)).isInstanceOf(IllegalArgumentException.class);
    }
}
