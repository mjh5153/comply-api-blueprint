package io.github.mjh5153.comply.explanation.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.InvalidExplanationException;

/** Encodes the model input and decodes the model output against the vendored explanation/1 schema (AGT-19, AGT-20). */
@Implements({"AGT-19", "AGT-20"})
public interface ExplanationCodec {
    /** The model input document: scan id, rules and the cited clause text, with sorted keys. */
    String encodeInput(ExplanationInput input);

    /** The decoded output; throws InvalidExplanationException on any schema violation. */
    Explanation decode(String outputJson) throws InvalidExplanationException;
}
