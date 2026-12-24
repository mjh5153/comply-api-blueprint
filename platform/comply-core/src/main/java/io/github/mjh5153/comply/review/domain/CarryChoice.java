package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** A reviewer's answer for a rule whose unit or supporting unit changed (spec §2 D4). */
@Implements({"RKG-03"})
public enum CarryChoice { KEEP, RETIRE }
