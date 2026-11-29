package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.RetentionRun;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.runtime.api.dto.RunSummaryResponse;
import io.github.mjh5153.comply.runtime.api.security.ScanOperatorAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The scheduled retention run (DEC-DISPOSER-ROLE). The caller is the operator tenant's principal holding DATA_DISPOSER;
 * the run itself uses the disposer pool only and takes no tenant from the request.
 */
@RestController
@Implements({"DEC-DISPOSER-ROLE", "DATA-14"})
public class DispositionController {
    static final String ROLE = "DATA_DISPOSER";

    private final RetentionRun retention;
    private final ScanOperatorAccess access;
    private final boolean disposerConfigured;

    public DispositionController(RetentionRun retention, ScanOperatorAccess access,
            @Value("${comply.disposer-db.url:}") String disposerDbUrl) {
        this.retention = retention;
        this.access = access;
        this.disposerConfigured = disposerDbUrl != null && !disposerDbUrl.isBlank();
    }

    @PostMapping("/internal/disposition/run")
    public RunSummaryResponse run() {
        access.require(ROLE);
        if (!disposerConfigured) {
            throw new LifecycleException(LifecycleError.DISPOSER_NOT_CONFIGURED);
        }
        return RunSummaryResponse.of(retention.run(access.actorRef()));
    }
}
