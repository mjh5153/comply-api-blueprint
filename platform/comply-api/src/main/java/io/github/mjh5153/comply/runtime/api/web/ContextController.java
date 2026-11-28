package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.dto.ContextResponse;
import io.github.mjh5153.comply.scan.application.ContextService;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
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

/**
 * Operating context versions: create and read only, so a change is a new version (DATA-13). The body is the only
 * input: no request header or address becomes a fact (CTX-07).
 */
@RestController
@Implements({"DOM-02", "FR-08", "CTX-06", "DATA-31", "CTX-07", "DATA-13"})
public class ContextController {
    private final ContextService contexts;

    public ContextController(ContextService contexts) {
        this.contexts = contexts;
    }

    @PostMapping(value = "/v1/operating-contexts", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ContextResponse> submit(@RequestBody byte[] body) {
        OperatingContextVersion version = contexts.submit(ScanBodies.context(body));
        return ResponseEntity.created(URI.create("/v1/operating-contexts/" + version.contextVersionId()))
                .body(ContextResponse.of(version));
    }

    @GetMapping("/v1/operating-contexts/{id}")
    public ContextResponse get(@PathVariable UUID id) {
        return contexts.get(id).map(ContextResponse::of)
                .orElseThrow(() -> new ScanException(ScanError.CONTEXT_NOT_FOUND));
    }
}
