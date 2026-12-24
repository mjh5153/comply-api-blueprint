package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** How a rule entered its ruleset (spec §3). */
@Implements({"RKG-02"})
public enum RuleOrigin { ACCEPTED, CARRIED_IDENTICAL, CARRIED_BY_DECISION }
