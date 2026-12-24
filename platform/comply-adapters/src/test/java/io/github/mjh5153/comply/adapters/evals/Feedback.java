package io.github.mjh5153.comply.adapters.evals;

import io.github.mjh5153.comply.Implements;

/** A scorer's verdict, as MLflow's Feedback: an error is recorded and is never a pass. */
@Implements({"RKG-11"})
public record Feedback(String name, Object value, String rationale, String error) {
    public boolean passed() {
        return error == null && Boolean.TRUE.equals(value);
    }

    static Feedback pass(String name) {
        return new Feedback(name, true, null, null);
    }

    static Feedback fail(String name, String rationale) {
        return new Feedback(name, false, rationale, null);
    }

    static Feedback skipped(String name, String why) {
        return new Feedback(name, true, "skipped: " + why, null);
    }
}
