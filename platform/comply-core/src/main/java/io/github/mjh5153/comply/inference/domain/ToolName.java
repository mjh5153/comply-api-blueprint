package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"AGT-03", "INV-18"})
public enum ToolName {
    READ_NORMALIZED_RECORD, READ_EVIDENCE_EXCERPT, READ_DEFINED_TERMS, SEARCH_PUBLISHED_CATALOG, STAGE_RULE_PROPOSAL
}
