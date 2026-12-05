package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

/** Opaque keyset cursors: base64url (no padding) of "d1|instant|draftId" or "p1|proposalId|unitLocator". */
@Implements({"RGW-API-01", "RGW-API-03"})
public final class ReadCursor {
    /**
     * Worst valid cursor is 2784 chars: 40-byte "p1|uuid|" prefix + 512 code points x 4 UTF-8 bytes = 2088 bytes =
     * 2784 base64url chars. 4096 is headroom.
     */
    static final int MAX_LENGTH = 4096;
    private static final int MAX_LOCATOR = 512;
    private static final Instant MIN_INSTANT = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_INSTANT = Instant.parse("9999-12-31T23:59:59.999999Z");

    private ReadCursor() {
    }

    public static String draft(DraftKey key) {
        return encode("d1|" + key.createdAt() + "|" + key.draftId());
    }

    public static String proposal(ProposalKey key) {
        return encode("p1|" + key.proposalId() + "|" + key.unitLocator());
    }

    static DraftKey draftKey(String cursor) {
        if (cursor == null) {
            return null;
        }
        String[] parts = decode(cursor).split("\\|", 3);
        if (parts.length != 3 || !parts[0].equals("d1")) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            Instant at = Instant.parse(parts[1]);
            if (at.isBefore(MIN_INSTANT) || at.isAfter(MAX_INSTANT)) {
                throw new AdminCatalogDraftController.InvalidRequest();
            }
            return new DraftKey(at, uuid(parts[2]));
        } catch (DateTimeParseException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    static ProposalKey proposalKey(String cursor) {
        if (cursor == null) {
            return null;
        }
        String[] parts = decode(cursor).split("\\|", 3);
        if (parts.length != 3 || !parts[0].equals("p1") || parts[2].isEmpty() || parts[2].indexOf('\u0000') >= 0
                || parts[2].codePointCount(0, parts[2].length()) > MAX_LOCATOR) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        return new ProposalKey(parts[2], uuid(parts[1]));
    }

    /** Only the canonical form: UUID.fromString also accepts short groups such as 1-1-1-1-1. */
    private static UUID uuid(String text) {
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equals(text)) {
                throw new AdminCatalogDraftController.InvalidRequest();
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String cursor) {
        if (cursor.isEmpty() || cursor.length() > MAX_LENGTH) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            return new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }
}
