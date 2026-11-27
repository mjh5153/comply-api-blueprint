package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import java.util.List;

/** The proposals of one draft, each with its stored rule-proposal/1 document and verifier findings. */
@Implements({"FR-06"})
public record ProposalListResponse(String draftId, List<Item> proposals) {
    public record Item(String proposalId, String unitLocator, String status, JsonNode proposal,
            List<Finding> findings) {
    }

    public record Finding(String code, String locator) {
    }
}
