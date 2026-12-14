package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** A fixed decision reason, stored by name in review_decision.reason: a reject or an accept reason (RGW-API-11). */
@Implements({"DATA-18", "RGW-API-11"})
public sealed interface DecisionReason permits RejectReason, AcceptReason {
    String name();
}
