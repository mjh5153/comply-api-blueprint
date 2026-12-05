package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import java.util.Map;

@Implements({"RGW-API-01"})
public record DraftSummaryResponse(String draftId, String state, long version, String createdAt, String sourceId,
        String requestKey, String parserId, int unitCount, String sourcePublished, String editionNote,
        ProposalCounts proposalCounts) {
    public record ProposalCounts(long aiProposed, long verifierFailed, long accepted, long rejected) {
    }

    public static DraftSummaryResponse of(DraftSummary s) {
        Map<ProposalStatus, Long> c = s.proposalCounts();
        return new DraftSummaryResponse(s.draftId().toString(), s.state().name(), s.version(),
                s.createdAt().toString(), s.sourceId(), s.requestKey(), s.parserId(), s.unitCount(),
                s.sourcePublished() == null ? null : s.sourcePublished().toString(), s.editionNote(),
                new ProposalCounts(c.get(ProposalStatus.AI_PROPOSED), c.get(ProposalStatus.VERIFIER_FAILED),
                        c.get(ProposalStatus.ACCEPTED), c.get(ProposalStatus.REJECTED)));
    }
}
