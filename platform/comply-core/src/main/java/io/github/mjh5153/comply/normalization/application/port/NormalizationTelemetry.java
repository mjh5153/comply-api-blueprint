package io.github.mjh5153.comply.normalization.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.normalization.application.NormalizationReport;
import java.util.function.Supplier;

/**
 * Wraps one artifact's work in a span and records its meters (OBS-07). Must not throw, and must call {@code work}
 * exactly once and return its result.
 */
@Implements({"OBS-07"})
public interface NormalizationTelemetry {
    NormalizationReport observe(SourceDefinition source, String requestKey, Supplier<NormalizationReport> work);

    static NormalizationTelemetry none() {
        return (source, requestKey, work) -> work.get();
    }
}
