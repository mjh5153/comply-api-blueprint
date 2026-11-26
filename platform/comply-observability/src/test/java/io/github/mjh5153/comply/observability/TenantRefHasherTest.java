package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TenantRefHasherTest {

    static final String KEY_A = "k".repeat(32);
    static final String KEY_B = "q".repeat(32);
    static final String RAW = "8f0c2a51-6a3f-4d6e-9a1a-2b5f4c3d2e10";
    static final TenantId TENANT = TenantId.of(RAW);

    /** Independent expectation: HMAC-SHA256 over the raw UUID text, first 16 bytes, hex. */
    static String expectedRef(String key, String uuidText) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "tr_" + HexFormat.of().formatHex(mac.doFinal(uuidText.getBytes(StandardCharsets.UTF_8)), 0, 16);
    }

    @Test
    @Tag("FR-12")
    void FR12_tenantRefIsAStableKeyedHashOfTheUuidAndShortKeysAreRejected() throws Exception {
        TenantRefHasher a = TenantRefHasher.fromConfiguredKey(KEY_A);

        assertThat(a.refFor(TENANT)).matches("tr_[0-9a-f]{32}")
                .isEqualTo(a.refFor(TENANT))
                .isEqualTo(expectedRef(KEY_A, RAW))
                .isNotEqualTo(TenantRefHasher.fromConfiguredKey(KEY_B).refFor(TENANT))
                .doesNotContain(RAW.replace("-", "").substring(0, 8))
                .doesNotContain(RAW.substring(0, 8));
        assertThatThrownBy(() -> TenantRefHasher.fromConfiguredKey("short"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at least 32 bytes")
                .hasMessageNotContaining("short");
        assertThatThrownBy(() -> TenantRefHasher.fromConfiguredKey(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TenantRefHasher.fromConfiguredKey(""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("OBS-03")
    void OBS03_subjectRefsAreKeyedSrPrefixedAndDistinctFromTenantRefs() throws Exception {
        String key = "0123456789abcdef0123456789abcdef";
        TenantRefHasher hasher = TenantRefHasher.fromConfiguredKey(key);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = "sr_" + HexFormat.of().formatHex(mac.doFinal("alice".getBytes(StandardCharsets.UTF_8)), 0, 16);

        assertThat(hasher.refForSubject("alice")).isEqualTo(expected).matches("sr_[0-9a-f]{32}");
        assertThat(hasher.refForSubject("bob")).isNotEqualTo(expected);
    }
}
