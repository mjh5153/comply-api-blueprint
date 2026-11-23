package io.github.mjh5153.comply.adapters.store.testing;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.store.ManifestJson;
import io.github.mjh5153.comply.adapters.store.StoreFixtures;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Checks every store adapter must pass (umbrella §15.2). Static assertions, not an abstract test class, so each
 * adapter test chooses its own lifecycle. Bodies are unique per call so the checks also run against a shared bucket.
 */
@Implements({"ING-13", "ING-17", "DATA-09", "AC-02", "DATA-07"})
public final class RawArtifactStoreContract {

    private RawArtifactStoreContract() {
    }

    public static void verify(RawArtifactStore store, Path tempDir) throws Exception {
        createOnlyAndTheSameHashTwiceGivesOneObject(store, tempDir);
        aNewHashGetsANewKey(store, tempDir);
        manifestIsCreateOnlyAndHoldsNoBodyOrSecretHeaders(store, tempDir);
    }

    static void createOnlyAndTheSameHashTwiceGivesOneObject(RawArtifactStore store, Path tempDir) throws Exception {
        String body = "<part n=\"164\">" + UUID.randomUUID() + "</part>";
        try (StagedContent first = StoreFixtures.staged(tempDir, body);
                StagedContent second = StoreFixtures.staged(tempDir, body)) {
            ArtifactKey key = StoreFixtures.keyFor(first);
            assertThat(StoreFixtures.keyFor(second)).isEqualTo(key);
            assertThat(store.putArtifact(key, first)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.putArtifact(key, second)).isEqualTo(StoreWrite.ALREADY_PRESENT);
            assertThat(store.read(key.artifactName())).hasValueSatisfying(
                    bytes -> assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(body));
            try (InputStream in = first.open()) {
                assertThat(store.read(key.artifactName()).orElseThrow()).isEqualTo(in.readAllBytes());
            }
        }
        assertThat(store.read("ecfr/ecfr-title45-hipaa/" + "0".repeat(64) + "/artifact")).isEmpty();
    }

    static void aNewHashGetsANewKey(RawArtifactStore store, Path tempDir) throws Exception {
        String unique = UUID.randomUUID().toString();
        try (StagedContent a = StoreFixtures.staged(tempDir, "<a>" + unique + "</a>");
                StagedContent b = StoreFixtures.staged(tempDir, "<b>" + unique + "</b>")) {
            ArtifactKey keyA = StoreFixtures.keyFor(a);
            ArtifactKey keyB = StoreFixtures.keyFor(b);
            assertThat(keyB.artifactName()).isNotEqualTo(keyA.artifactName());
            assertThat(store.putArtifact(keyA, a)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.putArtifact(keyB, b)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.read(keyA.artifactName())).isPresent();
            assertThat(store.read(keyB.artifactName())).isPresent();
        }
    }

    static void manifestIsCreateOnlyAndHoldsNoBodyOrSecretHeaders(RawArtifactStore store, Path tempDir)
            throws Exception {
        String marker = "BODY-" + UUID.randomUUID();
        try (StagedContent content = StoreFixtures.staged(tempDir, "<x>" + marker + "</x>")) {
            ArtifactKey key = StoreFixtures.keyFor(content);
            assertThat(store.putArtifact(key, content)).isEqualTo(StoreWrite.CREATED);
            assertThat(store.putManifest(key, StoreFixtures.manifestFor(content, "\"v1\"")))
                    .isEqualTo(StoreWrite.CREATED);
            assertThat(store.putManifest(key, StoreFixtures.manifestFor(content, "\"v2\"")))
                    .as("a second manifest never replaces the first").isEqualTo(StoreWrite.ALREADY_PRESENT);

            String json = new String(store.read(key.manifestName()).orElseThrow(), StandardCharsets.UTF_8);
            assertThat(json).isEqualTo(new String(ManifestJson.toJson(StoreFixtures.manifestFor(content, "\"v1\"")),
                    StandardCharsets.UTF_8));
            assertThat(json).doesNotContain(marker);
            for (String forbidden : new String[] {"Set-Cookie", "Cookie", "Authorization", "User-Agent", "body"}) {
                assertThat(json).as(forbidden).doesNotContainIgnoringCase("\"" + forbidden + "\"");
            }
        }
    }
}
