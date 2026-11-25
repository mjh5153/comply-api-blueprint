package io.github.mjh5153.comply.adapters.store;

import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.ArtifactKey;
import io.github.mjh5153.comply.ingestion.domain.ArtifactStoreException;
import io.github.mjh5153.comply.ingestion.domain.RetrievalManifest;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.ingestion.domain.StoreWrite;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.util.Objects;
import java.util.Optional;

/**
 * Create-only writes to the raw bucket. Every write carries {@code ifGenerationMatch=0}; a 412 means the object
 * already exists under this content-hash key and counts as success (ING-13, ING-17, DATA-09, AC-02). Only the content
 * type is set as object metadata; the database row is the run record (DATA-08).
 */
@Implements({"ING-13", "ING-17", "DATA-08", "DATA-09", "AC-02", "ING-14"})
public final class GcsRawArtifactStore implements RawArtifactStore {
    private static final int PRECONDITION_FAILED = 412;
    private static final int NOT_FOUND = 404;

    private final Storage storage;
    private final String bucket;

    public GcsRawArtifactStore(Storage storage, String bucket) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.bucket = Objects.requireNonNull(bucket, "bucket");
    }

    @Override
    public StoreWrite putArtifact(ArtifactKey key, StagedContent content) throws ArtifactStoreException {
        BlobInfo info = BlobInfo.newBuilder(BlobId.of(bucket, key.artifactName()))
                .setContentType(content.contentType()).build();
        try (InputStream in = content.open()) {
            storage.createFrom(info, in, Storage.BlobWriteOption.doesNotExist());
            return StoreWrite.CREATED;
        } catch (StorageException e) {
            return alreadyPresentOrThrow(e, key.artifactName());
        } catch (IOException e) {
            throw new ArtifactStoreException("cannot write " + key.artifactName(), e);
        }
    }

    @Override
    public StoreWrite putManifest(ArtifactKey key, RetrievalManifest manifest) throws ArtifactStoreException {
        BlobInfo info = BlobInfo.newBuilder(BlobId.of(bucket, key.manifestName()))
                .setContentType("application/json").build();
        try {
            storage.create(info, ManifestJson.toJson(manifest), Storage.BlobTargetOption.doesNotExist());
            return StoreWrite.CREATED;
        } catch (StorageException e) {
            return alreadyPresentOrThrow(e, key.manifestName());
        }
    }

    @Override
    public Optional<byte[]> read(String objectName) throws ArtifactStoreException {
        try {
            return Optional.of(storage.readAllBytes(BlobId.of(bucket, objectName)));
        } catch (StorageException e) {
            if (e.getCode() == NOT_FOUND) {
                return Optional.empty();
            }
            throw new ArtifactStoreException("cannot read " + objectName + ": HTTP " + e.getCode(), e);
        }
    }

    /** Streams the object in chunks; the whole artifact is never held in memory (ING-14). */
    @Override
    public Optional<InputStream> open(String objectName) throws ArtifactStoreException {
        try {
            Blob blob = storage.get(BlobId.of(bucket, objectName));
            if (blob == null) {
                return Optional.empty();
            }
            // Pinned to the generation just looked up, so the stream cannot mix two objects.
            return Optional.of(Channels.newInputStream(storage.reader(blob.getBlobId())));
        } catch (StorageException e) {
            throw new ArtifactStoreException("cannot open " + objectName + ": HTTP " + e.getCode(), e);
        }
    }

    private static StoreWrite alreadyPresentOrThrow(StorageException e, String name) throws ArtifactStoreException {
        if (e.getCode() == PRECONDITION_FAILED) {
            return StoreWrite.ALREADY_PRESENT;
        }
        throw new ArtifactStoreException("cannot write " + name + ": HTTP " + e.getCode(), e);
    }
}
