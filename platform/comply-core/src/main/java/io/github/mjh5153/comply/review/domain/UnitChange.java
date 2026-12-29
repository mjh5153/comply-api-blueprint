package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"RKG-17"})
public enum UnitChange { ADDED, REMOVED, TEXT_CHANGED, FORMAT_ONLY, UNCHANGED_TEXT }
