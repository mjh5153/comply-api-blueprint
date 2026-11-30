package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.ActiveTenantCheck;
import io.github.mjh5153.comply.runtime.api.dto.ReplayResponse;
import io.github.mjh5153.comply.runtime.api.security.ScanOperatorAccess;
import io.github.mjh5153.comply.scan.application.ScanReplay;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operator replay of a scan's command (SCAN-23). The operator names the tenant to act in; the tenant stays a plain
 * string here and is validated and bound inside {@link ScanOperatorAccess}, the only place in this layer that turns it
 * into a principal (INV-07). The audit event is written by {@link ScanReplay}. The route is outside the tenant
 * status interceptor (holds and lifecycle stay reachable), so replay checks the target tenant itself and refuses one
 * whose deletion was requested (DATA-15).
 */
@RestController
@Implements({"SCAN-23", "REL-06", "SEC-01", "DATA-15"})
public class AdminScanController {
    static final String ROLE = "SCAN_OPERATOR";

    private final ScanReplay replay;
    private final ScanOperatorAccess access;
    private final ActiveTenantCheck activeTenant;

    public AdminScanController(ScanReplay replay, ScanOperatorAccess access, ActiveTenantCheck activeTenant) {
        this.replay = replay;
        this.access = access;
        this.activeTenant = activeTenant;
    }

    @PostMapping("/v1/admin/scans/{scanId}/replay")
    public ResponseEntity<ReplayResponse> replay(@PathVariable UUID scanId, @RequestParam("tenant") String tenant) {
        access.require(ROLE);
        String actor = access.actorRef();
        OutboxEvent event = access.asTenant(tenant, () -> {
            activeTenant.requireActive();
            return replay.replay(scanId, actor);
        });
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ReplayResponse(scanId, event.eventId()));
    }
}
