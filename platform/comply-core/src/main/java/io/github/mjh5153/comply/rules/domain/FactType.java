package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"AGT-14", "FR-06"})
public enum FactType {
    BOOLEAN,
    ENUM,
    NUMBER,
    STRING
}
