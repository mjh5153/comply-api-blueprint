package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"AGT-16"})
public enum VerifierCode {
    NOT_ENTAILED, MISSING_CONDITION, LOGIC_ERROR, OVERGENERALIZED, CONFLICT, CITATION_WRONG, SOURCE_STALE
}
