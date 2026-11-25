package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;

/**
 * Content-addressed, create-only raw store. Every write is "create if absent": an existing object under the same key
 * is never replaced and is reported as ALREADY_PRESENT, which is a success because the key is the content hash
 * (ING-13, ING-17, DATA-09, AC-02). The manifest is written after the artifact.
 */
@Implements({"TF-04", "DATA-36", "ING-13", "ING-17", "DATA-09", "AC-02", "ING-14"})
public interface RawArtifactStore {
    StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException;

    StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException;

    Optional<byte[]> read(String objectName) throws ArtifactStoreException;

    /**
     * The stored object as a stream, for normalization (ING-14); empty when absent. The caller closes it. The default
     * reads the whole object; adapters that can stream override it.
     */
    default Optional<InputStream> open(String objectName) throws ArtifactStoreException {
        return read(objectName).map(ByteArrayInputStream::new);
    }
}
