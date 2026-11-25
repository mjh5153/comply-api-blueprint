package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;

/** Fixed failure reasons; the only failure information ever stored or logged (OBS-03, OBS-07). */
@Implements({"OBS-07"})
public enum NormalizationFailure {
    SCHEMA_INVALID,
    PARSE_ERROR,
    XML_FORBIDDEN_CONSTRUCT,
    ARTIFACT_UNREADABLE,
    UNIT_INVALID,
    INPUT_TOO_LARGE,
    INTERNAL_ERROR
}
