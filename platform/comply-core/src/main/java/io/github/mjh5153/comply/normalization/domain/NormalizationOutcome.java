package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** What happened to one artifact in one run; only SUCCEEDED and FAILED write a run row (OBS-07, REL-07). */
@Implements({"OBS-07", "REL-07"})
public enum NormalizationOutcome {
    SUCCEEDED,
    FAILED,
    REUSED,
    LOCKED_ELSEWHERE,
    UNRECORDED
}
