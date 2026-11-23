package io.github.mjh5153.comply.adapters.store.testing;

import io.github.mjh5153.comply.adapters.store.ManifestJson;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** A create-only store in memory, for core and job tests. Manifest writes can be made to fail (REL-08 tests). */
public final class InMemoryRawArtifactStore implements RawArtifactStore {
    private final ConcurrentMap<String, byte[]> objects = new ConcurrentHashMap<>();
    private volatile boolean failManifestWrites;

    public void failManifestWrites(boolean fail) {
        this.failManifestWrites = fail;
    }

    public Set<String> objectNames() {
        return new TreeSet<>(objects.keySet());
    }

    @Override
    public StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException {
        try (InputStream in = content.open()) {
            return put(key.artifactName(), in.readAllBytes());
        } catch (IOException e) {
            throw new ArtifactStoreException("cannot read staged content", e);
        }
    }

    @Override
    public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException {
        if (failManifestWrites) {
            throw new ArtifactStoreException("injected manifest write failure", null);
        }
        return put(key.manifestName(), ManifestJson.toJson(manifest));
    }

    @Override
    public Optional<byte[]> read(String objectName) {
        return Optional.ofNullable(objects.get(objectName)).map(byte[]::clone);
    }

    private StoreWrite put(String name, byte[] bytes) {
        return objects.putIfAbsent(name, bytes) == null ? StoreWrite.CREATED : StoreWrite.ALREADY_PRESENT;
    }
}
