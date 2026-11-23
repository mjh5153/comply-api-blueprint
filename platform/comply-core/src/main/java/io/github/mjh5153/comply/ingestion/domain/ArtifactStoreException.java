package io.github.mjh5153.comply.ingestion.domain;

/** A store failure other than "the object already exists" (STORAGE_ERROR). */
public final class ArtifactStoreException extends Exception {
    private static final long serialVersionUID = 1L;

    public ArtifactStoreException(String message, Throwable cause) {
        super(FetchFailedException.bounded(message), cause);
    }
}
