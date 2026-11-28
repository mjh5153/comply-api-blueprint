package io.github.mjh5153.comply.adapters.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.ScanMessageRejected;
import io.github.mjh5153.comply.scan.application.ScanMessageRejected.Reason;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The scan.requested wire contract across versions: a consumer reads the previous and the next minor version and
 * refuses an unknown major (DATA-38, TEST-12). The fixtures are the contract; v1.json is exactly what encode writes.
 */
@Implements({"DATA-38", "TEST-12"})
class ScanRequestedCompatibilityTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ScanRequestedV1Codec CODEC = new ScanRequestedV1Codec(MAPPER);
    private static final ScanRequested FIXED = new ScanRequested(1,
            UUID.fromString("11111111-1111-4111-8111-111111111111"),
            TenantId.of("22222222-2222-4222-8222-222222222222"),
            ContentHash.parse("sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"));

    private static String fixture(String name) throws IOException {
        try (InputStream in = ScanRequestedCompatibilityTest.class.getResourceAsStream("/scan-requested/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static ScanMessageRejected rejected(String json) {
        return catchThrowableOfType(() -> CODEC.decode(json), ScanMessageRejected.class);
    }

    private static void assertNoInputEchoed(ScanMessageRejected e, String... fragments) {
        assertThat(e).isNotNull();
        assertThat(e.getMessage()).isEqualTo(e.reason().name());
        for (String fragment : fragments) {
            assertThat(e.getMessage()).doesNotContain(fragment);
            assertThat(String.valueOf(e.getCause())).doesNotContain(fragment);
        }
    }

    @Test
    @Tag("DATA-38")
    @Tag("TEST-12")
    void DATA38_TEST12_consumersReadPreviousAndNextMinorVersionsAndRefuseAnUnknownMajor() throws IOException {
        assertThat(CODEC.decode(fixture("v1.json"))).isEqualTo(FIXED);
        assertThat(CODEC.decode(fixture("v1-next-minor.json"))).isEqualTo(FIXED);

        ScanMessageRejected major = rejected(fixture("v2-major.json"));
        assertThat(major.reason()).isEqualTo(Reason.UNKNOWN_MAJOR);
        assertNoInputEchoed(major, "11111111", "22222222", "sha256", "0123456789");
        ScanMessageRejected zero = rejected(fixture("v0.json"));
        assertThat(zero.reason()).isEqualTo(Reason.UNKNOWN_MAJOR);
        assertNoInputEchoed(zero, "11111111", "22222222", "sha256", "0123456789");

        ObjectNode withoutScanId = (ObjectNode) MAPPER.readTree(fixture("v1.json"));
        withoutScanId.remove("scanId");
        ScanMessageRejected missing = rejected(MAPPER.writeValueAsString(withoutScanId));
        assertThat(missing.reason()).isEqualTo(Reason.MISSING_MEMBER);
        assertNoInputEchoed(missing, "22222222", "sha256", "0123456789");

        ScanMessageRejected malformed = rejected("not json");
        assertThat(malformed.reason()).isEqualTo(Reason.MALFORMED);
        assertNoInputEchoed(malformed, "not json");
    }

    @Test
    @Tag("TEST-12")
    void TEST12_mixedVersionProducerAndConsumerRoundTrip() throws IOException {
        assertThat(CODEC.encode(FIXED)).isEqualTo(fixture("v1.json"));

        Random random = new Random(12);
        for (int i = 0; i < 100; i++) {
            byte[] seed = new byte[16];
            random.nextBytes(seed);
            ScanRequested record = new ScanRequested(1, new UUID(random.nextLong(), random.nextLong()),
                    TenantId.of(new UUID(random.nextLong(), random.nextLong()).toString()),
                    ContentHash.of(seed));
            assertThat(CODEC.decode(CODEC.encode(record))).isEqualTo(record);
        }

        // A newer producer that adds members: the consumer still reads the v1 members.
        ObjectNode newer = (ObjectNode) MAPPER.readTree(CODEC.encode(FIXED));
        newer.put("priority", "low");
        newer.putObject("trace").put("x", 1);
        newer.putArray("labels").add("a").add("b");
        assertThat(CODEC.decode(MAPPER.writeValueAsString(newer))).isEqualTo(FIXED);
    }
}
