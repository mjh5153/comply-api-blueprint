package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.ChangeImpact;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.inference.domain.StageInput;
import io.github.mjh5153.comply.inference.domain.VerifierVerdict;
import io.github.mjh5153.comply.rules.domain.Predicate;

/** Encodes stage inputs and decodes model outputs against strict, vendored JSON Schemas (AGT-23, AGT-24, NORM-11). */
@Implements({"AGT-23", "AGT-24", "NORM-11"})
public interface StageCodec {
    /** The model input document for a stage; throws FailClosed(SIZE_EXCEEDED) over the contract's maxInputBytes. */
    String encode(AgentStage stage, StageInput input);

    ChangeImpact decodeImpact(String json);          // FailClosed(SCHEMA_INVALID) on any violation

    RuleProposal decodeProposal(String json);        // FailClosed(SCHEMA_INVALID) on any violation

    VerifierVerdict decodeVerdict(String json);      // FailClosed(SCHEMA_INVALID) on any violation

    String encodeProposal(RuleProposal proposal);    // canonical rule-proposal/1 JSON (sorted keys, no whitespace)

    String encodePredicate(Predicate predicate);     // canonical predicate/1 JSON

    Predicate decodePredicate(String json);          // FailClosed(SCHEMA_INVALID) on any violation
}
