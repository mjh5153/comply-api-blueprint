package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import java.util.List;

@Implements({"RGW-API-03"})
public record ProposalSummaryPageResponse(String draftId, List<Item> items, String nextCursor) {
    public record Item(String proposalId, String unitLocator, String status, Confidence confidence, int findingCount,
            String stagedAt) {
        public static Item of(ProposalSummary s) {
            return new Item(s.proposalId().toString(), s.unitLocator(), s.status().name(),
                    new Confidence(s.confidencePredicate(), s.confidenceCitation()), s.findingCount(),
                    s.stagedAt().toString());
        }
    }

    public record Confidence(String predicate, String citation) {
    }
}
