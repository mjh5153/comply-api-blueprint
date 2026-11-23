package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Objects;

/**
 * The last CHANGED_STORED check of one request: the hash for the same-content test (ING-12), the validators for the
 * conditional request (ING-08, ING-16) and the source-stated time for the eCFR versions check (FR-02).
 */
@Implements({"ING-16"})
public record StoredCheck(ContentHash sha256, String etag, String lastModified, SourcePublishedTime sourceStatedAt) {

    public StoredCheck {
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
    }
}
