package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;

/** A pure scoring function over one case's expectations and outputs. */
@Implements({"RKG-11"})
public interface Scorer {
    String name();

    String version();

    Feedback score(EvalCase c, JsonNode outputs);

    /** A throwing scorer yields an error feedback with only the exception's simple class name. */
    static Feedback safely(Scorer s, EvalCase c, JsonNode outputs) {
        try {
            Feedback f = s.score(c, outputs);
            return f == null ? new Feedback(s.name(), null, null, "NullFeedback") : f;
        } catch (RuntimeException e) {
            return new Feedback(s.name(), null, null, e.getClass().getSimpleName());
        }
    }
}
