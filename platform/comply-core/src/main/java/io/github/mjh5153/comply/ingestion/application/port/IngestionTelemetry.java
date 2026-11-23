package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;

/** Metrics for each recorded check (OBS-04, OBS-05, OBS-06). Must not throw. */
@Implements({"OBS-04", "OBS-05", "OBS-06"})
public interface IngestionTelemetry {
    void recorded(SourceDefinition source, CheckReport report);
}
