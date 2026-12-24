package io.github.mjh5153.comply.adapters.evals;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.adapters.jdbc.JdbcCarryDecisionRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcProposalDecisionRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcPublicationRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcReviewRepository;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.inference.domain.Confidence;
import io.github.mjh5153.comply.inference.domain.ConfidenceLevel;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.review.application.CarryCommand;
import io.github.mjh5153.comply.review.application.CarryForwardService;
import io.github.mjh5153.comply.review.application.CarryForwardView;
import io.github.mjh5153.comply.review.application.CarryItem;
import io.github.mjh5153.comply.review.application.ProposalReviewService;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.application.ReviewService;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.AcceptReason;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One carry-forward scenario against the shared test database, through the real review, proposal-decision and
 * publication services. Request keys and unit locators are prefixed per world, so worlds never share catalog members
 * or locators; callers and results use the scenario's own locators (for example {@code nist:ac-1}).
 */
@Implements({"RKG-11"})
public final class ScenarioWorld {
    static final ReviewActor REVIEWER = new ReviewActor("eval-reviewer", Set.of(ReviewRole.CATALOG_REVIEWER));
    static final ReviewActor APPROVER = new ReviewActor("eval-approver", Set.of(ReviewRole.CATALOG_REVIEWER));
    static final ReviewActor PUBLISHER = new ReviewActor("eval-publisher", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final ReviewTelemetry DIRECT = (action, draftId, subjectRef, reason, work) -> work.get();
    static final JacksonStageCodec CODEC = new JacksonStageCodec();
    static final String ROOT_BODY = "{\"name\":\"catalog\",\"uuid\":\"u\"}";

    public record Unit(String locator, String kind, String bodyJson) {
    }

    /** A draft with one pending carry unit, at the draft version it was read at. */
    public record Pending(UUID draftId, long version, CarryUnit unit) {
        /** A reviewer decision on the pending unit, as CarryForwardService would build it. */
        public CarryDecision decision(CarryChoice choice) {
            return new CarryDecision(UUID.randomUUID(), draftId, unit.unitLocator(), unit.baseRule().ruleId(),
                    unit.baseHash(), choice, CarryReason.OTHER, REVIEWER.subjectRef(),
                    new RecordedInstant(Instant.now().truncatedTo(ChronoUnit.MICROS)));
        }

        /** The audit event of a decision, as CarryForwardService would build it. */
        public AuditEvent audit(CarryDecision d) {
            return new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), d.subjectRef(), "catalog.carry_decision",
                    "rule_carry_decision", d.draftId().toString(), d.decisionId().toString(), AuditOutcome.SUCCEEDED,
                    d.decidedAt().value(), null);
        }
    }

    private final PostgresTestDatabase db;
    private final String prefix = "e" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    private final Map<String, UUID> drafts = new HashMap<>();
    private final Map<String, UUID> runs = new HashMap<>();
    private final Map<String, UUID> agentRuns = new HashMap<>();
    private final Map<String, UUID> inferences = new HashMap<>();
    private final Map<String, UUID> proposals = new HashMap<>(); // key draft + "|" + scenario locator
    private final JdbcReviewRepository reviewRepo;
    private final ReviewService review;
    private final ProposalReviewService proposalReview;
    private final PublicationService publication;
    /** The carry-forward view and decisions on the API pool, as the API wires them. */
    public final CarryForwardService carry;

    public ScenarioWorld(PostgresTestDatabase db) {
        this.db = db;
        DataSource api = db.loginAs("api_rw").dataSource();
        this.reviewRepo = new JdbcReviewRepository(api, new NetworkntCanonicalValidator());
        this.review = new ReviewService(reviewRepo, reviewRepo, DIRECT, Clock.systemUTC());
        this.proposalReview = new ProposalReviewService(new JdbcProposalDecisionRepository(api), Clock.systemUTC());
        this.publication = new PublicationService(
                new JdbcPublicationRepository(ReviewSeeds.publisherPool(db.loginAs("publisher"))), DIRECT,
                Clock.systemUTC());
        this.carry = new CarryForwardService(reviewRepo, new JdbcCarryDecisionRepository(api), Clock.systemUTC());
    }

    public static Unit control(String locator, String title) {
        String id = locator.substring(locator.indexOf(':') + 1);
        return new Unit(locator, "CONTROL", "{\"id\":\"" + id + "\",\"title\":\"" + title + "\",\"withdrawn\":false}");
    }

    public static Predicate baseline(String level) {
        return new Predicate.FactEquals("nist.control_baseline", level);
    }

    public static Predicate inScope(boolean value) {
        return new Predicate.FactEquals("nist.system_in_scope", value);
    }

    /** Request keys are prefixed per world, so scenarios never share catalog members. */
    String request(String key) {
        return prefix + "-" + key;
    }

    /** The stored locator of a scenario locator: {@code nist:ac-1} becomes {@code nist:<prefix>-ac-1}. */
    public String loc(String scenarioLocator) {
        int colon = scenarioLocator.indexOf(':');
        return scenarioLocator.substring(0, colon + 1) + prefix + "-" + scenarioLocator.substring(colon + 1);
    }

    /** The scenario locator of a stored one; the inverse of {@link #loc}. */
    String unloc(String stored) {
        return stored.replaceFirst(":" + prefix + "-", ":");
    }

    boolean ours(String stored) {
        return stored.contains(":" + prefix + "-");
    }

    /** A SUCCEEDED run for the request with a root PART unit and the given units under it, and its DRAFT_PARSED draft. */
    public void run(String draftName, String requestKey, Unit... units) {
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        JdbcClient admin = db.admin();
        admin.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, 'nist-sp-800-53-r5', :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    'SUCCEEDED', null, :count, now())""")
                .param("run", run).param("request", request(requestKey)).param("hash", randomHash())
                .param("registry", randomHash()).param("count", units.length + 1).update();
        String root = loc("nist:catalog-" + requestKey);
        unit(run, root, null, 1, "PART", ROOT_BODY);
        for (int i = 0; i < units.length; i++) {
            unit(run, loc(units[i].locator()), root, i + 1, units[i].kind(), units[i].bodyJson());
        }
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                        + "values (:d, :r, 'DRAFT_PARSED', 0, now())")
                .param("d", draft).param("r", run).update();
        runs.put(draftName, run);
        drafts.put(draftName, draft);
    }

    /** Stages an AI_PROPOSED proposal; the first one for a draft also records its agent run, inference and tool call. */
    public void propose(String draft, String locator, Predicate predicate, String... supporting) {
        UUID draftId = draftId(draft);
        JdbcClient admin = db.admin();
        if (!agentRuns.containsKey(draft)) {
            UUID agentRun = UUID.randomUUID();
            UUID inference = UUID.randomUUID();
            admin.sql("update comply.catalog_draft set state = 'DRAFT_AI_PROPOSED', version = version + 1 "
                    + "where draft_id = :d and state = 'DRAFT_PARSED'").param("d", draftId).update();
            admin.sql("""
                    insert into comply.agent_run (agent_run_id, draft_id, scope_type, agent_type, agent_version,
                        tool_policy_version, state, iterations, budget_outcome, started_at, ended_at)
                    values (:run, :draft, 'SHARED_CATALOG', 'RULE_PROPOSAL_WORKFLOW', 1, 'tool-policy/1', 'STAGED', 0,
                        'WITHIN', now(), now())""")
                    .param("run", agentRun).param("draft", draftId).update();
            admin.sql("""
                    insert into comply.inference_run (inference_id, agent_run_id, scope_type, stage, unit_locator, model_id,
                        prompt_version, input_hash, output_hash, schema_name, validation, status, input_tokens,
                        output_tokens, latency_ms, cost_micros, recorded_at)
                    values (:inference, :run, 'SHARED_CATALOG', 'RULE_PROPOSAL', :locator, 'scripted-model',
                        'rule-proposal.v1', :input, :output, 'rule-proposal/1', 'VALID', 'SUCCEEDED', 10, 10, 5, 1, now())""")
                    .param("inference", inference).param("run", agentRun).param("locator", loc(locator))
                    .param("input", randomHash()).param("output", randomHash()).update();
            admin.sql("""
                    insert into comply.agent_tool_invocation (invocation_id, agent_run_id, tool, argument_hash, decision,
                        result_count, recorded_at)
                    values (:invocation, :run, 'READ_NORMALIZED_RECORD', :arguments, 'ALLOWED', 1, now())""")
                    .param("invocation", UUID.randomUUID()).param("run", agentRun).param("arguments", randomHash())
                    .update();
            agentRuns.put(draft, agentRun);
            inferences.put(draft, inference);
        }
        String fact = ((Predicate.FactEquals) predicate).fact();
        String body = CODEC.encodeProposal(new RuleProposal(loc(locator), predicate, List.of(fact), List.of(),
                new Confidence(ConfidenceLevel.HIGH, ConfidenceLevel.MEDIUM),
                Arrays.stream(supporting).map(this::loc).toList(), RuleProposal.OPERATION));
        UUID proposal = UUID.randomUUID();
        admin.sql("""
                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                values (:proposal, :draft, :run, :locator, 'AI_PROPOSED', 0, cast(:body as jsonb), :bodyHash,
                    '[]'::jsonb, array[cast(:inference as uuid)], now())""")
                .param("proposal", proposal).param("draft", draftId).param("run", agentRuns.get(draft))
                .param("locator", loc(locator)).param("body", body).param("bodyHash", randomHash())
                .param("inference", inferences.get(draft).toString()).update();
        proposals.put(draft + "|" + locator, proposal);
    }

    public void accept(String draft, String locator) {
        proposalReview.accept(draftId(draft), proposalId(draft, locator), REVIEWER, AcceptReason.ENTAILED_AS_CITED);
    }

    public void reject(String draft, String locator) {
        proposalReview.reject(draftId(draft), proposalId(draft, locator), REVIEWER, RejectReason.NOT_ENTAILED);
    }

    public ReviewResult validate(String draft) {
        return review.validate(draftId(draft), REVIEWER);
    }

    public ReviewResult approve(String draft) {
        return review.approve(draftId(draft), APPROVER);
    }

    public ReviewResult publish(String draft) {
        return publication.publish(draftId(draft), PUBLISHER);
    }

    /** Validate, approve and publish; a failed validation is an AssertionError naming its findings. */
    public ReviewResult release(String draft) {
        ReviewResult validated = validate(draft);
        if (validated.outcome() != ReviewOutcome.SUCCEEDED) {
            throw new AssertionError("validation of " + draft + " failed: " + validated.findings());
        }
        approve(draft);
        return publish(draft);
    }

    /** This world's rules in the ruleset as sorted {@code "locator=ORIGIN"}, in scenario locators. */
    public List<String> ruleOrigins(String rulesetId) {
        return db.admin().sql("select unit_locator, origin from comply.catalog_rule where ruleset_version_id = :r")
                .param("r", rulesetId)
                .query((rs, n) -> new String[] {rs.getString("unit_locator"), rs.getString("origin")})
                .list().stream()
                .filter(row -> ours(row[0]))
                .map(row -> unloc(row[0]) + "=" + row[1])
                .sorted()
                .toList();
    }

    /**
     * As admin, in one transaction: a new catalog and ruleset version (on a fresh draft) holding a CARRIED_IDENTICAL
     * copy of this world's first rule in the ruleset, but with another predicate_hash. The insert guard refuses it.
     */
    public void insertTamperedCarriedRule(String rulesetId) {
        String tamperDraft = "tamper-" + UUID.randomUUID().toString().substring(0, 8);
        run(tamperDraft, tamperDraft);
        int n = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        String catalog = "catalog_2019_01_01_" + n;
        String ruleset = "ruleset_2019_01_01_" + n;
        DataSource admin = db.superuser().dataSource();
        try {
            insertTampered(admin, rulesetId, catalog, ruleset, draftId(tamperDraft));
        } catch (DataAccessException e) {
            // Spring's message names only the statement; the guard's refusal is the database's own message.
            throw new IllegalStateException(e.getMostSpecificCause().getMessage(), e);
        }
    }

    private void insertTampered(DataSource admin, String rulesetId, String catalog, String ruleset, UUID draft) {
        new TransactionTemplate(new DataSourceTransactionManager(admin)).executeWithoutResult(status -> {
            JdbcClient jdbc = JdbcClient.create(admin);
            UUID base = jdbc.sql("select rule_id, unit_locator from comply.catalog_rule where ruleset_version_id = :r")
                    .param("r", rulesetId)
                    .query((rs, i) -> ours(rs.getString("unit_locator")) ? rs.getObject("rule_id", UUID.class) : null)
                    .list().stream().filter(Objects::nonNull).findFirst()
                    .orElseThrow(() -> new IllegalStateException("no rule of this world in " + rulesetId));
            jdbc.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, "
                            + "published_at) values (:c, :d, null, 'eval-tamper', now())")
                    .param("c", catalog).param("d", draft).update();
            jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                    + "values (:r, :c, 1)").param("r", ruleset).param("c", catalog).update();
            jdbc.sql("""
                    insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator, predicate,
                        predicate_hash, supporting_locators, created_at, run_id, origin, carried_from)
                    select :id, :r, b.proposal_id, b.unit_locator, b.predicate, :hash, b.supporting_locators, now(),
                        b.run_id, 'CARRIED_IDENTICAL', b.rule_id
                    from comply.catalog_rule b where b.rule_id = :base""")
                    .param("id", UUID.randomUUID()).param("r", ruleset).param("hash", randomHash())
                    .param("base", base).update();
        });
    }

    public CarryForwardView carryView(String draft) {
        return carry.view(REVIEWER, draftId(draft));
    }

    /** Decides the carry unit at the scenario locator, echoing the base rule and hash the view shows. */
    public CarryDecision decide(String draft, String locator, CarryChoice choice, CarryReason reason) {
        CarryForwardView view = carryView(draft);
        CarryUnit unit = Stream.concat(view.pending().stream(), view.decided().stream()).map(CarryItem::unit)
                .filter(u -> u.unitLocator().equals(loc(locator))).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no carry unit at " + locator + " in " + draft));
        return carry.decide(REVIEWER, draftId(draft), new CarryCommand(unit.unitLocator(), unit.baseRule().ruleId(),
                unit.baseHash(), choice, reason));
    }

    /**
     * a1 (request part-a) released with a rule on nist:ac-1; a2 is the same request with changed nist:ac-1 text, so
     * its rule waits for a carry decision.
     */
    public void changedUnit() {
        run("a1", "part-a", control("nist:ac-1", "Access policy"));
        propose("a1", "nist:ac-1", baseline("LOW"), "nist:ac-1");
        accept("a1", "nist:ac-1");
        release("a1");
        run("a2", "part-a", control("nist:ac-1", "Access policy, revised"));
    }

    /** {@link #changedUnit()}, returning a2's pending unit at a2's current version. */
    public Pending pendingDecision() {
        changedUnit();
        UUID draftId = draftId("a2");
        long version = reviewRepo.snapshot(draftId).orElseThrow().version();
        return new Pending(draftId, version, carryView("a2").pending().get(0).unit());
    }

    /** {@link #changedUnit()} with a KEEP decided on a2's nist:ac-1; returns the decision id. */
    public UUID changedUnitWithKeepDecision() {
        changedUnit();
        return decide("a2", "nist:ac-1", CarryChoice.KEEP, CarryReason.EDITORIAL_ONLY).decisionId();
    }

    /** The carry-forward inputs the draft's run would validate against; locators are the stored (prefixed) ones. */
    public CarryForwardInputs carryInputs(String draft) {
        MemberRun run = reviewRepo.snapshot(draftId(draft)).orElseThrow().run();
        return reviewRepo.carryForwardInputs(draftId(draft), run, reviewRepo.currentMembers());
    }

    public UUID draftId(String draft) {
        UUID id = drafts.get(draft);
        if (id == null) {
            throw new IllegalArgumentException("unknown draft " + draft);
        }
        return id;
    }

    UUID runId(String draft) {
        return runs.get(draft);
    }

    UUID proposalId(String draft, String locator) {
        UUID id = proposals.get(draft + "|" + locator);
        if (id == null) {
            throw new IllegalArgumentException("no proposal at " + locator + " in " + draft);
        }
        return id;
    }

    private void unit(UUID run, String locator, String parent, int ordinal, String kind, String body) {
        db.admin().sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (:run, :locator, :parent, :ordinal, :kind, cast(:body as jsonb))""")
                .param("run", run).param("locator", locator).param("parent", parent).param("ordinal", ordinal)
                .param("kind", kind).param("body", body).update();
    }

    private static String randomHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
