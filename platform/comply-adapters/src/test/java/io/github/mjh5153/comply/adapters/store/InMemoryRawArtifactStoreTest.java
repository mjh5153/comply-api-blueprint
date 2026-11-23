package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.store.testing.InMemoryRawArtifactStore;
import io.github.mjh5153.comply.adapters.store.testing.RawArtifactStoreContract;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-13", "ING-17", "DATA-09", "AC-02"})
class InMemoryRawArtifactStoreTest {

    @TempDir
    Path dir;

    @Test
    @Tag("ING-13")
    @Tag("ING-17")
    @Tag("DATA-09")
    @Tag("AC-02")
    void ING13_ING17_DATA09_AC02_theInMemoryStorePassesTheStoreContract() throws Exception {
        RawArtifactStoreContract.verify(new InMemoryRawArtifactStore(), dir);
    }

    @Test
    @Tag("ING-17")
    void ING17_anInjectedManifestFailureIsAStoreError() throws Exception {
        InMemoryRawArtifactStore store = new InMemoryRawArtifactStore();
        store.failManifestWrites(true);
        try (StagedContent content = StoreFixtures.staged(dir, "<x/>")) {
            store.putArtifact(StoreFixtures.keyFor(content), content);
            assertThatThrownBy(() -> store.putManifest(StoreFixtures.keyFor(content),
                    StoreFixtures.manifestFor(content, null))).isInstanceOf(ArtifactStoreException.class);
        }
    }
}
