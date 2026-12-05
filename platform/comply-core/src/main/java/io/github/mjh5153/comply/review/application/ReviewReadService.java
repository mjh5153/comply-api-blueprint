package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ReviewReadRepository;
import io.github.mjh5153.comply.review.application.read.DecisionEntry;
import io.github.mjh5153.comply.review.application.read.DraftDetail;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.application.read.Page;
import io.github.mjh5153.comply.review.application.read.ProposalDetail;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Workbench reads: role first, then the limit, then one port call per part (RGW-API-01..05). */
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05"})
public final class ReviewReadService {
    public static final int DEFAULT_LIMIT = 25;
    public static final int MAX_LIMIT = 100;

    private final ReviewReadRepository repository;

    public ReviewReadService(ReviewReadRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    public Page<DraftSummary, DraftKey> drafts(ReviewActor actor, DraftState state, DraftKey after, int limit) {
        actor.requireReader();
        requireLimit(limit);
        return page(repository.drafts(state, after, limit + 1), limit, DraftSummary::key);
    }

    public DraftDetail draft(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSummary summary = repository.draft(draftId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        List<DecisionEntry> history = repository.draftHistory(draftId);
        DecisionEntry latestValidation = null;
        for (DecisionEntry entry : history) {
            if ("VALIDATE".equals(entry.action())) {
                latestValidation = entry;
            }
        }
        return new DraftDetail(summary, latestValidation, history);
    }

    public Page<ProposalSummary, ProposalKey> proposals(ReviewActor actor, UUID draftId, ProposalStatus status,
            ProposalKey after, int limit) {
        actor.requireReader();
        requireLimit(limit);
        return page(repository.proposals(draftId, status, after, limit + 1), limit, ProposalSummary::key);
    }

    public ProposalDetail proposal(ReviewActor actor, UUID draftId, UUID proposalId) {
        actor.requireReader();
        return repository.proposal(draftId, proposalId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.PROPOSAL_NOT_FOUND));
    }

    private static void requireLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be 1.." + MAX_LIMIT);
        }
    }

    private static <T, K> Page<T, K> page(List<T> rows, int limit, Function<T, K> key) {
        if (rows.size() <= limit) {
            return new Page<>(rows, null);
        }
        List<T> items = rows.subList(0, limit);
        return new Page<>(items, key.apply(items.get(limit - 1)));
    }
}
