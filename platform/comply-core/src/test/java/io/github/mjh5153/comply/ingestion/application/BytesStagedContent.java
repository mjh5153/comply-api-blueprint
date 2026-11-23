package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** In-memory staged content. {@code closed} lets tests check that CheckSource always releases the temp file. */
final class BytesStagedContent implements StagedContent {
    private final byte[] bytes;
    private final String contentType;
    boolean closed;

    BytesStagedContent(String body, String contentType) {
        this.bytes = body.getBytes(StandardCharsets.UTF_8);
        this.contentType = contentType;
    }

    @Override
    public ContentHash sha256() {
        return ContentHash.of(bytes);
    }

    @Override
    public long bytes() {
        return bytes.length;
    }

    @Override
    public long compressedBytes() {
        return bytes.length;
    }

    @Override
    public String contentType() {
        return contentType;
    }

    @Override
    public InputStream open() {
        return new ByteArrayInputStream(bytes);
    }

    @Override
    public void close() {
        closed = true;
    }
}
