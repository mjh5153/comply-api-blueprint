package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/**
 * A classified fetch failure. The detail is a fixed phrase, bounded to 500 characters of printable ASCII; it never
 * holds body bytes, header values, remote URIs or exception messages.
 */
@Implements({"REL-03"})
public final class FetchFailedException extends Exception {
    private static final long serialVersionUID = 1L;
    private static final int MAX_DETAIL = 500;

    private final FailureClass failureClass;
    private final Integer httpStatus;
    private final transient FetchStats stats;

    public FetchFailedException(FailureClass failureClass, String detail, Integer httpStatus, FetchStats stats,
            Throwable cause) {
        super(bounded(detail), cause);
        this.failureClass = Objects.requireNonNull(failureClass, "failureClass");
        this.httpStatus = httpStatus;
        this.stats = Objects.requireNonNull(stats, "stats");
    }

    public FailureClass failureClass() {
        return failureClass;
    }

    public Integer httpStatus() {
        return httpStatus;
    }

    public FetchStats stats() {
        return stats;
    }

    public FetchFailedException withStats(FetchStats newStats) {
        return new FetchFailedException(failureClass, getMessage(), httpStatus, newStats, getCause());
    }

    static String bounded(String detail) {
        if (detail == null || detail.isBlank()) {
            return "no detail";
        }
        String shortened = detail.length() <= MAX_DETAIL ? detail : detail.substring(0, MAX_DETAIL);
        StringBuilder printable = new StringBuilder(shortened.length());
        for (int i = 0; i < shortened.length(); i++) {
            char c = shortened.charAt(i);
            printable.append(c >= 0x20 && c <= 0x7E ? c : '?');
        }
        return printable.toString();
    }
}
