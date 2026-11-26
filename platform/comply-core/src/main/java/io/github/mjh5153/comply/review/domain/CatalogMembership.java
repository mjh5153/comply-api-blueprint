package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A catalog version is cumulative: one run per (source, request key), the newest published one (decision 1). */
@Implements({"NORM-17", "NORM-16"})
public final class CatalogMembership {
    private CatalogMembership() {
    }

    public static boolean conflicts(List<MemberRun> current, MemberRun candidate) {
        return current.stream().anyMatch(m -> m.sameRequest(candidate) && m.contentHash().equals(candidate.contentHash()));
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
