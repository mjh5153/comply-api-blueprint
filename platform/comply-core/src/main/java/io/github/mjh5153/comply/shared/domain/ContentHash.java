package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Implements({"DATA-36", "TEST-01"})
public record ContentHash(String value) {
    private static final Pattern FORMAT = Pattern.compile("^sha256:[0-9a-f]{64}$");

    public ContentHash {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("content hash must be sha256:<64 lowercase hex>");
        }
    }

    public static ContentHash of(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            return new ContentHash("sha256:" + HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static ContentHash parse(String value) {
        return new ContentHash(value);
    }
}
