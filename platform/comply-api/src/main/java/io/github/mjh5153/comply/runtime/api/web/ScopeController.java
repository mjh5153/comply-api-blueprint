package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.dto.ScopeResponse;
import io.github.mjh5153.comply.scan.application.ScopeService;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Assessment scope versions: create and read only, each pinned to one context version (CTX-03, DATA-13). */
@RestController
@Implements({"DOM-02", "FR-08", "CTX-03", "CTX-06", "DATA-31", "CTX-07", "DATA-13"})
public class ScopeController {
    private final ScopeService scopes;

    public ScopeController(ScopeService scopes) {
        this.scopes = scopes;
    }

    @PostMapping(value = "/v1/assessment-scopes", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ScopeResponse> submit(@RequestBody byte[] body) {
        AssessmentScopeVersion version = scopes.submit(ScanBodies.scope(body));
        return ResponseEntity.created(URI.create("/v1/assessment-scopes/" + version.scopeVersionId()))
                .body(ScopeResponse.of(version));
    }

    @GetMapping("/v1/assessment-scopes/{id}")
    public ScopeResponse get(@PathVariable UUID id) {
        return scopes.get(id).map(ScopeResponse::of)
                .orElseThrow(() -> new ScanException(ScanError.SCOPE_NOT_FOUND));
    }
}
