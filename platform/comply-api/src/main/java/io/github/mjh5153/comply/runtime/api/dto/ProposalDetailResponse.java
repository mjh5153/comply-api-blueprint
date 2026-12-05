package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import java.util.List;

/** A proposal with its cited units and provenance. No prompt, model output or storage URL (RGW-API-04). */
@Implements({"RGW-API-04"})
public record ProposalDetailResponse(String proposalId, String draftId, String unitLocator, String status,
        JsonNode proposal, List<ProposalListResponse.Finding> findings, List<CitedUnit> citedUnits,
        List<DecisionResponse> history, String modelId, String promptVersion, String stagedAt) {
    public record CitedUnit(String locator, String kind, JsonNode body) {
    }
}
