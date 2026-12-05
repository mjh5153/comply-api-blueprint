package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** A draft with its run's source fields and its proposal counts by status (every status present, 0 if none). */
@Implements({"RGW-API-01", "RGW-API-02"})
public record DraftSummary(UUID draftId, DraftState state, long version, Instant createdAt, String sourceId,
        String requestKey, String parserId, int unitCount, Instant sourcePublished, String editionNote,
        Map<ProposalStatus, Long> proposalCounts) {
    public DraftSummary {
        EnumMap<ProposalStatus, Long> counts = new EnumMap<>(ProposalStatus.class);
        for (ProposalStatus status : ProposalStatus.values()) {
            counts.put(status, 0L);
        }
        if (proposalCounts != null) {
            counts.putAll(proposalCounts);
        }
        proposalCounts = Collections.unmodifiableMap(counts);
    }

    public DraftSummary withCounts(Map<ProposalStatus, Long> counts) {
        return new DraftSummary(draftId, state, version, createdAt, sourceId, requestKey, parserId, unitCount,
                sourcePublished, editionNote, counts);
    }

    public DraftKey key() {
        return new DraftKey(createdAt, draftId);
    }
}
