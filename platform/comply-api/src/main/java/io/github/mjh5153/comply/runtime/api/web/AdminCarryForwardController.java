package io.github.mjh5153.comply.runtime.api.web;

import static net.logstash.logback.argument.StructuredArguments.kv;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.CarryCommand;
import io.github.mjh5153.comply.review.application.CarryForwardService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.runtime.api.dto.CarryDecisionRequest;
import io.github.mjh5153.comply.runtime.api.dto.CarryDecisionResponse;
import io.github.mjh5153.comply.runtime.api.dto.CarryForwardResponse;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Spec §5: the carry-forward plan of a draft and reviewer keep/retire decisions on changed rules (RKG-08). */
@RestController
@RequestMapping("/v1/admin/catalog-drafts/{draftId}")
@Implements({"RKG-08", "OBS-03"})
public class AdminCarryForwardController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminCarryForwardController.class);
    static final int MAX_LOCATOR = 512;

    private final CarryForwardService carry;
    private final OperatorAccess operators;
    private final ObjectMapper json;

    public AdminCarryForwardController(CarryForwardService carry, OperatorAccess operators, ObjectMapper json) {
        this.carry = carry;
        this.operators = operators;
        this.json = json;
    }

    @GetMapping("/carry-forward")
    public ResponseEntity<CarryForwardResponse> view(@PathVariable String draftId) {
        ReviewActor actor = actor();
        actor.requireReader();
        return ReadParams.ok(CarryForwardResponse.of(carry.view(actor, AdminCatalogDraftController.id(draftId)), json));
    }

    @PostMapping("/carry-decisions")
    public ResponseEntity<CarryDecisionResponse> decide(@PathVariable String draftId,
                                                        @RequestBody(required = false) CarryDecisionRequest body) {
        ReviewActor actor = actor();
        UUID draft = AdminCatalogDraftController.id(draftId);
        CarryDecision d = carry.decide(actor, draft, command(body));
        return ResponseEntity.status(201).body(CarryDecisionResponse.of(d));
    }

    static CarryCommand command(CarryDecisionRequest b) {
        if (b == null || b.unitLocator() == null || b.unitLocator().isBlank() || b.unitLocator().length() > MAX_LOCATOR
                || b.baseRuleId() == null || b.baseHash() == null || b.decision() == null || b.reason() == null) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        try {
            return new CarryCommand(b.unitLocator(), UUID.fromString(b.baseRuleId()), ContentHash.parse(b.baseHash()),
                    b.decision(), b.reason());
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
    }

    private ReviewActor actor() {
        return operators.actorFor(TenantContext.requireCurrent());
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return ReadParams.noStore(AdminProblems.of(e.code()));
    }

    @ExceptionHandler({AdminCatalogDraftController.InvalidRequest.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return ReadParams.noStore(AdminProblems.invalidRequest());
    }

    /** Only the simple class name is logged: a message could carry SQL or stored unit text (OBS-03). */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        LOG.error("carry-forward request failed", kv("event", "carry_forward_error"),
                kv("error_type", e.getClass().getSimpleName()));
        return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));
    }
}
