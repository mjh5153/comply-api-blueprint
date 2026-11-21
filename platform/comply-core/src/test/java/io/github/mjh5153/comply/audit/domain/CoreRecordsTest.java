package io.github.mjh5153.comply.audit.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.Scope;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class CoreRecordsTest {

    static final TenantId TENANT = TenantId.of("11111111-1111-4111-8111-111111111111");

    @Test
    @Tag("DATA-20")
    void DATA20_auditEventCarriesOnlyActorActionTargetVersionOutcomeAndReferences() {
        assertThat(Arrays.stream(AuditEvent.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("auditId", "scope", "actorRef", "action", "targetType", "targetRef",
                        "targetVersion", "outcome", "occurredAt", "traceRef");
        assertThatThrownBy(() -> new AuditEvent(UUID.randomUUID(), Scope.tenant(TENANT), "actor",
                "scan.accept", "scan", "x".repeat(201), "1", AuditOutcome.SUCCEEDED, Instant.EPOCH, "t"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("targetRef");
    }

    @Test
    @Tag("DATA-20")
    void DATA20_auditEventAcceptsBoundaryValuesAndRejectsMalformedActionsAndMissingActors() {
        AuditEvent ok = new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), "actor", "scan.accept", "scan",
                "x".repeat(200), null, AuditOutcome.REJECTED, Instant.EPOCH, null);

        assertThat(ok.targetRef()).hasSize(200);
        assertThatThrownBy(() -> new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), "actor", "Scan Accept",
                "scan", "r", null, AuditOutcome.FAILED, Instant.EPOCH, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("action");
        assertThatThrownBy(() -> new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), null, "scan.accept",
                "scan", "r", null, AuditOutcome.FAILED, Instant.EPOCH, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("actorRef");
    }

    @Test
    @Tag("DATA-20")
    @Tag("OBS-03")
    void DATA20_OBS03_auditEventToStringDoesNotLeakActorTargetOrTenantIdentifiers() {
        AuditEvent event = new AuditEvent(UUID.randomUUID(), Scope.tenant(TENANT), "actor-secret-ref",
                "scan.accept", "scan", "target-secret-ref", "1", AuditOutcome.SUCCEEDED, Instant.EPOCH, "t");

        assertThat(event.toString()).doesNotContain("actor-secret-ref").doesNotContain("target-secret-ref")
                .doesNotContain(TENANT.value().toString());
    }

    @Test
    @Tag("DATA-19")
    void DATA19_outboxPayloadIsByteBoundedAndTypeChecked() {
        OutboxEvent ok = new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1,
                "{\"scan_id\":\"0b6d1c1e-8c1e-4f43-9d55-1f0d0a7f3c21\"}", Instant.EPOCH);

        assertThat(ok.schemaVersion()).isEqualTo(1);
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1,
                "{\"blob\":\"" + "a".repeat(OutboxEvent.MAX_PAYLOAD_BYTES) + "\"}", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2048");
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), "Scan Requested", 1, "{}", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DATA-19")
    void DATA19_outboxPayloadLimitIsMeasuredInBytesAndAcceptsTheExactBoundary() {
        String exact = "a".repeat(OutboxEvent.MAX_PAYLOAD_BYTES);
        OutboxEvent atLimit = new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1, exact, Instant.EPOCH);

        assertThat(atLimit.payloadJson()).hasSize(2048);
        String multiByte = "é".repeat(OutboxEvent.MAX_PAYLOAD_BYTES / 2 + 1);
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1, multiByte,
                Instant.EPOCH)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2048");
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 0, "{}",
                Instant.EPOCH)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("schemaVersion");
    }

    @Test
    @Tag("DATA-19")
    void DATA19_outboxEventTypeIsCappedAtSixtyFourCharacters() {
        String max = "a." + "b".repeat(62);
        assertThat(new OutboxEvent(TENANT, UUID.randomUUID(), max, 1, "{}", Instant.EPOCH).eventType()).hasSize(64);
        String over = "a." + "b".repeat(63);
        assertThatThrownBy(() -> new OutboxEvent(TENANT, UUID.randomUUID(), over, 1, "{}", Instant.EPOCH))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("eventType");
    }

    @Test
    @Tag("NFR-08")
    void NFR08_modelResponseRejectsNegativeTokenCounts() {
        assertThat(new ModelResponse("{}", 0, 0).inputTokens()).isZero();
        assertThatThrownBy(() -> new ModelResponse("{}", -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModelResponse("{}", 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DATA-24")
    void DATA24_registryRejectsNullCopy() {
        assertThatThrownBy(() -> new DerivedCopyRegistry().register(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @Tag("DATA-19")
    @Tag("OBS-03")
    void DATA19_OBS03_outboxEventToStringDoesNotLeakTenantOrPayload() {
        OutboxEvent event = new OutboxEvent(TENANT, UUID.randomUUID(), "scan.requested", 1,
                "{\"secret\":\"payload-secret\"}", Instant.EPOCH);

        assertThat(event.toString()).doesNotContain(TENANT.value().toString()).doesNotContain("payload-secret");
    }

    @Test
    @Tag("NFR-08")
    @Tag("OBS-03")
    void NFR08_OBS03_modelRequestBoundsOutputTokensAndNeverPrintsPromptInput() {
        assertThat(new ModelRequest("p1", "m", "{}", 1).maxOutputTokens()).isEqualTo(1);
        assertThat(new ModelRequest("p1", "m", "{}", 8192).maxOutputTokens()).isEqualTo(8192);
        assertThatThrownBy(() -> new ModelRequest("p1", "m", "{}", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ModelRequest("p1", "m", "{}", 8193))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new ModelRequest("p1", "m", "{\"doc\":\"prompt-secret\"}", 10).toString())
                .doesNotContain("prompt-secret");
        assertThat(new ModelResponse("{\"a\":\"output-secret\"}", 1, 2).toString())
                .doesNotContain("output-secret");
    }

    @Test
    @Tag("DATA-27")
    void DATA27_dispositionIsAPolicyIdentifierWithoutCodedDurations() {
        assertThat(Arrays.stream(DispositionPolicyId.values()).map(DispositionPolicyId::id)).containsExactly(
                "POL-REG-EVIDENCE", "POL-TENANT-RESULT", "POL-OPS-ATTEMPT", "POL-OUTBOX", "POL-AUDIT",
                "POL-TELEMETRY");
        assertThat(Arrays.stream(DispositionPolicyId.class.getDeclaredFields()).map(f -> f.getType()))
                .isNotEmpty()
                .noneMatch(t -> t.getName().startsWith("java.time") || t == long.class || t == int.class
                        || Number.class.isAssignableFrom(t));
        assertThat(Arrays.stream(DispositionPolicyId.class.getDeclaredMethods()).map(Method::getReturnType))
                .isNotEmpty()
                .noneMatch(t -> t.getName().startsWith("java.time"));
    }

    @Test
    @Tag("DATA-24")
    void DATA24_derivedCopiesRegisterForRebuildInvalidateAndPurge() {
        DerivedCopyRegistry registry = new DerivedCopyRegistry();
        DerivedCopy cache = new DerivedCopy() {
            @Override public String name() { return "evidence-bundle-cache"; }
            @Override public void rebuild(String fromVersion) { }
            @Override public void invalidate(String key) { }
            @Override public void purge(TenantId tenantId) { }
        };
        registry.register(cache);

        assertThat(registry.all()).containsExactly(cache);
        assertThatThrownBy(() -> registry.register(cache)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Arrays.stream(DerivedCopy.class.getDeclaredMethods()).map(Method::getName))
                .containsExactlyInAnyOrder("name", "rebuild", "invalidate", "purge");
        assertThatThrownBy(() -> registry.all().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
