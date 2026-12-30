package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.adapters.jdbc.JdbcCarryDecisionRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcCatalogDiffReadRepository;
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
import io.github.mjh5153.comply.review.domain.CarryCounts;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import io.github.mjh5153.comply.review.domain.CopyRun;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
@Implements({"RKG-11", "RKG-25"})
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
                    unit.baseRule().proposalId(), unit.baseHash(), choice, CarryReason.OTHER, REVIEWER.subjectRef(),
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
    private final Map<String, UUID> proposals = new HashMap<>(); // key draft + "|" + scenario locator [+ "|" + agent run]
    /** Each ruleset this world published, with the hash of its rows taken when it was published. */
    private final Map<String, String> historyAtPublish = new LinkedHashMap<>();
    private final JdbcReviewRepository reviewRepo;
    private final ReviewService review;
    private final ProposalReviewService proposalReview;
    private final PublicationService publication;
    private final JdbcCatalogDiffReadRepository diffReads;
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
        this.diffReads = new JdbcCatalogDiffReadRepository(api);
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
        run(draftName, requestKey, null, Map.of(), units);
    }

    /**
     * As {@link #run(String, String, Unit...)}, with the run's {@code source_effective} and, per scenario locator, the
     * scenario locator of the unit's parent (default: the run's root). A unit's ordinal is its position in the step.
     */
    public void run(String draftName, String requestKey, Instant effective, Map<String, String> parents,
                    Unit... units) {
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        JdbcClient admin = db.admin();
        admin.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at,
                    source_effective)
                values (:run, 'nist-sp-800-53-r5', :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    'SUCCEEDED', null, :count, now(), cast(:effective as timestamptz))""")
                .param("run", run).param("request", request(requestKey)).param("hash", randomHash())
                .param("registry", randomHash()).param("count", units.length + 1)
                .param("effective", effective == null ? null : effective.toString()).update();
        String root = loc("nist:catalog-" + requestKey);
        unit(run, root, null, 1, "PART", ROOT_BODY);
        for (int i = 0; i < units.length; i++) {
            String parent = parents.get(units[i].locator());
            unit(run, loc(units[i].locator()), parent == null ? root : loc(parent), i + 1, units[i].kind(),
                    units[i].bodyJson());
        }
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                        + "values (:d, :r, 'DRAFT_PARSED', 0, now())")
                .param("d", draft).param("r", run).update();
        runs.put(draftName, run);
        drafts.put(draftName, draft);
    }

    /**
     * A copy run as db-bootstrap's sample-draft and demo-draft steps make one: the subtree at the scenario locator,
     * copied verbatim from the draft's run (the root's parent cleared), into a run with a copy request key, and its
     * DRAFT_PARSED draft. The source id is per world ({@code copy-<prefix>}), so worlds never share a copy member.
     */
    public void copyRun(String draftName, String copyKey, String fromDraft, String scenarioRoot) {
        if (!CopyRun.isCopy(copyKey)) {
            throw new IllegalArgumentException("not a copy request key: " + copyKey);
        }
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        UUID from = runId(fromDraft);
        String root = loc(scenarioRoot);
        String picked = """
                with recursive picked as (
                    select u.* from comply.normalized_unit u where u.run_id = :from and u.locator = :root
                    union all
                    select c.* from comply.normalized_unit c
                    join picked p on c.run_id = p.run_id and c.parent_locator = p.locator)
                """;
        JdbcClient admin = db.admin();
        int count = admin.sql(picked + "select count(*) from picked").param("from", from).param("root", root)
                .query(Integer.class).single();
        if (count == 0) {
            throw new IllegalArgumentException("no unit " + scenarioRoot + " in " + fromDraft);
        }
        admin.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, :source, :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    'SUCCEEDED', null, :count, now())""")
                .param("run", run).param("source", "copy-" + prefix).param("request", copyKey)
                .param("hash", randomHash()).param("registry", randomHash()).param("count", count).update();
        admin.sql(picked + """
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                select :run, locator, case when locator = :root then null else parent_locator end, ordinal, kind, body
                from picked""")
                .param("from", from).param("root", root).param("run", run).update();
        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                        + "values (:d, :r, 'DRAFT_PARSED', 0, now())")
                .param("d", draft).param("r", run).update();
        runs.put(draftName, run);
        drafts.put(draftName, draft);
    }

    /** Stages an AI_PROPOSED proposal; the first one for a draft also records its agent run, inference and tool call. */
    public void propose(String draft, String locator, Predicate predicate, String... supporting) {
        propose(draft, FIRST_AGENT_RUN, locator, predicate, supporting);
    }

    static final String FIRST_AGENT_RUN = "first";

    /**
     * As {@link #propose(String, String, Predicate, String...)}, in the named agent run of the draft: one agent run
     * holds one proposal per unit, so a second proposal on a unit needs a second run (carry-011).
     */
    public void propose(String draft, String agentRunName, String locator, Predicate predicate, String... supporting) {
        UUID draftId = draftId(draft);
        JdbcClient admin = db.admin();
        String runKey = runKey(draft, agentRunName);
        if (!agentRuns.containsKey(runKey)) {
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
            agentRuns.put(runKey, agentRun);
            inferences.put(runKey, inference);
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
                .param("proposal", proposal).param("draft", draftId).param("run", agentRuns.get(runKey))
                .param("locator", loc(locator)).param("body", body).param("bodyHash", randomHash())
                .param("inference", inferences.get(runKey).toString()).update();
        proposals.put(proposalKey(draft, locator, agentRunName), proposal);
    }

    private static String runKey(String draft, String agentRunName) {
        return FIRST_AGENT_RUN.equals(agentRunName) ? draft : draft + "#" + agentRunName;
    }

    private static String proposalKey(String draft, String locator, String agentRunName) {
        return draft + "|" + locator + (FIRST_AGENT_RUN.equals(agentRunName) ? "" : "|" + agentRunName);
    }

    public void accept(String draft, String locator) {
        accept(draft, FIRST_AGENT_RUN, locator);
    }

    public void accept(String draft, String agentRunName, String locator) {
        proposalReview.accept(draftId(draft), proposalId(draft, locator, agentRunName), REVIEWER,
                AcceptReason.ENTAILED_AS_CITED);
    }

    public void reject(String draft, String locator) {
        reject(draft, FIRST_AGENT_RUN, locator);
    }

    public void reject(String draft, String agentRunName, String locator) {
        proposalReview.reject(draftId(draft), proposalId(draft, locator, agentRunName), REVIEWER,
                RejectReason.NOT_ENTAILED);
    }

    public ReviewResult validate(String draft) {
        return review.validate(draftId(draft), REVIEWER);
    }

    public ReviewResult approve(String draft) {
        return review.approve(draftId(draft), APPROVER);
    }

    /** Publishes as the publisher; a successful publication is recorded in this world's history. */
    public ReviewResult publish(String draft) {
        ReviewResult published = publication.publish(draftId(draft), PUBLISHER);
        recordHistory(published);
        return published;
    }

    /**
     * Validate, approve and publish. A failed validation stops the release and is returned as it is (carry-005), so a
     * caller that needs a publication must check the outcome.
     */
    public ReviewResult release(String draft) {
        ReviewResult validated = validate(draft);
        if (validated.outcome() != ReviewOutcome.SUCCEEDED) {
            return validated;
        }
        approve(draft);
        return publish(draft);
    }

    /** {@link #release}, failing with an AssertionError unless the publication succeeded. */
    public ReviewResult released(String draft) {
        ReviewResult r = release(draft);
        if (r.outcome() != ReviewOutcome.SUCCEEDED || r.rulesetVersionId() == null) {
            throw new AssertionError("release of " + draft + " did not publish: " + r.outcome() + " " + r.findings());
        }
        return r;
    }

    /**
     * Validates and approves, then publishes the way pre-V15 code did, as the database admin in one transaction: the
     * next catalog version (current members minus this run's request, plus this run) and a ruleset of only this
     * draft's accepted rules, origin ACCEPTED. Earlier requests' rules are dropped: the defect's state (carry-012).
     * The result carries no carry-forward counts; a failed validation is returned as it is. Simplification: unlike the
     * pre-V15 service, it writes no PUBLISH review_decision and no catalog.publish audit event; no scenario reads them.
     */
    public ReviewResult legacyRelease(String draft) {
        ReviewResult validated = validate(draft);
        if (validated.outcome() != ReviewOutcome.SUCCEEDED) {
            return validated;
        }
        approve(draft);
        UUID draftId = draftId(draft);
        UUID run = runId(draft);
        DataSource admin = db.superuser().dataSource();
        ReviewResult published = new TransactionTemplate(new DataSourceTransactionManager(admin)).execute(status -> {
            JdbcClient jdbc = JdbcClient.create(admin);
            Object[] pointer = jdbc.sql("select catalog_version_id, version from comply.current_published for update")
                    .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2)}).single();
            String previous = (String) pointer[0];
            long draftVersion = jdbc.sql("select version from comply.catalog_draft where draft_id = :d for update")
                    .param("d", draftId).query(Long.class).single();
            List<UUID> members = new ArrayList<>(previous == null ? List.of() : jdbc.sql("""
                            select m.run_id from comply.catalog_version_member m
                            join comply.normalization_run r on r.run_id = m.run_id
                            where m.catalog_version_id = :c and (r.source_id, r.request_key) <>
                                (select source_id, request_key from comply.normalization_run where run_id = :run)""")
                    .param("c", previous).param("run", run).query(UUID.class).list());
            members.add(run);
            LocalDate day = LocalDate.now(ZoneOffset.UTC);
            String sameDay = CatalogVersionId.on(day, 1).value();
            int sequence = jdbc.sql("select count(*) from comply.catalog_version where starts_with(catalog_version_id, :p)")
                    .param("p", sameDay.substring(0, sameDay.length() - 1)).query(Integer.class).single() + 1;
            CatalogVersionId catalog = CatalogVersionId.on(day, sequence);
            RulesetVersionId ruleset = RulesetVersionId.boundTo(catalog);
            jdbc.sql("""
                    insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by,
                        published_at) values (:c, :d, :p, :by, now())""")
                    .param("c", catalog.value()).param("d", draftId).param("p", previous)
                    .param("by", PUBLISHER.subjectRef()).update();
            for (UUID member : members) {
                jdbc.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:c, :r)")
                        .param("c", catalog.value()).param("r", member).update();
            }
            List<Object[]> accepted = jdbc.sql("""
                            select proposal_id, unit_locator, (body -> 'predicate')::text as predicate,
                                   array(select jsonb_array_elements_text(body -> 'supportingLocators')) as locators
                            from comply.rule_proposal where draft_id = :d and status = 'ACCEPTED'
                            order by unit_locator, proposal_id""")
                    .param("d", draftId)
                    .query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            rs.getArray(4).getArray()})
                    .list();
            jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                            + "values (:r, :c, :n)")
                    .param("r", ruleset.value()).param("c", catalog.value()).param("n", accepted.size()).update();
            for (Object[] a : accepted) {
                String predicate = (String) a[2];
                jdbc.sql("""
                        insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator,
                            predicate, predicate_hash, supporting_locators, created_at, run_id, origin, carried_from)
                        values (:id, :r, :proposal, :locator, cast(:predicate as jsonb), :hash, :locators, now(), :run,
                            'ACCEPTED', null)""")
                        .param("id", UUID.randomUUID()).param("r", ruleset.value()).param("proposal", a[0])
                        .param("locator", a[1]).param("predicate", predicate)
                        .param("hash", ContentHash.of(predicate.getBytes(StandardCharsets.UTF_8)).value())
                        .param("locators", (String[]) a[3]).param("run", run).update();
            }
            if (previous != null) {
                jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) "
                        + "values (:c, 'SUPERSEDED', now())").param("c", previous).update();
            }
            jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) "
                    + "values (:c, 'PUBLISHED', now())").param("c", catalog.value()).update();
            if (jdbc.sql("""
                    update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                        version = version + 1 where version = :v""")
                    .param("c", catalog.value()).param("r", ruleset.value()).param("v", pointer[1]).update() != 1) {
                throw new IllegalStateException("current_published moved during the legacy release");
            }
            if (jdbc.sql("""
                    update comply.catalog_draft set state = 'PUBLISHED', version = version + 1
                    where draft_id = :d and version = :v and state = 'HUMAN_APPROVED'""")
                    .param("d", draftId).param("v", draftVersion).update() != 1) {
                throw new IllegalStateException("draft " + draft + " is not HUMAN_APPROVED at version " + draftVersion);
            }
            return new ReviewResult(draftId, DraftState.PUBLISHED, draftVersion + 1, ReviewOutcome.SUCCEEDED,
                    List.of(), catalog, ruleset, null);
        });
        recordHistory(published);
        return published;
    }

    private void recordHistory(ReviewResult published) {
        if (published.outcome() == ReviewOutcome.SUCCEEDED && published.rulesetVersionId() != null) {
            historyAtPublish.put(published.rulesetVersionId().value(), null);
            historyAtPublish.replaceAll((id, hash) -> hash == null ? rulesetHash(id) : hash);
        }
    }

    /** sha256 over every row of the ruleset (not only this world's), ordered by rule_id. */
    String rulesetHash(String rulesetId) {
        return db.admin().sql("""
                        select 'sha256:' || encode(sha256(convert_to(coalesce(string_agg(
                            rule_id::text || '|' || unit_locator || '|' || origin || '|' || predicate_hash || '|'
                                || predicate::text || '|' || array_to_string(supporting_locators, ',') || '|'
                                || coalesce(carried_from::text, '') || '|' || run_id::text || '|'
                                || coalesce(proposal_id::text, ''),
                            E'\\n' order by rule_id), ''), 'UTF8')), 'hex')
                        from comply.catalog_rule where ruleset_version_id = :r""")
                .param("r", rulesetId).query(String.class).single();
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
        CarryUnit unit = carryUnit(draft, locator);
        return carry.decide(REVIEWER, draftId(draft), new CarryCommand(unit.unitLocator(), unit.baseRule().ruleId(),
                unit.baseHash(), choice, reason));
    }

    /**
     * As {@link #decide}, but echoing the given base hash instead of the one the view shows (a stale decision). The
     * reason is EDITORIAL_ONLY, a valid KEEP reason, so a refusal can only stem from the hash.
     */
    public CarryDecision decideWithHash(String draft, String locator, CarryChoice choice, String baseHash) {
        return decideWithHash(draft, locator, choice, baseHash, CarryReason.EDITORIAL_ONLY);
    }

    public CarryDecision decideWithHash(String draft, String locator, CarryChoice choice, String baseHash,
                                        CarryReason reason) {
        CarryUnit unit = carryUnit(draft, locator);
        return carry.decide(REVIEWER, draftId(draft), new CarryCommand(unit.unitLocator(), unit.baseRule().ruleId(),
                ContentHash.parse(baseHash), choice, reason));
    }

    private CarryUnit carryUnit(String draft, String locator) {
        CarryForwardView view = carryView(draft);
        return Stream.concat(view.pending().stream(), view.decided().stream()).map(CarryItem::unit)
                .filter(u -> u.unitLocator().equals(loc(locator))).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no carry unit at " + locator + " in " + draft));
    }

    /**
     * Direct-mode predict function: runs the case's step script against this world and returns its Outputs JSON
     * (schemas/outputs.schema.json). Steps validate, publish, release, legacyRelease and decide each report a result;
     * a ReviewException is the result {@code outcome ERROR} with its code. Locators are reported in scenario form and
     * predicates by their scenario name. Rules, ruleCount and counts cover this world's rules only: the test database
     * is shared, and every other world's rules are carried identically into each new ruleset.
     */
    public JsonNode execute(EvalCase c) {
        Map<String, Predicate> predicates = new LinkedHashMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = c.inputs().path("predicates").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            predicates.put(e.getKey(), new Predicate.FactEquals(e.getValue().get("fact").asText(),
                    factValue(e.getValue().get("equals"))));
        }
        Map<String, String> names = predicateNames(predicates);
        ObjectNode outputs = EvalRun.JSON.createObjectNode();
        ArrayNode results = outputs.putArray("results");
        int step = 0;
        for (JsonNode s : c.inputs().path("steps")) {
            String op = s.get("op").asText();
            String draft = s.path("draft").asText(null);
            String agentRun = s.path("agentRun").asText(FIRST_AGENT_RUN);
            switch (op) {
                case "run" -> {
                    List<Unit> units = new ArrayList<>();
                    Map<String, String> parents = new HashMap<>();
                    s.path("units").forEach(u -> {
                        units.add(unit(u));
                        if (u.hasNonNull("parent")) {
                            parents.put(u.get("locator").asText(), u.get("parent").asText());
                        }
                    });
                    Instant effective = s.hasNonNull("effective") ? Instant.parse(s.get("effective").asText()) : null;
                    run(draft, s.get("request").asText(), effective, parents, units.toArray(Unit[]::new));
                }
                case "copy" -> copyRun(draft, s.get("request").asText(), s.get("from").asText(),
                        s.get("root").asText());
                case "propose" -> {
                    Predicate p = predicates.get(s.get("predicate").asText());
                    if (p == null) {
                        throw new IllegalArgumentException("unknown predicate " + s.get("predicate").asText());
                    }
                    List<String> supporting = new ArrayList<>();
                    s.path("supporting").forEach(l -> supporting.add(l.asText()));
                    propose(draft, agentRun, s.get("locator").asText(), p, supporting.toArray(String[]::new));
                }
                case "accept" -> accept(draft, agentRun, s.get("locator").asText());
                case "reject" -> reject(draft, agentRun, s.get("locator").asText());
                case "approve" -> approve(draft);
                case "validate", "publish", "release", "legacyRelease", "decide", "diff" ->
                        results.add(reported(step, op, s, names));
                default -> throw new IllegalArgumentException("unknown op " + op);
            }
            step++;
        }
        ObjectNode history = outputs.putObject("history");
        ObjectNode atPublish = history.putObject("atPublish");
        ObjectNode atEnd = history.putObject("atEnd");
        historyAtPublish.forEach((id, hash) -> {
            atPublish.put(id, hash);
            atEnd.put(id, rulesetHash(id));
        });
        return outputs;
    }

    private ObjectNode reported(int step, String op, JsonNode s, Map<String, String> names) {
        ObjectNode r = EvalRun.JSON.createObjectNode();
        r.put("step", step).put("op", op);
        String draft = s.get("draft").asText();
        try {
            switch (op) {
                case "decide" -> {
                    CarryChoice choice = CarryChoice.valueOf(s.get("choice").asText());
                    CarryReason reason = s.has("reason") ? CarryReason.valueOf(s.get("reason").asText())
                            : CarryReason.EDITORIAL_ONLY;
                    String locator = s.get("locator").asText();
                    if (s.has("baseHash")) {
                        decideWithHash(draft, locator, choice, s.get("baseHash").asText(), reason);
                    } else {
                        decide(draft, locator, choice, reason);
                    }
                    r.put("outcome", ReviewOutcome.SUCCEEDED.name());
                    r.putArray("findings");
                    r.putNull("error");
                }
                case "validate" -> outcome(r, validate(draft));
                case "diff" -> diff(r, draft);
                default -> {
                    ReviewResult result = switch (op) {
                        case "publish" -> publish(draft);
                        case "release" -> release(draft);
                        case "legacyRelease" -> legacyRelease(draft);
                        default -> throw new IllegalArgumentException(op);
                    };
                    outcome(r, result);
                    if (result.outcome() == ReviewOutcome.SUCCEEDED && result.rulesetVersionId() != null) {
                        published(r, result, names);
                    }
                }
            }
        } catch (ReviewException e) {
            r.put("outcome", "ERROR");
            r.putArray("findings");
            r.put("error", e.code().name());
        }
        return r;
    }

    /**
     * The stored diff of the catalog version the draft published, this world's rows only, as the scorer compares them.
     * A draft with no published version is ERROR DIFF_NOT_FOUND. Read through the repository the operator endpoints
     * use, which reads {@code DiffData.stored} (package-private to the jdbc package) on the API pool.
     */
    private void diff(ObjectNode r, String draft) {
        Optional<CatalogVersionId> version = diffReads.publishedVersionOf(draftId(draft));
        Optional<StoredDiff> stored = version.flatMap(diffReads::stored);
        if (stored.isEmpty()) {
            r.put("outcome", "ERROR");
            r.putArray("findings");
            r.put("error", "DIFF_NOT_FOUND");
            return;
        }
        DiffResult d = stored.get().result();
        r.put("outcome", ReviewOutcome.SUCCEEDED.name());
        r.putArray("findings");
        r.putNull("error");
        ObjectNode diff = r.putObject("diff");
        ArrayNode units = diff.putArray("units");
        d.units().stream().filter(u -> ours(u.locator())).forEach(u -> {
            ObjectNode o = units.addObject();
            o.put("locator", unloc(u.locator())).put("change", u.change().name()).put("moved", u.moved())
                    .put("reordered", u.reordered());
            if (u.effectiveFlag() == null) {
                o.putNull("effectiveFlag");
            } else {
                o.put("effectiveFlag", u.effectiveFlag().name());
            }
        });
        ArrayNode rules = diff.putArray("rules");
        d.rules().stream().filter(x -> ours(x.unitLocator()))
                .forEach(x -> rules.addObject().put("unitLocator", unloc(x.unitLocator()))
                        .put("change", x.change().name()));
        ArrayNode candidates = diff.putArray("candidates");
        d.candidates().stream()
                .filter(c -> Stream.concat(c.removedLocators().stream(), c.addedLocators().stream())
                        .anyMatch(this::ours))
                .forEach(c -> {
                    ObjectNode o = candidates.addObject();
                    o.put("kind", c.kind().name());
                    ArrayNode removed = o.putArray("removed");
                    c.removedLocators().stream().map(this::unloc).forEach(removed::add); // stored order is meaningful for SPLIT/MERGE
                    ArrayNode added = o.putArray("added");
                    c.addedLocators().stream().map(this::unloc).forEach(added::add);
                });
        // Rows are reported only when they are this world's; the stored diff itself is never altered here.
    }

    private static void outcome(ObjectNode r, ReviewResult result) {
        r.put("outcome", result.outcome().name());
        ArrayNode findings = r.putArray("findings");
        result.findings().stream().map(FindingCode::name).forEach(findings::add);
        r.putNull("error");
    }

    /**
     * This world's rules in the new ruleset, its ruleCount (the stored rule_count minus other worlds' rows) and the
     * carry counts minus other worlds' rows. The subtraction is sound only because every other world's row is an
     * identical carry; a foreign row that is not CARRIED_IDENTICAL with a carried_from fails the case.
     */
    private void published(ObjectNode r, ReviewResult result, Map<String, String> names) {
        String rulesetId = result.rulesetVersionId().value();
        r.put("rulesetVersionId", rulesetId);
        List<String[]> rows = db.admin().sql("""
                        select unit_locator, origin, predicate_hash, carried_from::text from comply.catalog_rule
                        where ruleset_version_id = :r""")
                .param("r", rulesetId)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)})
                .list();
        int storedCount = db.admin().sql("select rule_count from comply.ruleset_version where ruleset_version_id = :r")
                .param("r", rulesetId).query(Integer.class).single();
        ArrayNode rules = r.putArray("rules");
        int foreign = 0;
        for (String[] row : rows.stream().sorted(Comparator.comparing((String[] x) -> x[0])).toList()) {
            if (!ours(row[0])) {
                if (!"CARRIED_IDENTICAL".equals(row[1]) || row[3] == null) {
                    throw new IllegalStateException(
                            "another world's rule in the published ruleset is not an identical carry");
                }
                foreign++;
                continue;
            }
            rules.addObject().put("unitLocator", unloc(row[0])).put("origin", row[1])
                    .put("predicate", names.getOrDefault(row[2], row[2]));
        }
        r.put("ruleCount", storedCount - foreign);
        CarryCounts total = result.carryForward();
        if (total == null) {
            r.putNull("counts");
            return;
        }
        r.putObject("counts")
                .put("accepted", total.accepted())
                .put("carriedIdentical", total.carriedIdentical() - foreign)
                .put("carriedByDecision", total.carriedByDecision())
                .put("retired", total.retired())
                .put("removedWithUnit", total.removedWithUnit());
    }

    /**
     * predicate_hash → scenario name. Publication hashes the jsonb text of the proposal's predicate, so each named
     * predicate is encoded as the codec does and normalized by PostgreSQL before hashing.
     */
    private Map<String, String> predicateNames(Map<String, Predicate> predicates) {
        Map<String, String> names = new HashMap<>();
        predicates.forEach((name, p) -> {
            String text = db.admin().sql("select cast(:p as jsonb)::text").param("p", CODEC.encodePredicate(p))
                    .query(String.class).single();
            names.put(ContentHash.of(text.getBytes(StandardCharsets.UTF_8)).value(), name);
        });
        return names;
    }

    private static Unit unit(JsonNode u) {
        String kind = u.path("kind").asText("CONTROL");
        if (!"CONTROL".equals(kind)) {
            throw new IllegalArgumentException("only CONTROL units are scripted, not " + kind);
        }
        return control(u.get("locator").asText(), u.get("title").asText());
    }

    private static Object factValue(JsonNode v) {
        if (v.isTextual()) {
            return v.asText();
        }
        if (v.isBoolean()) {
            return v.asBoolean();
        }
        if (v.isNumber()) {
            return v.decimalValue();
        }
        throw new IllegalArgumentException("predicate value must be a string, boolean or number");
    }

    /**
     * a1 (request part-a) released with a rule on nist:ac-1; a2 is the same request with changed nist:ac-1 text, so
     * its rule waits for a carry decision.
     */
    public void changedUnit() {
        run("a1", "part-a", control("nist:ac-1", "Access policy"));
        propose("a1", "nist:ac-1", baseline("LOW"), "nist:ac-1");
        accept("a1", "nist:ac-1");
        released("a1");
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

    public UUID runId(String draft) {
        return runs.get(draft);
    }

    public UUID proposalId(String draft, String locator) {
        return proposalId(draft, locator, FIRST_AGENT_RUN);
    }

    UUID proposalId(String draft, String locator, String agentRunName) {
        UUID id = proposals.get(proposalKey(draft, locator, agentRunName));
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
