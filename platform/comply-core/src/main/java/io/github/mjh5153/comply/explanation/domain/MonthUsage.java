package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;

/** One tenant's explanation usage this month, plus the calls in flight and in the last minute (SEC-06). */
@Implements({"SEC-06"})
public record MonthUsage(long tokens, long costMicros, int inFlight, int lastMinute) {
    public MonthUsage {
        if (tokens < 0 || costMicros < 0 || inFlight < 0 || lastMinute < 0) {
            throw new IllegalArgumentException("usage must not be negative");
        }
    }
}
