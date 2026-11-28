package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"CTX-03"})
public enum ScopeKind {
    ENTITY,
    SYSTEM,
    DATASET,
    PROCESS,
    LOCATION
}
