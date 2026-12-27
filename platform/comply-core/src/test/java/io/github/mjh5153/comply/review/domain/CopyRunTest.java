package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-12"})
class CopyRunTest {
    @Test
    @Tag("RKG-12")
    void RKG12_onlyTheSampleAndDemoRequestKeysAreCopies() {
        assertThat(CopyRun.REQUEST_KEYS).containsExactly("rgw5-sample", "demo");
        assertThat(CopyRun.isCopy("rgw5-sample")).isTrue();
        assertThat(CopyRun.isCopy("demo")).isTrue();
        assertThat(CopyRun.isCopy("part-164")).isFalse();
        assertThat(CopyRun.isCopy("demo-2")).isFalse();
    }

    @Test
    @Tag("RKG-12")
    void RKG12_aCatalogUnitIsACrawlerUnitUnlessMarked() {
        ContentHash h = ContentHash.of(new byte[] {1});
        UUID run = UUID.randomUUID();
        assertThat(new CatalogUnit("a/1", run, h).copy()).isFalse();
        assertThat(new CatalogUnit("a/1", run, h, true).copy()).isTrue();
    }
}
