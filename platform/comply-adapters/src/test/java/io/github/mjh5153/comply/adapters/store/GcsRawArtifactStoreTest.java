package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The HTTP-code mapping of the GCS adapter against a stub Storage that always throws. No Docker, no emulator. */
@Implements({"ING-13", "ING-17", "DATA-09", "AC-02"})
class GcsRawArtifactStoreTest {
    private static final String BUCKET = "stub-bucket";

    @TempDir
    Path dir;

    /** A Storage whose createFrom, create and readAllBytes all throw StorageException(code). */
    private static Storage failingWith(int code) {
        return (Storage) Proxy.newProxyInstance(Storage.class.getClassLoader(), new Class<?>[] {Storage.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "createFrom":
                        case "create":
                        case "readAllBytes":
                            throw new StorageException(code, "stub " + code);
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private GcsRawArtifactStore storeFailingWith(int code) {
        return new GcsRawArtifactStore(failingWith(code), BUCKET);
    }

    @Test
    @Tag("ING-13")
    @Tag("AC-02")
    void ING13_AC02_aPreconditionFailureOnTheStreamingWriteIsAlreadyPresent() throws Exception {
        try (StagedContent content = StoreFixtures.staged(dir, "<a/>")) {
            assertThat(storeFailingWith(412).putArtifact(StoreFixtures.keyFor(content), content))
                    .isEqualTo(StoreWrite.ALREADY_PRESENT);
        }
    }

    @Test
    @Tag("ING-13")
    @Tag("AC-02")
    void ING13_AC02_aPreconditionFailureOnTheManifestWriteIsAlreadyPresent() throws Exception {
        try (StagedContent content = StoreFixtures.staged(dir, "<a/>")) {
            ArtifactKey key = StoreFixtures.keyFor(content);
            assertThat(storeFailingWith(412).putManifest(key, StoreFixtures.manifestFor(content, "\"v1\"")))
                    .isEqualTo(StoreWrite.ALREADY_PRESENT);
        }
    }

    @Test
    @Tag("ING-17")
    @Tag("DATA-09")
    void ING17_DATA09_noOtherStreamingWriteFailureIsReportedAsAlreadyPresent() throws Exception {
        try (StagedContent content = StoreFixtures.staged(dir, "<a/>")) {
            ArtifactKey key = StoreFixtures.keyFor(content);
            for (int code : new int[] {404, 0, 500}) {
                GcsRawArtifactStore store = storeFailingWith(code);
                assertThatThrownBy(() -> store.putArtifact(key, content)).as("code " + code)
                        .isInstanceOf(ArtifactStoreException.class)
                        .hasMessageContaining("HTTP " + code);
            }
        }
    }

    @Test
    @Tag("ING-17")
    @Tag("DATA-09")
    void ING17_DATA09_noOtherManifestWriteFailureIsReportedAsAlreadyPresent() throws Exception {
        try (StagedContent content = StoreFixtures.staged(dir, "<a/>")) {
            ArtifactKey key = StoreFixtures.keyFor(content);
            for (int code : new int[] {404, 0, 500}) {
                GcsRawArtifactStore store = storeFailingWith(code);
                assertThatThrownBy(() -> store.putManifest(key, StoreFixtures.manifestFor(content, "\"v1\"")))
                        .as("code " + code).isInstanceOf(ArtifactStoreException.class)
                        .hasMessageContaining("HTTP " + code);
            }
        }
    }

    @Test
    @Tag("ING-13")
    void ING13_aMissingObjectReadsAsEmpty() throws Exception {
        assertThat(storeFailingWith(404).read("ecfr/x/artifact")).isEmpty();
    }

    @Test
    @Tag("ING-13")
    void ING13_everyOtherReadFailureIsAStoreException() {
        for (int code : new int[] {412, 0, 500}) {
            GcsRawArtifactStore store = storeFailingWith(code);
            assertThatThrownBy(() -> store.read("ecfr/x/artifact")).as("code " + code)
                    .isInstanceOf(ArtifactStoreException.class).hasMessageContaining("HTTP " + code);
        }
    }
}
