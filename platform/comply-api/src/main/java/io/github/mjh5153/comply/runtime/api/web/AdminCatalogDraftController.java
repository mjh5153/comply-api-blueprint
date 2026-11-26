package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewService;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.runtime.api.dto.RejectRequest;
import io.github.mjh5153.comply.runtime.api.dto.ReviewResponse;
import io.github.mjh5153.comply.runtime.api.security.OperatorAccess;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The four review actions (SCAN-07, FR-13). Validate, approve and publish take no body; reject takes a fixed reason. */
@RestController
@RequestMapping("/v1/admin/catalog-drafts/{draftId}")
@Implements({"FR-13", "SCAN-07", "FR-07", "SCAN-23"})
public class AdminCatalogDraftController {
    static final String PUBLISHED_COMMITTED = "PUBLISHED_COMMITTED";

    private final ReviewService reviews;
    private final PublicationService publications;
    private final OperatorAccess operators;

    public AdminCatalogDraftController(ReviewService reviews, PublicationService publications, OperatorAccess operators) {
        this.reviews = reviews;
        this.publications = publications;
        this.operators = operators;
    }

    @PostMapping("/validate")
    public ReviewResponse validate(@PathVariable String draftId, @RequestBody(required = false) String body) {
        requireNoBody(body);
        return ReviewResponse.of(reviews.validate(id(draftId), actor()), null);
    }

    @PostMapping("/approve")
    public ReviewResponse approve(@PathVariable String draftId, @RequestBody(required = false) String body) {
        requireNoBody(body);
        return ReviewResponse.of(reviews.approve(id(draftId), actor()), null);
    }

    @PostMapping("/reject")
    public ReviewResponse reject(@PathVariable String draftId, @RequestBody RejectRequest body) {
        if (body.reason() == null) {
            throw new InvalidRequest();
        }
        return ReviewResponse.of(reviews.reject(id(draftId), actor(), body.reason()), null);
    }

    @PostMapping("/publish")
    public ReviewResponse publish(@PathVariable String draftId, @RequestBody(required = false) String body) {
        requireNoBody(body);
        return ReviewResponse.of(publications.publish(id(draftId), actor()), PUBLISHED_COMMITTED);
    }

    @ExceptionHandler(ReviewException.class)
    ResponseEntity<Map<String, Object>> reviewFailed(ReviewException e) {
        return AdminProblems.of(e.code());
    }

    @ExceptionHandler({InvalidRequest.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e) {
        return AdminProblems.invalidRequest();
    }

    private ReviewActor actor() {
        return operators.actorFor(TenantContext.requireCurrent());
    }

    private static UUID id(String draftId) {
        try {
            return UUID.fromString(draftId);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest();
        }
    }

    private static void requireNoBody(String body) {
        if (body != null && !body.isBlank()) {
            throw new InvalidRequest();
        }
    }

    /** Carries no message: the response is the fixed INVALID_REQUEST problem. */
    static final class InvalidRequest extends RuntimeException {
        InvalidRequest() {
            super(null, null, false, false);
        }
    }
}
