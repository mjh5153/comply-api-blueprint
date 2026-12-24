package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;

/** One case, MLflow-shaped: inputs and expectations kept apart, joined by caseId (spec §6). */
@Implements({"RKG-11"})
public record EvalCase(String caseId, int revision, String split, JsonNode source, JsonNode tags, JsonNode inputs,
                       JsonNode expectations) {
}
