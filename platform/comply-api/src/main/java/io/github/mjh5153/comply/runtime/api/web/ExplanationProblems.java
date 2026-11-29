package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.domain.ExplanationException;
import io.github.mjh5153.comply.scan.domain.ScanException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps explanation errors to problem responses: the code is the enum name, the title is fixed, and nothing of the
 * request, the model or the cause is echoed (OBS-03, DATA-32). The scan errors an explanation request can raise (no such
 * scan, a malformed id) keep the scan path's mapping.
 */
@RestControllerAdvice(assignableTypes = ExplanationController.class)
@Implements({"SCAN-22", "SEC-06", "OBS-03"})
public final class ExplanationProblems {
    @ExceptionHandler(ExplanationException.class)
    ResponseEntity<Map<String, Object>> explanationFailed(ExplanationException e) {
        String code = e.error().name();
        Map<String, Object> body = Problems.body(e.error().status(), code.toLowerCase(Locale.ROOT).replace('_', '-'),
                title(e));
        body.put("code", code);
        e.finding().ifPresent(finding -> body.put("finding", finding.name()));
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.error().status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        e.retryAfter().ifPresent(after -> response.header("Retry-After", Long.toString(seconds(after))));
        return response.body(body);
    }

    @ExceptionHandler(ScanException.class)
    ResponseEntity<Map<String, Object>> scanFailed(ScanException e) {
        return ScanProblems.of(e.error());
    }

    /** Whole seconds, rounded up, at least one. */
    private static long seconds(Duration after) {
        long millis = after.toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }

    private static String title(ExplanationException e) {
        switch (e.error()) {
            case NOT_FOUND:
                return "Not found";
            case SCAN_NOT_COMPLETED:
                return "The scan has not completed";
            case EXPLANATION_IN_PROGRESS:
                return "An explanation of this result is already being written";
            case EXPLANATION_CONCURRENCY_LIMITED:
                return "Too many explanations are being written";
            case EXPLANATION_RATE_LIMITED:
                return "Too many explanation requests this minute";
            case EXPLANATION_TOO_LARGE:
                return "The result is too large to explain";
            case EXPLANATION_BUDGET_EXCEEDED:
                return "The monthly explanation budget is used up";
            case EXPLANATION_REJECTED:
                return "The explanation did not pass the checks and was not stored";
            case EXPLANATION_NOT_FOUND:
                return "No explanation of this scan has been written";
            case MODEL_UNAVAILABLE:
                return "The explanation service is unavailable";
            default:
                throw new IllegalArgumentException("unmapped code");
        }
    }
}
