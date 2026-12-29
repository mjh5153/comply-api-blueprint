package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.application.CurrentPointer;
import io.github.mjh5153.comply.review.application.LockedDraft;
import io.github.mjh5153.comply.review.application.RunRecord;
import io.github.mjh5153.comply.review.application.VersionToBackfill;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CatalogVersion;
import io.github.mjh5153.comply.review.domain.CatalogVersionStatus;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.PlannedRule;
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
@Implements({"NORM-15", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "TF-12", "AC-05", "RKG-01", "RKG-16", "RKG-23"})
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

    /**
     * Proposals of the draft a human has not decided: AI_PROPOSED or VERIFIER_FAILED. Publication refuses while any
     * remain (AC-05, plan decision 23).
     */
    int undecidedProposals(UUID draftId);

    /** The draft's ACCEPTED proposals, ordered by unit locator. */
    List<AcceptedRule> acceptedRules(UUID draftId);

    /** Spec §4 inputs for the draft's run against the current catalog, read in this transaction. */
    CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current);

    /** Inserts the planned rules, with their lineage, into catalog_rule under the ruleset (RKG-0). */
    void insertRules(RulesetVersionId ruleset, List<PlannedRule> rules, RecordedInstant at);

    /** The unit side of a diff for the given member runs; diff inputs read in this transaction (RKG-16). */
    DiffSide diffSide(List<UUID> runIds);

    /** The rules of a ruleset as diff rows; diff inputs read in this transaction (RKG-16). */
    List<DiffRule> diffRules(RulesetVersionId ruleset);

    /** Stores the publication's diff in this transaction; a failure fails the publication (RKG-16). */
    void insertDiff(DiffHeader header, DiffResult result);

    /** Catalog versions with no stored diff, oldest first (RKG-23). */
    List<VersionToBackfill> versionsWithoutDiff();

    /** The run ids a catalog version holds, ordered (RKG-23). */
    List<UUID> memberRunIds(CatalogVersionId id);
}
