package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Optional;

/** The shared evidence bundle table: one row per catalog version and rule set, holding no tenant data. */
@Implements({"ING-20", "ARCH-20"})
public interface EvidenceBundleStore {
    Optional<EvidenceBundle> find(CatalogVersionId catalog, ContentHash ruleSetHash);

    /** Inserts the bundle; an existing row for the same catalog version and rule set stays as it is. */
    void put(EvidenceBundle bundle);
}
