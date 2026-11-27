package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A catalog version is cumulative: one run per (source, request key), the newest published one (decision 1). */
@Implements({"NORM-17", "NORM-16", "FR-07"})
public final class CatalogMembership {
    private CatalogMembership() {
    }

    /** The candidate's own normalization run is already current (P3a decision 1: a parser fix is not a conflict). */
    public static boolean conflicts(List<MemberRun> current, MemberRun candidate) {
        return current.stream().anyMatch(m -> m.runId().equals(candidate.runId()));
    }

    /** A current member for the same request was processed after the candidate (P3a decision 2). */
    public static boolean stale(List<MemberRun> current, MemberRun candidate) {
        return current.stream().anyMatch(m -> m.sameRequest(candidate)
                && m.processedAt().value().isAfter(candidate.processedAt().value()));
    }

    public static List<UUID> next(List<MemberRun> current, MemberRun added) {
        if (current.stream().anyMatch(m -> m.runId().equals(added.runId()))) {
            throw new IllegalArgumentException("run is already a member");
        }
        List<UUID> next = new ArrayList<>();
        for (MemberRun member : current) {
            if (!member.sameRequest(added)) {
                next.add(member.runId());
            }
        }
        next.add(added.runId());
        return List.copyOf(next);
    }
}
