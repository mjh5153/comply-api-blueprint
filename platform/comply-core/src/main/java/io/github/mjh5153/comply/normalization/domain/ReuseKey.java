package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Immutable input hash plus parser, parser version and canonical schema version (ING-18, DATA-40). Identical content
 * under the same versions is normalized once (INV-11, REL-07); any version change gives a new key, so new rows are
 * written and old ones stay (INV-12).
 */
@Implements({"ING-18", "DATA-40", "INV-11", "REL-07"})
public record ReuseKey(ContentHash contentHash, ParserId parserId, ParserVersion parserVersion,
        CanonicalSchemaVersion schemaVersion) {
    public ReuseKey {
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(parserId, "parserId");
        Objects.requireNonNull(parserVersion, "parserVersion");
        Objects.requireNonNull(schemaVersion, "schemaVersion");
    }

    public static ReuseKey current(ContentHash contentHash, ParserId parserId) {
        return new ReuseKey(contentHash, parserId, parserId.currentVersion(), CanonicalSchemaVersion.CURRENT);
    }

    /** The advisory lock for this key: the first 8 bytes of a SHA-256, in a namespace apart from ingestion's. */
    public LockKey lockKey() {
        String material = "comply-normalization|" + contentHash.value() + "|" + parserId.wireName() + "|"
                + parserVersion.value() + "|" + schemaVersion.value();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            return new LockKey(ByteBuffer.wrap(digest, 0, Long.BYTES).getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
