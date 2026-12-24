package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Carry decisions and the reads the carry-forward view needs (spec §3, §5). */
@Implements({"RKG-06", "RKG-08"})
public interface CarryDecisionRepository {
    /**
     * In one transaction: lock the draft row, check it is still at expectedDraftVersion and in DRAFT_PARSED or
     * DRAFT_AI_PROPOSED, insert the decision and the audit event. False if the draft moved.
     */
    boolean record(CarryDecision decision, AuditEvent event, long expectedDraftVersion);

    /** Unit bodies (JSON text) of one run, by locator; absent locators are left out. */
    Map<String, String> unitBodies(UUID runId, Collection<String> locators);

    /** The current published catalog version, empty before the first publication. */
    Optional<String> currentCatalogVersionId();
}
