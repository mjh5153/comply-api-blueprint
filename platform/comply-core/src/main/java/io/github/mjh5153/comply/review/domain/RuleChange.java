package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"RKG-20"})
public enum RuleChange { NEW, CARRIED_IDENTICAL, CARRIED_BY_DECISION, PREDICATE_CHANGED, REACCEPTED, RETIRED, NOT_CARRIED }
