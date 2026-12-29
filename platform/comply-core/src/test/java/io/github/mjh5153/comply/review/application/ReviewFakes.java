package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.application.port.DraftRepository;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import io.github.mjh5153.comply.review.application.port.PublicationTx;
import io.github.mjh5153.comply.review.application.port.ReviewDecisionRepository;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.CatalogVersion;
import io.github.mjh5153.comply.review.domain.CatalogVersionStatus;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.PlannedRule;
import io.github.mjh5153.comply.review.domain.ProposalCheck;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.review.domain.RulesetVersion;
import io.github.mjh5153.comply.review.domain.UnitCheck;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** In-memory ports for the service tests. Rollback is not modelled here; Task 4 proves atomicity on PostgreSQL. */
final class ReviewFakes {
    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final ReviewTelemetry DIRECT = (action, draftId, subjectRef, reason, work) -> work.get();

    private ReviewFakes() {
    }

    static ReviewActor reviewer(String subject) {
        return new ReviewActor(subject, Set.of(ReviewRole.CATALOG_REVIEWER));
    }

    static ReviewActor publisher(String subject) {
        return new ReviewActor(subject, Set.of(ReviewRole.CATALOG_PUBLISHER));
    }

    static MemberRun run(String source, String request, char hash) {
        return run(source, request, hash, NOW);
    }

    static MemberRun run(String source, String request, char hash, Instant processedAt) {
        return new MemberRun(UUID.randomUUID(), SourceId.of(source), request,
                ContentHash.parse("sha256:" + String.valueOf(hash).repeat(64)), new RecordedInstant(processedAt));
    }

    static final class Store implements DraftRepository, ReviewDecisionRepository, PublicationRepository, PublicationTx {
        final Map<UUID, DraftSnapshot> drafts = new LinkedHashMap<>();
        final Map<UUID, MemberRun> runs = new HashMap<>();
        final List<ReviewDecision> decisions = new ArrayList<>();
        final List<CatalogVersion> catalogs = new ArrayList<>();
        final List<RulesetVersion> rulesets = new ArrayList<>();
        final List<AuditEvent> audits = new ArrayList<>();
        final List<String> statuses = new ArrayList<>();
        final Map<CatalogVersionId, List<MemberRun>> members = new HashMap<>();
        CatalogVersionId pointer;
        RulesetVersionId rulesetPointer;
        long pointerVersion;
        int storedUnitDelta;
        boolean loseNextCompareAndSet;
        boolean loseNextPointerCas;
        final Map<UUID, List<AcceptedRule>> accepted = new HashMap<>();
        final Map<RulesetVersionId, List<PlannedRule>> rules = new HashMap<>();
        /** Set by a test to drive carry-forward; by default the accepted rules over a catalog holding their locators. */
        CarryForwardInputs carry;

        /** Replaces the draft's proposal checks. */
        void proposals(UUID draftId, ProposalCheck... checks) {
            DraftSnapshot d = drafts.get(draftId);
            drafts.put(draftId, new DraftSnapshot(d.draftId(), d.state(), d.version(), d.createdAt(), d.run(),
                    d.runSucceeded(), d.recordedUnitCount(), d.units(), List.of(checks)));
        }

        @Override
        public int undecidedProposals(UUID draftId) {
            return (int) drafts.get(draftId).proposals().stream()
                    .filter(p -> p.status().undecided()).count();
        }

        @Override
        public List<AcceptedRule> acceptedRules(UUID draftId) {
            return accepted.getOrDefault(draftId, List.of());
        }

        @Override
        public CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current) {
            if (carry != null) {
                return carry;
            }
            List<AcceptedRule> accepted = acceptedRules(draftId);
            List<CatalogUnit> units = accepted.stream()
                    .flatMap(a -> Stream.concat(Stream.of(a.unitLocator()), a.supportingLocators().stream()))
                    .distinct()
                    .map(l -> new CatalogUnit(l, newRun.runId(), ContentHash.of(l.getBytes(StandardCharsets.UTF_8))))
                    .toList();
            return new CarryForwardInputs(newRun.runId(), List.of(), units, List.of(), accepted, List.of());
        }

        final List<DiffHeader> diffs = new ArrayList<>();
        final List<VersionToBackfill> toBackfill = new ArrayList<>();

        @Override
        public List<VersionToBackfill> versionsWithoutDiff() {
            return List.copyOf(toBackfill);
        }

        @Override
        public List<UUID> memberRunIds(CatalogVersionId id) {
            return List.of();
        }
        boolean failDiffInsert;

        @Override
        public DiffSide diffSide(List<UUID> runIds) {
            return DiffSide.EMPTY;
        }

        @Override
        public List<DiffRule> diffRules(RulesetVersionId ruleset) {
            return List.of();
        }

        @Override
        public void insertDiff(DiffHeader header, DiffResult result) {
            if (failDiffInsert) {
                throw new IllegalStateException("diff write failed");
            }
            diffs.add(header);
        }

        @Override
        public void insertRules(RulesetVersionId ruleset, List<PlannedRule> list, RecordedInstant at) {
            rules.put(ruleset, List.copyOf(list));
        }

        UUID add(DraftState state, MemberRun run, boolean runSucceeded, UnitCheck... units) {
            UUID id = UUID.randomUUID();
            runs.put(run.runId(), run);
            drafts.put(id, new DraftSnapshot(id, state, 0, new RecordedInstant(NOW), run, runSucceeded, units.length,
                    List.of(units), List.of()));
            return id;
        }

        UUID addClean(MemberRun run) {
            return add(DraftState.DRAFT_PARSED, run, true, new UnitCheck("nist:ac-1", null, true));
        }

        /** A clean DRAFT_PARSED draft on a fresh run. */
        UUID addParsedDraft() {
            return addClean(ReviewFakes.run("nist-sp-800-53-r5", "r-" + UUID.randomUUID(), 'a'));
        }

        /** Replaces the draft's state, keeping its version. */
        void setState(UUID draftId, DraftState state) {
            DraftSnapshot d = drafts.get(draftId);
            drafts.put(draftId, new DraftSnapshot(d.draftId(), state, d.version(), d.createdAt(), d.run(),
                    d.runSucceeded(), d.recordedUnitCount(), d.units(), d.proposals()));
        }

        DraftState state(UUID draftId) {
            return drafts.get(draftId).state();
        }

        private boolean move(UUID draftId, long expected, DraftState from, DraftState to) {
            DraftSnapshot d = drafts.get(draftId);
            if (loseNextCompareAndSet || d == null || d.version() != expected || d.state() != from) {
                loseNextCompareAndSet = false;
                return false;
            }
            drafts.put(draftId, new DraftSnapshot(draftId, to, expected + 1, d.createdAt(), d.run(), d.runSucceeded(),
                    d.recordedUnitCount(), d.units(), d.proposals()));
            return true;
        }

        @Override
        public Optional<DraftSnapshot> snapshot(UUID draftId) {
            return Optional.ofNullable(drafts.get(draftId));
        }

        @Override
        public List<MemberRun> currentMembers() {
            return pointer == null ? List.of() : members.get(pointer);
        }

        @Override
        public boolean decide(ReviewDecision decision, long expectedVersion, DraftState from, DraftState to) {
            if (!move(decision.draftId(), expectedVersion, from, to)) {
                return false;
            }
            decisions.add(decision);
            return true;
        }

        @Override
        public void record(ReviewDecision decision) {
            decisions.add(decision);
        }

        @Override
        public <T> T inTransaction(Function<PublicationTx, T> work) {
            return work.apply(this);
        }

        @Override
        public Optional<LockedDraft> lockDraft(UUID draftId) {
            return snapshot(draftId).map(d -> new LockedDraft(d.draftId(), d.run().runId(), d.state(), d.version()));
        }

        @Override
        public Optional<String> approverOf(UUID draftId) {
            String approver = null;
            for (ReviewDecision d : decisions) {
                if (d.draftId().equals(draftId) && d.action() == ReviewAction.APPROVE) {
                    approver = d.subjectRef();
                }
            }
            return Optional.ofNullable(approver);
        }

        @Override
        public RunRecord run(UUID runId) {
            DraftSnapshot d = drafts.values().stream().filter(s -> s.run().runId().equals(runId)).findFirst().orElseThrow();
            return new RunRecord(d.run(), d.runSucceeded(), d.recordedUnitCount());
        }

        @Override
        public int storedUnitCount(UUID runId) {
            return run(runId).recordedUnitCount() + storedUnitDelta;
        }

        @Override
        public CurrentPointer currentPointer() {
            return new CurrentPointer(pointer, pointerVersion);
        }

        @Override
        public List<MemberRun> membersOf(CatalogVersionId id) {
            return members.get(id);
        }

        @Override
        public int nextCatalogSequence(LocalDate day) {
            return catalogs.size() + 1;
        }

        @Override
        public void insertCatalogVersion(CatalogVersion version) {
            catalogs.add(version);
        }

        @Override
        public void insertMembers(CatalogVersion version) {
            members.put(version.id(), version.memberRunIds().stream().map(runs::get).collect(Collectors.toList()));
        }

        @Override
        public void insertRulesetVersion(RulesetVersion version) {
            rulesets.add(version);
        }

        @Override
        public void audit(AuditEvent event) {
            audits.add(event);
        }

        @Override
        public void appendStatus(CatalogVersionId id, CatalogVersionStatus status, RecordedInstant at) {
            statuses.add(id.value() + ":" + status);
        }

        @Override
        public boolean casPointer(long expectedVersion, CatalogVersionId catalog, RulesetVersionId ruleset) {
            if (loseNextPointerCas || expectedVersion != pointerVersion) {
                loseNextPointerCas = false;
                return false;
            }
            pointer = catalog;
            rulesetPointer = ruleset;
            pointerVersion++;
            return true;
        }

        @Override
        public boolean casDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
            return move(draftId, expectedVersion, from, to);
        }

        @Override
        public void insertDecision(ReviewDecision decision) {
            decisions.add(decision);
        }
    }
}
