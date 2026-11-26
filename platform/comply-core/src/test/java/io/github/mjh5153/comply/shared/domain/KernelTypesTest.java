package io.github.mjh5153.comply.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class KernelTypesTest {

    @Test
    @Tag("INV-06")
    @Tag("SEC-07")
    @Tag("FR-12")
    void INV06_SEC07_FR12_scopeIsAnExplicitTypeAndTenantScopeRequiresTenant() {
        Scope shared = Scope.sharedCatalog();
        Scope tenant = Scope.tenant(TenantId.of("8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10"));

        String described = tenant instanceof Scope.Tenant t ? "tenant:" + t.tenantId().value() : "shared";
        assertThat(shared).isInstanceOf(Scope.SharedCatalog.class);
        assertThat(described).isEqualTo("tenant:8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10");
        assertThatThrownBy(() -> Scope.tenant(null)).isInstanceOf(NullPointerException.class);
        assertThat(Scope.class.isSealed()).isTrue();
    }

    @Test
    @Tag("FR-12")
    void FR12_tenantIdToStringIsRedactedAndNeverContainsTheUuid() {
        String raw = "8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10";
        TenantId tenant = TenantId.of(raw);
        Scope scope = Scope.tenant(tenant);
        List<String> texts = List.of(tenant.toString(), "tenant=" + tenant, String.valueOf(tenant),
                scope.toString(), List.of(tenant).toString());

        assertThat(texts).allSatisfy(text -> assertThat(text)
                .doesNotContain(raw, raw.replace("-", ""), "8f0c2a51", "2b5f4c3d2e10")
                .contains("redacted"));
        assertThat(tenant.value().toString()).isEqualTo(raw);
        assertThat(tenant).isEqualTo(TenantId.of(raw));
    }

    @Test
    @Tag("DATA-36")
    @Tag("TEST-01")
    void DATA36_TEST01_contentHashIsCanonicalSha256() {
        ContentHash hash = ContentHash.of("abc".getBytes(StandardCharsets.UTF_8));

        assertThat(hash.value())
                .isEqualTo("sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(ContentHash.parse(hash.value())).isEqualTo(hash);
        assertThatThrownBy(() -> ContentHash.parse("sha256:BA7816BF")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ContentHash.parse("md5:900150983cd24fb0d6963f7d28e17f72"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DATA-39")
    @Tag("TEST-01")
    void DATA39_TEST01_sourceTimesMayBeUnknownAndAreNeverDerivedFromFetchTime() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-07T10:00:00Z"), ZoneOffset.UTC);
        RecordedInstant retrievedAt = RecordedInstant.now(clock);
        SourceEffectiveTime effective = SourceEffectiveTime.unknown("authority did not state an effective date");

        assertThat(effective.value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(retrievedAt.value()).isEqualTo(Instant.parse("2026-11-07T10:00:00Z"));
        for (Class<?> type : Arrays.asList(SourceEffectiveTime.class, SourcePublishedTime.class)) {
            List<Class<?>> forbidden = Arrays.asList(RecordedInstant.class, Clock.class, ObservedAt.class);
            List<Class<?>> parameterTypes = new ArrayList<>();
            for (Constructor<?> c : type.getDeclaredConstructors()) {
                parameterTypes.addAll(Arrays.asList(c.getParameterTypes()));
            }
            for (Method method : type.getDeclaredMethods()) {
                parameterTypes.addAll(Arrays.asList(method.getParameterTypes()));
            }
            for (RecordComponent component : type.getRecordComponents()) {
                parameterTypes.add(component.getType());
            }
            assertThat(parameterTypes).as(type.getSimpleName()).doesNotContainAnyElementsOf(forbidden);
        }
        assertThatThrownBy(() -> SourcePublishedTime.unknown(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(ObservedAt.known(Instant.EPOCH).value()).isEqualTo(new KnownOrUnknown.Known<>(Instant.EPOCH));
    }

    @Test
    @Tag("TEST-01")
    void TEST01_typedIdsRejectMalformedValues() {
        UUID id = UUID.fromString("0b6d1c1e-8c1e-4f43-9d55-1f0d0a7f3c21");

        assertThat(ScanId.of(id.toString()).value()).isEqualTo(id);
        assertThat(CatalogVersionId.of("catalog_2026_11_26_1").value()).isEqualTo("catalog_2026_11_26_1");
        assertThatThrownBy(() -> CatalogVersionId.of("catalog_2026_11_26_0")).isInstanceOf(IllegalArgumentException.class);
        assertThat(SourceId.of("nist-sp-800-53-r5").value()).isEqualTo("nist-sp-800-53-r5");
        assertThatThrownBy(() -> SourceId.of("../etc")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TenantId.of("not-a-uuid")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("OBS-02")
    void OBS02_correlationKeysMatchTheSpecifiedFieldNames() {
        assertThat(Arrays.stream(CorrelationKey.values()).map(CorrelationKey::key)).containsExactly(
                "trace_id", "tenant_ref", "scan_id", "source_id", "retrieval_id", "artifact_hash",
                "catalog_version", "ruleset_version", "context_version", "scope_version", "parser_version",
                "engine_version", "prompt_version", "model_id");
    }
}
