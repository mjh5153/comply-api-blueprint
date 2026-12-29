package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

@Implements({"RKG-17", "RKG-19"})
public record DiffSide(List<DiffUnit> units, List<DiffRun> runs) {
    public static final DiffSide EMPTY = new DiffSide(List.of(), List.of());

    public DiffSide {
        units = List.copyOf(units);
        runs = List.copyOf(runs);
    }
}
