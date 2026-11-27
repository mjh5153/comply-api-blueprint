package io.github.mjh5153.comply.inference.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.StageCodec;
import io.github.mjh5153.comply.inference.domain.ChangeImpact;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.inference.domain.VerifierVerdict;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Every model output passes here before it can become a proposal, a finding or a staged row (AGT-28). */
@Implements({"AGT-28", "AGT-24", "AGT-27", "AGT-32", "INV-20"})
public final class SafeOutputGate {
    public static final int MAX_OUTPUT_BYTES = 16384;
    private final StageCodec codec;
    private final int maxProposals;

    public SafeOutputGate(StageCodec codec, int maxProposals) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.maxProposals = maxProposals;
    }

    /** Impact locators must be units the run routed. */
    public ChangeImpact impact(String raw, Set<String> locators) {
        screen(raw);
        ChangeImpact impact = codec.decodeImpact(raw);
        if (!impact.units().stream().allMatch(u -> locators.contains(u.locator()))) {
            throw new FailClosed(FailReason.CITATION_UNKNOWN);
        }
        List<String> targets = impact.targets();
        if (new HashSet<>(targets).size() != targets.size()) {
            // One proposal per unit: a repeated target would stage two proposals for the same unit.
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        return impact;
    }

    /** Size, then leaks, then schema, then operation, then count, then citations. */
    public RuleProposal proposal(String raw, String target, Set<String> locators, int alreadyGated) {
        screen(raw);
        RuleProposal p = codec.decodeProposal(raw);
        if (!RuleProposal.OPERATION.equals(p.operation())) {
            throw new FailClosed(FailReason.OPERATION_NOT_ALLOWED);
        }
        if (alreadyGated >= maxProposals) {
            throw new FailClosed(FailReason.COUNT_EXCEEDED);
        }
        if (!p.unitLocator().equals(target) || !locators.containsAll(p.supportingLocators())) {
            throw new FailClosed(FailReason.CITATION_UNKNOWN);
        }
        return p;
    }

    /** A verdict citing a locator outside the run is VERIFIER_INVALID. */
    public VerifierVerdict verdict(String raw, Set<String> locators) {
        screen(raw);
        VerifierVerdict v = codec.decodeVerdict(raw);
        if (!v.findings().stream().allMatch(f -> locators.contains(f.locator()))) {
            throw new FailClosed(FailReason.VERIFIER_INVALID);
        }
        return v;
    }

    /** Staging only ever moves DRAFT_PARSED to DRAFT_AI_PROPOSED. */
    public void staging(DraftState current) {
        if (current != DraftState.DRAFT_PARSED) {
            throw new FailClosed(FailReason.TRANSITION_NOT_ALLOWED);
        }
    }

    private static void screen(String raw) {
        if (raw == null) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_OUTPUT_BYTES) {
            throw new FailClosed(FailReason.SIZE_EXCEEDED);
        }
        if (LeakPatterns.find(raw).isPresent()) {
            throw new FailClosed(FailReason.LEAK_DETECTED);
        }
    }
}
