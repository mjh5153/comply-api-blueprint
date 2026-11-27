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
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.runtime.api.dto.ProposalDecisionResponse;
import io.github.mjh5153.comply.runtime.api.dto.ProposalListResponse;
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
import org.springframework.web.bind.annotation.RestController;

/** AI rule proposals for one draft. Off unless COMPLY_AI_PROPOSALS_ENABLED (NG-05). */
@RestController
@RequestMapping("/v1/admin/catalog-drafts/{draftId}/ai-proposals")
@Implements({"FR-06", "NG-05", "OBS-27", "DATA-17"})
public class AdminAiProposalController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminAiProposalController.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final boolean enabled;
    private final AgentWorkflow workflow;
    private final ProposalReviewService reviews;
    private final JdbcProposalDecisionRepository proposals;
    private final AgentTelemetry telemetry;
    private final OperatorAccess operators;

    public AdminAiProposalController(@Value("${comply.ai.proposals.enabled:false}") boolean enabled,
            AgentWorkflow workflow, ProposalReviewService reviews, JdbcProposalDecisionRepository proposals,
            AgentTelemetry telemetry, OperatorAccess operators) {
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

    @PostMapping("/{proposalId}/accept")
    public ProposalDecisionResponse accept(@PathVariable String draftId, @PathVariable String proposalId,
            @RequestBody(required = false) String body) {
        ReviewActor actor = actor();
        AdminCatalogDraftController.requireNoBody(body);
        UUID draft = AdminCatalogDraftController.id(draftId);
        UUID proposal = AdminCatalogDraftController.id(proposalId);
        return decided(draft, reviews.accept(draft, proposal, actor));
    }

    @PostMapping("/{proposalId}/reject")
    public ProposalDecisionResponse reject(@PathVariable String draftId, @PathVariable String proposalId,
            @RequestBody(required = false) String body) {
        // The body is read as text and parsed after the flag check, so a disabled feature answers 404 FEATURE_DISABLED
        // whatever the body is (NG-05); a typed @RequestBody would be resolved, and refused, before actor() runs.
        ReviewActor actor = actor();
        RejectRequest request = rejectRequest(body);
        UUID draft = AdminCatalogDraftController.id(draftId);
        UUID proposal = AdminCatalogDraftController.id(proposalId);
        return decided(draft, reviews.reject(draft, proposal, actor, request.reason()));
    }

    /** A missing, malformed or unknown-property body, or a missing or unknown reason, is the fixed INVALID_REQUEST. */
    private static RejectRequest rejectRequest(String body) {
        if (body == null || body.isBlank()) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            RejectRequest request = JSON.readValue(body, RejectRequest.class);
            if (request == null || request.reason() == null) {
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
        return AdminProblems.of(e.code());
    }

    @ExceptionHandler({AdminCatalogDraftController.InvalidRequest.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return AdminProblems.invalidRequest();
    }

    /**
     * Anything else (a storage fault after the run was abandoned, say) is the generic unavailable problem. Only the
     * simple class name is logged: a message could carry model output, proposal text or SQL (OBS-03, DATA-32).
     */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        LOG.error("ai proposal request failed", kv("event", "ai_proposal_error"),
                kv("error_type", e.getClass().getSimpleName()));
        return AdminProblems.of(ReviewErrorCode.UNAVAILABLE);
    }
}
