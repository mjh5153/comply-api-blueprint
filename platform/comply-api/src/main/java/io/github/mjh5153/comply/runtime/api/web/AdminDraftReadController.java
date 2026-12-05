package io.github.mjh5153.comply.runtime.api.web;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewReadService;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.application.read.Page;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.runtime.api.dto.DraftDetailResponse;
import io.github.mjh5153.comply.runtime.api.dto.DraftPageResponse;
import io.github.mjh5153.comply.runtime.api.dto.DraftSummaryResponse;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Workbench draft reads for catalog reviewers and publishers (RGW-API-01, -02, -05, -07). */
@RestController
@RequestMapping("/v1/admin/catalog-drafts")
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-05", "RGW-API-07"})
public class AdminDraftReadController {
    private static final Logger LOG = LoggerFactory.getLogger(AdminDraftReadController.class);
    private final ReviewReadService reads;
    private final OperatorAccess operators;

    public AdminDraftReadController(ReviewReadService reads, OperatorAccess operators) {
        this.reads = reads;
        this.operators = operators;
    }

    @GetMapping
    public ResponseEntity<DraftPageResponse> list(@RequestParam(required = false) String state,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) String limit) {
        ReviewActor actor = reader();
        DraftState filter = ReadParams.enumValue(DraftState.class, state);
        DraftKey after = ReadCursor.draftKey(cursor);
        int size = ReadParams.limit(limit);
        Page<DraftSummary, DraftKey> page = reads.drafts(actor, filter, after, size);
        return ReadParams.ok(new DraftPageResponse(page.items().stream().map(DraftSummaryResponse::of).toList(),
                page.next() == null ? null : ReadCursor.draft(page.next())));
    }

    @GetMapping("/{draftId}")
    public ResponseEntity<DraftDetailResponse> detail(@PathVariable String draftId) {
        ReviewActor actor = reader();
        return ReadParams.ok(DraftDetailResponse.of(reads.draft(actor, AdminCatalogDraftController.id(draftId))));
    }

    /** Identity and role before any parameter, so a caller without access never learns which input was bad. */
    private ReviewActor reader() {
        ReviewActor actor = operators.actorFor(TenantContext.requireCurrent());
        actor.requireReader();
        return actor;
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return ReadParams.noStore(AdminProblems.of(e.code()));
    }

    @ExceptionHandler(AdminCatalogDraftController.InvalidRequest.class)
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return ReadParams.noStore(AdminProblems.invalidRequest());
    }

    /** Only the simple class name is logged: a message could carry SQL or stored text (OBS-03). */
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        LOG.error("draft read failed", kv("event", "draft_read_error"), kv("error_type", e.getClass().getSimpleName()));
        return ReadParams.noStore(AdminProblems.of(ReviewErrorCode.UNAVAILABLE));
    }
}
