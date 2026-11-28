package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** SHA-256 over canonical inputs (SCAN-11, ING-21, ING-22). Content hashes make it order-independent (TEST-03). */
@Implements({"SCAN-11", "ING-21", "ING-22", "TEST-03"})
public final class ScanFingerprint {
    private ScanFingerprint() {
    }

    public static ContentHash of(TenantId tenant, ContentHash contextHash, ContentHash scopeHash, ScanOptions options,
                                 PinnedVersions pinned) {
        String text = String.join("\n",
                "scan-fingerprint/1",
                "tenant|" + tenant.value(),
                "context|" + contextHash.value(),
                "scope|" + scopeHash.value(),
                "options|" + options.hash().value(),
                "catalog|" + pinned.catalog().value(),
                "ruleset|" + pinned.ruleset().value(),
                "engine|" + pinned.engineVersion(),
                "classifier|" + orDash(pinned.classifierVersion()),
                "prompt|" + orDash(pinned.promptVersion()),
                "model|" + orDash(pinned.modelVersion()));
        return ContentHash.of(text.getBytes(StandardCharsets.UTF_8));
    }

    /** What an Idempotency-Key is bound to: the request as sent, by version id. */
    public static ContentHash requestHash(UUID contextVersionId, UUID scopeVersionId, ScanOptions options) {
        String text = String.join("\n", "scan-request/1", "context|" + contextVersionId, "scope|" + scopeVersionId,
                "options|" + options.canonical());
        return ContentHash.of(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String orDash(String v) {
        return v == null ? "-" : v;
    }
}
