package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Opaque, keyed tenant reference for logs; the raw tenantId never leaves the request (FR-12). */
@Implements({"FR-12"})
public final class TenantRefHasher {
    private static final int MIN_KEY_BYTES = 32;
    private final SecretKeySpec key;

    public TenantRefHasher(byte[] key) {
        if (key == null || key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("tenant-ref key must be at least 32 bytes");
        }
        this.key = new SecretKeySpec(key.clone(), "HmacSHA256");
    }

    public static TenantRefHasher fromConfiguredKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("tenant-ref key must be at least 32 bytes");
        }
        return new TenantRefHasher(key.getBytes(StandardCharsets.UTF_8));
    }

    /** HMACs the raw UUID text via value(); TenantId.toString() is redacted and must never be used here. */
    public String refFor(TenantId tenantId) {
        return hmac("tr_", tenantId.value().toString());
    }

    /** Subject refs are logged only as this keyed hash (OBS-03); same key as tenant refs, different prefix. */
    public String refForSubject(String subjectRef) {
        return hmac("sr_", subjectRef);
    }

    private String hmac(String prefix, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] digest = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
            return prefix + HexFormat.of().formatHex(digest, 0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
