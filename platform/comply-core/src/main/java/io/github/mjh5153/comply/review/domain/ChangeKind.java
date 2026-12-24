package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Why a decision is needed: the rule's own unit changed, or only a supporting unit did. */
@Implements({"RKG-03"})
public enum ChangeKind { UNIT_CHANGED, SUPPORT_CHANGED }
