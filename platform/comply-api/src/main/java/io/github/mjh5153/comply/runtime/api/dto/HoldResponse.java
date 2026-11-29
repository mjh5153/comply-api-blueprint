package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import java.time.Instant;

/** A legal hold as the operator sees it: ids, the reason code and the times. No free text (INV-14). */
@Implements({"INV-14"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HoldResponse(String holdId, String tenantId, String reasonCode, Instant placedAt, Instant releasedAt) {
    /** {@code tenantId} is the path value the operator sent, echoed back as it was. */
    public static HoldResponse of(String tenantId, LegalHold hold) {
        return new HoldResponse(hold.holdId().toString(), tenantId, hold.reasonCode(), hold.placedAt(),
                hold.releasedAt().orElse(null));
    }
}
