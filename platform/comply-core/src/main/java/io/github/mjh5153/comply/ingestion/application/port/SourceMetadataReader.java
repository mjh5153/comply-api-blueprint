package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.io.IOException;

/**
 * Reads the time a source states for itself. Unknown when the source states none; never derived from the retrieval
 * time (DEC-TIME). Throws only when the content cannot be read at all.
 */
@Implements({"DEC-TIME", "FR-02"})
public interface SourceMetadataReader {
    /** eCFR versions JSON: {@code meta.latest_amendment_date}. */
    SourcePublishedTime ecfrLatestAmendment(StagedContent versionsJson) throws IOException;

    /** An OSCAL document: {@code <model>.metadata.last-modified}. */
    SourcePublishedTime documentLastModified(StagedContent document) throws IOException;
}
