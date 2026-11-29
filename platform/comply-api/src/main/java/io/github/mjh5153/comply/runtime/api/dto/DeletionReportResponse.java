package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import java.time.Instant;
import java.util.List;

/** The deletion report: the state, the times and one line per step in execution order (DATA-15, DATA-26). */
@Implements({"DATA-15", "DATA-26"})
public record DeletionReportResponse(String tenantId, String state, Instant requestedAt, Instant purgedAt,
        Instant completedAt, Instant backupsExpireAt, List<Step> steps) {
    public record Step(String step, String outcome, long count, String note) {
    }

    public static DeletionReportResponse of(String tenantId, TenantDeletion d) {
        return new DeletionReportResponse(tenantId, d.state().name(), d.requestedAt(), d.purgedAt().orElse(null),
                d.completedAt().orElse(null), d.backupsExpireAt().orElse(null),
                d.steps().stream().map(s -> new Step(s.step().reportName(), s.outcome().name(), s.count(), s.note()))
                        .toList());
    }
}
