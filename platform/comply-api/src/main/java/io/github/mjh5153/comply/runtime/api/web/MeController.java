package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.dto.MeResponse;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Implements({"SEC-08", "INV-07"})
public class MeController {
    private final TenantDirectory tenants;

    public MeController(TenantDirectory tenants) {
        this.tenants = tenants;
    }

    @GetMapping("/v1/me")
    public ResponseEntity<?> me() {
        AuthenticatedPrincipal principal = TenantContext.requireCurrent();
        return tenants.statusOf(principal.tenantId())
                .filter(status -> status == TenantStatus.ACTIVE)
                .<ResponseEntity<?>>map(status -> ResponseEntity.ok(new MeResponse(principal.tenantId().value().toString(),
                        principal.subjectRef(), principal.roles(), status.name())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Tenant is not active")));
    }
}
