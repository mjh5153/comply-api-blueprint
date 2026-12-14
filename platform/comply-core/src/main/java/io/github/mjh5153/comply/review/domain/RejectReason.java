package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Fixed reject reasons; free text is not accepted (OBS-03). */
@Implements({"DATA-18", "OBS-03"})
public enum RejectReason implements DecisionReason {
    SOURCE_DEFECT,
    PARSER_DEFECT,
    SUPERSEDED_BY_NEWER_DRAFT,
    OUT_OF_SCOPE,
    OTHER,
    NOT_ENTAILED,
    CITATION_WRONG,
    LOGIC_ERROR
}
