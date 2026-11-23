package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Create-only names, like the real stores. Records manifests as objects so tests can inspect them. */
final class FakeStore implements RawArtifactStore {
    final Map<String, Object> objects = new LinkedHashMap<>();
    boolean failManifestWrites;
    RuntimeException failArtifactWritesWith;

    @Override
    public StoreWrite putArtifact(ArtifactKey key, StagedContent content) {
        if (failArtifactWritesWith != null) {
            throw failArtifactWritesWith;
        }
        return objects.putIfAbsent(key.artifactName(), content.sha256()) == null
                ? StoreWrite.CREATED : StoreWrite.ALREADY_PRESENT;
    }

    @Override
    public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException {
        if (failManifestWrites) {
            throw new ArtifactStoreException("injected manifest write failure", null);
        }
        return objects.putIfAbsent(key.manifestName(), manifest) == null
                ? StoreWrite.CREATED : StoreWrite.ALREADY_PRESENT;
    }

    @Override
    public Optional<byte[]> read(String objectName) {
        return Optional.empty();
    }
}
