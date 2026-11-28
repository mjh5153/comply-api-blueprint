package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.dto.ScanAccepted;
import io.github.mjh5153.comply.runtime.api.dto.ScanResultResponse;
import io.github.mjh5153.comply.runtime.api.dto.ScanStatusResponse;
import io.github.mjh5153.comply.scan.application.ScanAcceptance;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.port.ScanRepository.AcceptOutcome;
import io.github.mjh5153.comply.scan.application.port.ScanRepository.Kind;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Scan requests: accept, read the status, read the result, request cancellation. The tenant is never a parameter; it
 * comes from the authenticated principal through the tenant context (SCAN-08).
 */
@RestController
@Implements({"FR-09", "SCAN-01", "SCAN-02", "SCAN-04", "SCAN-05", "SCAN-06", "SCAN-08"})
public class ScanController {
    private final ScanAcceptance acceptance;
    private final ScanReads reads;
    private final ScanSettings settings;

    public ScanController(ScanAcceptance acceptance, ScanReads reads, ScanSettings settings) {
        this.acceptance = acceptance;
        this.reads = reads;
        this.settings = settings;
    }

    @PostMapping(value = "/v1/scans", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ScanAccepted> accept(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody byte[] body) {
        AcceptOutcome outcome = acceptance.accept(ScanBodies.scan(body, idempotencyKey));
        if (outcome.kind() == Kind.ACCEPTED) {
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .location(URI.create("/v1/scans/" + outcome.scan().scanId()))
                    .body(ScanAccepted.of(outcome.scan(), settings.estimatedCompletionSeconds(), false));
        }
        return ResponseEntity.ok(ScanAccepted.of(outcome.scan(), settings.estimatedCompletionSeconds(), true));
    }

    @GetMapping("/v1/scans/{scanId}")
    public ScanStatusResponse status(@PathVariable UUID scanId) {
        return ScanStatusResponse.of(reads.status(scanId));
    }

    @GetMapping("/v1/scans/{scanId}/result")
    public ScanResultResponse result(@PathVariable UUID scanId) {
        return ScanResultResponse.of(reads.result(scanId));
    }

    @PostMapping("/v1/scans/{scanId}/cancel")
    public ResponseEntity<ScanStatusResponse> cancel(@PathVariable UUID scanId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ScanStatusResponse.of(reads.cancel(scanId)));
    }
}
