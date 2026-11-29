package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;

/** The state of one stored explanation row. */
@Implements({"SCAN-22", "SEC-06"})
public enum ExplanationStatus { IN_PROGRESS, SUCCEEDED, REJECTED, FAILED }
