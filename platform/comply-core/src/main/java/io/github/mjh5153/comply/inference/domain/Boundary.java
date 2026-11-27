package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"OBS-27"})
public enum Boundary {
    MODEL_CALL_OUT, MODEL_CALL_BACK, TOOL_CALL, SAFE_OUTPUT, STAGING, HUMAN_DECISION
}
