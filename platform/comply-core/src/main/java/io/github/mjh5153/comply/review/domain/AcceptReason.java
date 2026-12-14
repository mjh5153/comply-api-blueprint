package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Why a reviewer accepted an AI rule proposal: a fixed list, no free text (RGW-API-11, OBS-03). */
@Implements({"RGW-API-11", "OBS-03"})
public enum AcceptReason implements DecisionReason {
    /** The cited text supports the rule as written. */
    ENTAILED_AS_CITED,
    /** The reviewer checked the rule against the source beyond the cited units. */
    VERIFIED_AGAINST_SOURCE,
    /** The rule is right; any wording issue does not change applicability. */
    MINOR_WORDING_ONLY
}
