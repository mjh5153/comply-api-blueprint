package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.LongSupplier;

/** Streams a body to an owner-only temp file while hashing it (ING-11). Close deletes the file. */
@Implements({"ING-11"})
public final class TempFileStagedContent implements StagedContent {
    private final Path path;
    private final ContentHash sha256;
    private final long bytes;
    private final long compressedBytes;
    private final String contentType;

    private TempFileStagedContent(Path path, ContentHash sha256, long bytes, long compressedBytes,
            String contentType) {
        this.path = path;
        this.sha256 = sha256;
        this.bytes = bytes;
        this.compressedBytes = compressedBytes;
        this.contentType = contentType;
    }

    public static TempFileStagedContent stage(Path dir, InputStream body, String contentType,
            LongSupplier compressedBytes) throws IOException {
        Path file = Files.createTempFile(dir, "comply-fetch-", ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long written;
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(file), digest)) {
                written = body.transferTo(out);
            }
            ContentHash hash = new ContentHash("sha256:" + HexFormat.of().formatHex(digest.digest()));
            long compressed = compressedBytes == null ? written : compressedBytes.getAsLong();
            return new TempFileStagedContent(file, hash, written, compressed, contentType);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file);
            throw e;
        } catch (NoSuchAlgorithmException e) {
            Files.deleteIfExists(file);
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    Path path() {
        return path;
    }

    @Override
    public ContentHash sha256() {
        return sha256;
    }

    @Override
    public long bytes() {
        return bytes;
    }

    @Override
    public long compressedBytes() {
        return compressedBytes;
    }

    @Override
    public String contentType() {
        return contentType;
    }

    @Override
    public InputStream open() throws IOException {
        return Files.newInputStream(path);
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
