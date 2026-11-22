package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.io.InputStream;

/**
 * Fetched bytes staged outside the heap with their SHA-256 computed while streaming (ING-11). Closing it deletes the
 * staged copy. The bytes are never parsed, rendered or scanned for links here (SEC-16, NG-01).
 */
@Implements({"ING-11"})
public interface StagedContent extends AutoCloseable {
    ContentHash sha256();

    long bytes();

    long compressedBytes();

    String contentType();

    InputStream open() throws IOException;

    @Override
    void close();
}
