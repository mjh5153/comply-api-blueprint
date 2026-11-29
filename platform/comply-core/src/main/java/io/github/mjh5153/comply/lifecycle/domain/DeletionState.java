package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"DATA-15", "DATA-26"})
public enum DeletionState { REQUESTED, PURGED, COMPLETE }
