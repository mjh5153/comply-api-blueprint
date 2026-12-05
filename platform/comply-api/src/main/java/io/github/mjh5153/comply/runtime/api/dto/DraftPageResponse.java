package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import java.util.List;

@Implements({"RGW-API-01"})
public record DraftPageResponse(List<DraftSummaryResponse> items, String nextCursor) {
}
