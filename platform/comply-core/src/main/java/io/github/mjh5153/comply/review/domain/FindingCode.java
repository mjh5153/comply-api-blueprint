package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Fixed validation finding codes (spec §5), in the order the validator reports them. Never document text. */
@Implements({"NORM-16", "OBS-03", "FR-07", "DATA-34", "AC-05", "RKG-03", "RKG-05", "RKG-13", "RKG-24"})
public enum FindingCode {
    RUN_NOT_SUCCEEDED,
    UNIT_SCHEMA_INVALID,
    LOCATOR_MISSING,
    DUPLICATE_CITATION,
    CURRENT_CONFLICT,
    STALE_DRAFT,
    PROPOSAL_UNDECIDED,
    PREDICATE_INVALID,
    FACT_UNDEFINED,
    CARRY_DECISION_MISSING,
    RULE_UNIT_AMBIGUOUS,
    STALE_COPY,
    RETIRED_RULE_RESURRECTION
}
