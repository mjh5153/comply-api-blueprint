package io.github.mjh5153.comply.runtime.api.web;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcProposalDecisionRepository;
import io.github.mjh5153.comply.inference.application.AgentWorkflow;
import io.github.mjh5153.comply.inference.application.port.AgentTelemetry;
import io.github.mjh5153.comply.inference.domain.Boundary;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.review.application.ProposalDecisionResult;
import io.github.mjh5153.comply.review.application.ProposalReviewService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewReadService;
import io.github.mjh5153.comply.review.application.read.CitedUnit;
import io.github.mjh5153.comply.review.application.read.Page;
import io.github.mjh5153.comply.review.application.read.ProposalDetail;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.runtime.api.dto.AcceptRequest;
import io.github.mjh5153.comply.runtime.api.dto.DecisionResponse;
import io.github.mjh5153.comply.runtime.api.dto.ProposalDecisionResponse;
import io.github.mjh5153.comply.runtime.api.dto.ProposalDetailResponse;
import io.github.mjh5153.comply.runtime.api.dto.ProposalListResponse;
import io.github.mjh5153.comply.runtime.api.dto.ProposalSummaryPageResponse;
import io.github.mjh5153.comply.runtime.api.dto.RejectRequest;
import io.github.mjh5153.comply.runtime.api.dto.StartRunResponse;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** AI rule proposals for one draft. Off unless COMPLY_AI_PROPOSALS_ENABLED (NG-05). */
@RestController
@RequestMapping("/v1/admin/catalog-drafts/{draftId}/ai-proposals")
@Implements({"FR-06", "NG-05", "OBS-27", "DATA-17", "RGW-API-03", "RGW-API-04", "RGW-API-05", "RGW-API-07", "RGW-API-11"})
public class AdminAiProposalController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminAiProposalController.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final boolean enabled;
    private final AgentWorkflow workflow;
    private final ProposalReviewService reviews;
    private final JdbcProposalDecisionRepository proposals;
    private final AgentTelemetry telemetry;
    private final OperatorAccess operators;
    private final ReviewReadService reads;

    public AdminAiProposalController(@Value("${comply.ai.proposals.enabled:false}") boolean enabled,
            AgentWorkflow workflow, ProposalReviewService reviews, JdbcProposalDecisionRepository proposals,
            AgentTelemetry telemetry, OperatorAccess operators, ReviewReadService reads) {
        this.reads = reads;
        this.enabled = enabled;
        this.workflow = workflow;
        this.reviews = reviews;
        this.proposals = proposals;
        this.telemetry = telemetry;
        this.operators = operators;
    }

    @PostMapping
    public StartRunResponse start(@PathVariable String draftId, @RequestBody(required = false) String body) {
        ReviewActor actor = actor();
        AdminCatalogDraftController.requireNoBody(body);
        actor.require(ReviewAction.VALIDATE);
        return StartRunResponse.of(workflow.start(AdminCatalogDraftController.id(draftId)));
    }

    @GetMapping
    public ProposalListResponse list(@PathVariable String draftId) {
        actor().require(ReviewAction.VALIDATE);
        UUID id = AdminCatalogDraftController.id(draftId);
        List<ProposalListResponse.Item> items = new ArrayList<>();
        for (JdbcProposalDecisionRepository.ProposalView v : proposals.list(id)) {
            items.add(new ProposalListResponse.Item(v.proposalId().toString(), v.unitLocator(), v.status().name(),
                    tree(v.bodyJson()), findings(v.findingsJson())));
        }
        return new ProposalListResponse(id.toString(), items);
    }

    /** The proposal queue: summaries by unitLocator, paged (RGW-API-03). The flag first, then identity (D4). */
    @GetMapping(params = "view")
    public ResponseEntity<ProposalSummaryPageResponse> summaries(@PathVariable String draftId,
            @RequestParam String view, @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String limit) {
        ReviewActor actor = actor();
        actor.requireReader();
        if (!"summary".equals(view)) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        UUID id = AdminCatalogDraftController.id(draftId);
        ProposalStatus filter = ReadParams.enumValue(ProposalStatus.class, status);
        ProposalKey after = ReadCursor.proposalKey(cursor);
        int size = ReadParams.limit(limit);
        Page<ProposalSummary, ProposalKey> page = reads.proposals(actor, id, filter, after, size);
        return ReadParams.ok(new ProposalSummaryPageResponse(id.toString(),
                page.items().stream().map(ProposalSummaryPageResponse.Item::of).toList(),
                page.next() == null ? null : ReadCursor.proposal(page.next())));
    }

    /** One proposal with its cited units, history and model provenance (RGW-API-04); one 404 for any miss (D6). */
    @GetMapping("/{proposalId}")
    public ResponseEntity<ProposalDetailResponse> detail(@PathVariable String draftId,
            @PathVariable String proposalId) {
        ReviewActor actor = actor();
        actor.requireReader();
        ProposalDetail d = reads.proposal(actor, AdminCatalogDraftController.id(draftId),
                AdminCatalogDraftController.id(proposalId));
        List<ProposalDetailResponse.CitedUnit> units = new ArrayList<>();
        for (CitedUnit u : d.citedUnits()) {
            units.add(new ProposalDetailResponse.CitedUnit(u.locator(), u.kind(),
                    u.bodyJson() == null ? null : tree(u.bodyJson())));
        }
        return ReadParams.ok(new ProposalDetailResponse(d.proposalId().toString(), d.draftId().toString(),
                d.unitLocator(), d.status().name(), tree(d.bodyJson()), findings(d.findingsJson()), units,
                DecisionResponse.list(d.history()), d.modelId(), d.promptVersion(), d.stagedAt().toString()));
    }

    @PostMapping("/{proposalId}/accept")
    public ProposalDecisionResponse accept(@PathVariable String draftId, @PathVariable String proposalId,
            @RequestBody(required = false) String body) {
        ReviewActor actor = actor();
        AcceptRequest request = reasonBody(body, AcceptRequest.class);
        if (request.reason() == null) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        UUID draft = AdminCatalogDraftController.id(draftId);
        UUID proposal = AdminCatalogDraftController.id(proposalId);
        return decided(draft, reviews.accept(draft, proposal, actor, request.reason()));
    }

    @PostMapping("/{proposalId}/reject")
    public ProposalDecisionResponse reject(@PathVariable String draftId, @PathVariable String proposalId,
            @RequestBody(required = false) String body) {
        // The body is read as text and parsed after the flag check, so a disabled feature answers 404 FEATURE_DISABLED
        // whatever the body is (NG-05); a typed @RequestBody would be resolved, and refused, before actor() runs.
        ReviewActor actor = actor();
        RejectRequest request = reasonBody(body, RejectRequest.class);
        if (request.reason() == null) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        UUID draft = AdminCatalogDraftController.id(draftId);
        UUID proposal = AdminCatalogDraftController.id(proposalId);
        return decided(draft, reviews.reject(draft, proposal, actor, request.reason()));
    }

    /**
     * A missing, malformed or unknown-property body, or an unknown reason, is the fixed INVALID_REQUEST; the caller
     * refuses a missing reason the same way. Accept and reject bodies are parsed alike (RGW-API-11).
     */
    private static <T> T reasonBody(String body, Class<T> type) {
        if (body == null || body.isBlank()) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            T request = JSON.readValue(body, type);
            if (request == null) {
                throw new AdminCatalogDraftController.InvalidRequest();
            }
            return request;
        } catch (JsonProcessingException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    /** The flag first, then the operator; FEATURE_DISABLED hides the feature from everyone (NG-05). */
    private ReviewActor actor() {
        if (!enabled) {
            throw new ReviewException(ReviewErrorCode.FEATURE_DISABLED);
        }
        return operators.actorFor(TenantContext.requireCurrent());
    }

    private ProposalDecisionResponse decided(UUID draftId, ProposalDecisionResult result) {
        telemetry.boundary(new BoundaryEvent(Boundary.HUMAN_DECISION, null, draftId, null, result.proposalId(), null,
                null, 0, 0, result.status().name().toLowerCase(Locale.ROOT), null));
        return ProposalDecisionResponse.of(result);
    }

    private static JsonNode tree(String json) {
        try {
            return JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new ReviewException(ReviewErrorCode.UNAVAILABLE, e);
        }
    }

    private static List<ProposalListResponse.Finding> findings(String json) {
        List<ProposalListResponse.Finding> list = new ArrayList<>();
        tree(json).forEach(f -> list.add(new ProposalListResponse.Finding(f.get("code").asText(),
                f.get("locator").asText())));
        return list;
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return ReadParams.noStore(AdminProblems.of(e.code()));
    }

    @ExceptionHandler({AdminCatalogDraftController.InvalidRequest.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return ReadParams.noStore(AdminProblems.invalidRequest());
    }

    /**
     * Anything else (a storage fault after the run was abandoned, say) is the generic unavailable problem. Only the
     * simple class name is logged: a message could carry model output, proposal text or SQL (OBS-03, DATA-32).
     */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        LOG.error("ai proposal request failed", kv("event", "ai_proposal_error"),
                kv("error_type", e.getClass().getSimpleName()));
        return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));
    }
}
