package io.github.mjh5153.comply.explanation.application;

import io.github.mjh5153.comply.Implements;

/** What an explanation request reports. Codes, counts and costs only; never a summary or any model text (OBS-03). */
@Implements({"SEC-06", "SCAN-22"})
public interface ExplanationTelemetry {
    /** outcome: created, cached, rejected, failed or refused; reason: a lower-case code, or none. */
    void request(String outcome, String reason);

    void tokens(long input, long output, long thinking);

    void costMicros(long micros);
}
