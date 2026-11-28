package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.DrainReport;

/** What one outbox drain did: counts only (DEC-RELAY). */
@Implements({"DEC-RELAY"})
public record DrainResponse(int published, int failed) {
    public static DrainResponse of(DrainReport report) {
        return new DrainResponse(report.published(), report.failed());
    }
}
