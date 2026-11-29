package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.ExplainScan;
import io.github.mjh5153.comply.explanation.domain.ExplanationError;
import io.github.mjh5153.comply.explanation.domain.ExplanationException;
import io.github.mjh5153.comply.runtime.api.dto.ExplanationResponse;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Explains a completed scan on request, and reads the stored explanation (DEC-EXPLAIN-ONDEMAND, SCAN-22). The tenant is
 * never a parameter: it comes from the authenticated principal through the tenant context. With the feature off there
 * is no {@link ExplainScan} and both endpoints answer 404 as if the route did not exist (SEC-06).
 */
@RestController
@Implements({"DEC-EXPLAIN-ONDEMAND", "SCAN-22", "SEC-06"})
public class ExplanationController {
    private final ObjectProvider<ExplainScan> explain;

    public ExplanationController(ObjectProvider<ExplainScan> explain) {
        this.explain = explain;
    }

    @PostMapping("/v1/scans/{scanId}/explanation")
    public ResponseEntity<ExplanationResponse> create(@PathVariable String scanId) {
        ExplainScan service = service();
        ExplainScan.Outcome outcome = service.explain(parse(scanId));
        return ResponseEntity.status(outcome.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ExplanationResponse.of(outcome.explanation()));
    }

    @GetMapping("/v1/scans/{scanId}/explanation")
    public ExplanationResponse read(@PathVariable String scanId) {
        ExplainScan service = service();
        return ExplanationResponse.of(service.current(parse(scanId)));
    }

    private ExplainScan service() {
        ExplainScan service = explain.getIfAvailable();
        if (service == null) {
            throw ExplanationException.of(ExplanationError.NOT_FOUND);
        }
        return service;
    }

    private static UUID parse(String scanId) {
        try {
            return UUID.fromString(scanId);
        } catch (IllegalArgumentException e) {
            throw new ScanException(ScanError.INVALID_REQUEST);
        }
    }
}
