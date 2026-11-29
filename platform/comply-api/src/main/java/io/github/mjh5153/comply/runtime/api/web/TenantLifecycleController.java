package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.DisposerPool;
import io.github.mjh5153.comply.lifecycle.application.LegalHolds;
import io.github.mjh5153.comply.lifecycle.application.TenantDeletionService;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.runtime.api.dto.DeletionReportResponse;
import io.github.mjh5153.comply.runtime.api.dto.HoldResponse;
import io.github.mjh5153.comply.runtime.api.security.ScanOperatorAccess;
import java.net.URI;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Legal holds and tenant deletion, for the operator tenant's DATA_DISPOSER principal (INV-14, DATA-15). The tenant the
 * operation acts on is named in the path, so it goes to core unparsed; core validates it.
 */
@RestController
@Implements({"INV-14", "DATA-15", "DEC-DISPOSER-ROLE"})
public class TenantLifecycleController {
    /** A body naming only the reason code; an absent code is rejected by core. */
    public record PlaceHold(String reasonCode) {
    }

    private final LegalHolds holds;
    private final TenantDeletionService deletions;
    private final ScanOperatorAccess access;
    private final boolean disposerConfigured;

    public TenantLifecycleController(LegalHolds holds, TenantDeletionService deletions, ScanOperatorAccess access,
            DisposerPool pool) {
        this.holds = holds;
        this.deletions = deletions;
        this.access = access;
        this.disposerConfigured = pool.dataSource().isPresent();
    }

    private void authorize() {
        access.require(DispositionController.ROLE);
        if (!disposerConfigured) {
            throw new LifecycleException(LifecycleError.DISPOSER_NOT_CONFIGURED);
        }
    }

    @PostMapping(value = "/v1/admin/tenants/{tenantId}/holds", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<HoldResponse> place(@PathVariable String tenantId, @RequestBody PlaceHold body) {
        authorize();
        HoldResponse hold = HoldResponse.of(tenantId, holds.place(tenantId, body.reasonCode(), access.actorRef()));
        return ResponseEntity.created(URI.create("/v1/admin/tenants/" + tenantId + "/holds/" + hold.holdId()))
                .body(hold);
    }

    @PostMapping("/v1/admin/tenants/{tenantId}/holds/{holdId}/release")
    public HoldResponse release(@PathVariable String tenantId, @PathVariable String holdId) {
        authorize();
        return HoldResponse.of(tenantId, holds.release(tenantId, holdId, access.actorRef()));
    }

    @PostMapping("/v1/admin/tenants/{tenantId}/deletion")
    public ResponseEntity<DeletionReportResponse> request(@PathVariable String tenantId) {
        authorize();
        TenantDeletionService.Requested requested = deletions.request(tenantId, access.actorRef());
        return ResponseEntity.status(requested.created() ? 202 : 200)
                .body(DeletionReportResponse.of(tenantId, requested.deletion()));
    }

    @GetMapping("/v1/admin/tenants/{tenantId}/deletion")
    public DeletionReportResponse report(@PathVariable String tenantId) {
        authorize();
        return DeletionReportResponse.of(tenantId, deletions.report(tenantId));
    }
}
