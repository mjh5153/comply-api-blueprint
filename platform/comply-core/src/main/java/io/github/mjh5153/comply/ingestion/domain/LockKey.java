package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;

/** The advisory lock key for one source on one scheduled date: the first 8 bytes of a SHA-256 (ING-05). */
@Implements({"ING-05"})
public record LockKey(long value) {

    public static LockKey of(SourceId sourceId, LocalDate scheduledDate) {
        String material = "comply-ingestion|" + sourceId.value() + "|" + scheduledDate;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            return new LockKey(ByteBuffer.wrap(digest, 0, Long.BYTES).getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
