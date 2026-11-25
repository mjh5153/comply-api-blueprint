package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-18", "DATA-40", "INV-11", "REL-07"})
class ReuseKeyTest {
    private static final ContentHash HASH = ContentHash.of("catalog".getBytes(StandardCharsets.UTF_8));

    @Test
    @Tag("ING-18")
    @Tag("DATA-40")
    void ING18_DATA40_theKeyIsHashParserVersionAndSchemaVersionAndEachPartChangesIt() {
        ReuseKey key = ReuseKey.current(HASH, ParserId.OSCAL_CATALOG_JSON);

        assertThat(key.parserVersion()).isEqualTo(new ParserVersion(1));
        assertThat(key.schemaVersion()).isEqualTo(CanonicalSchemaVersion.CURRENT);
        assertThat(key.schemaVersion().value()).isEqualTo("canonical/1");
        assertThat(new ReuseKey(ContentHash.of(new byte[] {1}), key.parserId(), key.parserVersion(),
                key.schemaVersion()).lockKey()).isNotEqualTo(key.lockKey());
        assertThat(new ReuseKey(HASH, ParserId.ECFR_FULL_XML, key.parserVersion(), key.schemaVersion()).lockKey())
                .isNotEqualTo(key.lockKey());
        assertThat(new ReuseKey(HASH, key.parserId(), new ParserVersion(2), key.schemaVersion()).lockKey())
                .isNotEqualTo(key.lockKey());
        assertThat(new ReuseKey(HASH, key.parserId(), key.parserVersion(), new CanonicalSchemaVersion("canonical/2"))
                .lockKey()).isNotEqualTo(key.lockKey());
        assertThatThrownBy(() -> new ParserVersion(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CanonicalSchemaVersion("v1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("INV-11")
    @Tag("REL-07")
    void INV11_REL07_theSameInputsAlwaysGiveTheSameKeyAndLock() {
        ReuseKey first = ReuseKey.current(HASH, ParserId.ECFR_FULL_XML);
        ReuseKey second = ReuseKey.current(ContentHash.parse(HASH.value()), ParserId.ECFR_FULL_XML);

        assertThat(second).isEqualTo(first);
        assertThat(second.lockKey()).isEqualTo(first.lockKey());
    }
}
