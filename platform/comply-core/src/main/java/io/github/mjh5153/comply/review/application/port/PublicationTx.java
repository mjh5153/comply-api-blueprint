package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.application.CurrentPointer;
import io.github.mjh5153.comply.review.application.LockedDraft;
import io.github.mjh5153.comply.review.application.RunRecord;
import io.github.mjh5153.comply.review.domain.CatalogVersion;
import io.github.mjh5153.comply.review.domain.CatalogVersionStatus;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.RulesetVersion;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The publication steps, in order (spec §4). Reads lock what they read. */
@Implements({"NORM-15", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "TF-12"})
public interface PublicationTx {
    Optional<LockedDraft> lockDraft(UUID draftId);

    Optional<String> approverOf(UUID draftId);

    RunRecord run(UUID runId);

    int storedUnitCount(UUID runId);

    CurrentPointer currentPointer();

    List<MemberRun> membersOf(CatalogVersionId catalogVersionId);

    int nextCatalogSequence(LocalDate day);

    void insertCatalogVersion(CatalogVersion version);

    void insertMembers(CatalogVersion version);

    void insertRulesetVersion(RulesetVersion version);

    void audit(AuditEvent event);

    void appendStatus(CatalogVersionId catalogVersionId, CatalogVersionStatus status, RecordedInstant at);

    boolean casPointer(long expectedVersion, CatalogVersionId catalog, RulesetVersionId ruleset);

    boolean casDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to);

    void insertDecision(ReviewDecision decision);
}
