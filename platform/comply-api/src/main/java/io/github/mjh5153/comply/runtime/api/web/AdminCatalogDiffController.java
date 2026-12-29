package io.github.mjh5153.comply.runtime.api.web;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.CatalogDiffService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.runtime.api.dto.CatalogDiffResponse;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Spec §8: the diff a draft would publish and the diff stored with a published version (RKG-22). */
@RestController
@Implements({"RKG-22", "RKG-23", "OBS-03"})
public class AdminCatalogDiffController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminCatalogDiffController.class);

    private final CatalogDiffService diffs;
    private final OperatorAccess operators;

    public AdminCatalogDiffController(CatalogDiffService diffs, OperatorAccess operators) {
        this.diffs = diffs;
        this.operators = operators;
    }

    @GetMapping("/v1/admin/catalog-drafts/{draftId}/diff")
    public ResponseEntity<CatalogDiffResponse> preview(@PathVariable String draftId) {
        ReviewActor actor = actor();
        actor.requireReader();
        return ReadParams.ok(CatalogDiffResponse.preview(diffs.preview(actor, AdminCatalogDraftController.id(draftId))));
    }

    @GetMapping("/v1/admin/catalog-versions/{catalogVersionId}/diff")
    public ResponseEntity<CatalogDiffResponse> stored(@PathVariable String catalogVersionId) {
        ReviewActor actor = actor();
        actor.requireReader();
        CatalogVersionId id;
        try {
            id = new CatalogVersionId(catalogVersionId);
        } catch (IllegalArgumentException e) {
            throw new AdminCatalogDraftController.InvalidRequest();
        }
        return ReadParams.ok(CatalogDiffResponse.stored(diffs.stored(actor, id)));
    }

    @PostMapping("/v1/admin/catalog-diffs/backfill")
    public ResponseEntity<Map<String, Object>> backfill() {
        return ReadParams.noStore(ResponseEntity.ok(Map.of("written", diffs.backfill(actor()))));
    }

    private ReviewActor actor() {
        return operators.actorFor(TenantContext.requireCurrent());
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        ResponseEntity<Map<String, Object>> problem = AdminProblems.of(e.code());
        if (e.catalogVersionId() == null) {
            return ReadParams.noStore(problem);
        }
        Map<String, Object> body = new LinkedHashMap<>(problem.getBody());
        body.put("catalogVersionId", e.catalogVersionId().value());
        return ReadParams.noStore(ResponseEntity.status(problem.getStatusCode()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body));
    }

    @ExceptionHandler(AdminCatalogDraftController.InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return ReadParams.noStore(AdminProblems.invalidRequest());
    }

    /** Only the simple class name is logged: a message could carry SQL or stored text (OBS-03). */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        LOG.error("catalog diff request failed", kv("event", "catalog_diff_error"),
                kv("error_type", e.getClass().getSimpleName()));
        return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));
    }
}
