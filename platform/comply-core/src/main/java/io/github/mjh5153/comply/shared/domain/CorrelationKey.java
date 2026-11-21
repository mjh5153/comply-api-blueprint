package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;

/** Structured-log correlation field names (spec §14). Values are opaque references only. */
@Implements({"OBS-02"})
public enum CorrelationKey {
    TRACE_ID("trace_id"),
    TENANT_REF("tenant_ref"),
    SCAN_ID("scan_id"),
    SOURCE_ID("source_id"),
    RETRIEVAL_ID("retrieval_id"),
    ARTIFACT_HASH("artifact_hash"),
    CATALOG_VERSION("catalog_version"),
    RULESET_VERSION("ruleset_version"),
    CONTEXT_VERSION("context_version"),
    SCOPE_VERSION("scope_version"),
    PARSER_VERSION("parser_version"),
    ENGINE_VERSION("engine_version"),
    PROMPT_VERSION("prompt_version"),
    MODEL_ID("model_id");

    private final String key;

    CorrelationKey(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
