package io.github.mjh5153.comply.lifecycle.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import java.util.Optional;

/** Read-only view of the publication record, for checking the current_published pointer (INV-13). */
@Implements({"INV-13", "AC-12"})
public interface PublicationLedger {
    /** The pointer the current_published row holds, if any. */
    Optional<PublishedPointer> pointer();

    /** The newest catalog_version_status row with status PUBLISHED, with its ruleset. */
    Optional<PublishedPointer> latestPublishedStatus();

    /** The target of the newest catalog.publish audit event with outcome SUCCEEDED. */
    Optional<PublishedPointer> latestPublishAudit();
}
