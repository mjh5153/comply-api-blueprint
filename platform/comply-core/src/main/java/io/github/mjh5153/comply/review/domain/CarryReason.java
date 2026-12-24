package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Fixed reasons for a carry decision (spec §3); never free text. */
@Implements({"RKG-03"})
public enum CarryReason { EDITORIAL_ONLY, RULE_STILL_ACCURATE, RULE_NO_LONGER_SUPPORTED, AWAITING_NEW_PROPOSAL, OTHER }
