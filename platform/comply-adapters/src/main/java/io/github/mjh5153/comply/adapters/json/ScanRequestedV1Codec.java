package io.github.mjh5153.comply.adapters.json;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.ScanMessageRejected;
import io.github.mjh5153.comply.scan.application.ScanMessageRejected.Reason;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.UUID;

/**
 * scan.requested v1 on the wire: {"schemaVersion":1,"scanId":..,"tenantRef":..,"fingerprint":..}. The tenantRef is
 * the tenant's UUID, the worker's only handle on the tenant. Unknown members are ignored so a later minor version
 * still decodes; another major version is refused (DATA-38, TEST-12).
 */
@Implements({"DATA-38", "TEST-12"})
public final class ScanRequestedV1Codec implements ScanMessageCodec {
    private final ObjectMapper mapper;

    public ScanRequestedV1Codec(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public String encode(ScanRequested message) {
        try {
            return mapper.writeValueAsString(mapper.createObjectNode()
                    .put("schemaVersion", message.schemaVersion())
                    .put("scanId", message.scanId().toString())
                    .put("tenantRef", message.tenant().value().toString())
                    .put("fingerprint", message.fingerprint().value()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("scan.requested is not serializable", e);
        }
    }

    @Override
    public ScanRequested decode(String json) {
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new ScanMessageRejected(Reason.MALFORMED);
        }
        if (root == null || !root.isObject()) {
            throw new ScanMessageRejected(Reason.MALFORMED);
        }
        JsonNode version = root.get("schemaVersion");
        if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()) {
            throw new ScanMessageRejected(Reason.MISSING_MEMBER);
        }
        if (version.intValue() != ScanRequested.SCHEMA_VERSION) {
            throw new ScanMessageRejected(Reason.UNKNOWN_MAJOR);
        }
        String scanId = text(root, "scanId");
        String tenantRef = text(root, "tenantRef");
        String fingerprint = text(root, "fingerprint");
        try {
            return new ScanRequested(ScanRequested.SCHEMA_VERSION, UUID.fromString(scanId),
                    TenantId.of(tenantRef), ContentHash.parse(fingerprint));
        } catch (IllegalArgumentException e) {
            throw new ScanMessageRejected(Reason.MALFORMED);
        }
    }

    private static String text(JsonNode root, String member) {
        JsonNode node = root.get(member);
        if (node == null || node.isNull()) {
            throw new ScanMessageRejected(Reason.MISSING_MEMBER);
        }
        if (!node.isTextual()) {
            throw new ScanMessageRejected(Reason.MALFORMED);
        }
        return node.textValue();
    }
}
