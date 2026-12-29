package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Maps workflow error codes to problem responses: fixed titles, never a cause or request content (OBS-03). */
@Implements({"FR-13", "SCAN-07", "OBS-03", "RKG-08", "RKG-22"})
public final class AdminProblems {
    private AdminProblems() {
    }

    public static ResponseEntity<Map<String, Object>> of(ReviewErrorCode code) {
        return problem(status(code), code.name(), title(code));
    }

    public static ResponseEntity<Map<String, Object>> invalidRequest() {
        return problem(400, "INVALID_REQUEST", "The request is not valid for this endpoint");
    }

    static int status(ReviewErrorCode code) {
        switch (code) {
            case NOT_OPERATOR:
            case MISSING_ROLE:
            case SEPARATION_OF_DUTIES:
                return 403;
            case DRAFT_NOT_FOUND:
            case PROPOSAL_NOT_FOUND:
            case FEATURE_DISABLED:
            case DIFF_NOT_FOUND:
                return 404;
            case ILLEGAL_TRANSITION:
            case CONCURRENT_UPDATE:
            case PUBLICATION_CONFLICT:
            case CARRY_BASE_CHANGED:
                return 409;
            case CARRY_NOT_PENDING:
                return 422;
            case UNAVAILABLE:
                return 503;
            default:
                throw new IllegalArgumentException("unmapped code");
        }
    }

    static String title(ReviewErrorCode code) {
        switch (code) {
            case NOT_OPERATOR:
                return "Only the operator tenant may review the shared catalog";
            case MISSING_ROLE:
                return "The caller lacks the role this action requires";
            case SEPARATION_OF_DUTIES:
                return "The approver of a draft cannot publish it";
            case DRAFT_NOT_FOUND:
                return "No such catalog draft";
            case PROPOSAL_NOT_FOUND:
                return "No such rule proposal";
            case FEATURE_DISABLED:
                return "AI rule proposals are disabled";
            case ILLEGAL_TRANSITION:
                return "The draft is not in a state that allows this action";
            case CONCURRENT_UPDATE:
                return "The draft changed concurrently; retry";
            case PUBLICATION_CONFLICT:
                return "Another publication committed first; retry";
            case UNAVAILABLE:
                return "Review storage is unavailable";
            case CARRY_NOT_PENDING:
                return "That unit has no rule waiting for a carry-forward decision";
            case CARRY_BASE_CHANGED:
                return "The rule or its text changed since it was read; read again";
            case DIFF_NOT_FOUND:
                return "No diff is stored for that catalog version";
            default:
                throw new IllegalArgumentException("unmapped code");
        }
    }

    private static ResponseEntity<Map<String, Object>> problem(int status, String code, String title) {
        Map<String, Object> body = Problems.body(status, code.toLowerCase(Locale.ROOT).replace('_', '-'), title);
        body.put("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
