package io.github.mjh5153.comply.runtime.api.web;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.dto.DrainResponse;
import io.github.mjh5153.comply.runtime.api.security.ScanOperatorAccess;
import io.github.mjh5153.comply.scan.application.OutboxRelay;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The scheduled outbox drain (DEC-RELAY). The caller is the operator tenant's principal holding OUTBOX_RELAY; the drain
 * itself runs on the relay pool and touches no tenant data on the API pool.
 */
@RestController
@Implements({"DEC-RELAY", "DEC-RELAY-ROLE", "DATA-37", "SCAN-14"})
public class OutboxDrainController {
    static final String ROLE = "OUTBOX_RELAY";

    private final OutboxRelay relay;
    private final ScanOperatorAccess access;
    private final boolean relayConfigured;

    public OutboxDrainController(OutboxRelay relay, ScanOperatorAccess access,
            @Value("${comply.relay-db.url:}") String relayDbUrl) {
        this.relay = relay;
        this.access = access;
        this.relayConfigured = relayDbUrl != null && !relayDbUrl.isBlank();
    }

    @PostMapping("/internal/outbox/drain")
    public DrainResponse drain() {
        access.require(ROLE);
        if (!relayConfigured) {
            throw new ScanException(ScanError.RELAY_NOT_CONFIGURED);
        }
        return DrainResponse.of(relay.drain());
    }
}
