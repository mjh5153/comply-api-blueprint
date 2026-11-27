package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A proposal staged for a human decision; the body is canonical JSON and never printed (OBS-03). */
@Implements({"ARCH-18", "AGT-27"})
public record StagedProposal(UUID proposalId, String unitLocator, ProposalStatusCode status, String bodyJson,
        ContentHash bodyHash, List<VerifierFinding> findings, List<UUID> inferenceIds) {
    public StagedProposal {
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(bodyJson, "bodyJson");
        Objects.requireNonNull(bodyHash, "bodyHash");
        findings = List.copyOf(findings);
        inferenceIds = List.copyOf(inferenceIds);
    }

    @Override
    public String toString() {
        return "StagedProposal[proposalId=" + proposalId + ", status=" + status + "]";
    }
}
