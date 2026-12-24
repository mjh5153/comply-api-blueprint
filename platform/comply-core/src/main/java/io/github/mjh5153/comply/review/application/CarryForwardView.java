package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import java.util.List;

/** GET carry-forward (spec §5): the base catalog, outcome counts if published now, pending and decided units. */
@Implements({"RKG-08"})
public record CarryForwardView(String baseCatalogVersionId, CarryCounts counts, List<CarryItem> pending,
                               List<CarryItem> decided) {
    public CarryForwardView {
        pending = List.copyOf(pending);
        decided = List.copyOf(decided);
    }
}
